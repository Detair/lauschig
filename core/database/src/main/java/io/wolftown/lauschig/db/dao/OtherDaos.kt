package io.wolftown.lauschig.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.ChapterEntity
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.db.entities.TitleAudioEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class LibraryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnore(libraries: List<LibraryEntity>)

    @Query(
        "UPDATE libraries SET name = :name, mediaType = :mediaType, displayOrder = :displayOrder, kind = :kind " +
            "WHERE serverId = :serverId AND id = :id",
    )
    protected abstract suspend fun updateServerColumns(
        serverId: String, id: String, name: String, mediaType: String, displayOrder: Int, kind: LibraryKind,
    )

    /** Inserts new libraries; existing ones only get server-owned columns updated (`kindOverride` is kept). */
    @Transaction
    open suspend fun upsertFromServer(libraries: List<LibraryEntity>) {
        insertIgnore(libraries)
        for (l in libraries) updateServerColumns(l.serverId, l.id, l.name, l.mediaType, l.displayOrder, l.kind)
    }

    @Query("SELECT * FROM libraries WHERE serverId = :serverId ORDER BY displayOrder")
    abstract fun observeAll(serverId: String): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM libraries WHERE serverId = :serverId ORDER BY displayOrder")
    abstract suspend fun getAll(serverId: String): List<LibraryEntity>

    @Query("UPDATE libraries SET kindOverride = :kind WHERE serverId = :serverId AND id = :id")
    abstract suspend fun setKindOverride(serverId: String, id: String, kind: LibraryKind?)
}

@Dao
abstract class ChapterDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertAll(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapters WHERE serverId = :serverId AND itemId = :itemId")
    protected abstract suspend fun deleteForItem(serverId: String, itemId: String)

    /** Atomic delete + insert so observers never see an empty chapter list mid-way. */
    @Transaction
    open suspend fun replaceFromServer(serverId: String, itemId: String, chapters: List<ChapterEntity>) {
        deleteForItem(serverId, itemId)
        insertAll(chapters)
    }

    @Query("SELECT * FROM chapters WHERE serverId = :serverId AND itemId = :itemId ORDER BY `index`")
    abstract suspend fun forItem(serverId: String, itemId: String): List<ChapterEntity>
}

