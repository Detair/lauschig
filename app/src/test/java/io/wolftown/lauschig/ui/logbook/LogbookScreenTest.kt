package io.wolftown.lauschig.ui.logbook

import android.app.Application
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.history.LogbookEntry
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h2000dp")
class LogbookScreenTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.of(2026, 11, 28)

    private fun item(id: String, known: Boolean = true, thisDevice: Boolean = true, approx: Boolean = false, reason: String? = null) = LogbookItem(
        LogbookEntry(
            id, "s", if (known) "li_1" else "", 1_795_000_000_000L, 1_795_000_600_000L, 11_525.0, 12_125.0, 600.0,
            deviceName = if (thisDevice) null else "Abs Web", thisDevice = thisDevice, startApproximate = approx, endReason = reason,
        ),
        title = if (known) "Das Buch" else "Gelöscht", coverPath = null, coverVersion = 0, chapterTitle = "Kapitel 7".takeIf { known }, known = known,
    )

    private fun state(vararg days: LogbookDay, hasOlder: Boolean = false, online: Boolean = true, canFilter: Boolean = false) =
        LogbookUiState(loading = false, days = days.toList(), hasOlder = hasOlder, online = online, today = today, canFilter = canFilter, filtered = canFilter)

    @Test fun days_areHeadedTodayYesterdayAndTheDate_rowsShowWhatWasHeard() {
        rule.setContent {
            LauschigTheme {
                LogbookScreen(
                    state(
                        LogbookDay(today, listOf(item("a", reason = ListenLogEntity.END_SLEEP_TIMER))),
                        LogbookDay(today.minusDays(1), listOf(item("b", thisDevice = false, approx = true))),
                        LogbookDay(LocalDate.of(2026, 11, 3), listOf(item("c"))),
                        hasOlder = true,
                    ),
                    onBack = {},
                )
            }
        }
        rule.onNodeWithText("Today").assertExists()
        rule.onNodeWithText("Yesterday").assertExists()
        rule.onNodeWithTag("logbookDay:2026-11-03").assertExists()
        rule.onNodeWithTag("logbookOlder").assertExists()
        rule.onNodeWithTag("logbookOffline").assertDoesNotExist()
        rule.onNodeWithTag("logbookFilter").assertDoesNotExist()
        // One sentence per row for TalkBack: title, place, chapter, time, device, end reason.
        val a = rule.onNodeWithTag("logbook:a").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(a, a.contains("Das Buch") && a.contains("3:12:05 → 3:22:05") && a.contains("Kapitel 7") && a.contains("This device") && a.contains("Sleep timer"))
        val b = rule.onNodeWithTag("logbook:b").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(b, b.contains("about 3:12:05") && b.contains("Abs Web"))
    }

    @Test fun emptyLog_saysSo_andOfflineHints() {
        rule.setContent { LauschigTheme { LogbookScreen(state(online = false), onBack = {}) } }
        rule.onNodeWithTag("logbookEmpty").assertExists()
        rule.onNodeWithText("Nothing heard yet.").assertExists()
        rule.onNodeWithText("What you listen to shows up here as an entry.").assertExists()
        rule.onNodeWithTag("logbookOffline").assertExists()
    }

    @Test fun filter_isThereWhenOpenedFromATitle_andSwitches() {
        val switched = mutableListOf<Boolean>()
        rule.setContent { LauschigTheme { LogbookScreen(state(LogbookDay(today, listOf(item("a"))), canFilter = true), onBack = {}, onFilter = { switched += it }) } }
        rule.onNodeWithText("Only this title").performClick()
        assertEquals(listOf(false), switched)
    }

    @Test fun aTap_opensTheSheet_withBothActions_theStartFirst() {
        val jumps = mutableListOf<Pair<String, Boolean>>()
        rule.setContent {
            LauschigTheme { LogbookScreen(state(LogbookDay(today, listOf(item("a")))), onBack = {}, onJump = { i, fromStart -> jumps += i.entry.id to fromStart }) }
        }
        rule.onNodeWithTag("logbook:a").performClick()
        rule.onNodeWithTag("logbookSheet").assertExists()
        rule.onNodeWithTag("logbookFromStart").assertIsEnabled()
        rule.onNodeWithTag("logbookFromEnd").assertIsEnabled()
        rule.onNodeWithTag("logbookFromStart").performClick()
        rule.waitForIdle()
        assertEquals(listOf("a" to true), jumps)
        rule.onNodeWithTag("logbook:a").performClick()
        rule.onNodeWithTag("logbookFromEnd").performClick()
        rule.waitForIdle()
        assertEquals(listOf("a" to true, "a" to false), jumps)
    }

    @Test fun bothJumps_areActionsOfTheRow_forTalkBack() {
        val jumps = mutableListOf<Boolean>()
        rule.setContent { LauschigTheme { LogbookScreen(state(LogbookDay(today, listOf(item("a")))), onBack = {}, onJump = { _, fromStart -> jumps += fromStart }) } }
        val actions = rule.onNodeWithTag("logbook:a").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Listen from the start of this entry", "Listen from the end of this entry"), actions.map { it.label })
        actions.forEach { it.action() }
        assertEquals(listOf(true, false), jumps)
    }

    @Test fun aTitleTheDeviceDoesNotKnow_hasItsActionsOff() {
        rule.setContent { LauschigTheme { LogbookScreen(state(LogbookDay(today, listOf(item("gone", known = false)))), onBack = {}, onJump = { _, _ -> error("no jump") }) } }
        rule.onNode(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions).and(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "logbook:gone"))).assertExists()
        rule.onNodeWithTag("logbook:gone").performClick()
        rule.onNodeWithTag("logbookFromStart").assertIsNotEnabled()
        rule.onNodeWithTag("logbookFromEnd").assertIsNotEnabled()
        rule.onNodeWithText("This title is no longer on this device.").assertExists()
    }
}
