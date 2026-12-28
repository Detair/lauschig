package io.wolftown.lauschig.ui.common

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MenuItemStateTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theTitleOfAnOpenMenu_survivesARotation_withEveryField() {
        val full = ItemSummary("s", "b1", "Titel", "Wer", "Serie", "2", "/c.jpg", 0.4f, true, false, true, 7L, 12.5)
        val bare = ItemSummary("s", "b2", "Titel", null, null, null, null, 0f, false, false)
        var set: (ItemSummary?) -> Unit = {}
        var shown: ItemSummary? = null
        val tester = StateRestorationTester(rule)
        tester.setContent {
            var item by rememberMenuItem()
            set = { item = it }
            shown = item
            Text(item?.title.orEmpty())
        }
        for (item in listOf(full, bare, null)) {
            rule.runOnIdle { set(item) }
            tester.emulateSavedInstanceStateRestore()
            rule.runOnIdle { assertEquals(item, shown) }
        }
    }
}
