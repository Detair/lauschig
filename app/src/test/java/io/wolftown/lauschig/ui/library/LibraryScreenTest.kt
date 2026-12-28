package io.wolftown.lauschig.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.ui.LauschigTheme
import io.wolftown.lauschig.ui.common.ItemSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LibraryScreenTest {
    @get:Rule val rule = createComposeRule()

    private val both = setOf(LibraryKind.AUDIOBOOK, LibraryKind.HOERSPIEL)
    private fun book(id: String) = ItemSummary("s", id, "Titel $id", null, null, null, null, 0f, false, false)

    @Test fun showsTabsAndChips_tapOpensDetail_evenWhenNotDownloaded() {
        val opened = mutableListOf<String>()
        val kinds = mutableListOf<Set<LibraryKind>>()
        val tabs = mutableListOf<LibraryTab>()
        val state = LibraryUiState(availableKinds = both, items = listOf(book("a")), loaded = true)
        rule.setContent { LauschigTheme { LibraryScreen(state, { tabs += it }, { kinds += it }, { opened += it }) } }
        listOf("In progress", "Finished", "Downloaded", "Series", "All", "Audiobooks", "Radio plays").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
        rule.onNodeWithText("Radio plays").performClick()
        rule.onNodeWithText("Series").performClick()
        rule.onNodeWithText("Titel a").performClick()
        assertEquals(listOf(setOf(LibraryKind.HOERSPIEL)), kinds)
        assertEquals(listOf(LibraryTab.Series), tabs)
        assertEquals(listOf("a"), opened)
    }

    @Test fun singleKind_hidesChips_andEmptyShowsHint() {
        val state = LibraryUiState(availableKinds = setOf(LibraryKind.AUDIOBOOK), loaded = true)
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}) } }
        rule.onNodeWithText("Nothing here yet").assertIsDisplayed()
        rule.onNodeWithText("Titles you start listening to show up here.").assertIsDisplayed()
        rule.onNodeWithText("Audiobooks").assertDoesNotExist()
    }

    @Test @Config(sdk = [35], qualifiers = "w800dp-h360dp", fontScale = 2.0f)
    fun emptyState_inPhoneLandscapeAtLargeText_scrollsIntoView() {
        val state = LibraryUiState(availableKinds = setOf(LibraryKind.AUDIOBOOK), loaded = true)
        // About the height left under the tabs with the mini player in phone landscape.
        rule.setContent { LauschigTheme { Box(Modifier.height(170.dp)) { LibraryScreen(state, {}, {}, {}) } } }
        rule.onNodeWithText("Titles you start listening to show up here.").performScrollTo().assertIsDisplayed()
    }

    @Test fun emptyOnlyBecauseOfTheTag_saysSo_andResetsKindsAndTag() {
        val kinds = mutableListOf<Set<LibraryKind>>()
        val tags = mutableListOf<String?>()
        val state = LibraryUiState(
            availableKinds = setOf(LibraryKind.AUDIOBOOK), loaded = true, availableTags = listOf(io.wolftown.lauschig.catalog.Facet("Krimi", 2, "1")),
            selectedTag = "Krimi", hiddenByFilter = true,
        )
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, { kinds += it }, {}, onTag = { tags += it }) } }
        rule.onNodeWithText("No titles with this filter").assertIsDisplayed()
        rule.onNodeWithText("Titles you start listening to show up here.").assertDoesNotExist()
        rule.onNodeWithText("Reset filter").performClick()
        assertEquals(listOf(emptySet<LibraryKind>()), kinds)
        assertEquals(listOf<String?>(null), tags)
    }

    @Test fun emptyTabWithAFilterSet_isNotBlamedOnTheFilter() {
        val state = LibraryUiState(availableKinds = both, selectedKinds = setOf(LibraryKind.HOERSPIEL), loaded = true, hiddenByFilter = false)
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}) } }
        rule.onNodeWithText("Titles you start listening to show up here.").assertIsDisplayed()
        rule.onNodeWithText("No titles with this filter").assertDoesNotExist()
    }

    @Test fun notLoadedYet_showsNoEmptyHint() {
        rule.setContent { LauschigTheme { LibraryScreen(LibraryUiState(availableKinds = setOf(LibraryKind.AUDIOBOOK), loaded = false), {}, {}, {}) } }
        rule.onNodeWithText("Nothing here yet").assertDoesNotExist()
        rule.onNodeWithTag("loadingState").assertExists()
    }

    @Test fun emptySeriesTab_saysWhatWouldShowUp() {
        val state = LibraryUiState(tab = LibraryTab.Series, availableKinds = setOf(LibraryKind.AUDIOBOOK), loaded = true)
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}) } }
        rule.onNodeWithText("Titles that belong to a series show up here, sorted by series.").assertIsDisplayed()
    }

    @Test fun collectionsTab_showsTheListSlot_insteadOfChips() {
        val shown = mutableListOf<io.wolftown.lauschig.db.entities.CollectionKind>()
        val state = LibraryUiState(tab = LibraryTab.Playlists, availableKinds = both, loaded = true)
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}, collections = { shown += it }) } }
        rule.onNodeWithText("Audiobooks").assertDoesNotExist()
        rule.onNodeWithText("Nothing here yet").assertDoesNotExist()
        assertEquals(listOf(io.wolftown.lauschig.db.entities.CollectionKind.PLAYLIST), shown.distinct())
    }

    @Test fun tagChip_opensMenuWithCounts_andSelects() {
        val tags = mutableListOf<String?>()
        val state = LibraryUiState(
            availableKinds = setOf(LibraryKind.AUDIOBOOK), items = listOf(book("a")), loaded = true,
            availableTags = listOf(io.wolftown.lauschig.catalog.Facet("Krimi", 2, null), io.wolftown.lauschig.catalog.Facet("Kinder", 1, null)),
        )
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}, onTag = { tags += it }) } }
        rule.onNodeWithText("Audiobooks").assertDoesNotExist() // one kind: no kind chips, the tag chip still shows
        rule.onNodeWithText("Tags").performClick()
        rule.onNodeWithText("Krimi (2)").performClick()
        rule.onNodeWithText("Tags").performClick()
        rule.onNodeWithText("All tags").performClick()
        assertEquals(listOf("Krimi", null), tags)
    }

    @Test fun selectedTag_isShownOnTheChip_noTags_noChip() {
        val state = LibraryUiState(items = listOf(book("a")), loaded = true, availableTags = listOf(io.wolftown.lauschig.catalog.Facet("Krimi", 1, null)), selectedTag = "Krimi")
        rule.setContent { LauschigTheme { LibraryScreen(state, {}, {}, {}) } }
        rule.onNodeWithText("Krimi").assertIsDisplayed()
        rule.onNodeWithText("Tags").assertDoesNotExist()
    }

    @Test fun noTags_noTagChip() {
        rule.setContent { LauschigTheme { LibraryScreen(LibraryUiState(items = listOf(book("a")), loaded = true), {}, {}, {}) } }
        rule.onNodeWithText("Tags").assertDoesNotExist()
    }

    @Test fun firstLibraryOnItsWay_saysSo_insteadOfNothingHere() {
        rule.mainClock.autoAdvance = false
        rule.setContent { LauschigTheme { LibraryScreen(LibraryUiState(loaded = true), {}, {}, {}, firstLoad = true) } }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Loading your library…").assertIsDisplayed()
        rule.onNodeWithText("Nothing here yet").assertDoesNotExist()
    }

    /** "Try again" on the page that could not be loaded: the page itself shows that it loads, the pull's ring stays away. */
    @Test fun aRetriedFirstLoad_showsOneRing_notTwo() {
        rule.mainClock.autoAdvance = false
        var firstLoad by mutableStateOf(true)
        rule.setContent {
            LauschigTheme { LibraryScreen(LibraryUiState(loaded = true), {}, {}, {}, onRefresh = {}, refreshing = true, firstLoad = firstLoad) }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Loading your library…").assertIsDisplayed()
        rule.onAllNodes(RING, useUnmergedTree = true).assertCountEquals(1)
        firstLoad = false // a refresh of a page that says nothing about it: now it is the pull's ring
        rule.mainClock.advanceTimeBy(1_000)
        rule.onAllNodes(RING, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun firstLibraryThatCouldNotBeLoaded_saysSo_andOffersARetry() {
        var retried = 0
        rule.setContent { LauschigTheme { LibraryScreen(LibraryUiState(loaded = true), {}, {}, {}, onRefresh = { retried++ }, firstLoadFailed = true) } }
        rule.onNodeWithText("Your library could not be loaded").assertIsDisplayed()
        rule.onNodeWithText("Nothing here yet").assertDoesNotExist()
        rule.onNodeWithTag("retryLoad").performClick()
        assertEquals(1, retried)
    }

    @Test fun pullingTheTitlesDown_refreshes() {
        var refreshed = 0
        rule.setContent { LauschigTheme { LibraryScreen(LibraryUiState(items = listOf(book("1")), loaded = true), {}, {}, {}, onRefresh = { refreshed++ }) } }
        rule.onNodeWithTag("pullToRefresh").performTouchInput { swipeDown() }
        rule.runOnIdle { assertEquals(1, refreshed) }
    }
}

/** Any turning ring, the page's or the pull's. */
private val RING = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
