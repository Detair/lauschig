package io.wolftown.lauschig.tv.browse

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.wolftown.lauschig.R
import io.wolftown.lauschig.tv.TvDimens
import io.wolftown.lauschig.tv.common.Flag
import io.wolftown.lauschig.tv.common.TvMessage
import io.wolftown.lauschig.tv.common.offlineNotice
import io.wolftown.lauschig.connection.ReconnectState
import io.wolftown.lauschig.ui.AppViewModel
import io.wolftown.lauschig.ui.common.AnnouncedLine
import io.wolftown.lauschig.ui.common.PositionJumpViewModel
import io.wolftown.lauschig.ui.common.undoPositionJump
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import io.wolftown.lauschig.tv.common.requestFocusWhenPlaced
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.LocalOfflineDimming
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.coverModel
import io.wolftown.lauschig.ui.detail.formatClock
import io.wolftown.lauschig.ui.connection.ConnectionStatusViewModel
import io.wolftown.lauschig.ui.detail.ChapterRow
import io.wolftown.lauschig.ui.detail.ItemDetailUiState
import io.wolftown.lauschig.ui.detail.ItemDetailViewModel
import io.wolftown.lauschig.ui.detail.PrimaryAction
import io.wolftown.lauschig.ui.extras.listenedText
import io.wolftown.lauschig.ui.podcast.ItemKindViewModel
import kotlinx.coroutines.launch

internal const val TAG_PRIMARY = "tvItemPrimary"
internal const val TAG_FROM_START = "tvItemFromStart"
internal const val TAG_CHAPTERS = "tvItemChapters"
internal const val TAG_SERIES_LINE = "tvItemSeries"
internal const val TAG_DESCRIPTION = "tvItemDescription"
internal const val TAG_OFFLINE = "tvItemOffline"
internal const val TAG_ITEM_RETRY = "tvItemRetry"
internal const val TAG_RETRY_NOTICE = "tvItemRetryNotice"
internal const val TAG_JUMP_BACK = "tvItemJumpBack"
internal const val TAG_CHAPTER_LIST = "tvItemChapterList"
/** A chapter of the list is tagged with this plus its index. */
internal const val TAG_CHAPTER = "tvItemChapter:"

/**
 * A title ([io.wolftown.lauschig.ui.nav.ItemDetail]): the phone's view models, as they are. Every way to start playing goes
 * on to the player with [onPlay].
 */
@Composable
fun TvItemRoute(
    onPlay: () -> Unit,
    onOpenSeries: (String) -> Unit,
    viewModel: ItemDetailViewModel = hiltViewModel(),
    kind: ItemKindViewModel = hiltViewModel(),
    connection: ConnectionStatusViewModel = hiltViewModel(),
    app: AppViewModel = hiltViewModel(),
    jumps: PositionJumpViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isPodcast by kind.isPodcast.collectAsStateWithLifecycle()
    // Not known yet: neither the book's page nor the podcast's hint, which could not take it back.
    val podcast = isPodcast ?: return TvMessage(stringResource(R.string.tv_loading))
    val status by connection.state.collectAsStateWithLifecycle()
    val pendingJumps by app.jumpBus.pending.collectAsStateWithLifecycle()
    val serverId by app.serverId.collectAsStateWithLifecycle()
    val jump = pendingJumps.firstOrNull { it.itemId == state.itemId }
    // Playing on, from wherever, answers the question about the other device as well.
    val once = rememberPlayOnce {
        app.jumpBus.consume(state.itemId)
        onPlay()
    }
    TvItemScreen(
        state = state,
        isPodcast = podcast,
        onPrimary = { once { viewModel.onPrimary() } },
        onFromStart = { once { viewModel.playFromStart() } },
        onChapter = { once { viewModel.onChapter(it) } },
        onOpenSeries = onOpenSeries,
        onRetry = connection::reconnect,
        reconnect = status.reconnect,
        jumpedFromSec = jump?.fromSec,
        onJumpBack = {
            if (jump != null) {
                undoPositionJump(jump, app.player, app.player.state.value, serverId, jumps::goBack)
                app.jumpBus.consume(jump.itemId)
            }
        },
    )
}

/**
 * Starts playing at most once until the page shows again: a second OK while the page is still on its way to the player
 * would otherwise start the title twice. [onPlay] follows the start.
 */
