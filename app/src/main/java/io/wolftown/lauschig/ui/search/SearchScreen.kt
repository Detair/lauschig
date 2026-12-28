package io.wolftown.lauschig.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.catalog.Facet
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.ui.common.CoverTile
import io.wolftown.lauschig.ui.common.EmptyState
import io.wolftown.lauschig.ui.common.FacetChips
import io.wolftown.lauschig.ui.common.FilterEmptyState
import io.wolftown.lauschig.ui.common.ItemActionsSheet
import io.wolftown.lauschig.ui.common.ItemActionsViewModel
import io.wolftown.lauschig.ui.common.ItemSummary
import io.wolftown.lauschig.ui.common.KindFilterChips
import io.wolftown.lauschig.ui.common.LoadingState
import io.wolftown.lauschig.ui.common.dropKeyboardOnDrag
import io.wolftown.lauschig.ui.common.full
import io.wolftown.lauschig.ui.common.header
import io.wolftown.lauschig.ui.common.rememberMenuItem
import io.wolftown.lauschig.ui.nav.BrowseKind
import io.wolftown.lauschig.ui.theme.Spacing

@Composable
fun SearchRoute(
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    /** A term another part of the app wants searched, until [onRequestedQueryShown]. */
    requestedQuery: String? = null,
    onRequestedQueryShown: () -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
    actions: ItemActionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    var menuFor by rememberMenuItem()
    val openItem: (String) -> Unit = { viewModel.submit(); onOpenItem(it) }
    val autoFocus = remember { viewModel.takeInitialFocus() && requestedQuery == null }
    LaunchedEffect(requestedQuery) {
        if (requestedQuery == null) return@LaunchedEffect
        viewModel.setQuery(requestedQuery)
        onRequestedQueryShown()
    }
    SearchScreen(
        state, viewModel::setQuery, viewModel::submit, viewModel::setKinds,
        onRecent = { viewModel.setQuery(it); viewModel.submit() },
        onOpenItem = openItem,
        onOpenBrowse = { kind, name -> viewModel.submit(); onOpenBrowse(kind, name) },
        modifier = modifier, autoFocus = autoFocus, onPlay = actions::play, onMenu = { menuFor = it }, query = query,
    )
    menuFor?.let { ItemActionsSheet(it, onDismiss = { menuFor = null }, onOpenDetails = openItem, viewModel = actions) }
}

/** Search field, kind filter, then either the recent terms (empty field) or the sections of the results. */
@Composable
fun SearchScreen(
    state: SearchUiState,
    onQuery: (String) -> Unit,
    onSubmit: () -> Unit,
    onKinds: (Set<LibraryKind>) -> Unit,
    onRecent: (String) -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onOpenBrowse: (BrowseKind, String) -> Unit,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = false,
    onPlay: (itemId: String) -> Unit = {},
    onMenu: (ItemSummary) -> Unit = {},
    /** What the field shows ([SearchViewModel.query]). */
    query: String = state.query,
) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(autoFocus) { if (autoFocus) focus.requestFocus() }
    // The sections shown in full, and the search they belong to: they stay so when the user comes back from a hit or turns
    // the device, and another search starts short again.
    var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var expandedFor by rememberSaveable { mutableStateOf("") }
    val isExpanded: (String) -> Boolean = { expandedFor == state.resultsFor && it in expanded }
    val expand: (String) -> Unit = {
        expanded = if (expandedFor == state.resultsFor) expanded + it else listOf(it)
        expandedFor = state.resultsFor
    }

    // Above the keyboard: also the last hit and the "nothing found" text are to be seen while it is up.
    Column(modifier.fillMaxSize().imePadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery(""); focus.requestFocus() }) { Icon(Icons.Rounded.Close, stringResource(R.string.search_clear)) }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit(); focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter, vertical = Spacing.s).focusRequester(focus),
        )
        KindFilterChips(state.availableKinds, state.selectedKinds, onKinds, Modifier.padding(bottom = Spacing.s))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(120.dp),
            contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, bottom = Spacing.l),
            horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap),
            verticalArrangement = Arrangement.spacedBy(Spacing.tileGap),
            modifier = Modifier.fillMaxSize().dropKeyboardOnDrag(),
        ) {
            if (state.query.isBlank()) {
                if (state.recent.isNotEmpty()) {
                    header("recentHeader", R.string.search_recent)
                    full("recent") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            state.recent.forEach { AssistChip(onClick = { onRecent(it) }, label = { Text(it) }) }
                        }
                    }
                }
            } else if (state.searched && !state.hasResults && state.hiddenByFilter) {
                full("empty") {
                    FilterEmptyState(
                        onReset = { onKinds(emptySet()) }, Modifier.testTag("searchEmpty"),
                        headline = stringResource(R.string.search_nothing_found, state.resultsFor),
                    )
                }
            } else if (state.searched && !state.hasResults) {
                full("empty") {
                    EmptyState(
                        Icons.Rounded.SearchOff, stringResource(R.string.search_nothing_found, state.resultsFor), Modifier.testTag("searchEmpty"),
                        supporting = stringResource(R.string.search_nothing_found_hint),
                    )
                }
            } else if (!state.searched && !state.hasResults) {
                // The first search for this query is still running.
                full("loading") { LoadingState() }
            } else {
                if (state.titles.isNotEmpty()) {
                    header("titlesHeader", R.string.search_titles)
                    val shown = if (isExpanded("titles")) state.titles else state.titles.take(TITLES_COLLAPSED)
                    items(shown, key = { it.key }, contentType = { "tile" }) { item ->
                        CoverTile(item, onClick = { onOpenItem(item.id) }, onLongClick = { onMenu(item) }, onPlay = { onPlay(item.id) })
                    }
                    if (shown.size < state.titles.size) {
                        full("titlesMore") {
                            TextButton(onClick = { expand("titles") }, modifier = Modifier.testTag("showAllTitles")) {
                                Text(pluralStringResource(R.plurals.search_show_all_titles, state.titles.size, state.titles.size))
                            }
                        }
                    }
                }
                facets("authors", R.string.search_authors, state.authors, BrowseKind.AUTHOR, onOpenBrowse, isExpanded("authors"), expand)
                facets("narrators", R.string.search_narrators, state.narrators, BrowseKind.NARRATOR, onOpenBrowse, isExpanded("narrators"), expand)
                facets("series", R.string.search_series, state.series, BrowseKind.SERIES, onOpenBrowse, isExpanded("series"), expand)
                facets("genres", R.string.search_genres, state.genres, BrowseKind.GENRE, onOpenBrowse, isExpanded("genres"), expand)
                facets("tags", R.string.search_tags, state.tags, BrowseKind.TAG, onOpenBrowse, isExpanded("tags"), expand)
            }
        }
    }
}

private const val TITLES_COLLAPSED = 6

/** Section of chips ("name · count", see [FacetChips]); tapping one opens the matching entity page. */
private fun LazyGridScope.facets(
    key: String, title: Int, list: List<Facet>, kind: BrowseKind, onOpen: (BrowseKind, String) -> Unit,
    expanded: Boolean, onExpand: (String) -> Unit,
) {
    if (list.isEmpty()) return
    header("${key}Header", title)
    full(key) {
        FacetChips(list, onOpen = { onOpen(kind, it) }, expanded = expanded, onExpand = { onExpand(key) }, label = { "${it.name} · ${it.count}" })
    }
}
