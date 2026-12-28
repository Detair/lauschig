package io.wolftown.lauschig.ui.search

import androidx.lifecycle.SavedStateHandle
import io.wolftown.lauschig.local.DeviceLibrary
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.catalog.Catalog
import io.wolftown.lauschig.catalog.Facet
import io.wolftown.lauschig.catalog.Facets
import io.wolftown.lauschig.catalog.SearchResult
import io.wolftown.lauschig.covers.CoverPathCache
import io.wolftown.lauschig.db.dao.CatalogDao
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.LibraryDao
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.search.RecentSearches
import io.wolftown.lauschig.ui.common.KindFilterState
import io.wolftown.lauschig.ui.common.ItemSummary
import io.wolftown.lauschig.ui.common.kindFilterState
import io.wolftown.lauschig.ui.common.toSummary
import io.wolftown.lauschig.ui.library.FilterPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class SearchUiState(
    /** What was in the field when this state was put together; the field itself shows [SearchViewModel.query]. */
    val query: String = "",
    val availableKinds: Set<LibraryKind> = emptySet(),
    val selectedKinds: Set<LibraryKind> = emptySet(),
    /** Recent search terms, shown while the field is empty. */
    val recent: List<String> = emptyList(),
    /** Results belong to [resultsFor]; they stay visible while the next search runs. */
    val resultsFor: String = "",
    val titles: List<ItemSummary> = emptyList(),
    val authors: List<Facet> = emptyList(),
    val narrators: List<Facet> = emptyList(),
    val series: List<Facet> = emptyList(),
    val genres: List<Facet> = emptyList(),
    val tags: List<Facet> = emptyList(),
    /** True once a search for a non-blank query has completed. */
    val searched: Boolean = false,
    /** Nothing found, but the kind filter hides what the whole catalog would have (the hint says so, with a reset). */
    val hiddenByFilter: Boolean = false,
) {
    val hasResults: Boolean
        get() = titles.isNotEmpty() || authors.isNotEmpty() || narrators.isNotEmpty() || series.isNotEmpty() || genres.isNotEmpty() || tags.isNotEmpty()
}

