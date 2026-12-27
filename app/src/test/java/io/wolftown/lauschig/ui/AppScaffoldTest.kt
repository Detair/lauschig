package io.wolftown.lauschig.ui

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import io.wolftown.lauschig.sync.PositionJump
import io.wolftown.lauschig.sync.PositionJumpBus
import io.wolftown.lauschig.ui.common.PositionJumpSnackbar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val ONLINE = ConnectionState.Online("https://abs.example/".toHttpUrl(), ConnectionState.Via.PUBLIC)

private class FakePlayer(initial: PlayerUiState = PlayerUiState()) : PlayerController {
    override val state = MutableStateFlow(initial)
    val seeks = mutableListOf<Int>()
    val plays = mutableListOf<Triple<String, String, Double?>>()
    override fun play(serverId: String, itemId: String, startSec: Double?) { plays += Triple(serverId, itemId, startSec) }
    override fun togglePlayPause() {}
    override fun pause() {}
    override fun seekBy(deltaSec: Int) { seeks += deltaSec }
    val absSeeks = mutableListOf<Double>()
    override fun seekTo(globalSec: Double) { absSeeks += globalSec }
    override fun seekToChapter(index: Int) {}
    override fun setSpeed(speed: Float) {}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppScaffoldTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun turningBetweenBottomBarAndRail_keepsThePagesSavedState() {
        // A phone turned to landscape gets the rail (and back): the activity is recreated, and the page's saved state
        // (scroll positions, …) must find its place again in the other layout.
        val tester = StateRestorationTester(rule)
        var rail by mutableStateOf(false)
        tester.setContent {
            LauschigTheme {
                AppScaffold(ONLINE, miniPlayer = {}, navigationRail = rail) {
                    var count by rememberSaveable { mutableStateOf(0) }
                    Text("count $count", Modifier.clickable { count++ })
                }
            }
        }
        rule.onNodeWithText("count 0").performClick()
        rule.onNodeWithText("count 1").assertIsDisplayed()

        rail = true
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("count 1").assertIsDisplayed()

        rule.onNodeWithText("count 1").performClick()
        rail = false
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("count 2").assertIsDisplayed()
    }

    @Test
    fun bottomBar_hasFourItemsWithIconAndLabel() {
        rule.setContent { LauschigTheme { AppScaffold(ONLINE, miniPlayer = {}) { Text("content") } } }
        rule.onNodeWithText("Home").assertIsDisplayed()
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithText("Discover").assertIsDisplayed()
        rule.onNodeWithText("Search").assertIsDisplayed()
        rule.onAllNodesWithTag("navIcon", useUnmergedTree = true).assertCountEquals(4)
    }

    @Test
    fun bottomBar_showsTheGivenTabsInOrder() {
        rule.setContent {
            LauschigTheme {
                AppScaffold(ONLINE, miniPlayer = {}, tabs = listOf(TopLevelTab.Search, TopLevelTab.Start)) { Text("content") }
            }
        }
        rule.onAllNodesWithTag("navIcon", useUnmergedTree = true).assertCountEquals(2)
        rule.onNodeWithText("Library").assertDoesNotExist()
        val search = rule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot
        val home = rule.onNodeWithText("Home").fetchSemanticsNode().boundsInRoot
        assertTrue("Search comes first", search.left < home.left)
    }

    @Test
    fun rail_showsTheTabsOnTheSide_andTheMiniPlayer() {
        val clicked = mutableListOf<TopLevelTab>()
        rule.setContent {
            LauschigTheme {
                AppScaffold(ONLINE, miniPlayer = { Text("mini") }, navigationRail = true, onTabSelected = { clicked += it }) { Text("content") }
            }
        }
        rule.onNodeWithTag("navRail").assertIsDisplayed()
        rule.onAllNodesWithTag("navIcon", useUnmergedTree = true).assertCountEquals(4)
        rule.onNodeWithText("mini").assertIsDisplayed()
        rule.onNodeWithText("Library").performClick()
        assertEquals(listOf(TopLevelTab.Library), clicked)
    }

    @Test
    fun rail_hiddenWhereTheTabsAre() {
        rule.setContent { LauschigTheme { AppScaffold(ONLINE, miniPlayer = {}, navigationRail = true, showBottomBar = false) { Text("content") } } }
        rule.onNodeWithTag("navRail").assertDoesNotExist()
        rule.onNodeWithText("content").assertIsDisplayed()
    }

    @Test
    fun offlineState_showsBanner_onlineHidesIt() {
        var state by mutableStateOf<ConnectionState>(ConnectionState.Offline)
        rule.mainClock.autoAdvance = false
        rule.setContent { LauschigTheme { AppScaffold(state, miniPlayer = {}) { Text("content") } } }
        rule.onAllNodesWithTag("offlineBanner").assertCountEquals(0)
        rule.mainClock.advanceTimeBy(OFFLINE_BANNER_DELAY_MS + 100)
        rule.onNodeWithTag("offlineBanner").assertIsDisplayed()
        rule.onNodeWithContentDescription("Offline – downloaded titles only").assertIsDisplayed()

        rule.runOnUiThread { state = ONLINE }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onAllNodesWithTag("offlineBanner").assertCountEquals(0)
    }

