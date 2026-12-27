package io.wolftown.lauschig.playback

import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.dao.SessionDao
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.sync.SyncTrigger
import io.wolftown.lauschig.sync.toEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * User actions on a title's progress. Each one is a local write marked dirty (newest wins on the next sync,
 * which is triggered right away), so it works offline and reaches the server later.
 */
@Singleton
class ProgressActions(
    private val progress: ProgressDao,
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val player: PlayerController,
    /** The API of that account: null while offline and whenever it is not the signed-in one ([ApiProvider.meApi]). */
    private val meApi: (serverId: String) -> Flow<MeApi?>,
    private val sync: SyncTrigger,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Time for the paused player's own save to land before the action overwrites it. */
    private val settleMs: Long = 400,
    /** When the newest listening session of a title that is still to be uploaded was saved; null for none. */
    private val newestUnsyncedSession: suspend (serverId: String, itemId: String) -> Long? = { _, _ -> null },
) {
    @Inject constructor(
        progress: ProgressDao, items: ItemDao, episodes: EpisodeDao, sessions: SessionDao, player: PlayerController, api: ApiProvider, sync: SyncTrigger,
    ) : this(progress, items, episodes, player, api::meApi, sync, newestUnsyncedSession = sessions::newestUnsynced)

    /** Finished; a position already heard stays (for "mark not finished, keep position"), an unstarted title goes to its end. */
    suspend fun markFinished(serverId: String, itemId: String) {
        val duration = duration(serverId, itemId)
        stopIfLoaded(itemId)
        write(serverId, itemId) { it.copy(currentTimeSec = it.currentTimeSec.takeIf { t -> t > 0 } ?: duration, durationSec = duration, isFinished = true) }
    }

    /** Not finished any more, the saved position stays (spec 2.7b). A loaded, paused title jumps there. */
    suspend fun markNotFinishedKeepPosition(serverId: String, itemId: String) {
        val row = progress.get(serverId, itemId) ?: return
        val loaded = stopIfLoaded(itemId) != Stopped.NOT_LOADED
        write(serverId, itemId) { it.copy(isFinished = false) }
        if (loaded) player.seekTo(row.currentTimeSec)
    }

    /** Not finished, back to the start (ABS resets the position when a title is unmarked anyway). */
    suspend fun startOver(serverId: String, itemId: String) {
        val duration = duration(serverId, itemId)
        val loaded = stopIfLoaded(itemId) != Stopped.NOT_LOADED
        write(serverId, itemId) { it.copy(currentTimeSec = 0.0, durationSec = duration, isFinished = false) }
        if (loaded) player.seekTo(0.0)
    }

    /** Back to [positionSec], where this device was before another one went on (a title that is not loaded; nothing starts). */
    suspend fun returnTo(serverId: String, itemId: String, positionSec: Double) =
        write(serverId, itemId) { it.copy(currentTimeSec = positionSec, isFinished = false) }

    /** Hidden from "continue listening"; the position stays. Listening again shows it again. */
    suspend fun hideFromContinue(serverId: String, itemId: String) {
        val row = progress.get(serverId, itemId) ?: return
        progress.saveUserAction(row.copy(hideFromContinue = true, lastUpdate = clock()))
        syncIfServer(serverId, itemId)
    }

    /**
     * Takes the server's position for this title even if the local one is newer. Returns false when the server
     * is not reachable or has no progress for it. A loaded title jumps there and plays on if it was playing, except when
     * the server's state is "finished": playing on would undo that within seconds.
     */
    suspend fun pullFromServer(serverId: String, itemId: String): Boolean {
        if (DeviceLibrary.isLocal(serverId, itemId)) return false // no server knows a device title
        val api = meApi(serverId).first() ?: return false
        val key = PlayableKey.parse(itemId)
        val dto = try {
            api.me().mediaProgress.firstOrNull { it.libraryItemId == key.libraryItemId && it.episodeId == key.episodeId }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        } ?: return false
        val stopped = stopIfLoaded(itemId)
        if (stopped != Stopped.NOT_LOADED) {
            player.seekTo(dto.currentTime)
            delay(settleMs) // the tracker saves a title moved while paused; the server's row is written after that
        }
        val row = dto.toEntity(serverId, itemId)
        val session = newestUnsyncedSession(serverId, itemId)
        if (session != null && session >= dto.lastUpdate) {
            // What was heard here is still to be uploaded and newer: it would move the server's progress back to this
            // device's old place. The fetched state is sent ahead of it as the user's newest word.
            progress.saveUserAction(row.copy(lastUpdate = clock()))
            syncIfServer(serverId, itemId)
        } else {
            progress.replaceFromServer(row)
        }
        if (stopped == Stopped.WAS_PLAYING && !dto.isFinished) player.play(serverId, itemId)
        return true
    }

    private suspend fun duration(serverId: String, itemId: String): Double {
        val saved = progress.get(serverId, itemId)?.durationSec?.takeIf { it > 0 }
        if (saved != null) return saved
        val key = PlayableKey.parse(itemId)
        val episodeId = key.episodeId
        return if (episodeId != null) episodes.get(serverId, key.libraryItemId, episodeId)?.durationSec ?: 0.0
        else items.get(serverId, itemId)?.durationSec ?: 0.0
    }

    private enum class Stopped { NOT_LOADED, WAS_PAUSED, WAS_PLAYING }

    /**
     * Pauses the title if it is loaded, and waits for its own progress save so the action is written last. Also when
     * nothing is heard right now: while it buffers, during a call and after its end the player still means to play, and
     * would go on (and save over the action) by itself.
     */
    private suspend fun stopIfLoaded(itemId: String): Stopped {
        val s = player.state.value
        if (s.itemId != itemId) return Stopped.NOT_LOADED
        player.pause()
        if (s.isPlaying) {
            withTimeoutOrNull(2_000) { while (player.state.value.isPlaying) delay(20) }
            delay(settleMs)
        }
        return if (s.isPlaying || s.isLoading) Stopped.WAS_PLAYING else Stopped.WAS_PAUSED
    }

    private suspend fun write(serverId: String, itemId: String, change: (ProgressEntity) -> ProgressEntity) {
        val base = progress.get(serverId, itemId) ?: ProgressEntity(serverId, itemId, 0.0, 0.0, false, 0)
        progress.saveUserAction(change(base).copy(lastUpdate = clock(), hideFromContinue = false))
        syncIfServer(serverId, itemId)
    }

    /** A device title's progress stays on the device; only a server title starts a sync. */
    private fun syncIfServer(serverId: String, itemId: String) {
        if (!DeviceLibrary.isLocal(serverId, itemId)) sync.syncNow()
    }
}