@Dao
abstract class AudioFileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertAll(files: List<AudioFileEntity>)

    @Query("DELETE FROM audio_files WHERE serverId = :serverId AND itemId = :itemId")
    protected abstract suspend fun deleteForItem(serverId: String, itemId: String)

    /**
     * Replaces the file list with the server's, carrying over `localPath`/`completedBytes` from the existing
     * row with the same `ino` (fallback: same index, only if either side's ino is blank). Vanished files are
     * dropped. [setLocal] stays the only other writer of the local columns.
     */
    @Transaction
    open suspend fun replaceFromServer(serverId: String, itemId: String, files: List<AudioFileEntity>) {
        val old = forItem(serverId, itemId)
        val byIno = old.filter { it.ino.isNotBlank() }.associateBy { it.ino }
        val byIndex = old.associateBy { it.index }
        val merged = files.map { f ->
            val prev = byIno[f.ino] ?: byIndex[f.index]?.takeIf { it.ino.isBlank() || f.ino.isBlank() }
            if (prev == null) f.copy(localPath = null, completedBytes = 0)
            else f.copy(localPath = prev.localPath, completedBytes = prev.completedBytes)
        }
        deleteForItem(serverId, itemId)
        insertAll(merged)
    }

    @Query("SELECT * FROM audio_files WHERE serverId = :serverId AND itemId = :itemId ORDER BY `index`")
    abstract suspend fun forItem(serverId: String, itemId: String): List<AudioFileEntity>

    /** Number of completely downloaded files; changes when a download finishes or is deleted. */
    @Query("SELECT COUNT(*) FROM audio_files WHERE serverId = :serverId AND itemId = :itemId AND localPath IS NOT NULL")
    abstract fun observeLocalCount(serverId: String, itemId: String): Flow<Int>

    @Query(
        "UPDATE audio_files SET localPath = :localPath, completedBytes = :completedBytes " +
            "WHERE serverId = :serverId AND itemId = :itemId AND `index` = :index",
    )
    abstract suspend fun setLocal(serverId: String, itemId: String, index: Int, localPath: String?, completedBytes: Long)

    /** Records partial progress of an in-flight download; never touches `localPath` (only [setLocal] marks completion). */
    @Query(
        "UPDATE audio_files SET completedBytes = :completedBytes " +
            "WHERE serverId = :serverId AND itemId = :itemId AND `index` = :index AND localPath IS NULL " +
            "AND EXISTS (SELECT 1 FROM downloads d WHERE d.serverId = :serverId AND d.itemId = :itemId)",
    )
    abstract suspend fun setProgress(serverId: String, itemId: String, index: Int, completedBytes: Long)

    /** Clears all local columns of an item (download removed). */
    @Query("UPDATE audio_files SET localPath = NULL, completedBytes = 0 WHERE serverId = :serverId AND itemId = :itemId")
    abstract suspend fun clearLocal(serverId: String, itemId: String)

    @Query(
        "SELECT COALESCE(SUM(completedBytes), 0) AS done, COALESCE(SUM(sizeBytes), 0) AS total " +
            "FROM audio_files WHERE serverId = :serverId AND itemId = :itemId",
    )
    abstract fun observeBytes(serverId: String, itemId: String): Flow<BytesProgress>

    /** Bytes on disk per downloaded item (for the cleanup page). */
    @Query(
        "SELECT itemId, COALESCE(SUM(completedBytes), 0) AS bytes FROM audio_files " +
            "WHERE serverId = :serverId AND localPath IS NOT NULL GROUP BY itemId",
    )
    abstract fun observeLocalBytes(serverId: String): Flow<List<ItemBytes>>

    /** True if [serverId] has a download that was begun but not finished (its `.part` file is somewhere). */
    @Query("SELECT EXISTS(SELECT 1 FROM audio_files WHERE serverId = :serverId AND localPath IS NULL AND completedBytes > 0)")
    abstract suspend fun hasPartial(serverId: String): Boolean

    /** Every recorded file of [serverId]'s downloads (the volumes they are on; sign-out with a card that is out). */
    @Query("SELECT localPath FROM audio_files WHERE serverId = :serverId AND localPath IS NOT NULL")
    abstract suspend fun localPaths(serverId: String): List<String>
}

data class BytesProgress(val done: Long, val total: Long)

data class ItemBytes(val itemId: String, val bytes: Long)

/** A server row that replaced a local one; input for PositionJump detection. */
data class ProgressChange(val itemId: String, val oldCurrentTimeSec: Double, val newCurrentTimeSec: Double)

