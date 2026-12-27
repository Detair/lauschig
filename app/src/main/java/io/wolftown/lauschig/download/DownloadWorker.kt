package io.wolftown.lauschig.download

import io.wolftown.lauschig.local.DeviceLibrary
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import io.wolftown.lauschig.absapi.library.audioFileUrl
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.db.dao.AudioFileDao
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.net.AccountChangedException
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.playback.RateWindow
import io.wolftown.lauschig.playback.StreamMonitor
import io.wolftown.lauschig.sync.LibrarySync
import io.wolftown.lauschig.sync.OnlineGate
import io.wolftown.lauschig.sync.UnmeteredNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

/** Connection, the signed-in account and its authenticated HTTP client for downloads (the same client the API uses). */
class DownloadEnvironment(
    val connection: Flow<ConnectionState>,
    val signedIn: suspend () -> String?,
    /** The signed-in account has to sign in again: the server refuses its tokens for good. */
    val needsReauth: suspend () -> Boolean = { true },
    /** "Only over Wi-Fi" is met now ([UnmeteredNetwork]). */
    val unmetered: () -> Boolean = { true },
    val client: (serverId: String, HttpUrl) -> OkHttpClient,
) {
    @Inject constructor(@ApplicationContext context: Context, apiProvider: ApiProvider, accounts: AccountStore) : this(
        apiProvider.connection, { accounts.account.first()?.serverId }, { accounts.needsReauth.first() },
        { UnmeteredNetwork.isUnmetered(context) }, apiProvider::clientFor,
    )
}

