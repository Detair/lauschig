package io.wolftown.lauschig.sync

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Starts a one-time library/progress sync without waiting for it. */
interface SyncTrigger {
    fun syncNow()

    /** [syncNow], unless such a run is under way. One that only waits (to try again after a failure) starts over at once. */
    suspend fun ensureNow() = syncNow()

    /** Pushes and pulls only the bookmarks (after a local bookmark change). */
    fun syncBookmarks() = syncNow()

    /** Progress and sessions only, a few seconds from now (after a pause or the end of a title); repeated calls debounce. */
    fun syncProgress() {}

    /** A full sync in about a minute (after an admin started a library scan, which the server runs in the background). */
    fun syncLibrarySoon() = syncNow()

    /** How the [syncNow] run is doing; the pages of the library show it. */
    fun nowSync(): Flow<NowSync> = flowOf(NowSync())
}

/** A [SyncTrigger.syncNow] run, which tries again by itself for as long as it fails, after longer and longer waits. */
data class NowSync(
    /** It has yet to succeed: it runs, or waits for a network or for its next try. */
    val pending: Boolean = false,
    /** It is working right now. */
    val running: Boolean = false,
    /** A try of it has failed (or was cut off) already. */
    val failedBefore: Boolean = false,
) {
    /** The last try is over, well or badly, and no other has begun. */
    val tried: Boolean get() = !running && (!pending || failedBefore)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncTriggerModule {
    @Binds abstract fun syncTrigger(impl: SyncScheduler): SyncTrigger
}
