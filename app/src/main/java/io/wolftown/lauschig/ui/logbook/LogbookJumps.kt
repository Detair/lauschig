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
import io.wolftown.lauschig.ui.common.formatHms
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Where the player was before a jump from the log: that title at that place. */
@Immutable
data class LogbookUndo(val serverId: String, val itemKey: String, val positionSec: Double)

/** A jump from the log to [toSec]; [undo] is null when nothing was loaded before. [seq] tells two equal jumps apart. */
@Immutable
data class LogbookJump(val seq: Long, val toSec: Double, val undo: LogbookUndo?)

/**
 * Jumps from the listening log, app-wide: plays the title at exactly the entry's place (no rewind), remembers what was
 * loaded before and offers to go back there ([pending], shown by [LogbookJumpSnackbar] in the app's snackbar host, so
 * the offer outlives the sheet or page the jump came from).
 */
@Singleton
class LogbookJumps @Inject constructor(private val player: PlayerController) {
    private val _pending = MutableStateFlow<LogbookJump?>(null)
    val pending: StateFlow<LogbookJump?> = _pending.asStateFlow()
    private var seq = 0L

    /**
     * Plays [itemKey] of [serverId] from [sec]: seeks and plays if it is loaded, else starts it there. [accountId] is the
     * signed-in account, the server of a loaded title that is not a device title.
     */
    fun jump(accountId: String?, serverId: String, itemKey: String, sec: Double) {
        val before = player.state.value
        val undo = before.itemId?.let { loaded ->
            DeviceLibrary.serverFor(accountId, loaded)?.let { LogbookUndo(it, loaded, before.positionSec) }
        }
        if (before.itemId == itemKey) player.seekToAndPlay(sec) else player.play(serverId, itemKey, sec)
        _pending.value = LogbookJump(++seq, sec, undo)
    }

    /** Back to where the player was before [jump]: that title, at that place, playing. */
    fun undo(jump: LogbookJump) {
        val u = jump.undo ?: return
        if (player.state.value.itemId == u.itemKey) player.seekToAndPlay(u.positionSec) else player.play(u.serverId, u.itemKey, u.positionSec)
    }

    /** [jump] was shown and answered or dismissed. */
    fun consume(jump: LogbookJump) {
        _pending.compareAndSet(jump, null)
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
    val message = stringResource(R.string.logbook_jumped, formatHms(current.toSec))
    val undoLabel = stringResource(R.string.logbook_undo)
    LaunchedEffect(current) {
        val result = hostState.showSnackbar(
            message, actionLabel = undoLabel.takeIf { current.undo != null }, withDismissAction = true, duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) jumps.undo(current)
        jumps.consume(current)
    }
}
