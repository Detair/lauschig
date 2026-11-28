package io.wolftown.lauschig.playback

import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.dao.SessionDao
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.abs

/**
 * Persists listening progress (always dirty, for later sync) and the listening session.
 * Time comes from [clock] (epoch ms) and ticks run on [scope], so tests drive it with virtual time.
 * Positions are global (book-wide) seconds supplied by the caller. Listening time is real elapsed time
 * while playing, regardless of playback speed.
 *
 * Beside the session it feeds the listening log ([recorder]) under the same lock. The log never changes what is saved:
 * a failure in it is logged and dropped, the progress and the session are written first.
 */
class ProgressTracker(
    private val progressDao: ProgressDao,
    private val sessionDao: SessionDao,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val tickMs: Long = 10_000,
    private val sessionGapMs: Long = 10 * 60_000,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** This device's listening log; null records none. */
    private val recorder: ListenLogRecorder? = null,
) {
    private class Target(val serverId: String, val itemId: String, val durationSec: Double, val position: () -> Double)

    private val lock = Mutex()
    private var target: Target? = null
    private var session: LocalSessionEntity? = null
    private var playingSince: Long? = null
    private var pausedAt: Long? = null
    private var tickJob: Job? = null
    private var lastPosition = 0.0

    /** Playback started or resumed. A different title ends the previous one; a pause > 10 min starts a new session. */
    suspend fun onPlaying(serverId: String, itemId: String, durationSec: Double, position: () -> Double) = lock.withLock {
        val cur = target
        if (cur != null && playingSince != null) {
            if (cur.serverId == serverId && cur.itemId == itemId) { target = Target(serverId, itemId, durationSec, position); return@withLock }
            halt(ended = false)
        }
        val now = clock()
        val pos = position()
        val prev = session
        val reuse = prev != null && prev.serverId == serverId && prev.itemId == itemId &&
            pausedAt?.let { now - it <= sessionGapMs } == true
        if (!reuse) {
            val s = LocalSessionEntity(newId(), serverId, itemId, pos, pos, 0.0, now, now)
            session = s
            sessionDao.upsert(s)
        }
        target = Target(serverId, itemId, durationSec, position)
        lastPosition = pos
        playingSince = now
        pausedAt = null
        tickJob = scope.launch {
            while (isActive) {
                delay(tickMs)
                lock.withLock { if (playingSince != null) save(ended = false) }
            }
        }
        session?.let { s -> record { it.begin(s.id, serverId, itemId, pos, now) } }
    }

    /**
     * Pause, stop or service end: stops ticking and saves once. Idempotent: when already paused nothing is saved,
     * so a newer position merged by sync meanwhile is never overwritten (a seek while paused uses [checkpoint]).
     */
    suspend fun onPaused(finalPositionSec: Double? = null) = lock.withLock { halt(ended = false, finalPositionSec) }

    /** Like [onPaused], but only if [itemId] is still the tracked title (its queue may already be gone). */
    suspend fun onPausedFor(serverId: String, itemId: String, finalPositionSec: Double) = lock.withLock {
        val t = target
        if (t != null && t.serverId == serverId && t.itemId == itemId) halt(ended = false, finalPositionSec)
    }

    /**
     * The tracked title waits paused in the player and its saved row was moved meanwhile by something else: sync merged
     * what another device heard, "fetch from server", "start over". Returns the position to continue at, if it is more
     * than [thresholdSec] from what this tracker saved last; null otherwise, and for a row that is finished (no place to
     * continue).
     *
     * Only for a plain resume: the player ([playerSec]) still sits where this tracker left it, give or take the rewind
     * after a pause (within [thresholdSec]). A title started somewhere else on purpose (a chapter, a bookmark, a fresh
     * queue) stays where the listener put it, whatever happened to the row.
     */
    suspend fun movedWhilePaused(serverId: String, itemId: String, playerSec: Double, thresholdSec: Double): Double? = lock.withLock {
        val t = target ?: return@withLock null
        if (t.serverId != serverId || t.itemId != itemId || playingSince != null) return@withLock null
        if (abs(playerSec - lastPosition) > thresholdSec) return@withLock null
        val saved = progressDao.get(serverId, itemId)?.takeUnless { it.isFinished } ?: return@withLock null
        saved.currentTimeSec.takeIf { abs(it - lastPosition) > thresholdSec }
    }

    /** The last file finished: progress is saved as finished at the end of the book. */
    suspend fun onEnded() = lock.withLock { halt(ended = true) }

    /**
     * A jump while playing from [fromSec] to [toSec] (book-wide seconds) of the tracked title. Only the listening log hears
     * of it (a long jump begins a new entry there); the session and the saved progress stay as they are.
     */
    suspend fun onSeekWhilePlaying(serverId: String, itemId: String, fromSec: Double, toSec: Double) = lock.withLock {
        val t = target ?: return@withLock
        val since = playingSince ?: return@withLock
        if (t.serverId != serverId || t.itemId != itemId) return@withLock
        val now = clock()
        record { it.seek(fromSec, toSec, (now - since) / 1000.0, now) }
    }

    /** The sleep timer stopped the playback: the listening log marks the entry it stopped. */
    suspend fun markSleepTimer() = lock.withLock { record { it.markSleepTimer(clock()) } }

    /** Saves the position without touching listening time (e.g. a seek while paused). No-op without a known item. */
    suspend fun checkpoint() = lock.withLock { if (target != null) save(ended = false) }

    private suspend fun halt(ended: Boolean, finalPositionSec: Double? = null) {
        tickJob?.cancel()
        tickJob = null
        if (target == null || (playingSince == null && !ended)) return
        save(ended, finalPositionSec)
        playingSince = null
        pausedAt = clock()
    }

    private suspend fun save(ended: Boolean, overridePositionSec: Double? = null) {
        val t = target ?: return
        val now = clock()
        var listening = session?.timeListeningSec ?: 0.0
        val wasPlaying = playingSince != null
        var delta = 0.0
        playingSince?.let { delta = (now - it) / 1000.0; listening += delta; playingSince = now }
        // The player may already be released when the service is torn down; fall back to the last known position.
        val pos = if (ended) t.durationSec else overridePositionSec ?: try { t.position() } catch (e: IllegalStateException) { lastPosition }
        lastPosition = pos
        val finished = ended || finishedAt(pos, t.durationSec)
        progressDao.saveLocal(t.serverId, t.itemId, pos, t.durationSec, finished, now)
        session = session?.copy(currentTimeSec = pos, timeListeningSec = listening, updatedAt = now)?.also { sessionDao.upsert(it) }
        // Only while playing: a seek while paused moves the progress, not the entry (the next start decides about it). The end
        // of the title always closes the entry, also after a buffering pause just before it.
        if (wasPlaying) record { it.update(pos, delta, now, finished = ended) }
        else if (ended) record { it.finish(t.serverId, t.itemId, pos, now) }
    }

    /** Runs [block] on the listening log; its failure never reaches the caller (the progress is saved already). */
    private suspend fun record(block: suspend (ListenLogRecorder) -> Unit) {
        val r = recorder ?: return
        try {
            block(r)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "listening log not recorded", e)
        }
    }

    companion object {
        private const val TAG = "ProgressTracker"

        /** The last half percent of a title; in the statistics a session that ended there dates the book's finish. */
        const val FINISHED_FRACTION = 0.995

        /** The longest rest a pause may leave and still count as "heard to the end". */
        const val FINISHED_REST_MAX_SEC = 60.0

        /**
         * Heard to the end as far as the player can tell: at most the last half percent is left, and never more than a
         * minute. Half a percent alone is six minutes of a 20-hour book and a quarter of an hour of a 50-hour one: a pause
         * there marked the book finished on the server, and the next start began at 0:00.
         */
        fun finishedAt(positionSec: Double, durationSec: Double): Boolean =
            durationSec > 0 && durationSec - positionSec <= minOf(durationSec * (1 - FINISHED_FRACTION), FINISHED_REST_MAX_SEC)
    }
}
