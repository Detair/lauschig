package io.wolftown.lauschig.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.work.NetworkType
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.cleanup.FinishedQuestion
import io.wolftown.lauschig.cleanup.FinishedQuestions
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.QueueDao
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.download.DownloadManager
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.ProgressActions
import io.wolftown.lauschig.playback.nextVolume
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Play/download actions for a title outside the detail screen (cover long-press menu, player). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ItemActionsViewModel @Inject constructor(
    accountStore: AccountStore,
    private val downloads: DownloadManager,
    private val player: PlayerController,
    private val progressActions: ProgressActions,
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val queue: QueueDao,
    private val questions: FinishedQuestions,
    private val messages: AppMessages,
) : ViewModel() {
    private val serverId: StateFlow<String?> = accountStore.account.map { it?.serverId }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** A book's title, or an episode's own title. */
    private suspend fun titleOf(serverId: String, key: String): String? {
        val p = PlayableKey.parse(key)
        // No smart cast across modules (PlayableKey lives in :core:model): read it once.
        val episodeId = p.episodeId
        return if (episodeId != null) episodes.get(serverId, p.libraryItemId, episodeId)?.title else items.get(serverId, key)?.title
    }

    /** The server [itemId] lives on: the device library for a local title (no account needed), else the account's. */
    private fun serverOf(itemId: String): Flow<String?> = if (DeviceLibrary.isLocalKey(itemId)) flowOf(DeviceLibrary.SERVER_ID) else serverId

    /** A device title has no download (it is on the device already). */
    fun downloadState(itemId: String?): Flow<QuickDownload> =
        if (itemId == null || DeviceLibrary.isLocalKey(itemId)) flowOf(QuickDownload.None)
        else serverId.flatMapLatest { sid -> if (sid == null) flowOf(null) else downloads.observe(sid, itemId) }.map { it.toQuick() }

    fun play(itemId: String) = withServer(itemId) { player.play(it, itemId) }
    /** From the very start, whatever the saved position; also a title that has just ended. */
    fun playFromStart(itemId: String) = withServer(itemId) { player.playAt(it, itemId, 0.0) }
    /** "Play next": appends the playable key to the device's queue (no duplicates); the queue is the account's, for every key. */
    fun enqueue(itemId: String) = withServer {
        queue.add(it, itemId, System.currentTimeMillis())
        messages.show(R.string.queue_added)
    }
    fun download(itemId: String) = withServer(itemId) { downloads.enqueue(it, itemId) }
    /** Loads a download that waits for Wi-Fi over whatever network there is, now. */
    fun downloadOverMobile(itemId: String) = withServer(itemId) { downloads.enqueue(it, itemId, NetworkType.CONNECTED) }
    /** Keeps what is loaded; resuming goes on from there. */
    fun pauseDownload(itemId: String) = withServer(itemId) { downloads.cancel(it, itemId, deleteFiles = false) }
    /** Cancels a running download or deletes a finished one, including files; progress is kept. */
    fun deleteDownload(itemId: String) = withServer(itemId) { downloads.cancel(it, itemId, deleteFiles = true) }

    /** Listening state for the progress actions (finished / in progress / hidden). */
    fun progressState(itemId: String?): Flow<ProgressEntity?> =
        if (itemId == null) flowOf(null)
        else serverOf(itemId).flatMapLatest { sid -> if (sid == null) flowOf(null) else items.observeProgress(sid, itemId) }

    /** The next volume of the title's series, if there is one in the library. */
    fun nextVolume(itemId: String?): Flow<ItemEntity?> =
        if (itemId == null) flowOf(null)
        else serverOf(itemId).flatMapLatest { sid -> if (sid == null) flowOf(null) else flow { emit(nextVolume(items, sid, itemId)) } }

    /**
     * "Als gehört markieren". A completely downloaded title asks "Download löschen?" ([FinishedQuestions]) – decided from
     * a fresh read, never from what the menu showed; the question is noted before the title becomes finished, so the
     * automatic clean-up waits for the answer.
     */
    fun markFinished(itemId: String) = withServer(itemId) { sid ->
        withContext(NonCancellable) {
            val complete = !DeviceLibrary.isLocal(sid, itemId) && downloads.observe(sid, itemId).first()?.state == DownloadState.COMPLETE
            if (complete) {
                try {
                    questions.ask(FinishedQuestion(sid, itemId), titleOf(sid, itemId))
                } catch (e: java.io.IOException) {
                    // Neither the question nor a keep entry could be stored (a full disk): the title stays unfinished
                    // rather than counting for the automatic clean-up without anybody having answered.
                    io.wolftown.lauschig.diagnostics.Log.w("ItemActions", "not marked finished: the question could not be stored", e)
                    return@withContext
                }
            }
            progressActions.markFinished(sid, itemId)
        }
    }
    fun startOver(itemId: String) = withServer(itemId) { progressActions.startOver(it, itemId) }
    fun markNotFinishedKeepPosition(itemId: String) = withServer(itemId) { progressActions.markNotFinishedKeepPosition(it, itemId) }
    fun hideFromContinue(itemId: String) = withServer(itemId) { progressActions.hideFromContinue(it, itemId) }

    /** Says how it went ([AppMessages]). */
    fun pullFromServer(itemId: String) = withServer(itemId) {
        messages.show(if (progressActions.pullFromServer(it, itemId)) R.string.progress_pull_done else R.string.progress_pull_failed)
    }

    /**
     * Runs a progress action from a menu. After "mark finished" on a downloaded title the question about the download is
     * shown at the top of the app ([io.wolftown.lauschig.cleanup.FinishedQuestions]).
     */
    fun run(entry: ProgressEntry, itemId: String) {
        when (entry) {
            ProgressEntry.MarkFinished -> markFinished(itemId)
            ProgressEntry.MarkNotFinishedKeep -> markNotFinishedKeepPosition(itemId)
            ProgressEntry.StartOver -> startOver(itemId)
            ProgressEntry.HideFromContinue -> hideFromContinue(itemId)
            ProgressEntry.PullFromServer -> pullFromServer(itemId)
        }
    }

    /** The account's server (queue namespace). */
    private fun withServer(block: suspend (String) -> Unit) {
        viewModelScope.launch { block(serverId.filterNotNull().first()) }
    }

    /** The server of [itemId] (see [serverOf]). */
    private fun withServer(itemId: String, block: suspend (String) -> Unit) {
        viewModelScope.launch { block(serverOf(itemId).filterNotNull().first()) }
    }
}

