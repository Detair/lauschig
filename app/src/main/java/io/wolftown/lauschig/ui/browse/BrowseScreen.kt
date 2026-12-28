package io.wolftown.lauschig.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FilterListOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.external.MissingVolume
import io.wolftown.lauschig.rmab.RmabBrowse
import io.wolftown.lauschig.rmab.RmabStatus
import io.wolftown.lauschig.rmab.label
import io.wolftown.lauschig.rmab.rmabBrowse
import io.wolftown.lauschig.rmab.tileIcon
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.CoverShapes
import io.wolftown.lauschig.ui.common.CoverTile
import io.wolftown.lauschig.ui.common.EmptyState
import io.wolftown.lauschig.ui.common.FilterEmptyState
import io.wolftown.lauschig.ui.common.ItemActionsSheet
import io.wolftown.lauschig.ui.common.ItemActionsViewModel
import io.wolftown.lauschig.ui.common.ItemSummary
import io.wolftown.lauschig.ui.common.KindFilterChips
import io.wolftown.lauschig.ui.common.LoadingState
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.PageHeader
import io.wolftown.lauschig.ui.common.PageTitle
import io.wolftown.lauschig.ui.common.SectionTitle
import io.wolftown.lauschig.ui.common.coverOutline
import io.wolftown.lauschig.ui.common.rememberMenuItem
import io.wolftown.lauschig.ui.detail.Description
import io.wolftown.lauschig.ui.nav.BrowseKind
import io.wolftown.lauschig.ui.theme.Spacing

@Composable
fun BrowseRoute(
    onBack: () -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BrowseViewModel = hiltViewModel(),
    actions: ItemActionsViewModel = hiltViewModel(),
    /** Request button and status of the missing volumes; nothing in a build without ReadMeABook. */
    rmab: RmabBrowse = rmabBrowse(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var menuFor by rememberMenuItem()
    BrowseScreen(
        state, onBack, viewModel::setKinds, onOpenItem, onOpenBrowse, modifier,
        onPlay = actions::play, onMenu = { menuFor = it },
        missingActions = { rmab.actions(it.volume) },
        missingStatuses = rmab.statuses,
        onAnswerMissingVolumes = viewModel::answerMissingVolumes,
    )
    menuFor?.let { ItemActionsSheet(it, onDismiss = { menuFor = null }, onOpenDetails = onOpenItem, viewModel = actions) }
}

/** Header (name, count, author photo/bio), kind filter and the titles; tap opens details, long-press opens the menu (which can play). */
@Composable
fun BrowseScreen(
    state: BrowseUiState,
    onBack: () -> Unit,
    onKinds: (Set<LibraryKind>) -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (itemId: String) -> Unit = {},
    onMenu: (ItemSummary) -> Unit = {},
    /** Slot below the details of a missing volume (the request button). */
    missingActions: @Composable (MissingVolume) -> Unit = {},
    /** ReadMeABook status by ASIN; the missing tile shows a small symbol for it. */
    missingStatuses: Map<String, RmabStatus> = emptyMap(),
    onAnswerMissingVolumes: (allow: Boolean) -> Unit = {},
) {
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) } // the ASIN
    Column(modifier.fillMaxSize()) {
        PageHeader(null, onBack)
        KindFilterChips(state.availableKinds, state.selectedKinds, onKinds, Modifier.padding(bottom = 8.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(120.dp),
            contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, bottom = Spacing.l),
            horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap),
            verticalArrangement = Arrangement.spacedBy(Spacing.tileGap),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") { Header(state) }
            if (state.askMissingVolumes) {
                item(key = "askMissingVolumes", span = { GridItemSpan(maxLineSpan) }, contentType = "ask") {
                    MissingVolumesQuestion(onAnswerMissingVolumes)
                }
            }
            if (state.series.isNotEmpty()) {
                item(key = "series", span = { GridItemSpan(maxLineSpan) }, contentType = "series") {
                    Column {
                        SectionTitle(stringResource(R.string.browse_series_row))
                        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.series.forEach { s ->
                                AssistChip(onClick = { onOpenBrowse(BrowseKind.SERIES, s.name) }, label = { Text(s.name) })
                            }
                        }
                    }
                }
            }
            if (!state.loaded && state.entries.isEmpty()) {
                item(key = "loading", span = { GridItemSpan(maxLineSpan) }, contentType = "loading") { LoadingState() }
            }
            if (state.loaded && state.entries.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    // Empty only because of the kind filter: say so, and offer to reset it.
                    if (state.hiddenByFilter) FilterEmptyState(onReset = { onKinds(emptySet()) }, Modifier.testTag("browseEmpty"))
                    else EmptyState(Icons.Rounded.FilterListOff, stringResource(R.string.browse_empty), Modifier.testTag("browseEmpty"))
                }
            }
            items(state.entries, key = { it.key() }, contentType = { if (it is BrowseEntry.Tile) "tile" else "missing" }) { entry ->
                when (entry) {
                    is BrowseEntry.Tile -> CoverTile(
                        entry.item,
                        onClick = { onOpenItem(entry.item.id) }, onLongClick = { onMenu(entry.item) }, onPlay = { onPlay(entry.item.id) },
                    )
                    is BrowseEntry.Missing -> MissingTile(entry, entry.volume?.let { missingStatuses[it.volume.asin] }, onOpen = { sheetFor = it.volume.asin })
                }
            }
        }
    }
    sheetFor?.let { asin -> state.entries.firstNotNullOfOrNull { e -> (e as? BrowseEntry.Missing)?.volume?.takeIf { it.volume.asin == asin } } }?.let { v -> MissingVolumeSheet(v, onDismiss = { sheetFor = null }) { missingActions(v) } }
}

