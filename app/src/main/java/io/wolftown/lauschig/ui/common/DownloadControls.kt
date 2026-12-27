package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.download.DownloadProgress
import io.wolftown.lauschig.ui.detail.rememberNotificationPermissionOnce

/*
 * One rule for a download wherever it is shown: a tap on the progress ring pauses (nothing is lost); cancelling one that
 * has loaded something asks first, like deleting a finished one; one that waits for Wi-Fi says so and offers mobile data.
 */

/** Download state as shown on quick actions (sheet, player); the detail screen keeps its richer [io.wolftown.lauschig.ui.detail.DownloadUi]. */
@Immutable
sealed interface QuickDownload {
    data object None : QuickDownload
    /** [percent] is null while queued; [waitsForWifi]: queued, and only Wi-Fi is missing. */
    data class Active(val percent: Int?, val hasPartialData: Boolean = false, val waitsForWifi: Boolean = false) : QuickDownload
    data object Paused : QuickDownload
    data object Complete : QuickDownload
    data object Failed : QuickDownload
}

fun DownloadProgress?.toQuick(): QuickDownload = when (this?.state) {
    null -> QuickDownload.None
    DownloadState.QUEUED -> QuickDownload.Active(null, bytesDone > 0, waitsForWifi)
    DownloadState.RUNNING -> QuickDownload.Active(if (bytesTotal > 0) (bytesDone * 100 / bytesTotal).toInt().coerceIn(0, 100) else 0, bytesDone > 0)
    DownloadState.PAUSED -> QuickDownload.Paused
    DownloadState.COMPLETE -> QuickDownload.Complete
    DownloadState.FAILED -> QuickDownload.Failed
}

/** Asks before downloaded files go: a finished download, or a started one that is cancelled. */
@Composable
fun DeleteDownloadDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_delete_title)) },
        text = { Text(stringResource(R.string.detail_delete_message)) },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirmDelete")) { Text(stringResource(R.string.detail_delete_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_delete_dismiss)) } },
    )
}

/** What a tap on a waiting download asks: cancel or keep waiting; where only Wi-Fi is missing, also to load over mobile data now. */
@Composable
fun WaitingDownloadDialog(waitsForWifi: Boolean, onMobile: () -> Unit, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val offline = LocalOfflineDimming.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (waitsForWifi) R.string.download_waits_for_wifi else R.string.detail_queued_cancel_title)) },
        text = { Text(stringResource(if (waitsForWifi) R.string.download_waits_for_wifi_message else R.string.detail_queued_cancel_message)) },
        confirmButton = {
            if (waitsForWifi && !offline) {
                TextButton(onClick = onMobile, modifier = Modifier.testTag("downloadOverMobile")) { Text(stringResource(R.string.download_over_mobile_now)) }
            }
            TextButton(onClick = onCancel, modifier = Modifier.testTag("cancelWaiting")) {
                Text(stringResource(if (waitsForWifi) R.string.detail_download_cancel else R.string.detail_queued_cancel_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_queued_cancel_dismiss)) } },
    )
}

/**
 * Download button showing the state: start (online only), progress (a tap pauses), waiting (a tap asks), done (a tap asks
 * to delete), paused/failed (a tap resumes). TalkBack says what the tap does.
 */
