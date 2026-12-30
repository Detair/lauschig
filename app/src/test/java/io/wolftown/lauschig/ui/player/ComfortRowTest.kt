package io.wolftown.lauschig.ui.player

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasText
import io.wolftown.lauschig.playback.SleepMode
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.playback.SleepTimerMachine
import io.wolftown.lauschig.playback.SleepTimerUi
import io.wolftown.lauschig.ui.LauschigTheme
import io.wolftown.lauschig.ui.common.ChoiceTileHeight
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h1200dp")
class ComfortRowTest {
    @get:Rule val rule = createComposeRule()

    @Test fun runningTimer_showsCountdown_andShakeHint() {
        val state = ComfortUiState(sleep = SleepTimerUi(SleepMode.Minutes(30), remainingMs = 754_200, shakeToExtend = false))
        rule.setContent { LauschigTheme { ComfortRowForTest(state, {}, {}, {}, {}) } }
        rule.onNodeWithTag("sleepButton").assert(hasText("Sleep")).assert(hasText("12:35"))
        rule.onNodeWithContentDescription("Sleep timer: 12:35 left").assertExists()
        rule.onNodeWithTag("shakeHint").assertDoesNotExist()
    }

    @Test fun lastMinute_showsShakeHint() {
        val state = ComfortUiState(sleep = SleepTimerUi(SleepMode.EndOfChapter, remainingMs = 30_000, shakeToExtend = true))
        rule.setContent { LauschigTheme { ComfortRowForTest(state, {}, {}, {}, {}) } }
        rule.onNodeWithContentDescription("Sleep timer: end of chapter, 00:30 left").assertExists()
        rule.onNodeWithTag("shakeHint").assertExists()
    }

    @Test fun sleepSheet_chimeSwitch() {
        val chimes = mutableListOf<Boolean>()
        rule.setContent {
            LauschigTheme {
                androidx.compose.foundation.layout.Row {
                    ComfortButtons(ComfortUiState(sleepChime = true), {}, {}, {}, {}, onSleepChime = { chimes += it })
                }
            }
        }
        rule.onNodeWithTag("sleepButton").performClick()
        rule.onNodeWithTag("sleepChimeSwitch").assertIsOn().performClick()
        assertEquals(listOf(false), chimes)
    }

    @Test fun sleepSheet_startsAndCancels() {
        val modes = mutableListOf<SleepMode>()
        var cancels = 0
        rule.setContent {
            LauschigTheme {
                ComfortRowForTest(ComfortUiState(sleep = SleepTimerUi(SleepMode.Minutes(15), 60_000_0, false)), { modes += it }, { cancels++ }, {}, {})
            }
        }
        rule.onNodeWithTag("sleepButton").performClick()
        rule.onNodeWithTag("sleep:chapter").performClick()
        assertEquals(listOf<SleepMode>(SleepMode.EndOfChapter), modes)
        rule.onNodeWithTag("sleepButton").performClick()
        rule.onNodeWithTag("sleepCancel").performClick()
        assertEquals(1, cancels)
    }

    /** At night the choices must be easy to tell apart and to hit: large tiles, also with large text, none cut off. */
    @Test fun sleepSheet_choicesAreLargeTiles() = largeTiles(1f)

    @Test fun sleepSheet_choicesAreLargeTiles_withLargeText() = largeTiles(2f)

    private fun largeTiles(fontScale: Float) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale) // the sheet is a window of its own: it takes the device's
        rule.setContent { LauschigTheme { ComfortRowForTest(ComfortUiState(sleep = SleepTimerUi(SleepMode.Minutes(30), 754_200, false)), {}, {}, {}, {}) } }
        rule.onNodeWithTag("sleepButton").performClick()
        (SleepTimerMachine.DURATIONS_MIN.map { "sleep:$it" } + "sleep:chapter").forEach { tag ->
            rule.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(ChoiceTileHeight).assertWidthIsAtLeast(88.dp).assertIsDisplayed()
        }
        rule.onNodeWithTag("sleep:30").assertIsSelected().assertContentDescriptionEquals("30 min")
        rule.onNodeWithTag("sleep:45").assertIsNotSelected().assertContentDescriptionEquals("45 min")
        rule.onNodeWithTag("sleepCancel").performScrollTo().assertHeightIsAtLeast(56.dp)
    }

    @Test fun audioSheet_skipSilenceAndBoost() {
        val skips = mutableListOf<Boolean>()
        val boosts = mutableListOf<Int?>()
        rule.setContent { LauschigTheme { ComfortRowForTest(ComfortUiState(skipSilence = false, titleBoostDb = 6, defaultBoostDb = 3), {}, {}, { skips += it }, { boosts += it }) } }
        rule.onNodeWithTag("sleepButton").assert(hasText("Sleep")).assert(hasText("Off")) // no timer: name and "off" …
        rule.onNodeWithContentDescription("Sleep timer: off").assertExists() // … described with the full name
        rule.onNodeWithTag("audioButton").assert(hasText("Sound")).assert(hasText("+6 dB")) // the title's boost
        rule.onNodeWithTag("audioButton").performClick()
        rule.onNodeWithTag("skipSilence").performClick()
        rule.onNodeWithText("Default (+3 dB)").assertExists()
        rule.onNodeWithTag("boost:9").performClick()
        rule.onNodeWithTag("boost:default").performClick()
        assertEquals(listOf(true), skips)
        assertEquals(listOf<Int?>(9, null), boosts)
    }

    @androidx.compose.runtime.Composable
    private fun ComfortRowForTest(
        state: ComfortUiState, onStart: (SleepMode) -> Unit, onCancel: () -> Unit, onSkip: (Boolean) -> Unit, onBoost: (Int?) -> Unit,
    ) = androidx.compose.foundation.layout.Column {
        androidx.compose.foundation.layout.Row { ComfortButtons(state, onStart, onCancel, onSkip, onBoost) }
        ShakeHint(state)
    }

    @Test fun soundTile_value_saysWhatIsOn() {
        rule.setContent {
            LauschigTheme {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.foundation.layout.Row { ComfortButtons(ComfortUiState(defaultBoostDb = 3), {}, {}, {}, {}) }
                    androidx.compose.foundation.layout.Row(Modifier.testTag("second")) { ComfortButtons(ComfortUiState(skipSilence = true), {}, {}, {}, {}) }
                }
            }
        }
        rule.onAllNodesWithTag("audioButton")[0].assert(hasText("+3 dB")) // the default boost applies to the title
        rule.onAllNodesWithTag("audioButton")[1].assert(hasText("No silence"))
        rule.onAllNodesWithContentDescription("Sound: Skip silence").assertCountEquals(1)
    }

    @Test fun audioSheet_compressorSwitch_andTheTileSaysNight() {
        val on = mutableListOf<Boolean>()
        rule.setContent {
            LauschigTheme {
                androidx.compose.foundation.layout.Row { ComfortButtons(ComfortUiState(compressor = true), {}, {}, {}, {}, onCompressor = { on += it }) }
            }
        }
        rule.onNodeWithTag("audioButton").assert(hasText("Night"))
        rule.onNodeWithContentDescription("Sound: Speech focus & night compression").assertExists()
        rule.onNodeWithTag("audioButton").performClick()
        rule.onNodeWithTag("compressor").assertIsOn().performClick()
        assertEquals(listOf(false), on)
    }
}