/** Long-press menu of a cover: details, play, download / remove download, progress. */
@Composable
fun ItemActionsSheet(
    item: ItemSummary,
    onDismiss: () -> Unit,
    onOpenDetails: (itemId: String) -> Unit,
    viewModel: ItemActionsViewModel = hiltViewModel(),
) {
    val progress by remember(item.id) { viewModel.progressState(item.id) }.collectAsStateWithLifecycle(null)
    val offline = LocalOfflineDimming.current
    val local = DeviceLibrary.isLocalKey(item.id)
    ScrollingSheet(item.title, onDismiss, Modifier.testTag("itemActions")) {
        ActionRow(Icons.Rounded.Info, stringResource(R.string.actions_details)) { onDismiss(); onOpenDetails(item.id) }
        if (item.isDownloaded || !offline) {
            ActionRow(Icons.Rounded.PlayArrow, stringResource(R.string.player_play)) { onDismiss(); viewModel.play(item.id) }
        }
        ActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.queue_add)) { viewModel.enqueue(item.id); onDismiss() }
        if (!local) DownloadActionRows(item.id, viewModel, onDone = onDismiss)
        progressEntries(progress, offline, local).forEach { entry ->
            ActionRow(entry.icon, stringResource(entry.label(progress))) { viewModel.run(entry, item.id); onDismiss() }
        }
    }
}

/**
 * Long-press menu of a podcast episode ([key]: its playable key), on the podcast's page and in a collection. It opens
 * offline too: only what needs the server is missing then.
 */
