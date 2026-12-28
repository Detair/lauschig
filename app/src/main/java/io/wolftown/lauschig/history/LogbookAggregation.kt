package io.wolftown.lauschig.history

import androidx.compose.runtime.Immutable
import io.wolftown.lauschig.db.entities.HistorySessionEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.ListeningSessionEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity

/**
 * One entry of the listening log: a stretch of [itemKey] heard in one go, from [startSec] to [endSec] (book-wide
 * seconds) between [startedAt] and [endedAt] (epoch ms), [listenedSec] of real listening. [serverId] is where the title
 * lives (the account or the device library).
 */
@Immutable
data class LogbookEntry(
    val id: String,
    val serverId: String,
    val itemKey: String,
    val startedAt: Long,
    val endedAt: Long,
    val startSec: Double,
    val endSec: Double,
    val listenedSec: Double,
    /** The other device's name as the server knows it; null for this device and when the server names none. */
    val deviceName: String?,
    /** Recorded on this device. */
    val thisDevice: Boolean,
    /** [startSec] is an estimate (a server session without a known start): "about". */
    val startApproximate: Boolean = false,
    /** `ListenLogEntity.END_SLEEP_TIMER`, `END_FINISHED` or null. */
    val endReason: String? = null,
    /** The title the server session names, for a title this device does not know (any more). */
    val serverTitle: String? = null,
)

/** A server session of the account, from `listening_sessions` and `history_sessions` united ([LogbookAggregation.mergeServer]). */
data class ServerSession(
    val serverId: String,
    val id: String,
    val itemKey: String,
    val startedAt: Long,
    val updatedAt: Long,
    /** Null when the start is not known (a row written before database version 12). */
    val startTimeSec: Double?,
    val currentTimeSec: Double,
    val timeListeningSec: Double,
    val deviceName: String?,
    val title: String?,
)

/**
 * Builds the listening log from this device's entries (`listen_log`), its sessions (`local_sessions`) and the account's
 * server sessions. It replaces the history per title, which showed one row per session.
 *
 * 1. Every entry of this device with at least [MIN_LISTENED_SEC] is an entry "this device", exact.
 * 2. A session of this device without an entry that began before this device recorded its log (`recordingSince`; all
 *    of them if it never did) is one coarse entry. A later session without an entry is not shown: its entries were all
 *    too short and deleted (or the log failed), and a coarse entry would show what rule 5 hides.
 * 3. A server session whose id is a session of this device is dropped: 1 or 2 cover it (sessions are uploaded under
 *    their own id).
 * 4. Every other server session is an entry of another device. Without a known start the start is estimated as the end
 *    minus the listening time, never below 0, and marked as estimated.
 * 5. Entries under [MIN_LISTENED_SEC] are left out. Newest start first.
 */
object LogbookAggregation {
    const val MIN_LISTENED_SEC = 5.0

    fun build(
        segments: List<ListenLogEntity>,
        local: List<LocalSessionEntity>,
        server: List<ServerSession>,
        recordingSince: Long? = null,
    ): List<LogbookEntry> {
        val out = ArrayList<LogbookEntry>(segments.size + local.size + server.size)
        val withSegments = HashSet<String>()
        for (e in segments) {
            withSegments += e.sessionId
            out += LogbookEntry(
                e.id, e.serverId, e.itemKey, e.startedAt, e.endedAt, e.startSec, e.endSec, e.listenedSec,
                deviceName = null, thisDevice = true, endReason = e.endReason,
            )
        }
        val localIds = HashSet<String>()
        for (l in local) {
            localIds += l.id
            if (l.id in withSegments || (recordingSince != null && l.startedAt >= recordingSince)) continue
            out += LogbookEntry(
                l.id, l.serverId, l.itemId, l.startedAt, l.updatedAt, l.startTimeSec, l.currentTimeSec, l.timeListeningSec,
                deviceName = null, thisDevice = true,
            )
        }
        for (s in server) {
            if (s.id in localIds) continue
            val start = s.startTimeSec ?: (s.currentTimeSec - s.timeListeningSec).coerceAtLeast(0.0)
            out += LogbookEntry(
                s.id, s.serverId, s.itemKey, s.startedAt, s.updatedAt, start, s.currentTimeSec, s.timeListeningSec,
                deviceName = s.deviceName, thisDevice = false, startApproximate = s.startTimeSec == null, serverTitle = s.title,
            )
        }
        return out.filter { it.listenedSec >= MIN_LISTENED_SEC }.sortedByDescending { it.startedAt }
    }

    /**
     * The account's server sessions from both caches, united by id. Of a session in both, the copy with a known start wins
     * (`history_sessions` always has one), with both known the one updated later; the device name and the title come from
     * the other copy where the winner has none.
     */
    fun mergeServer(listening: List<ListeningSessionEntity>, history: List<HistorySessionEntity>): List<ServerSession> {
        val byId = LinkedHashMap<String, ServerSession>(listening.size + history.size)
        for (l in listening) {
            byId[l.id] = ServerSession(
                l.serverId, l.id, l.itemKey, l.startedAt, l.updatedAt, l.startTimeSec, l.currentTimeSec, l.timeListeningSec,
                l.deviceName, l.title,
            )
        }
        for (h in history) {
            val mine = ServerSession(
                h.serverId, h.id, h.itemKey, h.startedAt, h.updatedAt, h.startTimeSec, h.currentTimeSec, h.timeListeningSec,
                h.deviceName, title = null,
            )
            val other = byId[h.id]
            byId[h.id] = if (other == null) mine else pick(mine, other)
        }
        return byId.values.toList()
    }

    private fun pick(a: ServerSession, b: ServerSession): ServerSession {
        val winner = when {
            (a.startTimeSec != null) != (b.startTimeSec != null) -> if (a.startTimeSec != null) a else b
            else -> if (a.updatedAt >= b.updatedAt) a else b
        }
        val loser = if (winner === a) b else a
        return winner.copy(
            deviceName = winner.deviceName ?: loser.deviceName,
            title = winner.title ?: loser.title,
            itemKey = winner.itemKey.ifEmpty { loser.itemKey },
        )
    }
}
