package io.wolftown.lauschig.playback

import io.wolftown.lauschig.cleanup.TitleHandover
import androidx.media3.common.MediaItem
import io.wolftown.lauschig.db.dao.ItemWithDetails
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.HttpUrl

/**
 * Loads a title straight into the service's own player (no MediaController round trip): the queue's auto-advance,
 * Android Auto, voice and playback resumption. Same rules as [PlayerControllerImpl.play]
 * ([TitleResolver]); with `rewind` also the app's jump back after a long pause ([rewindAfterPause], from the progress'
 * `lastUpdate`), because the service's own resume rewind cannot see a pause that outlived the player.
 */
class ServiceTitleStarter(
    private val loadItem: suspend (serverId: String, key: String) -> ItemWithDetails?,
    factory: MediaItemFactory,
    /** The server streams come from; null while offline. */
    baseUrl: suspend () -> HttpUrl?,
    loadDetails: suspend (serverId: String, key: String) -> Unit,
    io: CoroutineDispatcher,
    /** Replaces the player's queue and plays (main thread). */
    private val setQueue: (items: List<MediaItem>, index: Int, offsetMs: Long) -> Unit,
    private val onStreamStarted: (serverId: String, key: String) -> Unit = { _, _ -> },
    /** Ms to jump back after a pause of the given length (see [rewindMs]); only for `rewind` starts. */
    rewindAfterPause: suspend (pauseMs: Long) -> Long = { 0 },
    clock: () -> Long = System::currentTimeMillis,
) {
    private val resolver = TitleResolver(loadItem, factory, baseUrl, loadDetails, io, rewindAfterPause, clock)

    /** A title ready for the player ([index], [offsetMs] = the start), or why it cannot play. */
    sealed interface Resolved {
        data class Ready(val items: List<MediaItem>, val index: Int, val offsetMs: Long, val streaming: Boolean) : Resolved
        data class Failed(val reason: Failure) : Resolved
    }

    enum class Failure {
        /** Unknown title (or its podcast/episode row is gone). */
        NOT_FOUND,
        /** Not (completely) on the device and no server online. */
        OFFLINE,
        /** A device title whose documents are gone or no longer readable. */
        LOCAL_UNAVAILABLE,
        /** Online, but the server knows no files for it (details failed or empty). */
        NOT_PLAYABLE,
    }

    /** Builds the queue of [key] without touching the player. */
    suspend fun resolve(serverId: String, key: String, rewind: Boolean = false): Resolved {
        val stored = loadItem(serverId, key) ?: return Resolved.Failed(Failure.NOT_FOUND)
        return when (val r = resolver.resolve(stored, rewind)) {
            is TitleResolver.Result.Ready -> with(r.plan) { Resolved.Ready(items, index, offsetMs, streaming) }
            is TitleResolver.Result.Failed -> Resolved.Failed(r.reason)
        }
    }

    /**
     * Resolves [key] and plays it on the service's player (queue advance); false if it cannot play. The resolve can wait a
     * round trip for the details: [stillAllowed] is asked after it, and if the account it was for has been left meanwhile
     * nothing plays and nothing else starts for it (no download either).
     */
    suspend fun start(serverId: String, key: String, stillAllowed: suspend () -> Boolean = { true }): Boolean {
        TitleHandover.pick(key) // a queue start: held for the automatic clean-up while it loads (car starts: CarStarts)
        val r = resolve(serverId, key) as? Resolved.Ready ?: return false
        if (!stillAllowed()) return false
        setQueue(r.items, r.index, r.offsetMs)
        if (r.streaming) onStreamStarted(serverId, key)
        return true
    }
}
