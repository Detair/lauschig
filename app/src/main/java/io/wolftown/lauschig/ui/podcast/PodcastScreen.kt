package io.wolftown.lauschig.ui.podcast

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.DownloadIconButton
import io.wolftown.lauschig.ui.common.EmptyState
import io.wolftown.lauschig.ui.common.EpisodeActionsSheet
import io.wolftown.lauschig.ui.common.ItemActionsViewModel
import io.wolftown.lauschig.ui.common.LoadFailedHint
import io.wolftown.lauschig.ui.common.LoadingState
import io.wolftown.lauschig.ui.common.LocalOfflineDimming
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.PageHeader
import io.wolftown.lauschig.ui.common.PageTitle
import io.wolftown.lauschig.ui.common.QuickDownload
import io.wolftown.lauschig.ui.common.UNAVAILABLE_ALPHA
import io.wolftown.lauschig.ui.common.coverModel
import io.wolftown.lauschig.ui.common.episodeClicks
import io.wolftown.lauschig.ui.detail.Description
import io.wolftown.lauschig.ui.detail.formatClock
import io.wolftown.lauschig.ui.detail.rememberNotificationPermissionOnce
import java.text.DateFormat
import java.util.Date

@Composable
fun PodcastRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PodcastViewModel = hiltViewModel(),
    actions: ItemActionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val askNotifications = rememberNotificationPermissionOnce()
    // The episode's key and title: an open menu survives a rotation.
    var menuFor by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    PodcastScreen(state, onBack, viewModel::setFilter, modifier, onRetry = viewModel::retry) { episode ->
        // Complete comes from the state (no flicker, one source); the per-row flow only adds queued/running/paused/failed.
        val live by remember(episode.key) { actions.downloadState(episode.key) }.collectAsStateWithLifecycle(QuickDownload.None)
        EpisodeRow(
            episode, if (episode.downloaded) QuickDownload.Complete else live,
            onPlay = { viewModel.play(episode.key) },
            onDownload = { actions.download(episode.key); askNotifications() },
            onDeleteDownload = { actions.deleteDownload(episode.key) },
            onLongClick = { menuFor = episode.key to episode.title },
            onPauseDownload = { actions.pauseDownload(episode.key) },
            onDownloadOverMobile = { actions.downloadOverMobile(episode.key) },
        )
    }
    menuFor?.let { (key, title) -> EpisodeActionsSheet(key, title, actions, onDismiss = { menuFor = null }) }
}