@Composable
fun EpisodeActionsSheet(key: String, title: String, viewModel: ItemActionsViewModel, onDismiss: () -> Unit) {
    val progress by remember(key) { viewModel.progressState(key) }.collectAsStateWithLifecycle(null)
    val offline = LocalOfflineDimming.current
    ScrollingSheet(title, onDismiss, Modifier.testTag("episodeActions")) {
        ActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.queue_add)) { viewModel.enqueue(key); onDismiss() }
        DownloadActionRows(key, viewModel, onDone = onDismiss)
        progressEntries(progress, offline).forEach { entry ->
            ActionRow(entry.icon, stringResource(entry.label(progress))) { viewModel.run(entry, key); onDismiss() }
        }
    }
}

/** Progress actions, shown in the long-press menu, the detail screen and the player menu. */
enum class ProgressEntry(val icon: ImageVector) {
    MarkFinished(Icons.Rounded.DoneAll),
    MarkNotFinishedKeep(Icons.Rounded.RemoveDone),
    StartOver(Icons.Rounded.Replay),
    HideFromContinue(Icons.Rounded.VisibilityOff),
    PullFromServer(Icons.Rounded.CloudDownload);

    @StringRes
    fun label(p: ProgressEntity?): Int = when (this) {
        MarkFinished -> R.string.progress_mark_finished
        MarkNotFinishedKeep -> R.string.progress_mark_unfinished_keep
        // Next to "keep position" this one is plainly "start over"; alone it is the only way back from finished.
        StartOver -> if (p?.isFinished == true && !canKeepPosition(p)) R.string.progress_mark_unfinished else R.string.progress_start_over
        HideFromContinue -> R.string.progress_hide
        PullFromServer -> R.string.progress_pull
    }
}

/**
 * A finished title whose saved position lies inside it can be unmarked without losing the position. Within the
 * last 5 s ABS marks it finished again, so there it would mean nothing.
 */
fun canKeepPosition(p: ProgressEntity?): Boolean =
    p != null && p.isFinished && p.currentTimeSec > 0 && (p.durationSec <= 0 || p.currentTimeSec < p.durationSec - KEEP_POSITION_END_SEC)

private const val KEEP_POSITION_END_SEC = 5.0

/** Which progress actions make sense for this state; [local]: a device title (no server to fetch from). */
fun progressEntries(p: ProgressEntity?, offline: Boolean, local: Boolean = false): List<ProgressEntry> = buildList {
    val finished = p?.isFinished == true
    val started = (p?.currentTimeSec ?: 0.0) > 0
    if (!finished) add(ProgressEntry.MarkFinished)
    if (canKeepPosition(p)) add(ProgressEntry.MarkNotFinishedKeep)
    if (finished || started) add(ProgressEntry.StartOver)
    if (!finished && started && p?.hideFromContinue != true) add(ProgressEntry.HideFromContinue)
    if (!offline && !local) add(ProgressEntry.PullFromServer)
}

/**
 * "Download löschen?" after "Als gehört markieren" (hosted at the top of the app). With the automatic clean-up on,
 * "Behalten" – and dismissing – keeps the title from it.
 */
@Composable
fun FinishedQuestionDialog(autoDeleting: Boolean, title: String?, onDelete: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        // The title is named: several questions in a row each say which download they mean. A long one is cut short.
        title = {
            Text(
                if (title.isNullOrBlank()) stringResource(R.string.progress_delete_after_finish_title)
                else stringResource(R.string.progress_delete_after_finish_title_named, title),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("finishedQuestionTitle"),
            )
        },
        text = {
            Text(stringResource(if (autoDeleting) R.string.progress_delete_after_finish_auto_message else R.string.progress_delete_after_finish_message))
        },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.testTag("finishedDelete")) { Text(stringResource(R.string.detail_delete_confirm)) }
        },
        dismissButton = { TextButton(onClick = onKeep, modifier = Modifier.testTag("finishedKeep")) { Text(stringResource(R.string.detail_delete_dismiss)) } },
    )
}

@Composable
fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}