/** Local search over the Room catalog (title, author, narrator, series, genre, tag); never touches the network. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class SearchViewModel(
    accountStore: AccountStore,
    private val catalogDao: CatalogDao,
    private val itemDao: ItemDao,
    private val libraryDao: LibraryDao,
    private val progressDao: ProgressDao,
    private val downloadDao: DownloadDao,
    private val covers: CoverPathCache,
    private val prefs: FilterPreferences,
    private val recent: RecentSearches,
    /** Where the search and the tile mapping run; tests pass a test dispatcher. */
    private val dispatcher: CoroutineDispatcher,
    /** The actual search ([Catalog.search]); a seam so tests can count invocations. */
    private val search: (List<ItemEntity>, Facets, String) -> SearchResult,
    /** Facet extraction over a catalog ([Catalog.facets]); runs once per catalog change, not per keystroke. A seam so tests can count it. */
    private val facets: (List<ItemEntity>) -> Facets,
    /** Keeps the search term when Android ends the app in the background. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    @Inject constructor(
        accountStore: AccountStore, catalogDao: CatalogDao, itemDao: ItemDao, libraryDao: LibraryDao, progressDao: ProgressDao,
        downloadDao: DownloadDao, covers: CoverPathCache, prefs: FilterPreferences, catalog: Catalog, recent: RecentSearches,
        savedState: SavedStateHandle,
    ) : this(
        accountStore, catalogDao, itemDao, libraryDao, progressDao, downloadDao, covers, prefs, recent, Dispatchers.Default, catalog::search, catalog::facets,
        savedState,
    )

    private val _query = MutableStateFlow(savedState.get<String>(QUERY).orEmpty())
    /** What the search field shows: straight from the typing, never a round through the search behind it. */
    val query: StateFlow<String> = _query.asStateFlow()
    private val serverId: Flow<String?> = accountStore.account.map { it?.serverId }.distinctUntilChanged()
    private var focusPending = _query.value.isEmpty()

    val state: StateFlow<SearchUiState> = combine(
        // Signed out (on the way to the sign-in): every query has been searched and found nothing, no endless "loading".
        query, serverId.flatMapLatest { sid -> if (sid == null) query.map { Results(query = it.trim()) } else resultsFor(sid) }, recent.queries,
    ) { q, r, recents ->
        SearchUiState(
            q, r.available, r.selected, recents, r.query, r.titles, r.authors, r.narrators, r.series, r.genres, r.tags,
            searched = r.query.isNotBlank(),
            hiddenByFilter = r.hiddenByFilter,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

    fun setQuery(text: String) {
        _query.value = text
        savedState[QUERY] = text
    }

    /** IME search action or opening a result: remembers the current term. */
    fun submit() {
        val q = query.value
        viewModelScope.launch { recent.record(q) }
    }

    fun setKinds(kinds: Set<LibraryKind>) {
        viewModelScope.launch { prefs.setKinds(SCREEN, kinds) }
    }

    /** True exactly once per view model, so the keyboard opens when the tab is first shown but not after coming back from a page. */
    fun takeInitialFocus(): Boolean = focusPending.also { focusPending = false }

    /**
     * The search itself only reruns when the catalog, the kind filter or the (debounced) query change; progress and
     * download changes (progress is written every few seconds while playing) only redo the cheap tile mapping.
     */
    private fun resultsFor(sid: String): Flow<Results> {
        val debounced = query.map { it.trim() }.distinctUntilChanged().debounce { if (it.isEmpty()) 0L else DEBOUNCE_MS }
        val dev = DeviceLibrary.SERVER_ID
        // The device library has no kind: its titles are searched while the filter is "all".
        // The facets (a walk over the whole catalog) belong to the catalog, not to the query: [Indexed] computes them at
        // most once per catalog/filter change, and every later keystroke only filters them.
        val indexed = combine(catalogDao.observeAll(sid).distinctUntilChanged(), kindFilterState(libraryDao, prefs, sid, SCREEN), catalogDao.observeAll(dev).distinctUntilChanged()) { all, f, device ->
            Indexed(f, all.filter { it.libraryId in f.libraryIds }, if (f.selected.isEmpty()) device else emptyList(), all, facets)
        }
        val hits = combine(indexed, debounced, ::Pair).mapLatest { (ix, q) ->
            // Runs on [dispatcher] via the flowOn below; a newer query/catalog cancels a search still in flight.
            // Device titles add titles only: their people and genres have no entity page (those list the server's catalog).
            val found = when {
                q.isEmpty() -> EMPTY
                ix.device.isEmpty() -> search(ix.visible, ix.visibleFacets, q)
                else -> search(ix.visible, ix.visibleFacets, q).let { r -> r.copy(titles = r.titles + search(ix.device, ix.deviceFacets, q).titles) }
            }
            // Blame the kind filter only when the unfiltered catalog would have found something.
            val hidden = found.isEmpty && q.isNotEmpty() && ix.visible.size < ix.all.size && !search(ix.all, ix.allFacets, q).isEmpty
            Hits(ix.filter, q, found, hidden)
        }
        val itemState = combine(progressDao.observeAll(sid), itemDao.observeDownloaded(sid), downloadDao.observeActiveIds(sid), ::Triple)
        return combine(hits, itemState, progressDao.observeAll(dev)) { (f, q, found, hidden), (progress, downloaded, active), deviceProgress ->
            // Device ids (`local:…`) never collide with server ids, so one map serves both.
            val byId = progress.associateBy { it.itemId } + deviceProgress.associateBy { it.itemId }
            val downloadedIds = downloaded.mapTo(HashSet()) { it.id }
            covers.sync(downloadedIds + found.titles.filter { DeviceLibrary.isLocal(it.serverId) }.map { "${it.id}@${it.coverUpdatedAt}" })
            val activeIds = active.toHashSet()
            Results(
                f.available, f.selected, q,
                found.titles.map { it.toSummary(covers, byId[it.id], it.id in downloadedIds || DeviceLibrary.isLocal(it.serverId), it.id in activeIds) },
                found.authors, found.narrators, found.series, found.genres, found.tags, hidden,
            )
        }.flowOn(dispatcher)
    }

    /** A catalog snapshot with its facets, each computed on first use (off the main thread, inside the search) and then kept. */
    private class Indexed(
        val filter: KindFilterState,
        val visible: List<ItemEntity>,
        val device: List<ItemEntity>,
        val all: List<ItemEntity>,
        facets: (List<ItemEntity>) -> Facets,
    ) {
        val visibleFacets: Facets by lazy { if (visible.size == all.size) allFacets else facets(visible) }
        val deviceFacets: Facets by lazy { facets(device) }
        val allFacets: Facets by lazy { facets(all) }
    }

    private data class Hits(val filter: KindFilterState, val query: String, val found: SearchResult, val hiddenByFilter: Boolean)

    private data class Results(
        val available: Set<LibraryKind> = emptySet(),
        val selected: Set<LibraryKind> = emptySet(),
        val query: String = "",
        val titles: List<ItemSummary> = emptyList(),
        val authors: List<Facet> = emptyList(),
        val narrators: List<Facet> = emptyList(),
        val series: List<Facet> = emptyList(),
        val genres: List<Facet> = emptyList(),
        val tags: List<Facet> = emptyList(),
        val hiddenByFilter: Boolean = false,
    )

    companion object {
        private val EMPTY = SearchResult(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        const val SCREEN = "search"
        const val DEBOUNCE_MS = 200L
        private const val QUERY = "query"
    }
}
