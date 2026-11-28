package io.wolftown.lauschig.playback

import io.wolftown.lauschig.db.dao.ListenLogDao
import io.wolftown.lauschig.db.entities.ListenLogEntity
import java.util.UUID
import kotlin.math.abs

/**
 * Writes this device's listening log (`listen_log`): one entry per stretch heard in one go. It knows no player, only
 * calls with a time ([now], epoch ms) and a position (book-wide seconds), so tests drive it with virtual time.
 *
 * Only [ProgressTracker] calls it, under the tracker's lock, so it needs no lock of its own. The tracker's sessions are
 * left as they are: an entry lies inside one session, a session may hold several entries.
 *
 * A **new entry** begins ([begin]) for another title, another session (the tracker starts one after a pause over
 * [gapMs]), after a pause over [gapMs], at a resume more than [jumpSec] away from where the last entry ended, and after an
 * entry that has an end reason (the sleep timer stopped it, the title ended): that place stays marked. A jump of more
 * than [jumpSec] while playing ([seek]) ends the entry where the jump started and begins a new one where it landed. An
 * entry with less than [minListenedSec] is deleted as soon as the next one begins (and, after a restart of the process,
 * when the first one begins).
 */
class ListenLogRecorder(
    private val dao: ListenLogDao,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val gapMs: Long = GAP_MS,
    private val jumpSec: Double = JUMP_SEC,
    private val minListenedSec: Double = MIN_LISTENED_SEC,
    /**
     * Notes once when this device began to record (the logbook shows only older sessions without entries as coarse
     * entries, see `LogbookAggregation`); keeps an earlier time. Called before the first entry of each process.
     */
    private val noteStarted: suspend (now: Long) -> Unit = {},
) {
    /** The entry being recorded, or the last one recorded (it may be continued). */
    private var current: ListenLogEntity? = null

    /**
     * Listening seconds since the tracker's last save that a [seek] already gave to an entry: the tracker's next delta
     * covers them too, so they are not counted twice.
     */
    private var carriedSec = 0.0

    /** The short entries a previous process left behind were deleted. */
    private var cleaned = false

    /** [noteStarted] ran in this process. */
    private var noted = false

    /** Playback (re)started at [positionSec] in the tracker's session [sessionId]: continues the last entry or begins one. */
    suspend fun begin(sessionId: String, serverId: String, itemKey: String, positionSec: Double, now: Long) {
        carriedSec = 0.0
        val last = current
        val continues = last != null && last.sessionId == sessionId && last.serverId == serverId && last.itemKey == itemKey &&
            last.endReason == null && now - last.endedAt in 0..gapMs && abs(positionSec - last.endSec) <= jumpSec
        if (!continues) start(sessionId, serverId, itemKey, positionSec, now)
    }

    /**
     * The tracker saved while playing: the entry grows to [positionSec], by [listenedDeltaSec] (what the tracker added to its
     * session). [finished]: the title was heard to its end.
     */
    suspend fun update(positionSec: Double, listenedDeltaSec: Double, now: Long, finished: Boolean = false) {
        val e = current ?: return
        val add = (listenedDeltaSec - carriedSec).coerceAtLeast(0.0)
        carriedSec = 0.0
        val grown = e.copy(
            endedAt = now, endSec = positionSec, listenedSec = e.listenedSec + add,
            endReason = if (finished) ListenLogEntity.END_FINISHED else e.endReason,
        )
        current = grown
        dao.upsert(grown)
    }

    /**
     * A jump while playing from [fromSec] to [toSec]; [elapsedSec] is the listening time since the tracker's last save.
     * Over [jumpSec] the entry ends at [fromSec] and a new one begins at [toSec]; a shorter jump (the seek buttons) changes
     * nothing, the next save carries the entry on.
     */
    suspend fun seek(fromSec: Double, toSec: Double, elapsedSec: Double, now: Long) {
        val e = current ?: return
        if (abs(toSec - fromSec) <= jumpSec) return
        val add = (elapsedSec - carriedSec).coerceAtLeast(0.0)
        carriedSec = elapsedSec.coerceAtLeast(carriedSec)
        val closed = e.copy(endedAt = now, endSec = fromSec, listenedSec = e.listenedSec + add)
        current = closed
        dao.upsert(closed)
        start(e.sessionId, e.serverId, e.itemKey, toSec, now, keepCarry = true)
    }

    /**
     * The title [itemKey] of [serverId] ended while the tracker was not counting (it buffered just before the end): the
     * last entry of that title, if it is the current one, ends at [endSec] and is marked heard to the end. No listening
     * time is added.
     */
    suspend fun finish(serverId: String, itemKey: String, endSec: Double, now: Long) {
        val e = current ?: return
        if (e.serverId != serverId || e.itemKey != itemKey || e.endReason == ListenLogEntity.END_FINISHED) return
        val done = e.copy(endedAt = now, endSec = endSec, endReason = ListenLogEntity.END_FINISHED)
        current = done
        dao.upsert(done)
    }

    /** The sleep timer stopped the playback: marks the current entry, or the last one if it ended at most a minute ago. */
    suspend fun markSleepTimer(now: Long) {
        val e = current ?: return
        if (now - e.endedAt > SLEEP_MARK_WINDOW_MS || e.endReason == ListenLogEntity.END_FINISHED) return
        val marked = e.copy(endReason = ListenLogEntity.END_SLEEP_TIMER)
        current = marked
        dao.upsert(marked)
    }

    private suspend fun start(sessionId: String, serverId: String, itemKey: String, positionSec: Double, now: Long, keepCarry: Boolean = false) {
        if (!keepCarry) carriedSec = 0.0
        if (!noted) {
            noteStarted(now)
            noted = true
        }
        val previous = current
        val entry = ListenLogEntity(newId(), serverId, itemKey, sessionId, now, now, positionSec, positionSec, 0.0)
        current = entry
        if (previous != null && previous.listenedSec < minListenedSec) dao.delete(previous.id)
        dao.upsert(entry)
        if (!cleaned) {
            dao.deleteShorterThan(minListenedSec, keepId = entry.id)
            cleaned = true
        }
    }

    companion object {
        /** A pause longer than this begins a new entry (the same limit as the tracker's sessions). */
        const val GAP_MS = 10 * 60_000L

        /** A jump or a resume further away than this begins a new entry; the seek buttons (10 s, 30 s) do not. */
        const val JUMP_SEC = 30.0

        /** Shorter entries are deleted and never shown. */
        const val MIN_LISTENED_SEC = 5.0

        /** Device stamp (`SyncStamps`, no server suffix: it outlives a sign-out) of [noteStarted]. */
        const val STARTED_STAMP = "listen_log_since"

        /** The sleep timer marks an entry that ended at most this long ago. */
        const val SLEEP_MARK_WINDOW_MS = 60_000L
    }
}