@Dao
abstract class ProgressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun put(progress: ProgressEntity)

    /**
     * Newest-wins merge: a server row is applied only if its lastUpdate is strictly newer than the local one. That also
     * holds for a row without local changes: a server that went back to an older backup does not take the positions on
     * this device back with it.
     */
    @Transaction
    open suspend fun mergeFromServer(rows: List<ProgressEntity>): List<ProgressChange> {
        val changes = mutableListOf<ProgressChange>()
        for (row in rows) {
            val local = get(row.serverId, row.itemId)
            if (local != null && row.lastUpdate <= local.lastUpdate) continue
            put(row.copy(dirty = false))
            if (local != null) changes += ProgressChange(row.itemId, local.currentTimeSec, row.currentTimeSec)
        }
        return changes
    }

    /** Local (player) write; always marks the row dirty. [lastUpdate] is the phone's clock, see [stamp]. */
    @Transaction
    open suspend fun saveLocal(
        serverId: String, itemId: String, currentTimeSec: Double, durationSec: Double, isFinished: Boolean, lastUpdate: Long,
    ) = put(ProgressEntity(serverId, itemId, currentTimeSec, durationSec, isFinished, stamp(serverId, itemId, lastUpdate), dirty = true))

    /** Explicit user action (mark finished, start over, hide): written like a player save, so it syncs as newest. */
    @Transaction
    open suspend fun saveUserAction(row: ProgressEntity) =
        put(row.copy(dirty = true, lastUpdate = stamp(row.serverId, row.itemId, row.lastUpdate)))

    /**
     * The stamp of a local write: the phone's clock ([now]), but always newer than the row it replaces. That row may carry
     * the server's clock (after a push) while the phone's runs behind: stamped with a plain [now], the write would look
     * older than what it replaces, would not be sent and would give way to the server's row at the next merge.
     * (A phone clock that runs ahead is not covered: a row pushed with a stamp from the "future" hides what another device
     * saves until the server's clock has caught up. That needs the two clocks compared, not a rule in this table.)
     */
    private suspend fun stamp(serverId: String, itemId: String, now: Long): Long =
        get(serverId, itemId)?.let { maxOf(now, it.lastUpdate + 1) } ?: now

    /** "Fetch from server": takes the server row as-is, even if the local one is newer. */
    open suspend fun replaceFromServer(row: ProgressEntity) = put(row.copy(dirty = false))

    /** Clears dirty only if no newer local write happened since [lastUpdate] was read. */
    @Query("UPDATE progress SET dirty = 0 WHERE serverId = :serverId AND itemId = :itemId AND lastUpdate = :lastUpdate")
    abstract suspend fun markSynced(serverId: String, itemId: String, lastUpdate: Long)

    @Query("SELECT * FROM progress WHERE serverId = :serverId AND itemId = :itemId")
    abstract suspend fun get(serverId: String, itemId: String): ProgressEntity?

    /** True if [itemId] or any of its episodes (`itemId~episodeId`) has a progress row. ABS ids never contain `~` or LIKE wildcards, so a prefix compare is exact. */
    @Query("SELECT EXISTS(SELECT 1 FROM progress WHERE serverId = :serverId AND (itemId = :itemId OR substr(itemId, 1, length(:itemId) + 1) = :itemId || '~'))")
    abstract suspend fun hasAnyForItem(serverId: String, itemId: String): Boolean

    /** Keys (books and episodes) marked finished; the automatic clean-up notes when it first sees each one. */
    @Query("SELECT itemId FROM progress WHERE serverId = :serverId AND isFinished = 1")
    abstract fun observeFinishedKeys(serverId: String): kotlinx.coroutines.flow.Flow<List<String>>

    @Query("SELECT * FROM progress WHERE serverId = :serverId AND dirty = 1")
    abstract suspend fun dirty(serverId: String): List<ProgressEntity>

    @Query("SELECT * FROM progress WHERE serverId = :serverId")
    abstract suspend fun all(serverId: String): List<ProgressEntity>

    @Query("SELECT * FROM progress WHERE serverId = :serverId")
    abstract fun observeAll(serverId: String): kotlinx.coroutines.flow.Flow<List<ProgressEntity>>

    /** The most recently heard (or synced) title that is not finished: "the last title" for auto-resume and start. */
    @Query("SELECT * FROM progress WHERE serverId = :serverId AND isFinished = 0 ORDER BY lastUpdate DESC LIMIT 1")
    abstract suspend fun newestUnfinished(serverId: String): ProgressEntity?
}

@Dao
abstract class TitleAudioDao {
    @Query("SELECT * FROM title_audio WHERE serverId = :serverId AND itemId = :itemId")
    abstract suspend fun get(serverId: String, itemId: String): TitleAudioEntity?

    @Query("SELECT * FROM title_audio WHERE serverId = :serverId AND itemId = :itemId")
    abstract fun observe(serverId: String, itemId: String): Flow<TitleAudioEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun put(row: TitleAudioEntity)

    @Transaction
    open suspend fun setSpeed(serverId: String, itemId: String, speed: Float) {
        put((get(serverId, itemId) ?: TitleAudioEntity(serverId, itemId)).copy(speed = speed))
    }