@Composable
internal fun rememberPlayOnce(onPlay: () -> Unit): (start: () -> Unit) -> Unit {
    val started = remember { Flag() }
    val currentOnPlay by rememberUpdatedState(onPlay)
    // Back from the player, the page can start again.
    LifecycleResumeEffect(Unit) {
        started.set = false
        onPauseOrDispose {}
    }
    return remember {
        { start ->
            if (!started.set) {
                started.set = true
                start()
                currentOnPlay()
            }
        }
    }
}

/**
 * A title (TV spec: "Titel"): the cover on the left; on the right title, author and narrator, the series (OK opens it),
 * the length, the buttons and the description. The focus starts on the main button, and coming back from another page it is
 * where it was. The TV keeps nothing for offline, so
 * without the server ([online] false) the buttons are off and a hint says why, with a way to try again; a title the player
 * already holds plays on. A position another device moved ([jumpedFromSec]: where this one was) is said, with the way back,
 * as the phone does. A podcast shows only a hint: podcasts are not on the TV yet (TV spec E6).
 */
@Composable
fun TvItemScreen(
    state: ItemDetailUiState,
    isPodcast: Boolean,
    onPrimary: () -> Unit,
    onFromStart: () -> Unit,
    onChapter: (Int) -> Unit,
    onOpenSeries: (String) -> Unit,
    online: Boolean = !LocalOfflineDimming.current,
    onRetry: () -> Unit = {},
    /** What became of [onRetry]. */
    reconnect: ReconnectState? = null,
    jumpedFromSec: Double? = null,
    onJumpBack: () -> Unit = {},
) {
    when {
        isPodcast -> TvMessage(stringResource(R.string.tv_item_podcast))
        state.opening -> TvMessage(stringResource(R.string.tv_loading))
        !state.found -> TvMessage(stringResource(R.string.detail_not_found))
        else -> ItemContent(state, online, playable = online || state.playableOffline, onPrimary, onFromStart, onChapter, onOpenSeries, onRetry, reconnect, jumpedFromSec, onJumpBack)
    }
}

