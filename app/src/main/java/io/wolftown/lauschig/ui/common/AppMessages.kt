package io.wolftown.lauschig.ui.common

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.diagnostics.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** One short message; with [undo] it offers "Undo". Each is its own, also with the same text (no `data class`). */
class AppMessage(@param:StringRes val text: Int, val undo: (suspend () -> Unit)? = null)

/**
 * The app's short messages ("Added to the queue") and what can be taken back ("Bookmark deleted – Undo"), shown in the
 * app's snackbar by [AppMessageSnackbar]. App-wide, so a message outlives the menu, sheet or page it came from; the
 * newest replaces the one before.
 */
@Singleton
class AppMessages(private val scope: CoroutineScope) {
    @Inject constructor() : this(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private val _current = MutableStateFlow<AppMessage?>(null)
    val current: StateFlow<AppMessage?> = _current.asStateFlow()

    fun show(@StringRes text: Int, undo: (suspend () -> Unit)? = null) {
        _current.value = AppMessage(text, undo)
    }

    /** Takes back what [message] told of; once, wherever it is tapped, and not after a newer message. */
    fun undo(message: AppMessage) {
        val undo = message.undo ?: return
        if (!_current.compareAndSet(message, null)) return
        scope.launch {
            try {
                undo()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AppMessages", "undo failed", e)
            }
        }
    }

    /** [message] was on screen long enough or was dismissed. */
    fun shown(message: AppMessage) {
        _current.compareAndSet(message, null)
    }
}

/** Hands the app-wide [AppMessages] to the composables that show them. */
@HiltViewModel
class AppMessagesHolder @Inject constructor(val messages: AppMessages) : ViewModel()

/**
 * Shows the newest of [messages] in [hostState]'s host; renders nothing itself. A sheet lies in its own window above the
 * app's snackbar, so one that causes messages has a host and one of these of its own; whichever answers first settles it.
 */
@Composable
fun AppMessageSnackbar(messages: AppMessages, hostState: SnackbarHostState) {
    val message by messages.current.collectAsStateWithLifecycle()
    val current = message ?: return
    val text = stringResource(current.text)
    val undoLabel = stringResource(R.string.logbook_undo)
    LaunchedEffect(current) {
        val result = hostState.showSnackbar(
            text,
            actionLabel = undoLabel.takeIf { current.undo != null },
            withDismissAction = current.undo != null,
            duration = if (current.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) messages.undo(current) else messages.shown(current)
    }
}
