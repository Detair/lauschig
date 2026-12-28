package io.wolftown.lauschig.ui.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.CoverShapes
import io.wolftown.lauschig.ui.common.CoverTile
import io.wolftown.lauschig.ui.common.EmptyState
import io.wolftown.lauschig.ui.common.FacetChips
import io.wolftown.lauschig.ui.common.FilterEmptyState
import io.wolftown.lauschig.ui.common.ItemActionsSheet
import io.wolftown.lauschig.ui.common.ItemActionsViewModel
import io.wolftown.lauschig.ui.common.ItemSummary
import io.wolftown.lauschig.ui.common.KindFilterChips
import io.wolftown.lauschig.ui.common.LibraryLoadFailed
import io.wolftown.lauschig.ui.common.LibraryRefreshViewModel
import io.wolftown.lauschig.ui.common.LoadingState
import io.wolftown.lauschig.ui.common.LocalOfflineDimming
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.PullToRefreshPage
import io.wolftown.lauschig.ui.common.SectionTitle
import io.wolftown.lauschig.ui.common.StatePage
import io.wolftown.lauschig.ui.common.coverModel
import io.wolftown.lauschig.ui.common.full
import io.wolftown.lauschig.ui.common.header
import io.wolftown.lauschig.ui.common.rememberMenuItem
import io.wolftown.lauschig.ui.nav.BrowseKind
import io.wolftown.lauschig.ui.theme.Spacing

@Composable
fun DiscoverRoute(
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DiscoverViewModel = hiltViewModel(),
    actions: ItemActionsViewModel = hiltViewModel(),
    library: LibraryRefreshViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refreshing by library.refreshing.collectAsStateWithLifecycle()
    val firstLoad by library.firstLoad.collectAsStateWithLifecycle()
    val firstLoadFailed by library.firstLoadFailed.collectAsStateWithLifecycle()
    var menuFor by rememberMenuItem()
    DiscoverScreen(
        state, viewModel::setKinds, viewModel::setSort, onOpenItem, onOpenBrowse,
        modifier = modifier, onPlay = actions::play, onMenu = { menuFor = it }, onRefresh = library::refreshLibrary,
        refreshing = refreshing, firstLoad = firstLoad && !LocalOfflineDimming.current, firstLoadFailed = firstLoadFailed,
    )
    menuFor?.let { ItemActionsSheet(it, onDismiss = { menuFor = null }, onOpenDetails = onOpenItem, viewModel = actions) }
}