    @Test
    fun setupRoute_showsNoOfflineBanner_afterDelay() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LauschigTheme {
                AppScaffold(ConnectionState.Offline, miniPlayer = {}, showBottomBar = false, showOfflineBanner = false) { Text("content") }
            }
        }
        rule.mainClock.advanceTimeBy(OFFLINE_BANNER_DELAY_MS + 100)
        rule.onAllNodesWithTag("offlineBanner").assertCountEquals(0)
    }

    @Test
    fun briefInitialOffline_thenOnline_neverShowsBanner() {
        var state by mutableStateOf<ConnectionState>(ConnectionState.Offline)
        rule.mainClock.autoAdvance = false
        rule.setContent { LauschigTheme { AppScaffold(state, miniPlayer = {}) { Text("content") } } }
        rule.mainClock.advanceTimeBy(OFFLINE_BANNER_DELAY_MS - 1_000)
        rule.onAllNodesWithTag("offlineBanner").assertCountEquals(0)
        rule.runOnUiThread { state = ONLINE }
        rule.mainClock.advanceTimeBy(OFFLINE_BANNER_DELAY_MS * 3)
        rule.onAllNodesWithTag("offlineBanner").assertCountEquals(0)
    }

    @Test
    fun positionJump_showsSnackbar_andUndoSeeksBack() {
        val bus = PositionJumpBus()
        val player = FakePlayer(PlayerUiState(itemId = "book1", positionSec = 4_000.0))
        rule.setContent {
            LauschigTheme {
                val host = remember { SnackbarHostState() }
                AppScaffold(ONLINE, miniPlayer = {}, snackbarHostState = host) { Text("content") }
                PositionJumpSnackbar(bus, player, serverId = "srv", hostState = host, titleOf = { _, key -> "Title of $key" }, goBack = { _, _ -> })
            }
        }
        bus.emit(PositionJump("other", 10.0, 500.0)) // another item: not shown while book1 is loaded
        bus.emit(PositionJump("book1", fromSec = 3_725.0, toSec = 4_000.0))
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("“Title of book1” continued on another device. Go back to 1:02:05?").assertIsDisplayed()

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { player.absSeeks.isNotEmpty() }
        assertEquals(listOf(3_725.0), player.absSeeks)
        assertEquals(emptyList<Int>(), player.seeks)
        rule.waitUntil(5_000) { bus.pending.value.none { it.itemId == "book1" } }
        assertEquals(listOf("other"), bus.pending.value.map { it.itemId })
    }

    @Test
    fun positionJump_withNoLoadedItem_undoPutsThePlaceBack_andPlaysNothing() {
        val bus = PositionJumpBus()
        val player = FakePlayer()
        val back = mutableListOf<Pair<String, PositionJump>>()
        rule.setContent {
            LauschigTheme {
                val host = remember { SnackbarHostState() }
                AppScaffold(ONLINE, miniPlayer = {}, snackbarHostState = host) { Text("content") }
                PositionJumpSnackbar(bus, player, serverId = "srv", hostState = host, titleOf = { _, _ -> null }, goBack = { sid, jump -> back += sid to jump })
            }
        }
        bus.emit(PositionJump("book2", fromSec = 60.0, toSec = 900.0))
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Continued on another device. Go back to 01:00?").assertIsDisplayed()
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { back.isNotEmpty() }
        assertEquals("srv" to PositionJump("book2", 60.0, 900.0), back.single())
        assertEquals(0, player.plays.size)
    }

    @Test
    fun reauthBanner_showsHintAndSignInAgainAction() {
        var clicks = 0
        rule.setContent {
            LauschigTheme { AppScaffold(ONLINE, miniPlayer = {}, showReauthBanner = true, onReauth = { clicks++ }) { Text("content") } }
        }
        rule.onNodeWithTag("reauthBanner").assertIsDisplayed()
        rule.onNodeWithText("Session expired – please sign in again").assertIsDisplayed()
        rule.onNodeWithText("Sign in again").performClick()
        assertEquals(1, clicks)
        rule.onNodeWithText("content").assertIsDisplayed() // local content stays visible
    }

    @Test
    fun reauthBanner_hiddenByDefault() {
        rule.setContent { LauschigTheme { AppScaffold(ONLINE, miniPlayer = {}) { Text("content") } } }
        rule.onAllNodesWithTag("reauthBanner").assertCountEquals(0)
    }

    /** Read out as it appears: the node was in the tree before, and it is a button to the connection page. */
    @Test
    fun offlineBanner_isAButton_andALiveRegionThatWasThere() {
        var banner by mutableStateOf<ConnectionBanner?>(null)
        var opened = 0
        rule.setContent { LauschigTheme { Column { FrameBanners(banner, false, {}, { opened++ }); Text("content") } } }
        val live = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val id = rule.onNode(live).fetchSemanticsNode().id
        assertTrue("without a banner it takes no room", rule.onNodeWithText("content").getUnclippedBoundsInRoot().top.value == 0f)
        rule.runOnIdle { banner = ConnectionBanner.OFFLINE }
        val shown = rule.onNodeWithTag("offlineBanner").assert(live).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals(id, shown.fetchSemanticsNode().id)
        shown.performClick()
        assertEquals(1, opened)
    }
}