    @Transaction
    open suspend fun setBoost(serverId: String, itemId: String, boostDb: Int?) {
        put((get(serverId, itemId) ?: TitleAudioEntity(serverId, itemId)).copy(boostDb = boostDb))
    }
}

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: LocalSessionEntity)

    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId AND synced = 0 ORDER BY startedAt")
    suspend fun unsynced(serverId: String): List<LocalSessionEntity>

    /** Sent as it was at [updatedAt]; a session that went on since stays unsynced. */
    @Query("UPDATE local_sessions SET synced = 1 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markSynced(id: String, updatedAt: Long)

    /** When the newest session of one playable the server does not have yet was last saved; null for none. */
    @Query("SELECT MAX(updatedAt) FROM local_sessions WHERE serverId = :serverId AND itemId = :itemKey AND synced = 0")
    suspend fun newestUnsynced(serverId: String, itemKey: String): Long?

    /** Every session of one playable recorded on this device (synced or not), for the history. */
    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId AND itemId = :itemKey")
    fun observeForKey(serverId: String, itemKey: String): Flow<List<LocalSessionEntity>>

    /** Ids of this device's sessions of one account that reached the server (uploaded under the same id). */
    @Query("SELECT id FROM local_sessions WHERE serverId = :serverId AND synced = 1")
    suspend fun syncedIds(serverId: String): List<String>

    /** Every session recorded on this device for one account (synced or not), for the statistics. */
    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId")
    fun observeAll(serverId: String): Flow<List<LocalSessionEntity>>

    /** This device's sessions of one account started at or after [since] (epoch ms). */
    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId AND startedAt >= :since")
    fun observeSince(serverId: String, since: Long): Flow<List<LocalSessionEntity>>

    /** This device's sessions of the servers [serverIds] (an account and the device library) started at or after [since]. */
    @Query("SELECT * FROM local_sessions WHERE serverId IN (:serverIds) AND startedAt >= :since")
    fun observeSinceIn(serverIds: List<String>, since: Long): Flow<List<LocalSessionEntity>>

    /** This device's sessions of one playable started at or after [since] (epoch ms). */
    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId AND itemId = :itemKey AND startedAt >= :since")
    fun observeForKeySince(serverId: String, itemKey: String, since: Long): Flow<List<LocalSessionEntity>>

    /** This device's sessions of one account started in [from, to) (epoch ms). */
    @Query("SELECT * FROM local_sessions WHERE serverId = :serverId AND startedAt >= :from AND startedAt < :to")
    suspend fun between(serverId: String, from: Long, to: Long): List<LocalSessionEntity>
}

/**
 * One row of the download management page: the download, its title (book, or episode with the podcast as [subtitle]),
 * the bytes on disk ([bytesDone], includes a partial file) of [bytesTotal], and the listening state of the title.
 */
data class DownloadEntryRow(
    val itemKey: String,
    val state: DownloadState,
    val error: String?,
    val requestedAt: Long,
    val title: String?,
    val subtitle: String?,
    val bytesDone: Long,
    val bytesTotal: Long,
    val lastPlayedAt: Long?,
    val isFinished: Boolean,
)

/**
 * A complete download of a title marked finished, with where its progress stands ([positionSec] of [durationSec]): the
 * automatic clean-up tells a title that really ended from one the tracker marked finished in its last 0.5 %.
 */
data class FinishedDownload(val itemKey: String, val positionSec: Double, val durationSec: Double)

/** A finished, completely downloaded title or episode with its title (clean-up page). */
data class FinishedEntry(val itemKey: String, val title: String)

@Dao
interface DownloadDao {
    /** Complete downloads (books and episodes) of [serverId] whose title is marked finished; for the automatic clean-up. */
    @Query(
        """SELECT d.itemId AS itemKey, p.currentTimeSec AS positionSec, p.durationSec AS durationSec
           FROM downloads d JOIN progress p ON p.serverId = d.serverId AND p.itemId = d.itemId
           WHERE d.serverId = :serverId AND d.state = 'COMPLETE' AND p.isFinished = 1""",
    )
    fun observeFinishedComplete(serverId: String): Flow<List<FinishedDownload>>

    /** The same downloads with a title (an episode's own), for the clean-up page; books and episodes. */
    @Query(
        """SELECT d.itemId AS itemKey, COALESCE(e.title, i.title, d.itemId) AS title
           FROM downloads d JOIN progress p ON p.serverId = d.serverId AND p.itemId = d.itemId
           LEFT JOIN items i ON i.serverId = d.serverId AND i.id = d.itemId
           LEFT JOIN episodes e ON e.serverId = d.serverId AND instr(d.itemId, '~') > 0
             AND e.itemId = substr(d.itemId, 1, instr(d.itemId, '~') - 1) AND e.id = substr(d.itemId, instr(d.itemId, '~') + 1)
           WHERE d.serverId = :serverId AND d.state = 'COMPLETE' AND p.isFinished = 1
           ORDER BY COALESCE(e.title, i.title, d.itemId) COLLATE NOCASE""",
    )
    fun observeFinishedEntries(serverId: String): Flow<List<FinishedEntry>>