@Composable
private fun ItemContent(
    state: ItemDetailUiState,
    online: Boolean,
    playable: Boolean,
    onPrimary: () -> Unit,
    onFromStart: () -> Unit,
    onChapter: (Int) -> Unit,
    onOpenSeries: (String) -> Unit,
    onRetry: () -> Unit,
    reconnect: ReconnectState?,
    jumpedFromSec: Double?,
    onJumpBack: () -> Unit,
) {
    val primary = remember { FocusRequester() }
    val chaptersButton = remember { FocusRequester() }
    val retry = remember { FocusRequester() }
    val others = remember { listOf(TAG_FROM_START, TAG_SERIES_LINE, TAG_DESCRIPTION).associateWith { FocusRequester() } }
    // Where the person was, by its tag, for the way back from another page. Noted with the keys, not with the focus: while this
    // page fades out and the next one is still loading, Compose hands the focus to the first element it finds, the series
    // line, where nobody went.
    var focused by rememberSaveable { mutableStateOf<String?>(null) }
    val current = remember { mutableStateOf<String?>(null) }
    fun Modifier.stop(tag: String, requester: FocusRequester) =
        focusRequester(requester).onFocusChanged { if (it.isFocused) current.value = tag }.testTag(tag)
    var chaptersOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val before = if (focused == TAG_CHAPTERS) chaptersButton else others[focused]
        if (before != null && before.requestFocusWhenPlaced()) return@LaunchedEffect
        // Offline the only thing to do is to try again, so that is where the focus starts then.
        (if (playable) primary else retry).requestFocus()
    }
    // "Try again" (the server came back) or the way back to the old position goes while it has the focus: on to the main
    // button, not into nothing. Decided while composing, before the button leaves: afterwards the focus is already gone.
    val retryHasFocus = remember { Flag() }
    val jumpHasFocus = remember { Flag() }
    val toPrimary = remember { Flag() }
    if ((online && retryHasFocus.take()) || (jumpedFromSec == null && jumpHasFocus.take())) toPrimary.set = true
    LaunchedEffect(online, jumpedFromSec) { if (toPrimary.take()) primary.requestFocusWhenPlaced() }
    BackHandler(enabled = chaptersOpen) { chaptersOpen = false }
    val closed = remember { Flag() }
    LaunchedEffect(chaptersOpen) {
        if (!chaptersOpen && closed.set) chaptersButton.requestFocusWhenPlaced()
        closed.set = chaptersOpen
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown) current.value?.let { focused = it }
            false
        },
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = TvDimens.overscanHorizontal, vertical = TvDimens.overscanVertical),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            CoverArt(
                coverModel(LocalServerBaseUrl.current, state.itemId, state.coverPath, state.coverVersion), state.title,
                Modifier.width(COVER_SIZE).aspectRatio(1f).clearAndSetSemantics {}, shape = RoundedCornerShape(12.dp),
            )
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(state.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                state.subtitle?.let { Secondary(it) }
                state.author?.let { Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                state.narrator?.let { Secondary(stringResource(R.string.detail_quick_narrator, it)) }
                state.durationSec.takeIf { it > 0 }?.let { Secondary(stringResource(R.string.detail_quick_length, listenedText(it))) }
                SeriesLine(state, onOpenSeries, Modifier.stop(TAG_SERIES_LINE, others.getValue(TAG_SERIES_LINE)))
                // Room between the buttons for the focused one to grow.
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    ActionButton(primaryLabel(state.primary), Icons.Rounded.PlayArrow, playable, onPrimary, Modifier.stop(TAG_PRIMARY, primary), filled = true)
                    // Only with progress: without any, the main button already starts at the beginning.
                    if (state.primary != PrimaryAction.Play) {
                        ActionButton(stringResource(R.string.tv_item_from_start), Icons.Rounded.Replay, playable, onFromStart, Modifier.stop(TAG_FROM_START, others.getValue(TAG_FROM_START)))
                    }
                    if (state.chapters.isNotEmpty()) {
                        ActionButton(
                            stringResource(R.string.detail_chapters), Icons.AutoMirrored.Rounded.List, playable, { chaptersOpen = true },
                            Modifier.stop(TAG_CHAPTERS, chaptersButton),
                        )
                    }
                }
                if (jumpedFromSec != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        // Read out when it appears, as the phone's message is.
                        Text(
                            stringResource(R.string.tv_position_jump), style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        OutlinedButton(
                            onClick = onJumpBack,
                            modifier = Modifier.onFocusChanged { jumpHasFocus.set = it.isFocused }.testTag(TAG_JUMP_BACK),
                        ) { Text(stringResource(R.string.tv_position_jump_back, formatClock(jumpedFromSec))) }
                    }
                }
                // Also for a title the player still holds: it plays on, but only as far as it is loaded.
                if (!online) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            stringResource(if (playable) R.string.tv_item_offline_loaded else R.string.tv_item_offline), style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false).testTag(TAG_OFFLINE),
                        )
                        OutlinedButton(
                            onClick = onRetry,
                            modifier = Modifier.focusRequester(retry).onFocusChanged { retryHasFocus.set = it.isFocused }.testTag(TAG_ITEM_RETRY),
                        ) { Text(stringResource(R.string.tv_retry)) }
                    }
                    AnnouncedLine(
                        offlineNotice(reconnect), tag = TAG_RETRY_NOTICE,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.description?.let { Description(it, up = primary, Modifier.weight(1f).padding(top = 12.dp).stop(TAG_DESCRIPTION, others.getValue(TAG_DESCRIPTION))) }
            }
        }
        if (chaptersOpen) {
            ChapterPanel(
                state.chapters,
                onChapter = { index ->
                    // Coming back from the player, the page shows without the list.
                    chaptersOpen = false
                    onChapter(index)
                },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

private val COVER_SIZE = 300.dp

@Composable
private fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun primaryLabel(p: PrimaryAction): String = when (p) {
    PrimaryAction.Play -> stringResource(R.string.detail_play)
    is PrimaryAction.Continue ->
        if (p.chapterNumber != null) stringResource(R.string.detail_continue_chapter, p.chapterNumber) else stringResource(R.string.detail_continue)
    PrimaryAction.ListenAgain -> stringResource(R.string.detail_listen_again)
}

@Composable
private fun ActionButton(text: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, filled: Boolean = false) {
    val content: @Composable () -> Unit = {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
    // Focusable also while it is off: the person sees it is there, and the hint below says why it is off.
    // The main button in the accent colour: the one to press, seen at a glance from the sofa.
    if (filled) {
        val scheme = MaterialTheme.colorScheme
        Button(
            onClick = onClick, enabled = enabled, modifier = modifier,
            colors = ButtonDefaults.colors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
        ) { content() }
    }
    else OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { content() }
}

/** "Series: name · Book 3"; OK opens the series. A device title's series leads nowhere, as on the phone. */
@Composable
private fun SeriesLine(state: ItemDetailUiState, onOpenSeries: (String) -> Unit, modifier: Modifier) {
    val name = state.seriesName ?: return
    val label = state.seriesSequence?.let { stringResource(R.string.detail_series_band, name, it) } ?: name
    val text = stringResource(R.string.detail_series_line, label)
    val scheme = MaterialTheme.colorScheme
    val row: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!state.isLocal) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
    if (state.isLocal) {
        Box(Modifier.testTag(TAG_SERIES_LINE)) { row() }
        return
    }
    Surface(
        onClick = { onOpenSeries(name) },
        modifier = modifier.semantics { contentDescription = text },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = scheme.primary,
            focusedContainerColor = scheme.primary, focusedContentColor = scheme.onPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { row() }
}

/**
 * The description. A long one takes the focus below the buttons, and then up and down roll it; at its top, up goes back to
 * the main button. A short one that fits is no stop for the focus.
 */
@Composable
private fun Description(text: String, up: FocusRequester, modifier: Modifier) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val frame = if (focused) MaterialTheme.colorScheme.onSurface else Color.Transparent
    val label = stringResource(R.string.tv_item_description)
    Box(
        modifier
            .fillMaxWidth()
            .border(BorderStroke(2.dp, frame), RoundedCornerShape(8.dp))
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val step = scroll.viewportSize * 0.75f
                when {
                    event.key == Key.DirectionDown && scroll.canScrollForward -> { scope.launch { scroll.animateScrollBy(step) }; true }
                    event.key == Key.DirectionUp && scroll.canScrollBackward -> { scope.launch { scroll.animateScrollBy(-step) }; true }
                    else -> false
                }
            }
            .focusProperties {
                canFocus = scroll.maxValue > 0
                this.up = up
            }
            .semantics { contentDescription = label }
            .focusable(interactionSource = interaction),
    ) {
        Text(
            text, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll, enabled = false).padding(12.dp),
        )
    }
}

