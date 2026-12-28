package io.wolftown.lauschig.playback

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.ProfileLockKind
import io.wolftown.lauschig.account.ProfileLocks
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.scope.MainScope
import io.wolftown.lauschig.scope.guardedScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Away for this long, with nothing playing, "who is listening?" is asked again. */
internal const val TV_SESSION_AWAY_MS = 15 * 60_000L

/**
 * Whether somebody has answered "who is listening?" on this television (TV spec E8). Only in memory, so the answer ends with
 * the process; it also ends when the app was away for [TV_SESSION_AWAY_MS] with nothing playing (HOME, the TV switched off).
 * Whoever comes back after that may be somebody else, and a PIN asked only at the first start would protect nothing. The pages
 * (`TvAccountPages`) ask again if a profile is protected, and a play key waits for the answer ([locked]).
 *
 * Main thread, except [locked] and [lockedNow].
 */
@Singleton
class TvSession(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    playing: Flow<Boolean> = flowOf(false),
    /** There are several profiles, and the active one is protected. */
    activeProtected: Flow<Boolean> = flowOf(false),
    /** One of the profiles is protected. */
    anyProtected: Flow<Boolean> = flowOf(false),
    scope: CoroutineScope = guardedScope(Dispatchers.Main.immediate),
) {
    @Inject constructor(player: PlayerController, accounts: AccountStore, locks: ProfileLocks, @MainScope scope: CoroutineScope) :
        this(
            playing = player.state.map { it.isPlaying }, activeProtected = activeProfileProtected(accounts, locks),
            anyProtected = anyProfileProtected(accounts, locks), scope = scope,
        )

    var answered by mutableStateOf(false)
        private set

    /** Names the time between two questions; no two are the same, also not across processes. */
    var round by mutableStateOf(newRound())
        private set

    private var visible = 0
    /** Since when nobody has been at the app: it left the screen, or stopped playing after that. Null while it is on screen. */
    private var awaySince: Long? = null
    private var isPlaying = false
    /** Null until the first read. */
    private val protection = activeProtected.orProtected().stateIn(scope, SharingStarted.Eagerly, null)

    /** A profile is protected, so the question has to come again once its answer has ended; null until the first read. */
    val asksAgain: StateFlow<Boolean?> = anyProtected.orProtected().stateIn(scope, SharingStarted.Eagerly, null)

    private fun Flow<Boolean>.orProtected() = catch { e ->
        Log.w(TAG, "the protection of the profiles is unreadable", e)
        emit(true)
    }

    init {
        scope.launch {
            playing.distinctUntilChanged().collect {
                // Over is over: something that starts by itself (a stream whose server is back) does not renew the answer.
                endIfExpired()
                if (isPlaying && awaySince != null) awaySince = now()
                isPlaying = it
            }
        }
    }

    /** The pages past the question are on screen. */
    fun answer() {
        answered = true
    }

    /** The question is on screen (again): what was answered before does not count any more. */
    fun ask() {
        answered = false
    }

    /** The activity shows. */
    fun shown() {
        endIfExpired()
        visible++
        awaySince = null
    }

    /** The activity is no longer on screen. */
    fun hidden() {
        visible = (visible - 1).coerceAtLeast(0)
        if (visible == 0) awaySince = now()
    }

    private fun endIfExpired() {
        if (!answered || !expired()) return
        answered = false
        round = newRound()
    }

    private fun expired(): Boolean = !isPlaying && awaySince?.let { now() - it >= TV_SESSION_AWAY_MS } == true

    private fun unanswered() = !answered || expired()

    /** Nothing may start to play: the active profile is protected, and nobody has said yet who is listening. */
    suspend fun locked(): Boolean = unanswered() && protection.filterNotNull().first()

    /** [locked] without waiting; a protection not read yet counts as one. */
    fun lockedNow(): Boolean = unanswered() && protection.value != false

    private companion object {
        const val TAG = "TvSession"
        fun newRound() = UUID.randomUUID().toString()
    }
}

/** With one profile nobody is ever asked, so there is nothing to wait for either. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun activeProfileProtected(accounts: AccountStore, locks: ProfileLocks): Flow<Boolean> =
    combine(accounts.account, accounts.saved, locks.kinds) { active, saved, _ -> active?.serverId?.takeIf { saved.isNotEmpty() } }
        // Read as a decision reads it: the flow of kinds is only for showing.
        .mapLatest { serverId -> serverId != null && locks.kind(serverId) != ProfileLockKind.NONE }

/** Read per profile as a decision reads it: a damaged file protects profiles that the flow of kinds does not name. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun anyProfileProtected(accounts: AccountStore, locks: ProfileLocks): Flow<Boolean> =
    combine(accounts.account, accounts.saved, locks.kinds) { active, saved, _ -> listOfNotNull(active?.serverId) + saved.map { it.serverId } }
        .mapLatest { ids -> ids.any { locks.kind(it) != ProfileLockKind.NONE } }