    /** Every download of [serverId] (books and episodes) for the download management page. */
    @Query(
        """SELECT d.itemId AS itemKey, d.state AS state, d.error AS error, d.requestedAt AS requestedAt,
             COALESCE(e.title, i.title) AS title,
             CASE WHEN e.id IS NOT NULL THEN pi.title ELSE i.author END AS subtitle,
             COALESCE((SELECT SUM(a.completedBytes) FROM audio_files a WHERE a.serverId = d.serverId AND a.itemId = d.itemId), 0) AS bytesDone,
             COALESCE((SELECT SUM(a.sizeBytes) FROM audio_files a WHERE a.serverId = d.serverId AND a.itemId = d.itemId), 0) AS bytesTotal,
             p.lastUpdate AS lastPlayedAt,
             COALESCE(p.isFinished, 0) AS isFinished
           FROM downloads d
           LEFT JOIN items i ON i.serverId = d.serverId AND i.id = d.itemId
           LEFT JOIN episodes e ON e.serverId = d.serverId AND instr(d.itemId, '~') > 0
             AND e.itemId = substr(d.itemId, 1, instr(d.itemId, '~') - 1) AND e.id = substr(d.itemId, instr(d.itemId, '~') + 1)
           LEFT JOIN items pi ON pi.serverId = d.serverId AND pi.id = e.itemId
           LEFT JOIN progress p ON p.serverId = d.serverId AND p.itemId = d.itemId
           WHERE d.serverId = :serverId""",
    )
    fun observeEntries(serverId: String): Flow<List<DownloadEntryRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE serverId = :serverId AND itemId = :itemId")
    suspend fun get(serverId: String, itemId: String): DownloadEntity?

    /** True if [itemId] or any of its episodes (`itemId~episodeId`) has a downloads row. ABS ids never contain `~` or LIKE wildcards, so a prefix compare is exact. */
    @Query("SELECT EXISTS(SELECT 1 FROM downloads WHERE serverId = :serverId AND (itemId = :itemId OR substr(itemId, 1, length(:itemId) + 1) = :itemId || '~'))")
    suspend fun hasAnyForItem(serverId: String, itemId: String): Boolean

    /** Keys of every download row of [serverId], whatever its state. */
    @Query("SELECT itemId FROM downloads WHERE serverId = :serverId")
    suspend fun keys(serverId: String): List<String>

    /** Keys of the waiting and running downloads of [serverId]. */
    @Query("SELECT itemId FROM downloads WHERE serverId = :serverId AND state IN ('QUEUED', 'RUNNING')")
    suspend fun activeKeys(serverId: String): List<String>

    @Query("SELECT * FROM downloads WHERE serverId = :serverId AND state IN (:states)")
    suspend fun inStates(serverId: String, states: List<DownloadState>): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE serverId = :serverId AND itemId = :itemId")
    fun observe(serverId: String, itemId: String): Flow<DownloadEntity?>

    /** Items whose download is queued or running (for the "downloading" cover badge). */
    @Query("SELECT itemId FROM downloads WHERE serverId = :serverId AND state IN ('QUEUED', 'RUNNING')")
    fun observeActiveIds(serverId: String): Flow<List<String>>

    /** Keys (books and episodes) whose download is complete. */
    @Query("SELECT itemId FROM downloads WHERE serverId = :serverId AND state = 'COMPLETE'")
    fun observeCompleteIds(serverId: String): Flow<List<String>>

    @Query("UPDATE downloads SET state = :state, error = :error WHERE serverId = :serverId AND itemId = :itemId")
    suspend fun setState(serverId: String, itemId: String, state: DownloadState, error: String?)

    /** Conditional transition (e.g. RUNNING -> QUEUED when a worker is stopped) that never overrides PAUSED/removed rows. */
    @Query(
        "UPDATE downloads SET state = :to, error = :error " +
            "WHERE serverId = :serverId AND itemId = :itemId AND state = :from",
    )
    suspend fun setStateIf(serverId: String, itemId: String, from: DownloadState, to: DownloadState, error: String?): Int

    @Query("DELETE FROM downloads WHERE serverId = :serverId AND itemId = :itemId")
    suspend fun delete(serverId: String, itemId: String)
}
