package io.wolftown.lauschig.tv.home

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import io.wolftown.lauschig.connection.ReconnectState
import io.wolftown.lauschig.tv.common.TAG_OFFLINE_HINT
import io.wolftown.lauschig.tv.common.TAG_OFFLINE_RETRY
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.R
import io.wolftown.lauschig.tv.TV_QUALIFIERS
import io.wolftown.lauschig.tv.TvTheme
import io.wolftown.lauschig.tv.common.TAG_CARD
import io.wolftown.lauschig.tv.common.TAG_MESSAGE
import io.wolftown.lauschig.tv.common.TAG_MESSAGE_ACTION
import io.wolftown.lauschig.tv.common.cardTag
import io.wolftown.lauschig.tv.common.tvItem
import io.wolftown.lauschig.tv.nav.TAG_RAIL
import io.wolftown.lauschig.tv.nav.TvSection
import io.wolftown.lauschig.tv.nav.TvShell
import io.wolftown.lauschig.ui.discover.SeriesTile
import io.wolftown.lauschig.ui.start.StartUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = TV_QUALIFIERS)
class TvHomeScreenTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val full = StartUiState(
        continueItems = listOf(tvItem("c1"), tvItem("c2")),
        nextInSeries = listOf(tvItem("n1")),
        recentlyAdded = listOf(tvItem("r1"), tvItem("r2")),
    )
    private val series = listOf(SeriesTile("Die drei", 3, tvItem("s1")), SeriesTile("Witcher", 2, null))

    private val openedItems = mutableListOf<String>()
    private val openedSeries = mutableListOf<String>()
    private var retries = 0

    private fun show(state: StartUiState, tiles: List<SeriesTile> = series, online: Boolean = true) = rule.setContent {
        TvTheme { TvHomeScreen(state, tiles, online, onRetry = { retries++ }, onOpenItem = { openedItems += it }, onOpenSeries = { openedSeries += it }) }
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onNode(isFocused()).performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }

    @Test fun theFocus_startsOnTheFirstContinueCard() {
        show(full)
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
    }

    @Test fun withoutContinue_itStartsOnTheFirstRowThereIs() {
        show(full.copy(continueItems = emptyList()))
        rule.onNodeWithTag(cardTag("n1")).assertIsFocused()
    }

    @Test fun emptyRows_haveNoHeading() {
        show(full.copy(nextInSeries = emptyList()), tiles = emptyList())
        rule.onNodeWithText(context.getString(R.string.start_continue)).assertExists()
        rule.onNodeWithText(context.getString(R.string.start_next_in_series)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.discover_series)).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ROW + "next").assertDoesNotExist()
    }

    @Test fun down_changesTheRow_andOkOpensTheTitle() {
        show(full)
        press(Key.DirectionRight)
        rule.onNodeWithTag(cardTag("c2")).assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(cardTag("n1")).assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(listOf("r1"), openedItems)
    }

    @Test fun upAgain_landsOnTheCardTheRowRemembers() {
        show(full)
        press(Key.DirectionRight)
        press(Key.DirectionDown)
        press(Key.DirectionUp)
        rule.onNodeWithTag(cardTag("c2")).assertIsFocused()
    }

    @Test fun okOnASeries_opensIt() {
        show(full.copy(continueItems = emptyList(), nextInSeries = emptyList(), recentlyAdded = emptyList()))
        rule.onNodeWithTag(TAG_CARD + "Die drei").assertIsFocused()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(listOf("Witcher"), openedSeries)
        assertEquals(emptyList<String>(), openedItems)
    }

    @Test fun loading_saysSo() {
        show(StartUiState(loading = true))
        rule.onNodeWithText(context.getString(R.string.tv_home_loading)).assertExists()
        rule.onNodeWithTag(TAG_MESSAGE).assertIsFocused()
    }

    @Test fun anEmptyLibrary_saysSo() {
        show(StartUiState(), tiles = emptyList())
        rule.onNodeWithText(context.getString(R.string.tv_home_empty)).assertIsFocused()
        rule.onNodeWithTag(TAG_MESSAGE_ACTION).assertDoesNotExist()
    }

    /** Review focus 2: no server, nothing stored, and a way to try again. */
    @Test fun offlineWithoutData_saysSo_andRetries() {
        show(StartUiState(), tiles = emptyList(), online = false)
        rule.onNodeWithText(context.getString(R.string.tv_home_offline)).assertExists()
        rule.onNodeWithTag(TAG_MESSAGE_ACTION).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, retries)
    }

    @Test fun offlineWithData_showsTheRows() {
        show(full, online = false)
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
        rule.onNodeWithText(context.getString(R.string.tv_home_offline)).assertDoesNotExist()
    }

    @Test fun whenTheLibraryArrives_theFocusMovesFromTheMessageToTheFirstCard() {
        var state by mutableStateOf(StartUiState(loading = true))
        rule.setContent { TvTheme { TvHomeScreen(state, emptyList(), true, {}, {}, {}) } }
        rule.onNodeWithTag(TAG_MESSAGE).assertIsFocused()
        state = full
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
    }

    /** Review focus 1: the row with the focus is emptied; the focus lands on the row now in its place. */
    @Test fun theFocusedRowGoes_theFocusMovesToTheRowInItsPlace() {
        var state by mutableStateOf(full)
        rule.setContent { TvTheme { TvHomeScreen(state, series, true, {}, {}, {}) } }
        press(Key.DirectionDown)
        rule.onNodeWithTag(cardTag("n1")).assertIsFocused()
        state = full.copy(nextInSeries = emptyList())
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
    }

    /** Review focus 1: the last row, with the focus, is emptied; the focus lands on the row above. */
    @Test fun theFocusedLastRowGoes_theFocusMovesUp() {
        var state by mutableStateOf(full)
        rule.setContent { TvTheme { TvHomeScreen(state, emptyList(), true, {}, {}, {}) } }
        press(Key.DirectionDown, times = 2)
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
        state = full.copy(recentlyAdded = emptyList())
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("n1")).assertIsFocused()
    }

    /** Review focus 1: the row with the focus reloads and gets shorter. */
    @Test fun theFocusedRowShrinks_theFocusStaysInIt() {
        var state by mutableStateOf(full)
        rule.setContent { TvTheme { TvHomeScreen(state, emptyList(), true, {}, {}, {}) } }
        press(Key.DirectionRight)
        rule.onNodeWithTag(cardTag("c2")).assertIsFocused()
        state = full.copy(continueItems = listOf(tvItem("c1")))
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
    }

    /** A fresh account: the first sync has not brought anything yet, the library is not empty. */
    @Test fun whileTheFirstSyncRuns_itLoads_insteadOfSayingEmpty() {
        var syncing by mutableStateOf(true)
        rule.setContent { TvTheme { TvHomeScreen(StartUiState(), emptyList(), true, {}, {}, {}, syncing = syncing) } }
        rule.onNodeWithText(context.getString(R.string.tv_home_loading)).assertExists()
        rule.onNodeWithText(context.getString(R.string.tv_home_empty)).assertDoesNotExist()
        syncing = false
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.tv_home_empty)).assertExists()
    }

    /** Offline a sync only waits for the network: "cannot be reached" and the way to try again win. */
    @Test fun offline_aWaitingSync_doesNotHideTheRetry() {
        rule.setContent { TvTheme { TvHomeScreen(StartUiState(), emptyList(), false, { retries++ }, {}, {}, syncing = true) } }
        rule.onNodeWithText(context.getString(R.string.tv_home_offline)).assertExists()
        rule.onNodeWithTag(TAG_MESSAGE_ACTION).assertIsFocused()
    }

    /** Review focus 2: "Try again" probes the server now, and fetches the library once it answers. */
    @Test fun retry_reconnectsFirst_thenRefreshesOnceOnline() {
        var online by mutableStateOf(false)
        val calls = mutableListOf<String>()
        rule.setContent {
            val retry = rememberReconnectThenRefresh(online, reconnect = { calls += "reconnect" }, refresh = { calls += "refresh" })
            TvTheme { TvHomeScreen(StartUiState(), emptyList(), online, retry, {}, {}) }
        }
        press(Key.DirectionCenter)
        assertEquals(listOf("reconnect"), calls)
        online = true
        rule.waitForIdle()
        assertEquals(listOf("reconnect", "refresh"), calls)
        online = false
        online = true
        rule.waitForIdle()
        assertEquals("only once per try", listOf("reconnect", "refresh"), calls)
    }

    @Test fun rowsThatArriveWhileTheRailIsOpen_leaveTheFocusThere() {
        var state by mutableStateOf(StartUiState(loading = true))
        rule.setContent {
            TvTheme { TvShell(TvSection.Home, onSection = {}) { TvHomeScreen(state, emptyList(), true, {}, {}, {}) } }
        }
        rule.onNodeWithTag(TAG_MESSAGE).assertIsFocused()
        press(Key.DirectionLeft)
        rule.onNodeWithTag(TAG_RAIL + TvSection.Home.name).assertIsFocused()
        state = full
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_RAIL + TvSection.Home.name).assertIsFocused()
        press(Key.DirectionRight)
        rule.onNode(isFocused() and hasTestTag(cardTag("c1")) or (isFocused() and hasTestTag(cardTag("n1")))).assertExists()
    }

    /**
     * As at a fresh launch: inside the rail's frame the loading message goes, the rows come. The focus goes to the first card
     * and the rail stays closed; the frame must not hand the focus that the message took along to the rail.
     */
    @Test fun atLaunch_theLibraryArrives_theFocusGoesToTheFirstCard_notIntoTheRail() {
        var state by mutableStateOf(StartUiState(loading = true))
        rule.setContent {
            TvTheme { TvShell(TvSection.Home, onSection = {}) { TvHomeScreen(state, emptyList(), true, {}, {}, {}) } }
        }
        rule.onNodeWithTag(TAG_MESSAGE).assertIsFocused()
        state = full
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
        rule.onNodeWithText(context.getString(R.string.nav_library)).assertIsNotDisplayed()
    }

    private var signIns = 0

    private fun showWithHint(needsReauth: Boolean) = rule.setContent {
        TvTheme {
            TvHomeScreen(
                full, series, online = true, onRetry = {}, onOpenItem = { openedItems += it }, onOpenSeries = {},
                needsReauth = needsReauth, onSignInAgain = { signIns++ },
            )
        }
    }

    @Test fun signInAgain_isHintedOnlyWhenNeeded() {
        showWithHint(needsReauth = false)
        rule.onNodeWithTag(TAG_REAUTH).assertDoesNotExist()
    }

    @Test fun signInAgain_aboveTheRows_reachedByUp_withoutTakingTheFocusFirst() {
        showWithHint(needsReauth = true)
        rule.onNodeWithText(context.getString(R.string.reauth_banner)).assertExists()
        // Read out when it appears, as the focus stays on the rows.
        rule.onNodeWithTag(TAG_REAUTH_TEXT).assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite,
            ),
        )
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_REAUTH_SIGN_IN).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, signIns)
        assertEquals(emptyList<String>(), openedItems)
    }

    /** Offline with cards: a line above the rows says so, up reaches its button, and it says what became of the try. */
    @Test fun offlineWithData_saysSoAboveTheRows_andRetries() {
        var reconnect by mutableStateOf<ReconnectState?>(null)
        rule.setContent { TvTheme { TvHomeScreen(full, series, false, { retries++ }, {}, {}, reconnect = reconnect) } }
        rule.onNodeWithText(context.getString(R.string.tv_offline_hint)).assertExists()
        rule.onNodeWithTag(cardTag("c1")).assertIsFocused()
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_OFFLINE_RETRY).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, retries)
        reconnect = ReconnectState.Running
        rule.onNodeWithContentDescription(context.getString(R.string.connection_reconnecting)).assertExists()
        reconnect = ReconnectState.Done(online = false)
        rule.onNodeWithContentDescription(context.getString(R.string.tv_settings_reconnect_offline)).assertExists()
    }

    @Test fun online_thereIsNoOfflineLine() {
        show(full)
        rule.onNodeWithTag(TAG_OFFLINE_HINT).assertDoesNotExist()
    }

    /** The server answers while "Try again" has the focus: the line goes, the focus is back on the rows. */
    @Test fun theServerComesBack_theFocusGoesFromTheLineToTheRows() {
        var online by mutableStateOf(false)
        rule.setContent { TvTheme { TvHomeScreen(full, series, online, {}, {}, {}) } }
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_OFFLINE_RETRY).assertIsFocused()
        online = true
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_OFFLINE_HINT).assertDoesNotExist()
        rule.onNodeWithTag(cardTag("c2")).assertIsFocused()
    }

    @Test fun offlineWithoutData_saysWhatBecameOfTheTry() {
        rule.setContent { TvTheme { TvHomeScreen(StartUiState(), emptyList(), false, {}, {}, {}, reconnect = ReconnectState.Done(online = false)) } }
        rule.onNodeWithContentDescription(context.getString(R.string.tv_settings_reconnect_offline)).assertExists()
    }

    /**
     * Back from the player: the page shows its rows of before, and a moment later the title just heard brings a new row on top.
     * The focus was still on its way then; it must arrive all the same.
     */
    @Test fun comingBack_whileANewRowAppears_theFocusArrives() {
        val before = StartUiState(recentlyAdded = listOf(tvItem("r1"), tvItem("r2")))
        for (frames in 0..6) {
            assertFocusAfterANewRow(before, frames)
        }
    }

    private var homeState by mutableStateOf(StartUiState())
    private var homeShown by mutableStateOf(true)
    private var homeSet = false

    private fun assertFocusAfterANewRow(before: StartUiState, frames: Int) {
        homeState = before
        if (!homeSet) {
            homeSet = true
            rule.setContent {
                val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                TvTheme { if (homeShown) pages.SaveableStateProvider("home") { TvHomeScreen(homeState, emptyList(), true, {}, {}, {}) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
        homeShown = false
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        homeShown = true
        repeat(frames) { rule.mainClock.advanceTimeByFrame() }
        homeState = before.copy(continueItems = listOf(tvItem("c1")), nextInSeries = listOf(tvItem("n1")))
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
    }

    /** Not "loading" for ever: the page says it failed, "try again" loads, and a second failure brings the button back. */
    @Test fun whenTheFirstLoadFails_itSaysSo_andTriesAgain() {
        var failed by mutableStateOf(true)
        var reloads = 0
        rule.setContent { TvTheme { TvHomeScreen(StartUiState(), emptyList(), true, {}, {}, {}, syncing = true, firstLoadFailed = failed, onReload = { reloads++ }) } }
        rule.onNodeWithText(context.getString(R.string.library_load_failed)).assertExists()
        rule.onNodeWithTag(TAG_MESSAGE_ACTION).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(1, reloads)
        failed = false
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.tv_home_loading)).assertIsFocused()
        failed = true
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_MESSAGE_ACTION).assertIsFocused()
    }
}