/** Header, filter chips and the episode list; [episodeRow] renders one row (the route wires it to the actions). */
@Composable
fun PodcastScreen(
    state: PodcastUiState,
    onBack: () -> Unit,
    onFilter: (EpisodeFilter) -> Unit,
    modifier: Modifier = Modifier,
    /** Fetches the episodes again after a failure. */
    onRetry: () -> Unit = {},
    episodeRow: @Composable LazyItemScope.(EpisodeUi) -> Unit,
) {
    val settledOffline = LocalOfflineDimming.current
    LazyColumn(modifier.fillMaxSize().testTag("podcastScreen")) {
        item("back") {
            PageHeader(null, onBack)
        }
        if (state.opening) {
            item("loading") { LoadingState() }
            return@LazyColumn
        }
        if (!state.found) {
            item("missing") { Text(stringResource(R.string.podcast_not_found), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
            return@LazyColumn
        }
        item("header") { Header(state) }
        item("filters") { FilterRow(state.filter, onFilter) }
        if (state.incomplete && settledOffline) {
            item("offline-hint") {
                Text(
                    stringResource(R.string.podcast_more_when_online),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("moreWhenOnline"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val failed = state.loadFailed && !settledOffline
        if (failed) item("failed") { LoadFailedHint(stringResource(R.string.podcast_load_failed), onRetry) }
        if (state.episodes.isEmpty() && state.loading && !settledOffline) item("episodes-loading") { LoadingState() }
        // "No episodes" only when that is known: not while they are still to come. What is downloaded is always known.
        val toCome = state.loading || failed || (state.incomplete && settledOffline)
        if (state.episodes.isEmpty() && (!toCome || state.filter == EpisodeFilter.DOWNLOADED)) {
            item("empty") { EmptyState(Icons.Rounded.Podcasts, stringResource(R.string.podcast_no_episodes)) }
        }
        items(state.episodes, key = EpisodeUi::key, contentType = { "episode" }) { episodeRow(it) }
    }
}

@Composable
private fun Header(state: PodcastUiState) {
    val model = coverModel(LocalServerBaseUrl.current, state.itemId, state.coverPath, state.coverVersion)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CoverArt(model, state.title, Modifier.widthIn(max = 220.dp).fillMaxWidth().aspectRatio(1f).testTag("cover"), initialsStyle = MaterialTheme.typography.headlineLarge)
        PageTitle(state.title, Modifier.fillMaxWidth().padding(top = 16.dp), MaterialTheme.typography.headlineSmall)
        state.author?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
        }
        Text(
            pluralStringResource(R.plurals.podcast_episode_count, state.episodeCount, state.episodeCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("episodeCount"),
        )
        state.description?.let { Description(it) }
    }
}

@Composable
private fun FilterRow(current: EpisodeFilter, onFilter: (EpisodeFilter) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EpisodeFilter.entries.forEach { f ->
            val label = when (f) {
                EpisodeFilter.ALL -> R.string.podcast_filter_all
                EpisodeFilter.UNPLAYED -> R.string.podcast_filter_unplayed
                EpisodeFilter.DOWNLOADED -> R.string.podcast_filter_downloaded
            }
            FilterChip(selected = f == current, onClick = { onFilter(f) }, label = { Text(stringResource(label)) }, modifier = Modifier.testTag("filter:$f"))
        }
    }
}

/**
 * One episode: date, title, duration (or time left), progress bar and "heard" tick, play and download buttons.
 * Tap or the play button plays, long-press opens the menu. Offline and not on the device it is dimmed and does not play,
 * but its menu still opens (queue, mark as heard).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRow(
    episode: EpisodeUi,
    download: QuickDownload,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onPauseDownload: () -> Unit = {},
    onDownloadOverMobile: () -> Unit = {},
) {
    val unavailable = LocalOfflineDimming.current && download != QuickDownload.Complete
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val meta = buildList {
        if (episode.publishedAt > 0) add(dateFormat.format(Date(episode.publishedAt)))
        when {
            episode.remainingSec != null -> add(stringResource(R.string.podcast_episode_left, formatClock(episode.remainingSec)))
            episode.durationSec > 0 -> add(formatClock(episode.durationSec))
        }
    }.joinToString(" · ")
    val playLabel = stringResource(R.string.cover_play, episode.title)
    Column(
        modifier
            .fillMaxWidth()
            .episodeClicks(unavailable, onPlay, onLongClick)
            .testTag("episode:${episode.key}"),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).alpha(if (unavailable) UNAVAILABLE_ALPHA else 1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (episode.finished) {
                        val heard = stringResource(R.string.podcast_episode_heard)
                        Icon(
                            Icons.Rounded.CheckCircle, null,
                            Modifier.padding(end = 6.dp).size(16.dp).semantics { contentDescription = heard }.testTag("episodeHeard"),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        episode.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (episode.finished) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!unavailable) {
                IconButton(onClick = onPlay, modifier = Modifier.testTag("episodePlay")) { Icon(Icons.Rounded.PlayArrow, playLabel) }
            }
            DownloadIconButton(download, onDownload, onDeleteDownload, onPause = onPauseDownload, onMobile = onDownloadOverMobile)
        }
        if (episode.progress > 0f) {
            LinearProgressIndicator(progress = { episode.progress }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("episodeProgress"))
        } else {
            Spacer(Modifier.size(4.dp))
        }
    }
}