/** Kind filter, then the rows (recent, series, genres, tags, authors) and the sortable grid of all titles. */
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    onKinds: (Set<LibraryKind>) -> Unit,
    onSort: (DiscoverSort) -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (itemId: String) -> Unit = {},
    onMenu: (ItemSummary) -> Unit = {},
    onRefresh: () -> Unit = {},
    /** A refresh started from here is running (the button shows it and does not start another). */
    refreshing: Boolean = false,
    /** The library is being fetched for the first time: an empty page says that it is on its way. */
    firstLoad: Boolean = false,
    /** Fetching it for the first time has failed: the page says so instead, with "try again". */
    firstLoadFailed: Boolean = false,
) = PullToRefreshPage(refreshing, onRefresh, modifier.fillMaxSize(), loading = state.loading || (state.nothing && firstLoad && !state.hiddenByFilter)) {
    var genresExpanded by rememberSaveable { mutableStateOf(false) }
    var tagsExpanded by rememberSaveable { mutableStateOf(false) }
    val nothing = state.nothing
    // On its way: in the middle of the page, as in the library.
    if (state.loading || (nothing && (firstLoad || firstLoadFailed) && !state.hiddenByFilter)) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.gutter).padding(top = Spacing.s)) {
            KindFilterChips(state.availableKinds, state.selectedKinds, onKinds, Modifier.padding(horizontal = 0.dp))
            StatePage(Modifier.weight(1f)) { padding ->
                if (!state.loading && firstLoadFailed) LibraryLoadFailed(onRefresh, padding)
                else LoadingState(verticalPadding = padding, text = if (state.loading) null else stringResource(R.string.library_first_load))
            }
        }
        return@PullToRefreshPage
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(120.dp),
        contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.s, bottom = Spacing.l),
        horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap),
        verticalArrangement = Arrangement.spacedBy(Spacing.tileGap),
        modifier = Modifier.fillMaxSize(),
    ) {
        full("kinds") { KindFilterChips(state.availableKinds, state.selectedKinds, onKinds, Modifier.padding(horizontal = 0.dp)) }
        if (nothing && state.hiddenByFilter) {
            full("empty") { FilterEmptyState(onReset = { onKinds(emptySet()) }, Modifier.testTag("discoverEmpty")) }
        } else if (nothing) {
            full("empty") {
                EmptyState(
                    Icons.Rounded.Explore, stringResource(R.string.discover_empty), Modifier.testTag("discoverEmpty"),
                    supporting = stringResource(R.string.discover_empty_hint),
                    action = {
                        FilledTonalButton(onClick = onRefresh, enabled = !refreshing, modifier = Modifier.testTag("refreshLibrary")) {
                            if (refreshing) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(stringResource(R.string.library_refreshing), Modifier.padding(start = Spacing.s))
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(stringResource(R.string.library_refresh), Modifier.padding(start = Spacing.s))
                            }
                        }
                    },
                )
            }
        }
        if (state.recent.isNotEmpty()) {
            header("recentHeader", R.string.discover_recent)
            full("recent") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap)) {
                    items(state.recent, key = { it.key }) { item ->
                        CoverTile(
                            item, Modifier.width(TILE_WIDTH), onClick = { onOpenItem(item.id) },
                            onLongClick = { onMenu(item) }, onPlay = { onPlay(item.id) },
                        )
                    }
                }
            }
        }
        if (state.series.isNotEmpty()) {
            header("seriesHeader", R.string.discover_series)
            full("series") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap)) {
                    items(state.series, key = { it.name }) { SeriesTileView(it) { onOpenBrowse(BrowseKind.SERIES, it.name) } }
                }
            }
        }
        if (state.genres.isNotEmpty()) {
            header("genresHeader", R.string.discover_genres)
            full("genres") {
                FacetChips(state.genres, onOpen = { onOpenBrowse(BrowseKind.GENRE, it) }, expanded = genresExpanded, onExpand = { genresExpanded = true })
            }
        }
        if (state.tags.isNotEmpty()) {
            header("tagsHeader", R.string.discover_tags)
            full("tags") {
                FacetChips(state.tags, onOpen = { onOpenBrowse(BrowseKind.TAG, it) }, expanded = tagsExpanded, onExpand = { tagsExpanded = true })
            }
        }
        if (state.authors.isNotEmpty()) {
            header("authorsHeader", R.string.discover_authors)
            full("authors") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap)) {
                    items(state.authors, key = { it.name }) { AuthorTileView(it) { onOpenBrowse(BrowseKind.AUTHOR, it.name) } }
                }
            }
        }
        if (state.all.isNotEmpty()) {
            full("allHeader") { AllTitlesHeader(state.sort, onSort) }
            items(state.all, key = { it.key }, contentType = { "tile" }) { item ->
                CoverTile(item, onClick = { onOpenItem(item.id) }, onLongClick = { onMenu(item) }, onPlay = { onPlay(item.id) })
            }
        }
    }
}

private val TILE_WIDTH = 120.dp

private fun DiscoverSort.label() = when (this) {
    DiscoverSort.TITLE -> R.string.discover_sort_title
    DiscoverSort.AUTHOR -> R.string.discover_sort_author
    DiscoverSort.ADDED -> R.string.discover_sort_added
    DiscoverSort.DURATION -> R.string.discover_sort_duration
}

@Composable
private fun AllTitlesHeader(sort: DiscoverSort, onSort: (DiscoverSort) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        SectionTitle(stringResource(R.string.discover_all))
        Box {
            TextButton(onClick = { open = true }) { Text(stringResource(R.string.discover_sort, stringResource(sort.label()))) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                DiscoverSort.entries.forEach { s ->
                    DropdownMenuItem(text = { Text(stringResource(s.label())) }, onClick = { open = false; onSort(s) })
                }
            }
        }
    }
}

@Composable
private fun SeriesTileView(tile: SeriesTile, onClick: () -> Unit) {
    val base = LocalServerBaseUrl.current
    Column(Modifier.width(TILE_WIDTH).clip(CoverShapes.Tile).clickable(onClick = onClick)) {
        CoverArt(tile.cover?.let { c -> coverModel(base, c.id, c.coverPath, c.coverVersion) }, tile.name, Modifier.size(TILE_WIDTH))
        Text(tile.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(
            pluralStringResource(R.plurals.discover_volumes, tile.count, tile.count),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AuthorTileView(tile: AuthorTile, onClick: () -> Unit) {
    val base = LocalServerBaseUrl.current
    Column(Modifier.width(96.dp).clip(CoverShapes.Tile).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        val url = if (tile.authorId != null && base != null) {
            remember(base, tile.authorId) {
                base.newBuilder().addPathSegments("api/authors").addPathSegment(tile.authorId).addPathSegment("image").build().toString()
            }
        } else null
        CoverArt(url, tile.name, Modifier.size(72.dp), shape = CircleShape, initialsStyle = MaterialTheme.typography.titleMedium)
        Text(tile.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(
            pluralStringResource(R.plurals.browse_title_count, tile.count, tile.count),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** There is no title at all, whatever the reason. */
private val DiscoverUiState.nothing: Boolean
    get() = recent.isEmpty() && series.isEmpty() && genres.isEmpty() && tags.isEmpty() && authors.isEmpty() && all.isEmpty()
