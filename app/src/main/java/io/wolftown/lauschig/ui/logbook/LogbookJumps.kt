package io.wolftown.lauschig.ui.logbook

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import io.wolftown.lauschig.ui.detail.formatClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** Where the player was before a jump from the log: that title at that place. */
@Immutable
data class LogbookUndo(val serverId: String, val itemKey: String, val positionSec: Double)

/** A jump from the log to [toSec]; [undo] is null when nothing was loaded before. [seq] tells two equal jumps apart. */
@Immutable
data class LogbookJump(val seq: Long, val toSec: Double, val undo: LogbookUndo?)

/**
 * Jumps from the listening log, app-wide: plays the title at exactly the entry's place (no rewind, see
 * [PlayerController.playAt]), remembers what was loaded before and offers to go back there ([pending], shown by
 * [LogbookJumpSnackbar] in the app's snackbar host, so the offer outlives the sheet or page the jump came from).
 *
 * The offer appears only once the player really plays the title near the place (within [CONFIRM_TOLERANCE_SEC]): a
 * start that fails (not downloaded and offline, a title of another account) or does nothing shows no "jumped to".
 */
@Singleton
class LogbookJumps(
    private val player: PlayerController,
    private val scope: CoroutineScope,
    private val confirmTimeoutMs: Long = CONFIRM_TIMEOUT_MS,
) {
    @Inject constructor(player: PlayerController) : this(player, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private val _pending = MutableStateFlow<LogbookJump?>(null)
    val pending: StateFlow<LogbookJump?> = _pending.asStateFlow()
    private var seq = 0L
    private var confirming: Job? = null

    /**
     * Plays [itemKey] of [serverId] from [sec]. [accountId] is the signed-in account, the server of a loaded title that
     * is not a device title (for "undo").
     */
    fun jump(accountId: String?, serverId: String, itemKey: String, sec: Double) {
        val before = player.state.value
        val undo = before.itemId?.let { loaded ->
            DeviceLibrary.serverFor(accountId, loaded)?.let { LogbookUndo(it, loaded, before.positionSec) }
        }
        val jump = LogbookJump(++seq, sec, undo)
        confirming?.cancel()
        player.playAt(serverId, itemKey, sec)
        confirming = scope.launch {
            val reached = withTimeoutOrNull(confirmTimeoutMs) { player.state.first { it.plays(itemKey, sec) } }
            if (reached != null) _pending.value = jump
        }
    }

    /** Back to where the player was before [jump]: that title, at that place, playing. */
    fun undo(jump: LogbookJump) {
        val u = jump.undo ?: return
        player.playAt(u.serverId, u.itemKey, u.positionSec)
    }

    /** [jump] was shown and answered or dismissed. */
    fun consume(jump: LogbookJump) {
        _pending.compareAndSet(jump, null)
    }

    private fun PlayerUiState.plays(key: String, sec: Double) =
        itemId == key && isPlaying && !isLoading && error == null && abs(positionSec - sec) <= CONFIRM_TOLERANCE_SEC

    companion object {
        /** How long a start may take (details, connection, buffering) before the jump counts as failed. */
        const val CONFIRM_TIMEOUT_MS = 30_000L

        /** The player is "there" this close to the place (it plays on while the state arrives). */
        const val CONFIRM_TOLERANCE_SEC = 15.0
    }
}

/** Hands the app-wide [LogbookJumps] to the app's frame (for [LogbookJumpSnackbar]). */
@HiltViewModel
class LogbookJumpsHolder @Inject constructor(val jumps: LogbookJumps) : ViewModel()

/**
 * "Jumped to 3:12:05" with "Undo" (when something was loaded before) for the newest jump from the log. Renders nothing
 * itself; the snackbar appears in [hostState]'s host.
 */
@Composable
fun LogbookJumpSnackbar(jumps: LogbookJumps, hostState: SnackbarHostState) {
    val jump by jumps.pending.collectAsStateWithLifecycle()
    val current = jump ?: return
    val message = stringResource(R.string.logbook_jumped, formatClock(current.toSec))
    val undoLabel = stringResource(R.string.logbook_undo)
    LaunchedEffect(current) {
        val result = hostState.showSnackbar(
            message, actionLabel = undoLabel.takeIf { current.undo != null }, withDismissAction = true, duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) jumps.undo(current)
        jumps.consume(current)
    }
}
