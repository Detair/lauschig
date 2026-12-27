package io.wolftown.lauschig.ui.common

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.catalog.Facet
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MenusSurviveRotationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun anOpenMenu_isStillOpen_andAClosedOneStaysClosed() {
        val tester = StateRestorationTester(rule)
        tester.setContent { LauschigTheme { TagFilterChip(listOf(Facet("Krimi", 3, "1")), null, {}) } }
        rule.onNodeWithTag("tagFilter").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("tag:Krimi").assertExists().performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("tag:Krimi").assertDoesNotExist()
    }
}
