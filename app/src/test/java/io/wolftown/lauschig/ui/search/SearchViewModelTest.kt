package io.wolftown.lauschig.ui.search

import io.wolftown.lauschig.TestViewModels
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.catalog.Catalog
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.covers.CoverPathCache
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.download.DownloadFiles
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.search.RecentSearches
import io.wolftown.lauschig.ui.library.FilterPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SearchViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: LauschigDatabase
    private val sid = "aaaaaaaaaaaaaaaa"
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val viewModels = TestViewModels()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        viewModels.clear()
        if (::db.isInitialized) db.close()
        Dispatchers.resetMain()
    }

    private val catalog = Catalog()

    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name${System.nanoTime()}.preferences_pb") }

    private val searchCalls = mutableListOf<String>()
    private var facetCalls = 0

    private fun vm(recent: RecentSearches = RecentSearches(store("r"), kotlinx.coroutines.flow.flowOf(sid)), signedIn: Boolean = true): SearchViewModel {
        val accounts = FakeAccountStore()
        if (signedIn) accounts.acc.value = Account(sid, "u", "user", false, ServerAddresses(null, "https://abs.example.org".toHttpUrl()), emptySet())
        val covers = CoverPathCache(DownloadFiles(tmp.newFolder("dl${System.nanoTime()}"), db.audioFileDao())) { false }
        val factory = viewModelFactory {
            initializer {
                SearchViewModel(
                    accounts, db.catalogDao(), db.itemDao(), db.libraryDao(), db.progressDao(), db.downloadDao(),
                    covers, FilterPreferences(store("f")), recent, UnconfinedTestDispatcher(),
                    { items, facets, q -> searchCalls += q; catalog.search(items, facets, q) },
                    { items -> facetCalls++; catalog.facets(items) },
                )
            }
        }
        return viewModels.get(factory, SearchViewModel::class)
    }

    private fun item(id: String, title: String, author: String? = null, narrator: String? = null, series: String? = null) =
        ItemEntity(serverId = sid, id = id, libraryId = "lib1", title = title, author = author, narrator = narrator, seriesName = series, durationSec = 100.0)

    private suspend fun seed(vararg items: ItemEntity) {
        db.libraryDao().upsertFromServer(listOf(LibraryEntity(sid, "lib1", "Books", "book", 0)))
        db.itemDao().upsertFromList(items.toList())
    }

    private suspend fun SearchViewModel.await(p: (SearchUiState) -> Boolean) =
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10_000) { state.first(p) } }

    @Test fun search_offline_findsServerOnlyTitles() = runTest {
        // Nothing downloaded and no network involved: the title is found from Room alone.
        seed(item("1", "Der Schatz im Silbersee", author = "Karl May"))
        val v = vm()
        v.setQuery("silber")
        advanceTimeBy(250)
        val s = v.await { it.titles.isNotEmpty() }
        assertEquals(listOf("Der Schatz im Silbersee"), s.titles.map { it.title })
        assertTrue(!s.titles.single().isDownloaded)
    }

    @Test fun search_debounces_andGroupsSections() = runTest {
        seed(
            item("1", "Anna Karenina", author = "Leo Tolstoi"),
            item("2", "Krieg und Frieden", author = "Anne Writer", narrator = "Anna Sprecher", series = "Annas Reihe"),
        )
        val v = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { v.state.collect {} }
        v.setQuery("a")
        advanceTimeBy(100)
        v.setQuery("ann")
        advanceTimeBy(100)
        // Only 100 ms since the last keystroke: nothing was searched yet.
        assertEquals(emptyList<String>(), searchCalls.toList())
        advanceTimeBy(150)
        val s = v.await { it.searched }
        assertEquals(listOf("ann"), searchCalls.toList()) // one search, for the final text only
        assertEquals("ann", s.resultsFor)
        assertEquals(setOf("Anna Karenina", "Krieg und Frieden"), s.titles.map { it.title }.toSet())
        assertEquals("Anna Karenina", s.titles.first().title) // title hits rank first
        assertEquals(listOf("Anne Writer"), s.authors.map { it.name })
        assertEquals(listOf("Anna Sprecher"), s.narrators.map { it.name })
        assertEquals(listOf("Annas Reihe"), s.series.map { it.name })
    }

    @Test fun search_facetsComputedOncePerCatalog_notPerKeystroke() = runTest {
        seed(
            item("1", "Anna Karenina", author = "Leo Tolstoi"),
            item("2", "Krieg und Frieden", author = "Anne Writer", series = "Annas Reihe"),
        )
        val v = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { v.state.collect {} }
        for (q in listOf("a", "an", "ann", "anna", "anne")) {
            v.setQuery(q)
            advanceTimeBy(250)
            v.await { it.searched && it.resultsFor == q }
        }
        assertEquals(listOf("a", "an", "ann", "anna", "anne"), searchCalls.toList())
        // Five keystrokes, one catalog: the facets were built once (all visible = the whole catalog, no kind filter).
        assertEquals(1, facetCalls)
        // A catalog change (new item) indexes again, once.
        db.itemDao().upsertFromList(listOf(item("3", "Anne Frank", author = "Anne Frank")))
        v.setQuery("frank")
        advanceTimeBy(250)
        val s = v.await { it.resultsFor == "frank" && it.titles.isNotEmpty() }
        assertEquals(listOf("Anne Frank"), s.titles.map { it.title })
        assertEquals(2, facetCalls)
    }

    @Test fun search_progressChange_doesNotRerunSearch() = runTest {
        seed(item("1", "Anna Karenina"))
        val v = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { v.state.collect {} }
        v.setQuery("ann")
        advanceTimeBy(250)
        v.await { it.searched && it.titles.isNotEmpty() }
        db.progressDao().mergeFromServer(listOf(ProgressEntity(sid, "1", 50.0, 100.0, false, 1L)))
        val s = v.await { it.titles.singleOrNull()?.progress?.let { p -> p > 0f } == true }
        assertEquals(0.5f, s.titles.single().progress, 0.01f)
        assertEquals(listOf("ann"), searchCalls.toList())
    }

    @Test fun search_recentQueries_storedAndCapped() = runTest {
        val v = vm()
        for (i in 1..10) { v.setQuery("query $i"); v.submit() }
        v.setQuery("QUERY 5"); v.submit() // de-duplicated case-insensitively, moves to the front
        v.setQuery("   "); v.submit()     // blank is never stored
        val s = v.await { it.recent.size == 8 && it.recent.first() == "QUERY 5" }
        assertEquals(listOf("QUERY 5", "query 10", "query 9", "query 8", "query 7", "query 6", "query 4", "query 3"), s.recent)
    }

    @Test fun signedOut_aQueryIsSearched_withNothingFound_notLoadingForever() = runTest {
        val v = vm(signedIn = false)
        v.setQuery("momo")
        val s = v.await { it.searched }
        assertTrue(!s.hasResults && s.resultsFor == "momo")
    }

    @Test fun search_noMatch_isSearchedAndEmpty() = runTest {
        seed(item("1", "Alpha"))
        val v = vm()
        v.setQuery("zzz")
        advanceTimeBy(250)
        val s = v.await { it.searched }
        assertTrue(s.titles.isEmpty() && s.authors.isEmpty())
    }

    @Test fun search_itemWithoutAuthorGenreSeries_isFoundByTitle() = runTest {
        seed(item("1", "Nur ein Titel"))
        val v = vm()
        v.setQuery("titel")
        advanceTimeBy(250)
        val s = v.await { it.searched }
        assertEquals(listOf("Nur ein Titel"), s.titles.map { it.title })
        assertTrue(s.authors.isEmpty() && s.narrators.isEmpty() && s.series.isEmpty() && s.genres.isEmpty() && s.tags.isEmpty())
    }
    @Test fun search_nothingFound_namesTheKindFilter_onlyWhenItHidesMatches() = runTest {
        seed(item("1", "Momo im Kino"))
        db.libraryDao().upsertFromServer(listOf(LibraryEntity(sid, "lib2", "Hörspiele", "book", 1)))
        val v = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { v.state.collect {} }
        v.setKinds(setOf(io.wolftown.lauschig.db.entities.LibraryKind.HOERSPIEL))
        v.setQuery("momo")
        advanceTimeBy(250)
        val hidden = v.await { it.resultsFor == "momo" && it.selectedKinds.isNotEmpty() }
        assertTrue("the audiobook matches, the radio-play filter hides it", !hidden.hasResults && hidden.hiddenByFilter)
        v.setQuery("zzz")
        advanceTimeBy(250)
        val none = v.await { it.resultsFor == "zzz" }
        assertTrue("nothing matches anywhere: not the filter's doing", !none.hasResults && !none.hiddenByFilter)
    }

    @Test fun search_findsDeviceTitles_asTitlesOnly_whileTheFilterIsAll() = runTest {
        val dev = io.wolftown.lauschig.local.DeviceLibrary.SERVER_ID
        val local = io.wolftown.lauschig.local.DeviceLibrary.titleId("content://tree/x", "dir:a")
        seed(item("1", "Momo im Kino"))
        db.libraryDao().upsertFromServer(listOf(LibraryEntity(sid, "lib2", "Hörspiele", "book", 1)))
        db.itemDao().upsertDetails(ItemEntity(dev, local, io.wolftown.lauschig.local.DeviceLibrary.LIBRARY_ID, "Momo", author = "Michael Ende", durationSec = 100.0))
        val v = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { v.state.collect {} }
        v.setQuery("momo")
        advanceTimeBy(250)
        val s = v.await { it.titles.size == 2 }
        val tile = s.titles.single { it.id == local }
        assertEquals(dev, tile.serverId)
        assertTrue(tile.isDownloaded)
        // The device title's author has no entity page: no facet from it.
        v.setQuery("ende")
        advanceTimeBy(250)
        val byAuthor = v.await { it.resultsFor == "ende" }
        assertEquals(listOf(local), byAuthor.titles.map { it.id })
        assertTrue(byAuthor.authors.isEmpty())
        // A chosen kind narrows to the server's libraries of that kind.
        v.setKinds(setOf(io.wolftown.lauschig.db.entities.LibraryKind.AUDIOBOOK))
        v.setQuery("momo")
        advanceTimeBy(250)
        val narrowed = v.await { it.resultsFor == "momo" && it.selectedKinds.isNotEmpty() }
        assertEquals(listOf("1"), narrowed.titles.map { it.id })
    }
}
