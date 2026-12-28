package io.wolftown.lauschig.download

import io.wolftown.lauschig.local.DeviceLibrary
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.wolftown.lauschig.db.dao.AudioFileDao
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.device.isTelevision
import io.wolftown.lauschig.scope.ApplicationScope
import io.wolftown.lauschig.scope.guardedScope
import io.wolftown.lauschig.sync.UnmeteredNetwork
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** [waitsForWifi]: queued, and nothing but Wi-Fi is missing ([DownloadManager.waitsForWifi]). */
data class DownloadProgress(val state: DownloadState, val bytesDone: Long, val bytesTotal: Long, val waitsForWifi: Boolean = false)

interface DownloadManager {
    /**
     * Queues the download (unique per item; no-op if already queued/running/complete). [network] overrides the
     * Wi-Fi-only setting; a still waiting download with another network condition is replaced, a running one is kept.
     */
    suspend fun enqueue(serverId: String, itemId: String, network: NetworkType? = null)

    /** Cancels the work. `deleteFiles=false` keeps the `.part` data and marks the item PAUSED; `true` removes files and rows. */
    suspend fun cancel(serverId: String, itemId: String, deleteFiles: Boolean)

    /** `null` = no download row (never queued, or removed). */
    fun observe(serverId: String, itemId: String): Flow<DownloadProgress?>

    /**
     * True while a queued download may only load over Wi-Fi and the device is on another network (or none). Starts with
     * false: nobody waits for the answer.
     */
    fun waitsForWifi(serverId: String, itemId: String): Flow<Boolean> = flowOf(false)
}

@Singleton
class DefaultDownloadManager(
    private val context: Context,
    private val downloads: DownloadDao,
    private val audioFiles: AudioFileDao,
    private val files: DownloadFiles,
    private val settings: DownloadSettings,
    /** File deletion runs here: callers (view models) are on the main thread. */
    private val io: CoroutineDispatcher,
    unmetered: Flow<Boolean> = UnmeteredNetwork.observe(context),
    scope: CoroutineScope = guardedScope(Dispatchers.Default),
    /** See [UnmeteredNetwork.hiddenByVpn]. */
    private val hiddenByVpn: () -> Boolean = { UnmeteredNetwork.hiddenByVpn(context) },
) : DownloadManager {
    /** One network callback for every download that is shown (the system allows an app only so many). */
    private val unmetered: Flow<Boolean> =
        unmetered.shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    @Inject constructor(
        @ApplicationContext context: Context,
        downloads: DownloadDao,
        audioFiles: AudioFileDao,
        files: DownloadFiles,
        settings: DownloadSettings,
        @ApplicationScope scope: CoroutineScope,
    ) : this(context, downloads, audioFiles, files, settings, Dispatchers.IO, scope = scope)

    override suspend fun enqueue(serverId: String, itemId: String, network: NetworkType?) {
        if (DeviceLibrary.isLocal(serverId, itemId)) return // already on the device; no server has it
        if (context.isTelevision()) return // a television always streams, see [TvDownloads]
        val existing = downloads.get(serverId, itemId)
        if (existing?.state == DownloadState.COMPLETE) return
        if (existing == null || existing.state == DownloadState.PAUSED || existing.state == DownloadState.FAILED) {
            // A resumed or retried download keeps the date it was first added (sorting on the downloads page).
            downloads.upsert(DownloadEntity(serverId, itemId, DownloadState.QUEUED, existing?.requestedAt ?: System.currentTimeMillis()))
        }
        val required = network ?: if (settings.wifiOnly.first()) NetworkType.UNMETERED else NetworkType.CONNECTED
        // Behind such a VPN the worker looks for the Wi-Fi itself ([DownloadWorker.KEY_NETWORK]).
        val condition = if (required == NetworkType.UNMETERED && hiddenByVpn()) NetworkType.CONNECTED else required
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(
                workDataOf(DownloadWorker.KEY_SERVER to serverId, DownloadWorker.KEY_ITEM to itemId, DownloadWorker.KEY_NETWORK to required.name),
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(condition).build())
            // Linear: a download may go through many runs (being offline does not end it), and must not wait hours after them.
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .addTag(serverTag(serverId))
            .apply { if (condition != required) addTag(WIFI_TAG) }
            .build()
        val wm = WorkManager.getInstance(context)
        val name = workName(serverId, itemId)
        val pending = wm.getWorkInfosForUniqueWorkFlow(name).first().firstOrNull { !it.state.isFinished }
        val policy = if (replaces(pending?.state, pending?.let(::networkOf), network)) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        wm.enqueueUniqueWork(name, policy, request)
    }

    override suspend fun cancel(serverId: String, itemId: String, deleteFiles: Boolean) {
        // Never touches a device title: its "files" are the user's own documents.
        if (DeviceLibrary.isLocal(serverId, itemId)) return
        // Row first, then the work: a stopping worker's conditional state writes then cannot override it.
        if (deleteFiles) downloads.delete(serverId, itemId)
        else downloads.setState(serverId, itemId, DownloadState.PAUSED, null)
        WorkManager.getInstance(context).cancelUniqueWork(workName(serverId, itemId))
        if (deleteFiles) {
            audioFiles.clearLocal(serverId, itemId)
            // Blocking file-system work; callers run on the main thread ("delete finished" removes many titles).
            withContext(io) {
                files.deleteItem(serverId, itemId)
                files.cleanupOrphans(serverId, itemId)
            }
        }
    }

    override fun observe(serverId: String, itemId: String): Flow<DownloadProgress?> =
        combine(downloads.observe(serverId, itemId), audioFiles.observeBytes(serverId, itemId), waitsForWifi(serverId, itemId)) { d, b, wifi ->
            d?.let { DownloadProgress(it.state, b.done, b.total, waitsForWifi = wifi && it.state == DownloadState.QUEUED) }
        }

    /** Asks the queued work itself, not the setting: it may have been queued for another network ([enqueue]). */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun waitsForWifi(serverId: String, itemId: String): Flow<Boolean> =
        downloads.observe(serverId, itemId).map { it?.state == DownloadState.QUEUED }.distinctUntilChanged().flatMapLatest { queued ->
            if (!queued) flowOf(false)
            else combine(WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(workName(serverId, itemId)), unmetered) { works, wifi ->
                !wifi && works.any { it.state == WorkInfo.State.ENQUEUED && networkOf(it) == NetworkType.UNMETERED }
            }
        }.onStart { emit(false) }.distinctUntilChanged()

    companion object {
        /** On work that waits for any network but loads only over Wi-Fi ([UnmeteredNetwork.hiddenByVpn]). */
        private const val WIFI_TAG = "only-unmetered"

        /** The network a waiting download was queued for. */
        private fun networkOf(work: WorkInfo) = if (WIFI_TAG in work.tags) NetworkType.UNMETERED else work.constraints.requiredNetworkType

        /** Unique work name of one download. */
        fun workName(serverId: String, itemId: String) = "download-$serverId-$itemId"

        /** Tag of every download work of [serverId] (sign-out cancels them all). */
        fun serverTag(serverId: String) = "downloads-$serverId"

        /** Only a waiting download is retargeted to the [wanted] network; a running one keeps going as it is. */
        fun replaces(state: WorkInfo.State?, current: NetworkType?, wanted: NetworkType?): Boolean =
            wanted != null && current != wanted && (state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.BLOCKED)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadModule {
    @Binds abstract fun manager(impl: DefaultDownloadManager): DownloadManager
}
