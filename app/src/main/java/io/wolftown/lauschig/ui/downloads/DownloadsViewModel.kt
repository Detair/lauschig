package io.wolftown.lauschig.ui.downloads

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.NetworkType
import kotlinx.coroutines.flow.asStateFlow
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountData
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.KeptDownloadSizes
import io.wolftown.lauschig.account.KeptDownloads
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.dao.DownloadEntryRow
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.download.DownloadFiles
import io.wolftown.lauschig.download.DownloadList
import io.wolftown.lauschig.download.DownloadManager
import io.wolftown.lauschig.download.DownloadSort
import io.wolftown.lauschig.download.DownloadWorker
import io.wolftown.lauschig.download.VolumeDownloadRoots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What one download is doing, as the page shows it. */
@Immutable
sealed interface EntryStatus {
    /**
     * [waitsForWifi]: only Wi-Fi is missing; [waitingForNetwork]: the worker found no connection; [retrying]: the last
     * attempt failed and will be repeated.
     */
    data class Queued(val waitingForNetwork: Boolean, val retrying: Boolean, val waitsForWifi: Boolean = false) : EntryStatus
    data class Running(val percent: Int) : EntryStatus
    /** [forStream]: paused automatically so a playing stream keeps the connection (`stream_priority`). */
    data class Paused(val forStream: Boolean) : EntryStatus
    data class Failed(@StringRes val reason: Int) : EntryStatus
    data object Complete : EntryStatus
}

@Immutable
data class DownloadEntryUi(
    val key: String,
    val title: String,
    val subtitle: String?,
    val status: EntryStatus,
    val bytesOnDisk: Long,
    val bytesTotal: Long,
    val finished: Boolean,
)

@Immutable
data class DownloadsUiState(
    val loaded: Boolean = false,
    val entries: List<DownloadEntryUi> = emptyList(),
    /** Downloads before the search filter. */
    val total: Int = 0,
    /** What the downloads of this account occupy on the device, with what earlier accounts kept ([keptBytes]). */
    val usedBytes: Long = 0,
    /** The part of [usedBytes] that belongs to earlier accounts (not listed in [entries]; see `KeptDownloadsSection`). */
    val keptBytes: Long = 0,
    /** What the other profiles on this device hold, on top of [usedBytes]; they are managed from their own profile. */
    val otherProfilesBytes: Long = 0,
    /** Free space of the volume new downloads go to; null until read. */
    val freeBytes: Long? = null,
    /** The chosen SD card is not there: new downloads go to the internal storage meanwhile. */
    val cardMissing: Boolean = false,
    val finishedCount: Int = 0,
    val finishedBytes: Long = 0,
    val sort: DownloadSort = DownloadSort.ADDED,
    /** The search [entries] are the result of; the field itself shows [DownloadsViewModel.query]. */
    val query: String = "",
)

/**
 * Bytes on disk of the profiles set aside, by server id: a walk of their directories, once per visit and per change of the
 * list. One that cannot be read counts as nothing for now.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun otherProfilesBytes(accounts: AccountStore, bytes: suspend (serverId: String) -> Long): Flow<Long> =
    accounts.saved.distinctUntilChanged().mapLatest { list ->
        list.sumOf { account ->
            try {
                bytes(account.serverId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                0L
            }
        }
    }

/** Maps a row to its status; the reasons are the worker's machine codes (see [DownloadWorker]). [waitsForWifi]: [DownloadManager.waitsForWifi]. */
fun entryStatus(row: DownloadEntryRow, waitsForWifi: Boolean = false): EntryStatus = when (row.state) {
    DownloadState.QUEUED ->
        if (waitsForWifi) EntryStatus.Queued(waitingForNetwork = false, retrying = false, waitsForWifi = true)
        else EntryStatus.Queued(waitingForNetwork = row.error in WAITING, retrying = row.error != null && row.error !in WAITING)
    DownloadState.RUNNING -> EntryStatus.Running(if (row.bytesTotal > 0) (row.bytesDone * 100 / row.bytesTotal).toInt().coerceIn(0, 100) else 0)
    DownloadState.PAUSED -> EntryStatus.Paused(forStream = row.error == DownloadWorker.STREAM_PRIORITY)
    DownloadState.FAILED -> EntryStatus.Failed(
        when (row.error) {
            "storage_full" -> R.string.download_error_storage_full
            "http_404" -> R.string.download_error_not_found
            else -> R.string.download_error_generic
        },
    )
    DownloadState.COMPLETE -> EntryStatus.Complete
}

private const val OFFLINE = "offline"
private val WAITING = setOf(OFFLINE, DownloadWorker.WAITS_FOR_WIFI)
private const val FREE_SPACE_REFRESH_MS = 30_000L

