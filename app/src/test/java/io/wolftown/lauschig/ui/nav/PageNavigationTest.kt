package io.wolftown.lauschig.ui.nav

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.wolftown.lauschig.settings.TopLevelTab
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A page navigates only while it is on top: a second tap on a page that is fading out does nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PageNavigationTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var nav: NavHostController

    private fun show() = rule.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = Start) {
            composable<Start> { Text("start") }
            composable<Library> { Text("library") }
            composable<Search> { Text("search") }
            composable<Player> { Text("player") }
            composable<ItemDetail> { Text("detail ${it.toRoute<ItemDetail>().itemId}") }
        }
    }

    private fun stack() = nav.currentBackStack.value.mapNotNull { e ->
        val d = e.destination
        when {
            d.hasRoute<Start>() -> "start"
            d.hasRoute<Library>() -> "library"
            d.hasRoute<Search>() -> "search"
            d.hasRoute<Player>() -> "player"
            d.hasRoute<ItemDetail>() -> "detail:${e.toRoute<ItemDetail>().itemId}"
            else -> null
        }
    }

    private fun ui(block: () -> Unit) {
        rule.runOnUiThread(block)
        rule.waitForIdle()
    }

    private val top: NavBackStackEntry get() = nav.currentBackStackEntry!!

    @Test fun back_tappedTwice_leavesOnlyThatPage() {
        show()
        ui { nav.navigate(ItemDetail("a")); nav.navigate(ItemDetail("b")) }
        val page = top
        ui { nav.back(page); nav.back(page) }
        assertEquals(listOf("start", "detail:a"), stack())
    }

    @Test fun back_onTheLastPage_staysThere() {
        show()
        ui { nav.back(top) }
        assertEquals(listOf("start"), stack())
    }

    @Test fun open_tappedTwice_opensOnePage() {
        show()
        val page = rule.runOnIdle { top }
        ui { nav.open(page, ItemDetail("a")); nav.open(page, ItemDetail("a")) }
        assertEquals(listOf("start", "detail:a"), stack())
    }

    /** Two tiles hit at once: the first one counts. */
    @Test fun open_twoDifferentTitles_opensTheFirst() {
        show()
        val page = rule.runOnIdle { top }
        ui { nav.open(page, ItemDetail("a")); nav.open(page, ItemDetail("b")) }
        assertEquals(listOf("start", "detail:a"), stack())
    }

    @Test fun closePlayer_tappedTwice_keepsThePageUnderneath() {
        show()
        ui { nav.navigate(ItemDetail("a")); nav.navigate(Player) }
        ui { nav.closePlayer(); nav.closePlayer() }
        assertEquals(listOf("start", "detail:a"), stack())
    }

    @Test fun openInProgress_showsTheLibraryItself_andAsksForItsTab() {
        show()
        ui { nav.navigateToTab(TopLevelTab.Library) }
        ui { nav.navigate(ItemDetail("a")) }
        ui { nav.navigateToTab(TopLevelTab.Start) }
        // The library kept a title open; "see all" is about the list, not about that title.
        ui { nav.openInProgress() }
        assertEquals(listOf("start", "library"), stack())
        assertEquals("InProgress", top.savedStateHandle.get<String>("request.libraryTab"))
    }

    @Test fun openSearch_showsTheSearch_andHandsOverTheWords() {
        show()
        ui { nav.openSearch("der hobbit") }
        assertEquals(listOf("start", "search"), stack())
        assertEquals("der hobbit", top.savedStateHandle.get<String>("request.searchQuery"))
    }
}