private fun BrowseEntry.key(): String = when (this) {
    is BrowseEntry.Tile -> item.key
    is BrowseEntry.Missing -> "missing:$sequence"
}

/** Asks once before the first lookup; both answers are equally easy, and the settings can change it later. */
@Composable
private fun MissingVolumesQuestion(onAnswer: (allow: Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag("askMissingVolumes")) {
        Column(Modifier.padding(Spacing.m)) {
            Text(stringResource(R.string.browse_ask_missing_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.browse_ask_missing_text),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
            ) {
                OutlinedButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.browse_ask_missing_no)) }
                OutlinedButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.browse_ask_missing_yes)) }
            }
        }
    }
}

@Composable
private fun Header(state: BrowseUiState) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AuthorImage(state)
            Column {
                PageTitle(state.name, style = MaterialTheme.typography.headlineSmall)
                Text(
                    pluralStringResource(R.plurals.browse_title_count, state.count, state.count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.author?.description?.takeIf { it.isNotBlank() }?.let { Description(it) }
    }
}

/** Only while online (the image needs the server); the initials underneath stay if loading fails. */
@Composable
private fun AuthorImage(state: BrowseUiState) {
    val author = state.author ?: return
    val base = LocalServerBaseUrl.current
    if (author.imagePath == null || base == null) return
    val url = remember(base, author.id) {
        base.newBuilder().addPathSegments("api/authors").addPathSegment(author.id).addPathSegment("image").build().toString()
    }
    val description = stringResource(R.string.browse_author_image, state.name)
    CoverArt(
        url, state.name, Modifier.size(96.dp).testTag("authorImage").semantics { contentDescription = description },
        shape = CircleShape, initialsStyle = MaterialTheme.typography.headlineSmall,
    )
}

/** Greyed stand-in for a volume number the library lacks; with Audible data it shows the cover and opens the details. */
@Composable
private fun MissingTile(entry: BrowseEntry.Missing, status: RmabStatus?, onOpen: (MissingVolume) -> Unit) {
    val volume = entry.volume
    val grey = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val hint = when {
        volume == null -> stringResource(R.string.browse_missing_hint)
        volume.upcoming && volume.volume.releaseDate != null -> stringResource(R.string.missing_releases, formatDate(volume.volume.releaseDate!!))
        else -> stringResource(R.string.missing_not_in_library)
    }
    val description = stringResource(R.string.missing_tile_description, entry.sequence)
    val click = if (volume == null) Modifier else Modifier.clickable(role = Role.Button) { onOpen(volume) }
    Column(Modifier.testTag("missingVolume").then(click).semantics(mergeDescendants = true) { if (volume != null) contentDescription = description }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(CoverShapes.Tile).coverOutline(CoverShapes.Tile, MaterialTheme.colorScheme)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            if (volume == null) {
                Text(stringResource(R.string.browse_missing_volume, entry.sequence), style = MaterialTheme.typography.titleMedium, color = grey)
            } else {
                AsyncImage(
                    model = volume.volume.coverUrl, contentDescription = null, contentScale = ContentScale.Crop,
                    alpha = 0.45f, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    entry.sequence,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
                val icon = status?.tileIcon()
                if (icon != null) {
                    Icon(
                        icon, contentDescription = status.label()?.let { stringResource(it) },
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).testTag("rmabTileStatus")
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(3.dp),
                    )
                }
            }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = grey, modifier = Modifier.padding(top = 6.dp))
    }
}