/**
 * The chapters as a list on the right (TV spec: a side panel instead of the phone's sheet). It opens on the current chapter;
 * OK on one plays it; Back closes the list (the page's handler). The focus stays inside while it is open. The title page and
 * the player share it.
 */
@Composable
internal fun ChapterPanel(chapters: List<ChapterRow>, onChapter: (Int) -> Unit, modifier: Modifier) {
    val current = chapters.indexOfFirst { it.isCurrent }.coerceAtLeast(0)
    val target = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) {
        list.scrollToItem(current)
        target.requestFocusWhenPlaced()
    }
    Surface(
        modifier.fillMaxHeight().width(PANEL_WIDTH),
        shape = RectangleShape,
        colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(start = 24.dp, end = TvDimens.overscanHorizontal, top = TvDimens.overscanVertical, bottom = TvDimens.overscanVertical)) {
            Text(stringResource(R.string.detail_chapters), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
            LazyColumn(
                Modifier
                    .testTag(TAG_CHAPTER_LIST)
                    .focusProperties { onExit = { cancelFocusChange() } }
                    .focusGroup(),
                state = list,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(chapters, key = { _, c -> c.index }) { i, chapter ->
                    ListItem(
                        selected = chapter.isCurrent,
                        onClick = { onChapter(chapter.index) },
                        headlineContent = { Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Text(formatClock(chapter.durationSec), style = MaterialTheme.typography.bodySmall) },
                        modifier = Modifier
                            .then(if (i == current) Modifier.focusRequester(target) else Modifier)
                            .testTag(TAG_CHAPTER + chapter.index),
                    )
                }
            }
        }
    }
}

internal val PANEL_WIDTH = 440.dp