@Composable
fun DownloadIconButton(
    state: QuickDownload,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onPause: () -> Unit = {},
    onMobile: () -> Unit = {},
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var askWaiting by rememberSaveable { mutableStateOf(false) }
    val waiting = (state as? QuickDownload.Active)?.takeIf { it.percent == null }
    // The questions belong to the state they were asked in: a download that starts or finishes meanwhile closes them.
    LaunchedEffect(waiting == null) { if (waiting == null) askWaiting = false }
    LaunchedEffect(state == QuickDownload.Complete) { if (state != QuickDownload.Complete) confirmDelete = false }
    val offline = LocalOfflineDimming.current

    @Composable
    fun Button(action: String, onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) =
        IconButton(
            onClick = onClick, enabled = enabled,
            modifier = modifier.semantics { onClick(label = action, action = null) }.testTag("downloadButton"),
            content = content,
        )
    when (state) {
        QuickDownload.None -> Button(stringResource(R.string.detail_download), onDownload, !offline) {
            Icon(Icons.Rounded.Download, stringResource(R.string.detail_download))
        }
        QuickDownload.Paused -> Button(stringResource(R.string.detail_download_resume_action), onDownload, !offline) {
            Icon(Icons.Rounded.Download, stringResource(R.string.detail_download_paused))
        }
        QuickDownload.Failed -> Button(stringResource(R.string.detail_download_retry), onDownload, !offline) {
            Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.detail_download_retry), tint = MaterialTheme.colorScheme.error)
        }
        is QuickDownload.Active -> when {
            state.percent != null -> Button(stringResource(R.string.detail_download_pause_action), onPause) {
                CircularProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.size(24.dp))
                Icon(Icons.Rounded.Downloading, stringResource(R.string.detail_downloading, state.percent), Modifier.size(14.dp))
            }
            state.waitsForWifi -> Button(stringResource(R.string.download_waiting_options), { askWaiting = true }) {
                Icon(Icons.Rounded.Schedule, stringResource(R.string.download_waits_for_wifi))
            }
            else -> Button(stringResource(R.string.detail_download_cancel), { askWaiting = true }) {
                Icon(Icons.Rounded.Downloading, stringResource(R.string.detail_download_queued))
            }
        }
        QuickDownload.Complete -> Button(stringResource(R.string.detail_download_delete), { confirmDelete = true }) {
            Icon(OfflineIcon, stringResource(R.string.cover_offline_available), tint = MaterialTheme.colorScheme.primary)
        }
    }
    if (confirmDelete && state == QuickDownload.Complete) {
        DeleteDownloadDialog(onConfirm = { confirmDelete = false; onDelete() }, onDismiss = { confirmDelete = false })
    }
    if (askWaiting && waiting != null) {
        WaitingDownloadDialog(
            waiting.waitsForWifi,
            onMobile = { askWaiting = false; onMobile() },
            onCancel = { askWaiting = false; onDelete() },
            onDismiss = { askWaiting = false },
        )
    }
}

/** The download's entries in a title's long-press menu ([key]: the playable key); every one but the question closes it ([onDone]). */
@Composable
fun DownloadActionRows(key: String, viewModel: ItemActionsViewModel, onDone: () -> Unit) {
    val download by remember(key) { viewModel.downloadState(key) }.collectAsStateWithLifecycle(QuickDownload.None)
    val askNotifications = rememberNotificationPermissionOnce()
    DownloadActionRowsContent(
        download,
        onDownload = { viewModel.download(key); askNotifications(); onDone() },
        onPause = { viewModel.pauseDownload(key); onDone() },
        onMobile = { viewModel.downloadOverMobile(key); onDone() },
        onDelete = { viewModel.deleteDownload(key); onDone() },
    )
}

@Composable
fun DownloadActionRowsContent(download: QuickDownload, onDownload: () -> Unit, onPause: () -> Unit, onMobile: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val offline = LocalOfflineDimming.current
    when (download) {
        QuickDownload.None, QuickDownload.Paused, QuickDownload.Failed -> if (!offline) {
            val label = if (download == QuickDownload.None) R.string.detail_download else R.string.actions_download_resume
            ActionRow(Icons.Rounded.Download, stringResource(label), onClick = onDownload)
        }
        is QuickDownload.Active -> {
            if (download.waitsForWifi && !offline) ActionRow(Icons.Rounded.SignalCellularAlt, stringResource(R.string.download_over_mobile_now), onClick = onMobile)
            if (download.percent != null) ActionRow(Icons.Rounded.Pause, stringResource(R.string.detail_download_pause_action), onClick = onPause)
            ActionRow(Icons.Rounded.Close, stringResource(R.string.detail_download_cancel)) { if (download.hasPartialData) confirmDelete = true else onDelete() }
        }
        QuickDownload.Complete -> ActionRow(Icons.Rounded.Delete, stringResource(R.string.detail_download_delete)) { confirmDelete = true }
    }
    if (confirmDelete) DeleteDownloadDialog(onConfirm = { confirmDelete = false; onDelete() }, onDismiss = { confirmDelete = false })
}
