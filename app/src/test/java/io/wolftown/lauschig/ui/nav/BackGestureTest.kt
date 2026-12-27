package io.wolftown.lauschig.ui.nav

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What is on screen while the finger holds the back gesture: the page underneath is blue, the one being left is red. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackGestureTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var nav: NavHostController
    private lateinit var back: OnBackPressedDispatcher
    private lateinit var view: View

    private fun show(open: Any) {
        val scope = AccountPagesScope()
        rule.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            view = LocalView.current
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AccountPages("a", scope) { pages ->
                    nav = pages.controller
                    AccountNavHost(pages, startDestination = Start) {
                        composable<Start> { Box(Modifier.fillMaxSize().background(Color.Blue)) }
                        composable<Settings> { Box(Modifier.fillMaxSize().background(Color.Red)) }
                        composable<Player> { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }
        rule.runOnIdle { nav.navigate(open) }
        rule.waitForIdle()
    }

    private fun event(progress: Float) = BackEventCompat(0f, 100f, progress, BackEventCompat.EDGE_LEFT)

    /** Holds the gesture at [progress]; red and blue in the middle of the screen, 0 to 255. */
    private fun hold(progress: Float): Pair<Int, Int> {
        rule.runOnUiThread { back.dispatchOnBackProgressed(event(progress)) }
        rule.waitForIdle()
        return rule.runOnUiThread<Pair<Int, Int>> {
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            val c = picture.getPixel(view.width / 2, view.height / 2)
            android.graphics.Color.red(c) to android.graphics.Color.blue(c)
        }
    }

    @Test fun thePageLeft_andTheOneUnderneath_areNeverSeenTogether() {
        show(Settings)
        assertEquals(255 to 0, hold(0f).also { rule.runOnUiThread { back.dispatchOnBackStarted(event(0f)) } })
        val seen = listOf(0.1f, 0.2f, 0.4f, 0.6f, 0.8f, 0.95f).associateWith { hold(it) }
        seen.forEach { (at, c) -> assertTrue("both pages at $at: $seen", minOf(c.first, c.second) <= 8) }
        assertTrue("the page left fades: $seen", seen.getValue(0.1f).first in 20..235)
        assertTrue("the page underneath comes: $seen", seen.getValue(0.95f).second > 150)
    }

    @Test fun underThePlayer_thePageIsThereAtOnce() {
        show(Player)
        rule.runOnUiThread { back.dispatchOnBackStarted(event(0f)) }
        for (at in listOf(0.1f, 0.5f, 0.9f)) assertEquals("at $at", 0 to 255, hold(at))
    }
}
