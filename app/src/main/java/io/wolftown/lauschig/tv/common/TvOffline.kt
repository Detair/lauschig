package io.wolftown.lauschig.tv.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.wolftown.lauschig.R
import io.wolftown.lauschig.connection.ReconnectState
import io.wolftown.lauschig.ui.common.AnnouncedLine

internal const val TAG_OFFLINE_HINT = "tvOfflineHint"
internal const val TAG_OFFLINE_RETRY = "tvOfflineRetry"
internal const val TAG_OFFLINE_NOTICE = "tvOfflineNotice"

/** What became of "try again": the addresses are being checked, one answered, or none did. Null before it was pressed. */
@Composable
internal fun reconnectText(reconnect: ReconnectState?): String? = when (reconnect) {
    null -> null
    ReconnectState.Running -> stringResource(R.string.connection_reconnecting)
    is ReconnectState.Done -> stringResource(if (reconnect.online) R.string.connection_reconnect_online else R.string.tv_settings_reconnect_offline)
}

/** [reconnectText] on a page that is offline: "Connected." would be from an attempt before the connection went again. */
@Composable
internal fun offlineNotice(reconnect: ReconnectState?): String? = reconnectText(reconnect.takeIf { it != ReconnectState.Done(online = true) })

/** Instead of the first library, as on the phone: fetching it has failed, and "try again". */
@Composable
internal fun TvLibraryLoadFailed(onReload: () -> Unit) = TvMessage(
    stringResource(R.string.library_load_failed), stringResource(R.string.tv_retry),
    hint = stringResource(R.string.library_load_failed_hint), onAction = onReload,
)

/**
 * A page whose cards are there without the server: while it is not [online], a line on top says so, with a button to try
 * again and what became of it. The line does not take the focus, up from the page reaches the button. If the server comes
 * back while the button has the focus, the focus goes on to the page.
 */
@Composable
internal fun TvOfflineHint(online: Boolean, reconnect: ReconnectState?, onRetry: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    val retryHasFocus = remember { Flag() }
    // The line stays until the focus has left it, as down does: into the page, to the element the page remembers.
    var shown by remember { mutableStateOf(!online) }
    LaunchedEffect(online) {
        if (online && retryHasFocus.set) focusManager.moveFocus(FocusDirection.Down)
        shown = !online
    }
    Column(modifier.fillMaxSize()) {
        if (shown) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 8.dp).testTag(TAG_OFFLINE_HINT)) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Read out when it appears: the focus stays on the page.
                    Text(
                        stringResource(R.string.tv_offline_hint), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.onFocusChanged { retryHasFocus.set = it.isFocused }.testTag(TAG_OFFLINE_RETRY),
                    ) { Text(stringResource(R.string.tv_retry)) }
                }
                AnnouncedLine(offlineNotice(reconnect), tag = TAG_OFFLINE_NOTICE, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box(Modifier.weight(1f)) { content() }
    }
}
