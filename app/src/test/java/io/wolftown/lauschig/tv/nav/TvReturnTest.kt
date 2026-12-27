package io.wolftown.lauschig.tv.nav

import io.wolftown.lauschig.tv.browse.TAG_FROM_START
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.assertIsFocused
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.wolftown.lauschig.tv.TV_QUALIFIERS
import io.wolftown.lauschig.tv.TvTheme
import io.wolftown.lauschig.tv.browse.TAG_PRIMARY
import io.wolftown.lauschig.tv.browse.TvItemScreen
import io.wolftown.lauschig.tv.common.cardTag
import io.wolftown.lauschig.tv.common.tvItem
import io.wolftown.lauschig.tv.home.TvHomeScreen
import io.wolftown.lauschig.tv.player.TAG_STAGE
import io.wolftown.lauschig.tv.player.TvPlayerScreen
import io.wolftown.lauschig.ui.detail.ItemDetailUiState
import io.wolftown.lauschig.ui.detail.PrimaryAction
import io.wolftown.lauschig.ui.player.PlayerScreenState
import io.wolftown.lauschig.ui.start.StartUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back from the player, with the navigation (and its fading pages) around the pages: the focus must end up on the page below. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = TV_QUALIFIERS)
class TvReturnTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val before = StartUiState(recentlyAdded = (1..8).map { tvItem("r$it") })
    private val after = before.copy(continueItems = listOf(tvItem("c1")), nextInSeries = listOf(tvItem("n1")))
    private val book = ItemDetailUiState(
        itemId = "b1", title = "The Book", found = true, seriesName = "Die drei", seriesSequence = "3", primary = PrimaryAction.Continue(null),
    )
    private var home by mutableStateOf(before)
    private lateinit var nav: NavHostController

    private fun show() = rule.setContent {
        nav = rememberNavController()
        TvTheme {
            NavHost(nav, "home") {
                composable("home") {
                    TvShell(TvSection.Home, onSection = {}, onPlayer = {}) { TvHomeScreen(home, emptyList(), true, {}, {}, {}) }
                }
                composable("item") {
                    TvItemScreen(book, false, onPrimary = { nav.navigate("player") }, onFromStart = { nav.navigate("player") }, onChapter = {}, onOpenSeries = {})
                }
                composable("player") {
                    // As the page does while its title is read.
                    var opening by remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) {
                        delay(100)
                        opening = false
                    }
                    TvPlayerScreen(
                        if (opening) PlayerScreenState(opening = true) else PlayerScreenState(itemId = "b1", title = "Book", chapterDurationSec = 60.0, bookRemainingSec = 600.0), null, 0,
                        onToggle = {}, onSeekBy = {}, onChapter = {}, onSpeed = {}, onSleep = {}, onExtendSleep = {},
                    )
                }
            }
        }
    }

    /** Play, listen, Back: the main button again, not the series line above it. Twice, as the first time leaves its traces. */
    @Test fun backOnTheTitlePage_theFocusIsOnTheMainButton() {
        show()
        rule.runOnUiThread { nav.navigate("item") }
        repeat(2) {
            rule.waitForIdle()
            rule.onNodeWithTag(TAG_PRIMARY).assertIsFocused()
            rule.onNodeWithTag(TAG_PRIMARY).performKeyInput { pressKey(Key.DirectionCenter) }
            rule.waitForIdle()
            rule.onNodeWithTag(TAG_STAGE).assertIsFocused()
            rule.runOnUiThread { nav.popBackStack() }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_PRIMARY).assertIsFocused()
    }

    /** The same from "From the start": back on that button, wherever the focus fell in between. */
    @Test fun backOnTheTitlePage_theFocusIsOnTheButtonThatWasPressed() {
        show()
        rule.runOnUiThread { nav.navigate("item") }
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_PRIMARY).performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag(TAG_FROM_START).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_STAGE).assertIsFocused()
        rule.runOnUiThread { nav.popBackStack() }
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_FROM_START).assertIsFocused()
    }

    /** New rows at every moment around the way back; -1: while the player is still open. */
    @Test fun theRowsChangeOnTheWayBack_theFocusArrives() {
        show()
        rule.onNodeWithTag(cardTag("r1")).assertIsFocused()
        rule.onNodeWithTag(cardTag("r1")).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        val wrong = mutableListOf<String>()
        for (frames in listOf(-1) + (0..12) + listOf(20, 30, 40, 45, 50, 60)) {
            home = before
            rule.waitForIdle()
            rule.onNodeWithTag(cardTag("r2")).assertIsFocused()
            rule.runOnUiThread { nav.navigate("player") }
            rule.waitForIdle()
            if (frames < 0) {
                home = after
                rule.waitForIdle()
            }
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread { nav.popBackStack() }
            repeat(frames.coerceAtLeast(0)) { rule.mainClock.advanceTimeByFrame() }
            home = after
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            val focused = rule.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.toString().take(60) }
            val ok = rule.onAllNodes(isFocused() and androidx.compose.ui.test.hasTestTag(cardTag("r2"))).fetchSemanticsNodes().isNotEmpty()
            if (!ok) {
                wrong += "$frames: $focused"
                rule.onNodeWithTag(cardTag("r2")).requestFocus()
                rule.waitForIdle()
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
