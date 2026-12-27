package io.wolftown.lauschig.playback

import io.wolftown.lauschig.diagnostics.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.wolftown.lauschig.db.dao.ItemWithDetails
import io.wolftown.lauschig.sync.ProgressSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Feeds player events into the [ProgressTracker]. Events are processed strictly in order on [scope] (main).
 * The item/timeline for the tracker is resolved from the playing MediaItem's extras.
 *
 * When the queue is replaced (another title), ExoPlayer has already swapped the timeline before the pause /
 * transition callbacks run. The old title is therefore saved from the discontinuity's old position, and its
 * position lambda refuses to read a queue that belongs to another title (the tracker then keeps its last value).
 *
 * A seek while the player means to play (`playWhenReady`; ExoPlayer is buffering already when it reports the seek) reaches
 * the tracker as [ProgressTracker.onSeekWhilePlaying], in book-wide seconds, ahead of the pause and checkpoint the seek's
 * buffering brings: the listening log ends its entry where the jump started.
 */
class PlaybackProgressBridge(
    private val player: Player,
    private val tracker: ProgressTracker,
    private val loadItem: suspend (serverId: String, itemId: String) -> ItemWithDetails?,
    scope: CoroutineScope,
) : Player.Listener {
    private data class Key(val serverId: String, val itemId: String)

    private class Ctx(val serverId: String, val itemId: String, val duration: Double, val mapper: TimelineMapper, val lengthsMs: List<Long>) {
        val key = Key(serverId, itemId)
    }

    /** The player holds the title of [c] with the files its timeline was made for. */
    private fun holds(c: Ctx) = player.currentMediaItem?.key() == c.key && player.fileLengthsMs() == c.lengthsMs

    private fun MediaItem.key(): Key? {
        val extras = mediaMetadata.extras ?: return null
        return Key(extras.getString(MediaItemFactory.EXTRA_SERVER_ID) ?: return null, extras.getString(MediaItemFactory.EXTRA_ITEM_ID) ?: return null)
    }

    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var ctx: Ctx? = null

    init {
        scope.launch {
            for (job in queue) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One failed event must not stop progress tracking for the rest of the session.
                    Log.w(TAG, "progress event failed", e)
                }
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) queue.trySend { startTracking() }
        else if (player.playbackState != Player.STATE_ENDED) queue.trySend { tracker.onPaused() }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // ENDED with an empty queue means it was cleared (a car, watch or Assistant controller): the removal already
        // saved the title where it was; only a queue played to its end finishes the title.
        if (playbackState == Player.STATE_ENDED && player.mediaItemCount > 0) queue.trySend { tracker.onEnded() }
    }

    // PositionInfo.mediaItem is the only way to identify the item of a queue that has already been replaced.
    @OptIn(UnstableApi::class)
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK && player.playWhenReady) {
            val from = oldPosition.mediaItem?.key()
            if (from != null && from == newPosition.mediaItem?.key()) {
                val fromIndex = oldPosition.mediaItemIndex
                val fromMs = oldPosition.positionMs
                val toIndex = newPosition.mediaItemIndex
                val toMs = newPosition.positionMs
                queue.trySend {
                    val c = ctx
                    if (c != null && c.key == from) {
                        tracker.onSeekWhilePlaying(c.serverId, c.itemId, c.mapper.toGlobal(fromIndex, fromMs), c.mapper.toGlobal(toIndex, toMs))
                    }
                }
            }
        }
        if (reason == Player.DISCONTINUITY_REASON_SEEK && !player.isPlaying) {
            // Only persist a paused seek for the title being tracked, never for a title whose queue was replaced.
            val seeked = newPosition.mediaItem?.key()
            queue.trySend { if (seeked != null && ctx?.key == seeked) tracker.checkpoint() }
            return
        }
        val old = oldPosition.mediaItem?.key() ?: return
        if (reason != Player.DISCONTINUITY_REASON_REMOVE && old == newPosition.mediaItem?.key()) return
        // The old queue is gone: save the old title at its own last position (no-op if it was already paused).
        val index = oldPosition.mediaItemIndex
        val offsetMs = oldPosition.positionMs
        queue.trySend {
            val c = ctx
            if (c != null && c.key == old) tracker.onPausedFor(c.serverId, c.itemId, c.mapper.toGlobal(index, offsetMs))
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val itemId = mediaItem?.mediaMetadata?.extras?.getString(MediaItemFactory.EXTRA_ITEM_ID) ?: return
        if (player.isPlaying && itemId != ctx?.itemId) queue.trySend { startTracking() }
    }

    /** The sleep timer stopped the playback; in line behind the events before it. */
    fun markSleepTimer() {
        queue.trySend { tracker.markSleepTimer() }
    }

    /**
     * Current book-wide position, or null if nothing was tracked or the queue holds another title.
     * Call BEFORE releasing the player.
     */
    fun currentGlobalSec(): Double? {
        val c = ctx ?: return null
        if (!holds(c)) return null
        return c.mapper.toGlobal(player.currentMediaItemIndex, player.currentPosition)
    }

    /**
     * Service teardown: stops the queue and saves [finalGlobalSec] (captured before release) on [saveScope],
     * which must outlive the service; the save is not cancellable.
     */
    fun shutdown(finalGlobalSec: Double?, saveScope: CoroutineScope) {
        queue.close()
        saveScope.launch { withContext(NonCancellable) { tracker.onPaused(finalGlobalSec) } }
    }

    private suspend fun startTracking() {
        val key = player.currentMediaItem?.key() ?: return
        var c = ctx
        if (c == null || !holds(c)) {
            val item = loadItem(key.serverId, key.itemId) ?: return
            // The queue may have changed again while loading; the next event tracks the new one.
            if (player.currentMediaItem?.key() != key) return
            val lengths = player.fileLengthsMs()
            val mapper = queueTimeline(item.audioFiles, lengths)
            c = Ctx(key.serverId, key.itemId, mapper.totalSec.takeIf { it > 0 } ?: item.item.durationSec, mapper, lengths).also { ctx = it }
        }
        val mapper = c.mapper
        // The title sat paused here while its position was moved (another device, through sync): continue there. The app's
        // own play button checks the same ([PlayerControllerImpl.resumeLoaded]); a play key of a headset, the car, the
        // widget or the notification reaches the player without passing the app, and the tracker's next save would
        // overwrite the newer position with the stale one.
        val playerSec = mapper.toGlobal(player.currentMediaItemIndex, player.currentPosition)
        tracker.movedWhilePaused(key.serverId, key.itemId, playerSec, ProgressSync.JUMP_THRESHOLD_SEC)?.let { sec ->
            if (player.currentMediaItem?.key() == key) {
                val (index, offsetMs) = mapper.toFile(sec)
                Log.i(TAG, "continuing where the title was moved to while it was paused")
                player.seekTo(index, offsetMs)
            }
        }
        tracker.onPlaying(key.serverId, key.itemId, c.duration) {
            // Never map another queue onto this timeline; the tracker falls back to its last position.
            check(holds(c)) { "queue holds another title or other files" }
            mapper.toGlobal(player.currentMediaItemIndex, player.currentPosition)
        }
    }

    private companion object {
        const val TAG = "ProgressBridge"
    }
}