/**
 * The download management page: every download of the signed-in server with its state and size, sorted and searched in
 * memory ([DownloadList]). Actions go through the [DownloadManager] exactly like on the detail page, so the worker rules
 * (Wi-Fi, stream priority) apply unchanged. The storage figure also counts what earlier accounts kept on the device
 * ([kept], the list of the "Downloads früherer Konten" section), so it is what the device really holds.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DownloadsViewModel(
    accountStore: AccountStore,
    private val dao: DownloadDao,
    private val downloads: DownloadManager,
    private val freeSpace: suspend () -> Long?,
    kept: Flow<List<KeptDownloads>>,
    dispatcher: CoroutineDispatcher,
    /** True while the chosen download volume is not available ([VolumeDownloadRoots.chosenMissing]); read with [freeSpace]. */
    private val cardMissing: suspend () -> Boolean = { false },
    /** See [otherProfilesBytes]. */
    others: Flow<Long> = flowOf(0L),
) : ViewModel() {
    @Inject constructor(
        accountStore: AccountStore,
        dao: DownloadDao,
        downloads: DownloadManager,
        files: DownloadFiles,
        kept: KeptDownloadSizes,
        roots: VolumeDownloadRoots,
        data: AccountData,
    ) : this(
        accountStore, dao, downloads, { withContext(Dispatchers.IO) { runCatching { files.freeSpace() }.getOrNull() } }, kept.entries, Dispatchers.Default,
        cardMissing = { withContext(Dispatchers.IO) { runCatching { roots.chosenMissing() }.getOrDefault(false) } },
        others = otherProfilesBytes(accountStore, data::downloadBytes),
    )

    private val sort = MutableStateFlow(DownloadSort.ADDED)
    private val _query = MutableStateFlow("")
    /** What the search field shows: straight from the typing, never a round through the database behind it. */
    val query: StateFlow<String> = _query.asStateFlow()
    private val serverId = accountStore.account.map { it?.serverId }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // The page does not wait for the directories of earlier accounts: it starts with this account's own figures and the
    // kept part joins when it is known. A failure there keeps the last figure; it never takes the page down.
    private val keptTotal: Flow<Long> = kept.map { list -> list.sumOf { it.bytes } }.onStart { emit(0L) }.catch { }
    private val othersTotal: Flow<Long> = others.onStart { emit(0L) }.catch { }
    private val notOwn: Flow<Pair<Long, Long>> = combine(keptTotal, othersTotal, ::Pair)
    private val sorting: Flow<Pair<DownloadSort, String>> = combine(sort, _query, ::Pair)
    @Volatile private var rows: List<DownloadEntryRow> = emptyList()

    val state: StateFlow<DownloadsUiState> = serverId.flatMapLatest { sid ->
        if (sid == null) flowOf(DownloadsUiState(loaded = true))
        else combine(dao.observeEntries(sid), sorting, waitingForWifi(sid), freeBytes(sid), notOwn) { all, (so, q), wifi, (free, missing), (keptSum, othersSum) ->
            rows = all
            val totals = DownloadList.totals(all)
            DownloadsUiState(
                loaded = true,
                entries = DownloadList.arrange(all, so, q).map { it.toUi(waitsForWifi = it.itemKey in wifi) },
                total = all.size,
                usedBytes = totals.usedBytes + keptSum,
                keptBytes = keptSum,
                otherProfilesBytes = othersSum,
                freeBytes = free,
                cardMissing = missing,
                finishedCount = totals.finishedCount,
                finishedBytes = totals.finishedBytes,
                sort = so,
                query = q,
            )
        }
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    /** The keys of the queued downloads that wait for Wi-Fi only. */
    private fun waitingForWifi(sid: String): Flow<Set<String>> =
        dao.observeEntries(sid).map { all -> all.filter { it.state == DownloadState.QUEUED }.map { it.itemKey } }.distinctUntilChanged()
            .flatMapLatest { keys ->
                if (keys.isEmpty()) flowOf(emptySet())
                else combine(keys.map { key -> downloads.waitsForWifi(sid, key) }) { waits -> keys.filterIndexedTo(HashSet()) { i, _ -> waits[i] } }
            }

    /**
     * Free space, read when the set of downloads or their states change (one finished, one deleted) and otherwise every
     * [FREE_SPACE_REFRESH_MS]; never on a progress tick (a running download updates its row about once a second).
     */
    private fun freeBytes(sid: String): Flow<Pair<Long?, Boolean>> =
        dao.observeEntries(sid).map { all -> all.mapTo(HashSet()) { it.itemKey to it.state } }.distinctUntilChanged()
            .flatMapLatest { flow { while (true) { emit(freeSpace() to cardMissing()); delay(FREE_SPACE_REFRESH_MS) } } }

    private fun DownloadEntryRow.toUi(waitsForWifi: Boolean) =
        DownloadEntryUi(itemKey, DownloadList.displayTitle(this), subtitle?.takeIf { it.isNotBlank() }, entryStatus(this, waitsForWifi), bytesDone, bytesTotal, isFinished)

    fun setSort(s: DownloadSort) { sort.value = s }
    fun setQuery(q: String) { _query.value = q }

    /** Keeps the partial data (PAUSED). */
    fun pause(key: String) = withServer { downloads.cancel(it, key, deleteFiles = false) }
    /** Resume a paused or retry a failed download; the normal network rule applies. */
    fun resume(key: String) = withServer { downloads.enqueue(it, key) }
    /** Loads a download that waits for Wi-Fi over whatever network there is, now. */
    fun downloadOverMobile(key: String) = withServer { downloads.enqueue(it, key, NetworkType.CONNECTED) }
    /** Cancel (partial data goes) or delete a finished download; progress stays. */
    fun remove(key: String) = withServer { downloads.cancel(it, key, deleteFiles = true) }

    /** Deletes the complete downloads of every title marked as heard. */
    fun deleteFinished() = withServer { sid -> DownloadList.finishedKeys(rows).forEach { downloads.cancel(sid, it, deleteFiles = true) } }

    private fun withServer(block: suspend (String) -> Unit) {
        viewModelScope.launch { block(serverId.filterNotNull().first()) }
    }
}
