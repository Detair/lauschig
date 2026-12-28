package io.wolftown.lauschig.playback

import androidx.media3.common.MediaItem
import io.wolftown.lauschig.db.dao.ItemWithDetails
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.playback.ServiceTitleStarter.Failure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

/**
 * The one rule for how a title starts, wherever it is started from (app, queue, car, voice): its local files, else the
 * online server; the details are fetched if the files are not known yet; at the saved position unless it is finished, and a
 * little before it after a long pause.
 */
internal class TitleResolver(
    private val loadItem: suspend (serverId: String, key: String) -> ItemWithDetails?,
    private val factory: MediaItemFactory,
    /** The server streams come from; null while offline. Only asked for a title that is not completely on the device. */
    private val baseUrl: suspend () -> HttpUrl?,
    private val loadDetails: suspend (serverId: String, key: String) -> Unit,
    private val io: CoroutineDispatcher,
    /** Ms to jump back after a pause of the given length (see [rewindMs]). */
    private val rewindAfterPause: suspend (pauseMs: Long) -> Long,
    private val clock: () -> Long,
) {
    /** [base] is the server the streamed files of [items] point at (null when all are local). */
    class Plan(val item: ItemWithDetails, val items: List<MediaItem>, val index: Int, val offsetMs: Long, val streaming: Boolean, val base: HttpUrl?)

    sealed interface Result {
        class Ready(val plan: Plan) : Result
        class Failed(val reason: Failure) : Result
    }

    /**
     * Builds the queue of [stored] (as it is in the database) without touching the player. [startSec]: this place instead of the saved one; [rewind]:
     * the saved place moves back by the pause since it was saved.
     */
    suspend fun resolve(stored: ItemWithDetails, rewind: Boolean, startSec: Double? = null): Result {
        val serverId = stored.item.serverId
        val key = stored.item.id
        val deviceTitle = DeviceLibrary.isLocal(serverId, key)
        val allLocal = withContext(io) { factory.isFullyLocal(stored) }
        // A device title plays from its documents or not at all: no server, no details, no download on play.
        if (!allLocal && deviceTitle) return Result.Failed(Failure.LOCAL_UNAVAILABLE)
        val base = if (allLocal) null else baseUrl() ?: return Result.Failed(Failure.OFFLINE)
        val item = when {
            // The library list carries no audio files; they arrive with the details, which may not be loaded yet.
            stored.audioFiles.isEmpty() -> detailed(serverId, key) ?: return Result.Failed(Failure.NOT_PLAYABLE)
            base != null -> withFreshDetails(stored, loadDetails, loadItem)
            else -> stored
        }
        val items = try {
            withContext(io) { factory.build(item, base) }
        } catch (e: PlaybackUnavailableException) {
            // A device title can only get here if its documents vanished since the check above.
            return Result.Failed(if (deviceTitle) Failure.LOCAL_UNAVAILABLE else Failure.OFFLINE)
        }
        val (index, offsetMs) = TimelineMapper(item.audioFiles).toFile(startSec ?: savedPosition(item, rewind))
        return Result.Ready(Plan(item, items, index, offsetMs, streaming = !allLocal, base))
    }

    private suspend fun detailed(serverId: String, key: String): ItemWithDetails? = try {
        loadDetails(serverId, key)
        loadItem(serverId, key)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "loading details for the title failed", e)
        null
    }?.takeIf { it.audioFiles.isNotEmpty() }

    private suspend fun savedPosition(item: ItemWithDetails, rewind: Boolean): Double {
        val p = item.progress?.takeUnless { it.isFinished } ?: return 0.0
        return when {
            p.currentTimeSec <= 0 -> 0.0
            rewind -> (p.currentTimeSec - rewindAfterPause(clock() - p.lastUpdate) / 1000.0).coerceAtLeast(0.0)
            else -> p.currentTimeSec
        }
    }

    private companion object {
        const val TAG = "TitleResolver"
    }
}
