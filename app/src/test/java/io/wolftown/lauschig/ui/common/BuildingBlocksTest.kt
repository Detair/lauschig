package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.R
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** The parts every page shares: sheet, page header, download controls, short messages. A phone in landscape: 360 dp high. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w640dp-h360dp")
class BuildingBlocksTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun show(content: @Composable () -> Unit) = rule.setContent { LauschigTheme { content() } }

    @Test fun aSheetInLandscape_scrollsToItsLastRow_andItsTitleIsAHeading() {
        show { SheetColumn("Title") { repeat(12) { Text("row $it", Modifier.height(56.dp)) } } }
        rule.onNodeWithText("Title").assert(heading)
        rule.onNodeWithText("row 11").assertIsNotDisplayed().performScrollTo().assertIsDisplayed()
    }

    @Test fun pageHeader_theTitleIsAHeading_andTheArrowGoesBack() {
        show { PageHeader("Page", onBack = { calls += "back" }) }
        rule.onNodeWithText("Page").assert(heading)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), calls)
    }

    @Test fun settingsSection_isAHeading() {
        show { SettingsSection(R.string.settings_section_account) }
        rule.onNodeWithText("Account").assert(heading)
    }

    @Test fun initials_areNotReadOut() {
        show { Column { CoverArt(null, "Dark Days", Modifier.testTag("cover")) } }
        val initials = rule.onNodeWithText("DD", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(true, SemanticsProperties.HideFromAccessibility in initials.config)
    }

    private fun button(state: QuickDownload, offline: Boolean = false) = show {
        CompositionLocalProvider(LocalOfflineDimming provides offline) {
            DownloadIconButton(state, { calls += "download" }, { calls += "delete" }, onPause = { calls += "pause" }, onMobile = { calls += "mobile" })
        }
    }

    private fun clickLabel() = rule.onNodeWithTag("downloadButton").fetchSemanticsNode().config[SemanticsActions.OnClick].label

    @Test fun theRing_pauses() {
        button(QuickDownload.Active(40, hasPartialData = true))
        assertEquals("Pause download", clickLabel())
        rule.onNodeWithTag("downloadButton").performClick()
        assertEquals(listOf("pause"), calls)
    }

    @Test fun waitingForWifi_saysSo_andOffersMobileData() {
        button(QuickDownload.Active(null, waitsForWifi = true))
        rule.onNodeWithContentDescription("Waiting for Wi-Fi").assertExists()
        rule.onNodeWithTag("downloadButton").performClick()
        assertEquals(emptyList<String>(), calls)
        rule.onNodeWithTag("downloadOverMobile").performClick()
        rule.onNodeWithTag("downloadOverMobile").assertDoesNotExist()
        assertEquals(listOf("mobile"), calls)
    }

    @Test fun waitingForWifi_offline_onlyCancels() {
        button(QuickDownload.Active(null, waitsForWifi = true), offline = true)
        rule.onNodeWithTag("downloadButton").performClick()
        rule.onNodeWithTag("downloadOverMobile").assertDoesNotExist()
        rule.onNodeWithTag("cancelWaiting").performClick()
        assertEquals(listOf("delete"), calls)
    }

    private fun rows(state: QuickDownload) = show {
        Column {
            DownloadActionRowsContent(state, { calls += "download" }, { calls += "pause" }, { calls += "mobile" }, { calls += "delete" })
        }
    }

    @Test fun menu_pausesARunningDownload_andCancellingAsksOnceSomethingIsLoaded() {
        rows(QuickDownload.Active(40, hasPartialData = true))
        rule.onNodeWithText("Pause download").performClick()
        rule.onNodeWithText("Cancel download").performClick()
        assertEquals(listOf("pause"), calls)
        rule.onNodeWithTag("confirmDelete").performClick()
        assertEquals(listOf("pause", "delete"), calls)
    }

    @Test fun menu_waitingForWifi_offersMobileData_andCancelsWithoutAQuestion() {
        rows(QuickDownload.Active(null, waitsForWifi = true))
        rule.onNodeWithText("Download now over mobile data").performClick()
        rule.onNodeWithText("Cancel download").performClick()
        assertEquals(listOf("mobile", "delete"), calls)
    }

    private fun messages() = AppMessages(CoroutineScope(Dispatchers.Unconfined))

    @Test fun message_isUndoneOnce_andNotAfterANewerOne() {
        val m = messages()
        m.show(R.string.queue_cleared) { calls += "old" }
        val old = m.current.value!!
        m.show(R.string.bookmark_deleted) { calls += "new" }
        m.undo(old)
        assertEquals(emptyList<String>(), calls)
        val new = m.current.value!!
        m.undo(new)
        m.undo(new)
        assertEquals(listOf("new"), calls)
        assertNull(m.current.value)
    }

    @Test fun message_aFailingUndo_doesNoHarm() {
        val m = messages()
        m.show(R.string.queue_cleared) { error("database gone") }
        m.undo(m.current.value!!)
        assertNull(m.current.value)
    }

    @Test fun snackbar_showsTheMessage_andUndoes() {
        val m = messages()
        show {
            val host = remember { SnackbarHostState() }
            AppMessageSnackbar(m, host)
            Box { SnackbarHost(host) }
        }
        rule.runOnIdle { m.show(R.string.bookmark_deleted) { calls += "undo" } }
        rule.onNodeWithText("Bookmark deleted").assertIsDisplayed()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(listOf("undo"), calls)
        assertNull(m.current.value)
    }

    @Test fun snackbar_withoutUndo_isJustTheText() {
        val m = messages()
        var shown by mutableStateOf(true)
        show {
            val host = remember { SnackbarHostState() }
            if (shown) AppMessageSnackbar(m, host)
            Box { SnackbarHost(host) }
        }
        rule.runOnIdle { m.show(R.string.queue_added) }
        rule.onNodeWithText("Undo").assertDoesNotExist()
        rule.runOnIdle { shown = false }
    }
}
