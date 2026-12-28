package io.wolftown.lauschig.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import io.wolftown.lauschig.db.entities.ListenLogEntity
import kotlinx.coroutines.flow.Flow

/** This device's listening log (see `ListenLogRecorder`), and what the logbook needs from the other session tables. */
@Dao
interface ListenLogDao {
    @Upsert
    suspend fun upsert(entry: ListenLogEntity)

    @Query("DELETE FROM listen_log WHERE id = :id")
    suspend fun delete(id: String)

    /** Entries with less than [minListenedSec] of listening, except [keepId] (the one being recorded). */
    @Query("DELETE FROM listen_log WHERE listenedSec < :minListenedSec AND id != :keepId")
    suspend fun deleteShorterThan(minListenedSec: Double, keepId: String)

    @Query("SELECT * FROM listen_log WHERE id = :id")
    suspend fun get(id: String): ListenLogEntity?

    /** Entries of the servers [serverIds] (an account and the device library) started at or after [since] (epoch ms). */
    @Query("SELECT * FROM listen_log WHERE serverId IN (:serverIds) AND startedAt >= :since")
    fun observeSince(serverIds: List<String>, since: Long): Flow<List<ListenLogEntity>>

    /** Entries of one title started at or after [since]. */
    @Query("SELECT * FROM listen_log WHERE serverId = :serverId AND itemKey = :itemKey AND startedAt >= :since")
    fun observeForKey(serverId: String, itemKey: String, since: Long): Flow<List<ListenLogEntity>>

    /**
     * The oldest start (epoch ms) the logbook of [serverIds] could show: of this device's entries and sessions, and of the
     * cached server sessions of [accountId]. Null when there is none. Decides whether "load older" has anything left.
     */
    @Query(
        """SELECT MIN(t) FROM (
             SELECT MIN(startedAt) AS t FROM listen_log WHERE serverId IN (:serverIds)
             UNION ALL SELECT MIN(startedAt) FROM local_sessions WHERE serverId IN (:serverIds)
             UNION ALL SELECT MIN(startedAt) FROM listening_sessions WHERE serverId = :accountId
             UNION ALL SELECT MIN(startedAt) FROM history_sessions WHERE serverId = :accountId
           )""",
    )
    fun observeOldest(serverIds: List<String>, accountId: String): Flow<Long?>

    /** Like [observeOldest], for one title. */
    @Query(
        """SELECT MIN(t) FROM (
             SELECT MIN(startedAt) AS t FROM listen_log WHERE serverId = :serverId AND itemKey = :itemKey
             UNION ALL SELECT MIN(startedAt) FROM local_sessions WHERE serverId = :serverId AND itemId = :itemKey
             UNION ALL SELECT MIN(startedAt) FROM listening_sessions WHERE serverId = :serverId AND itemKey = :itemKey
             UNION ALL SELECT MIN(startedAt) FROM history_sessions WHERE serverId = :serverId AND itemKey = :itemKey
           )""",
    )
    fun observeOldestForKey(serverId: String, itemKey: String): Flow<Long?>
}
