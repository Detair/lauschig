package io.wolftown.lauschig.ui.extras

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.cleanup.TitleHandover
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.db.dao.BookmarkDao
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.QueueDao
import io.wolftown.lauschig.db.entities.BookmarkEntity
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.history.LogbookRepository
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.scope.guardedScope
import io.wolftown.lauschig.sync.SyncTrigger
import io.wolftown.lauschig.ui.common.AppMessages
import io.wolftown.lauschig.ui.logbook.LogbookJumps
import javax.inject.Inject
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One queued title with what the list shows. */
@Immutable
data class QueueRow(val key: String, val title: String, val subtitle: String?)

/** Bookmarks, the title's listening log and the queue for the player sheets and the detail page; all from Room. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TitleExtrasViewModel(
    accountStore: AccountStore,
    private val bookmarks: BookmarkDao,
    private val logbook: LogbookRepository,
    private val queue: QueueDao,
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val player: PlayerController,
    private val connection: Flow<ConnectionState>,
    private val sync: SyncTrigger,
    private val jumps: LogbookJumps = LogbookJumps(player, guardedScope(Dispatchers.Main.immediate)),
    private val messages: AppMessages = AppMessages(guardedScope(Dispatchers.Default)),
) : ViewModel() {
    @Inject constructor(
        accountStore: AccountStore,
        bookmarks: BookmarkDao,
        logbook: LogbookRepository,
        queue: QueueDao,
        items: ItemDao,
        episodes: EpisodeDao,
        player: PlayerController,
        api: ApiProvider,
        sync: SyncTrigger,
        jumps: LogbookJumps,
        messages: AppMessages,
    ) : this(accountStore, bookmarks, logbook, queue, items, episodes, player, api.connection, sync, jumps, messages)

    private val serverId: StateFlow<String?> = accountStore.account.map { it?.serverId }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val online: Flow<Boolean> = connection.map { it is ConnectionState.Online }.distinctUntilChanged()

    /** The server [key] lives on: the device library for a local title, else the account's. */
    private fun serverOf(key: String): Flow<String?> = if (DeviceLibrary.isLocalKey(key)) flowOf(DeviceLibrary.SERVER_ID) else serverId

    fun bookmarks(key: String?): Flow<List<BookmarkEntity>> =
        if (key == null) flowOf(emptyList())
        else serverOf(key).flatMapLatest { sid -> if (sid == null) flowOf(emptyList()) else bookmarks.observeForKey(sid, key) }

    /** The listening log of [key], newest first, with titles and chapters ([LogbookRepository.observeItems]). */
    fun logbook(key: String?): Flow<List<LogbookItem>> =
        if (key == null) flowOf(emptyList())
        else serverOf(key).flatMapLatest { sid -> if (sid == null) flowOf(emptyList()) else logbook.observeItems(sid, key, since = 0) }

    /**
     * Fetches the server sessions of [key] if the server comes online within a few seconds (a cold process starts
     * with a placeholder Offline); a failure keeps the cache, offline shows what is stored.
     */
    fun refreshLogbook(key: String) = withServer { sid ->
        if (DeviceLibrary.isLocalKey(key)) return@withServer // this device's entries are all there is
        withTimeoutOrNull(ONLINE_WAIT_MS) { connection.first { it is ConnectionState.Online } } ?: return@withServer
        try {
            logbook.refresh(sid, key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // keep the cache
        }
    }

    /**
     * New bookmarks sit on whole seconds (like the ABS web client); one on the same second keeps its note (see
     * `BookmarkRules.add`). Every change pushes the bookmarks only, not the whole library.
     */
    fun addBookmark(key: String, positionSec: Double, note: String?) = withServer(key) { sid ->
        bookmarks.add(sid, key, floor(positionSec), note, System.currentTimeMillis())
        pushBookmarks(key)
    }

    fun editBookmark(row: BookmarkEntity, note: String?) = withServer(row.itemKey) { sid ->
        bookmarks.save(sid, row.itemKey, row.timeSec, note, System.currentTimeMillis())
        pushBookmarks(row.itemKey)
    }

    /** Deletes at once; "Undo" sets it again with its note, which also revives one whose deletion already reached the server. */
    fun deleteBookmark(row: BookmarkEntity) = withServer(row.itemKey) { sid ->
        bookmarks.delete(sid, row.itemKey, row.timeSec)
        pushBookmarks(row.itemKey)
        messages.show(R.string.bookmark_deleted) {
            bookmarks.add(sid, row.itemKey, row.timeSec, row.note, row.createdAt)
            pushBookmarks(row.itemKey)
        }
    }

    /** Device titles' bookmarks never leave the device: nothing to push. */
    private fun pushBookmarks(key: String) {
        if (!DeviceLibrary.isLocalKey(key)) sync.syncBookmarks()
    }

    /**
     * Plays the entry's title from its start ([fromStart]) or end, with "undo" in the app's snackbar ([LogbookJumps]); a
     * title the device does not know stays untouched.
     */
    fun jumpFromLog(item: LogbookItem, fromStart: Boolean) {
        val e = item.entry
        if (!item.known || e.itemKey.isEmpty()) return
        jumps.jump(serverId.value, e.serverId, e.itemKey, if (fromStart) e.startSec else e.endSec)
    }

    /** Plays [key] from [sec]: seeks and resumes if the player holds it, otherwise starts it there ([PlayerController.playAt]). */
    fun jumpTo(key: String, sec: Double) = withServer(key) { sid -> player.playAt(sid, key, sec) }

    val queueRows: StateFlow<List<QueueRow>> = serverId.flatMapLatest { sid ->
        if (sid == null) flowOf(emptyList())
        else queue.observe(sid).map { rows -> rows.map { describe(sid, it.itemKey) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private suspend fun describe(queueOwner: String, key: String): QueueRow {
        val sid = DeviceLibrary.serverFor(queueOwner, key) ?: queueOwner
        val p = PlayableKey.parse(key)
        val parent = items.get(sid, p.libraryItemId)
        val episodeId = p.episodeId ?: return QueueRow(key, parent?.title ?: key, parent?.author)
        val ep = episodes.get(sid, p.libraryItemId, episodeId)
        return QueueRow(key, ep?.title ?: key, parent?.title)
    }

    fun enqueue(key: String) = withServer { sid ->
        queue.add(sid, key, System.currentTimeMillis())
        messages.show(R.string.queue_added)
    }
    fun removeFromQueue(key: String) = withServer { sid -> queue.remove(sid, key) }
    fun moveInQueue(key: String, delta: Int) = withServer { sid -> queue.move(sid, key, delta) }
    /** "Undo" puts the titles back in front of whatever was queued since. */
    fun clearQueue() = withServer { sid ->
        val before = queue.entries(sid).map { it.itemKey }
        if (before.isEmpty()) return@withServer
        queue.clear(sid)
        messages.show(R.string.queue_cleared) {
            queue.replace(sid, before + queue.entries(sid).map { it.itemKey }, System.currentTimeMillis())
        }
    }

    /** Plays a queued title now; it leaves the queue. */
    fun playFromQueue(key: String) = withServer { sid ->
        TitleHandover.pick(key) // never unprotected between leaving the queue and being loaded
        queue.remove(sid, key)
        player.play(DeviceLibrary.serverFor(sid, key) ?: sid, key)
    }

    /** The account's server (the queue's namespace). */
    private fun withServer(block: suspend (String) -> Unit) {
        viewModelScope.launch { block(serverId.filterNotNull().first()) }
    }

    /** The server of [key] (see [serverOf]). */
    private fun withServer(key: String, block: suspend (String) -> Unit) {
        viewModelScope.launch { block(serverOf(key).filterNotNull().first()) }
    }

    private companion object {
        const val ONLINE_WAIT_MS = 10_000L
    }
}
