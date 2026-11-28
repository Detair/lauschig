package io.wolftown.lauschig.db.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One entry of this device's listening log: a stretch heard in one go, from [startSec] to [endSec] (book-wide seconds),
 * between [startedAt] and [endedAt] (epoch ms), with [listenedSec] of real listening time. It lies inside the local
 * session [sessionId] (`local_sessions.id`); a session holds one or more entries, as a jump or a resume elsewhere starts a
 * new entry but not a new session. [serverId] is the account, or the device library's id. [endReason] is one of
 * [END_SLEEP_TIMER], [END_FINISHED] or null. Never leaves the device.
 */
@Entity(
    tableName = "listen_log",
    indices = [Index("serverId", "startedAt"), Index("serverId", "itemKey")],
)
data class ListenLogEntity(
    @PrimaryKey val id: String,
    val serverId: String,
    /** The playable key, as `local_sessions.itemId`. */
    val itemKey: String,
    val sessionId: String,
    val startedAt: Long,
    val endedAt: Long,
    val startSec: Double,
    val endSec: Double,
    val listenedSec: Double,
    val endReason: String? = null,
) {
    companion object {
        /** The sleep timer stopped the playback at the end of this entry. */
        const val END_SLEEP_TIMER = "SLEEP_TIMER"

        /** The title was heard to its end. */
        const val END_FINISHED = "FINISHED"
    }
}