/**
 * Downloads the original audio files and the cover of one item. A file is written to `<name>.part` and only
 * renamed (atomically) and recorded as `localPath` once its size is verified, so an interrupted download
 * never counts as downloaded. The `.part` length on disk is the resume offset (HTTP `Range`); a server that
 * answers 200 instead of 206 makes the file restart from the beginning.
 *
 * [MAX_FAILURES] failed runs in a row that brought nothing new end the download. A run that got further than any before
 * starts the count again; being offline, waiting for Wi-Fi and a stop by the system are no failures.
 *
 * A playing stream has priority ([StreamPriority], asked before every chunk): throttled, the worker waits
 * [StreamPriority.THROTTLE_DELAY_MS] per 64 KB; told to pause, it keeps the `.part` data, marks the row PAUSED with
 * [STREAM_PRIORITY], asks the user ([DownloadPrompt.Contention]) and ends successfully.
 */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val env: DownloadEnvironment,
    private val gate: OnlineGate,
    private val librarySync: LibrarySync,
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val audioFiles: AudioFileDao,
    private val downloads: DownloadDao,
    private val files: DownloadFiles,
    private val notifier: DownloadNotifier,
    private val monitor: StreamMonitor,
    private val prompts: DownloadPrompts,
    private val switched: SwitchedDownloads,
) : CoroutineWorker(context, params) {

    private lateinit var serverId: String
    /** Playable key: a book's item id or an episode's `itemId~episodeId`; files and rows are stored under it. */
    private lateinit var itemId: String
    /** The library item the server knows (the podcast for an episode): used for URLs and detail loads. */
    private lateinit var libraryItemId: String
    private var wifiOnly = false
    private var title = ""
    private var lastNotify = 0L
    private var lastPersist = 0L
    private var notifiedDone = 0L
    private var notifiedTotal = 0L
    private var bytesDone = 0L
    private var bytesTotal = 0L

    private val priority by lazy { StreamPriority(monitor::now) }
    /** Unthrottled own rate: measured on a clock that skips the throttle pauses. */
    private val ownRate = RateWindow(10_000)
    private var sleptMs = 0L
    private var throttleDebt = 0L
    private var throttledHint = false

    override suspend fun doWork(): Result {
        serverId = inputData.getString(KEY_SERVER) ?: return Result.failure()
        itemId = inputData.getString(KEY_ITEM) ?: return Result.failure()
        if (DeviceLibrary.isLocal(serverId, itemId)) return Result.failure() // never queued by the manager; refuse anyway
        val parsed = PlayableKey.parse(itemId)
        libraryItemId = parsed.libraryItemId
        val row = downloads.get(serverId, itemId)
        // Removed (cancel + delete) or paused by the user while this work was waiting: nothing to do.
        if (row == null || row.state == DownloadState.PAUSED) return Result.success()
        // Late work of an account that was left (a profile switch): nothing goes out for it, it goes on when it is back.
        if (env.signedIn() != serverId) return wait()

        if (!gate.awaitOnline()) return back("offline")
        val online = withTimeoutOrNull(5_000) { env.connection.first { it is ConnectionState.Online } } as? ConnectionState.Online
            ?: return back("offline")
        val client = env.client(serverId, online.baseUrl)

        val network = inputData.getString(KEY_NETWORK)?.let { n -> NetworkType.entries.firstOrNull { it.name == n } }
        wifiOnly = network == NetworkType.UNMETERED
        if (wifiOnly && !env.unmetered()) return back(WAITS_FOR_WIFI)

        // RUNNING already: left behind by a process that died. Anything else changed while this waited (paused, removed).
        val started = downloads.setStateIf(serverId, itemId, DownloadState.QUEUED, DownloadState.RUNNING, null) +
            downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.RUNNING, null)
        if (started == 0) return Result.success()
        title = (parsed.episodeId?.let { episodes.get(serverId, libraryItemId, it)?.title } ?: items.get(serverId, itemId)?.title).orEmpty()
        try {
            files.awaitLocation() // a new title goes where the setting says, also right after a cold start
            files.itemDir(serverId, itemId) // validates the server-controlled ids before anything touches the disk
            var list = audioFiles.forItem(serverId, itemId)
            if (list.isEmpty()) {
                librarySync.loadDetails(serverId, libraryItemId)
                list = audioFiles.forItem(serverId, itemId)
                if (list.isEmpty()) throw IOException("No audio files known for item")
            }
            try {
                downloadAll(client, online.baseUrl, list)
            } catch (e: FatalDownloadException) {
                // 404: the server may have rescanned the item (new file ids). Reload the details once and retry.
                if (e.code != "http_404") throw e
                items.invalidateDetails(serverId, listOf(libraryItemId))
                librarySync.loadDetails(serverId, libraryItemId)
                val fresh = audioFiles.forItem(serverId, itemId)
                if (fresh.isEmpty()) throw e
                downloadAll(client, online.baseUrl, fresh)
            }
            // Best effort: a missing cover must not fail the book; [MissingCovers] fetches it later.
            try {
                files.downloadCover(client, online.baseUrl, serverId, itemId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            files.cleanupOrphans(serverId, itemId)
            downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.COMPLETE, null)
            return Result.success()
        } catch (e: StreamPriorityPause) {
            return pauseForStream(network)
        } catch (e: WifiLost) {
            return back(WAITS_FOR_WIFI)
        } catch (e: AccountChangedException) {
            // Its account was left. If it is still the signed-in one this is "not a server of this account" (a re-auth changed
            // an address, an old "online" state): like any network failure.
            return if (env.signedIn() != serverId) wait() else retryOrFail(e)
        } catch (e: CancellationException) {
            // Stopped by WorkManager (constraints/system) -> back to QUEUED; a user pause/removal already changed the row.
            withContext(NonCancellable) { downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.QUEUED, null) }
            throw e
        } catch (e: FatalDownloadException) {
            // Refused although the account can still sign in: its token ran out and could not be renewed just now.
            return if (e.code == "http_401" && !env.needsReauth()) retryOrFail(e) else fail(e.code)
        } catch (e: Exception) {
            return retryOrFail(e)
        } finally {
            monitor.setDownloadThrottled(itemId, false)
        }
    }

    /**
     * Its account is not the signed-in one: paused, and it continues when the account is back ([SwitchedDownloads]). A row
     * that was already paused (the user, in that moment) stays the user's pause.
     */
    private suspend fun wait(): Result {
        val moved = downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.PAUSED, null) +
            downloads.setStateIf(serverId, itemId, DownloadState.QUEUED, DownloadState.PAUSED, null)
        if (moved > 0) switched.remember(serverId, setOf(itemId))
        return Result.success()
    }

    private suspend fun retryOrFail(e: Exception): Result {
        val msg = if (isNoSpace(e)) return fail("storage_full") else e.message ?: e.javaClass.simpleName
        val row = downloads.get(serverId, itemId) ?: return Result.success() // removed meanwhile
        val bytes = audioFiles.forItem(serverId, itemId).sumOf { it.completedBytes }
        val failures = if (bytes > row.bestBytes) 1 else row.failures + 1
        downloads.setFailures(serverId, itemId, failures, maxOf(bytes, row.bestBytes))
        return if (failures >= MAX_FAILURES) fail(msg) else back(msg)
    }

    /** Paused for the stream: ask whether to keep streaming or download, with the time the rest would take now. */
    private suspend fun pauseForStream(network: NetworkType?): Result {
        downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.PAUSED, STREAM_PRIORITY)
        val row = downloads.get(serverId, itemId)
        if (row?.state != DownloadState.PAUSED || row.error != STREAM_PRIORITY) return Result.success() // removed or paused meanwhile
        val rate = monitor.state.value.recentBytesPerSec + ownRate.bytesPerSec(activeNow())
        val eta = if (rate > 0 && bytesTotal > 0) (bytesTotal - bytesDone).coerceAtLeast(0) / rate else null
        prompts.show(DownloadPrompt.Contention(serverId, itemId, title, eta, network))
        return Result.success()
    }

    private fun activeNow() = monitor.now() - sleptMs

    /** Asked after every chunk of [bytes]: waits while the stream needs the connection; see [StreamPriority]. */
    private suspend fun yieldToStream(bytes: Int) {
        ownRate.add(activeNow(), bytes.toLong())
        val decision = priority.decide(monitor.state.value)
        val hint = priority.showThrottled
        if (hint != throttledHint) {
            throttledHint = hint
            monitor.setDownloadThrottled(itemId, hint)
            notify(notifiedDone, notifiedTotal, force = true)
        }
        when (decision) {
            StreamPriority.Decision.FULL -> throttleDebt = 0
            StreamPriority.Decision.THROTTLE -> {
                throttleDebt += bytes
                while (throttleDebt >= BUFFER) {
                    delay(StreamPriority.THROTTLE_DELAY_MS)
                    sleptMs += StreamPriority.THROTTLE_DELAY_MS
                    throttleDebt -= BUFFER
                }
            }
            StreamPriority.Decision.PAUSE -> throw StreamPriorityPause()
        }
    }

    private suspend fun downloadAll(client: OkHttpClient, base: HttpUrl, list: List<AudioFileEntity>) {
        val total = list.sumOf { it.sizeBytes }
        var before = 0L
        notify(0, total, force = true)
        for (f in list) {
            downloadFile(client, base, f) { done -> tick(f.index, done, before + done, total) }
            before += f.sizeBytes
        }
    }

    private suspend fun fail(code: String): Result {
        downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.FAILED, code)
        return Result.failure()
    }

    private fun isNoSpace(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space left", true) == true }

    /** Throttled (~1 s): persists the byte count of the file in flight and updates the notification. */
    private suspend fun tick(index: Int, fileDone: Long, done: Long, total: Long) {
        bytesDone = done
        bytesTotal = total
        val now = System.currentTimeMillis()
        if (now - lastPersist < NOTIFY_INTERVAL_MS) return
        lastPersist = now
        // The work's own condition does not see the Wi-Fi go behind a VPN ([UnmeteredNetwork.hiddenByVpn]).
        if (wifiOnly && !env.unmetered()) throw WifiLost()
        audioFiles.setProgress(serverId, itemId, index, fileDone)
        notify(done, total, force = true)
    }

    private suspend fun back(message: String): Result {
        downloads.setStateIf(serverId, itemId, DownloadState.RUNNING, DownloadState.QUEUED, message)
        downloads.setStateIf(serverId, itemId, DownloadState.QUEUED, DownloadState.QUEUED, message)
        return Result.retry()
    }

    private suspend fun notify(done: Long, total: Long, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotify < NOTIFY_INTERVAL_MS) return
        lastNotify = now
        notifiedDone = done
        notifiedTotal = total
        try {
            setForeground(notifier.info(itemId, title, done, total, throttledHint))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Foreground start may be refused (e.g. started from background); the download still runs.
        }
    }

    private suspend fun downloadFile(client: OkHttpClient, base: HttpUrl, f: AudioFileEntity, onProgress: suspend (Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val target = files.audioFile(serverId, itemId, f.index, f.ext)
            target.parentFile!!.mkdirs()
            val known = f.sizeBytes > 0
            if (f.localPath != null) {
                if (f.localPath == target.path && target.isFile && (!known || target.length() == f.sizeBytes)) {
                    onProgress(target.length()); return@withContext
                }
                audioFiles.setLocal(serverId, itemId, f.index, null, 0) // recorded file is gone or wrong size
            }
            val part = File(target.path + ".part")
            var existing = if (part.isFile) part.length() else 0L
            if (known && existing > f.sizeBytes) { part.delete(); existing = 0 }

            var total = existing
            try {
                if (!(known && existing == f.sizeBytes)) {
                    if (known && files.usableSpace(serverId, itemId) < f.sizeBytes - existing) throw FatalDownloadException("storage_full")
                    var start = existing
                    var result: Long? = null
                    for (attempt in 0..1) {
                        val req = Request.Builder().url(audioFileUrl(base, libraryItemId, f.ino))
                            .apply { if (start > 0) header("Range", "bytes=$start-") }.build()
                        result = client.newCall(req).cancelledWithCaller { call -> call.execute().use { resp -> receive(resp, part, start, onProgress) } }
                        if (result != null) break
                        start = 0 // range refused or inconsistent: restart the file within this attempt
                    }
                    total = result ?: throw IOException("Could not restart file ${f.index}")
                }
                if (known && total != f.sizeBytes) {
                    if (total > f.sizeBytes) part.delete()
                    throw IOException("Size mismatch for file ${f.index}: $total of ${f.sizeBytes}")
                }
                // Counted is what this run wrote; a run before it that had not quite ended may have written in between.
                if (part.length() != total) {
                    part.delete()
                    throw IOException("File ${f.index} was written twice")
                }
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                audioFiles.setLocal(serverId, itemId, f.index, target.absolutePath, total)
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    audioFiles.setProgress(serverId, itemId, f.index, if (part.isFile) part.length() else 0L)
                }
                throw t
            }
        }

    /** Streams the response into [part]; returns the resulting total length of the part file. */
    private suspend fun receive(resp: Response, part: File, existing: Long, onProgress: suspend (Long) -> Unit): Long? {
        val append: Boolean
        when (resp.code) {
            206 -> {
                val start = resp.header("Content-Range")?.let { RANGE_START.find(it)?.groupValues?.get(1)?.toLongOrNull() }
                if (start != existing) { part.delete(); return null }
                append = true
            }
            200 -> append = false // no range support (or fresh download): restart the file
            416 -> { part.delete(); return null }
            else -> throw httpError(resp.code)
        }
        val body = resp.body
        var written = if (append) existing else 0L
        val ctx = currentCoroutineContext()
        FileOutputStream(part, append).use { out ->
            body.byteStream().use { input ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    ctx.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    written += n
                    onProgress(written)
                    yieldToStream(n)
                }
            }
            out.flush()
            out.fd.sync()
        }
        return written
    }

    /** 4xx (except 408/429) will not get better by retrying; 5xx and the rest are transient. */
    private fun httpError(code: Int): Exception =
        if (code in 400..499 && code != 408 && code != 429) FatalDownloadException("http_$code") else IOException("http_$code")

    /**
     * Runs [block] with this call; when the worker is stopped the call is cancelled at once. Otherwise a read on a stalled
     * line would go on, and write into the `.part` file the next run already continues.
     */
    private suspend fun <T> Call.cancelledWithCaller(block: suspend (Call) -> T): T = coroutineScope {
        val call = this@cancelledWithCaller
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            block(call)
        } catch (e: IOException) {
            ensureActive() // the read ended because of the stop: a stop, not a failure
            throw e
        } finally {
            watcher.cancel()
        }
    }

    companion object {
        const val KEY_SERVER = "serverId"
        const val KEY_ITEM = "itemId"
        /** The [NetworkType] name the work was enqueued with; a download paused for the stream resumes with it. */
        const val KEY_NETWORK = "network"
        /** `DownloadEntity.error` of a download paused because the stream needed the connection. */
        const val STREAM_PRIORITY = "stream_priority"
        /** `DownloadEntity.error` of a waiting download that needs Wi-Fi (see [UnmeteredNetwork.hiddenByVpn]). */
        const val WAITS_FOR_WIFI = "waits_for_wifi"
        const val MAX_FAILURES = 5
        private const val BUFFER = 64 * 1024
        private const val NOTIFY_INTERVAL_MS = 1_000L
        private val RANGE_START = Regex("""bytes\s+(\d+)-""")
    }
}

/** The stream stalled although the download yielded: stop this run and ask the user. */
private class StreamPriorityPause : Exception()

/** "Only over Wi-Fi", and the Wi-Fi is gone. */
private class WifiLost : Exception()
