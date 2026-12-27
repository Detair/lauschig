package io.wolftown.lauschig.ui.start

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class StartHeaderTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theAppsName_isAHeading_andTheGearOpensTheSettings() {
        var opened = 0
        rule.setContent { LauschigTheme { StartHeader({ opened++ }) } }
        rule.onNodeWithText("Lauschig").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithTag("openSettings").performClick()
        assertEquals(1, opened)
    }
}
