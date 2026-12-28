package io.wolftown.lauschig.ui.nav

import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import io.wolftown.lauschig.admin.ServerAdminRoute
import io.wolftown.lauschig.cleanup.CleanupRoute
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.settings.NavigationSettingsRoute
import io.wolftown.lauschig.settings.SettingsRoute
import io.wolftown.lauschig.settings.TopLevelTab
import io.wolftown.lauschig.ui.achievements.AchievementsRoute
import io.wolftown.lauschig.ui.adaptive.AdoptOuterPageIntoPane
import io.wolftown.lauschig.ui.adaptive.ListDetailPane
import io.wolftown.lauschig.ui.adaptive.ReadableWidth
import io.wolftown.lauschig.ui.adaptive.closeDetailPane
import io.wolftown.lauschig.ui.browse.BrowseRoute
import io.wolftown.lauschig.ui.collections.CollectionRoute
import io.wolftown.lauschig.ui.connection.ConnectionStatusRoute
import io.wolftown.lauschig.ui.library.LibraryTab
import io.wolftown.lauschig.ui.tvsetup.TvHandoverRoute
import io.wolftown.lauschig.ui.discover.DiscoverRoute
import io.wolftown.lauschig.ui.downloads.DownloadsRoute
import io.wolftown.lauschig.ui.library.LibraryRoute
import io.wolftown.lauschig.ui.logbook.LogbookRoute
import io.wolftown.lauschig.ui.podcast.ItemDetailEntry
import io.wolftown.lauschig.ui.profiles.ProfilePickerRoute
import io.wolftown.lauschig.ui.review.YearReviewRoute
import io.wolftown.lauschig.ui.search.SearchRoute
import io.wolftown.lauschig.ui.setup.SetupRoute
import io.wolftown.lauschig.ui.start.StartRoute
import io.wolftown.lauschig.ui.stats.StatsRoute
import io.wolftown.lauschig.ui.welcome.WelcomeRoute

/**
 * [startDestination] is [Setup] when there is no account and the chosen start tab otherwise (decided from the local
 * stores, never from the network). The host lives as long as its account's pages ([AccountPages]): the first sign-in leads to new
 * ones. After a successful login [Setup] is removed from the back stack.
 * [Setup] is also opened on top of the app from the "sign in again" hint; it is then pre-filled from the account.
 */
@Composable
fun AppNavHost(
    pages: AccountNavigation,
    startDestination: Any,
    modifier: Modifier = Modifier,
    /** The user's start screen (route of the chosen start tab), where the first sign-in leads. */
    homeRoute: Any = Start,
    /** The app's snackbars (Start tells of a new achievement there). */
    snackbarHost: SnackbarHostState? = null,
    /** Opens the profile sheet (Settings). */
    onOpenProfiles: () -> Unit = {},
    /** In the start page's header, beside the gear: the way to the profiles, if there are several. */
    startHeader: @Composable () -> Unit = {},
) {
    val navController = pages.controller
    // With two panes, a title that sits on the outer stack above the library or search moves into their detail pane.
    AdoptOuterPageIntoPane(navController)
    AccountNavHost(pages, startDestination, modifier) {
        composable<Start> { page -> StartRoute(onOpenItem = { navController.open(page, ItemDetail(it)) }, onOpenSettings = { navController.open(page, Settings) }, onOpenLibrary = { navController.navigateToTab(TopLevelTab.Library) }, onOpenInProgress = navController::openInProgress, onOpenDiscover = { navController.navigateToTab(TopLevelTab.Discover) }, onOpenStats = { navController.open(page, Stats) }, snackbarHost = snackbarHost, onOpenAchievements = { navController.open(page, AchievementsPage) { launchSingleTop = true } }, onOpenReview = { navController.open(page, YearReviewPage(it)) { launchSingleTop = true } }, headerAction = startHeader) }
        composable<Settings> { page ->
            ReadableWidth {
                SettingsRoute(
                    onBack = { navController.back(page) },
                    onOpenCleanup = { navController.open(page, Cleanup) },
                    onOpenDownloads = { navController.open(page, Downloads) },
                    onOpenConnection = { navController.open(page, ConnectionStatus) },
                    onOpenTvSetup = { navController.open(page, TvSetup) },
                    onOpenAdmin = { navController.open(page, ServerAdmin) },
                    onOpenNavigation = { navController.open(page, NavigationSettings) },
                    onOpenStats = { navController.open(page, Stats) },
                    onOpenLogbook = { navController.open(page, Logbook()) },
                    onOpenProfiles = onOpenProfiles,
                )
            }
        }
        composable<NavigationSettings> { page -> ReadableWidth { NavigationSettingsRoute(onBack = { navController.back(page) }) } }
        composable<ConnectionStatus> { page -> ReadableWidth { ConnectionStatusRoute(onBack = { navController.back(page) }, onChangeAddresses = { navController.open(page, Setup(SetupMode.ADDRESSES)) { launchSingleTop = true } }) } }
        composable<TvSetup> { page -> ReadableWidth { TvHandoverRoute(onBack = { navController.back(page) }) } }
        composable<ServerAdmin> { page -> ReadableWidth { ServerAdminRoute(onBack = { navController.back(page) }) } }
        composable<Downloads> { page ->
            // An episode's details are its podcast's page.
            ReadableWidth {
                DownloadsRoute(onBack = { navController.back(page) }, onOpenItem = { key -> navController.open(page, ItemDetail(PlayableKey.parse(key).libraryItemId)) })
            }
        }
        composable<Cleanup> { page -> ReadableWidth { CleanupRoute(onBack = { navController.back(page) }) } }
        composable<Stats> { page ->
            ReadableWidth {
                StatsRoute(
                    onBack = { navController.back(page) }, onOpenItem = { navController.open(page, ItemDetail(it)) },
                    onOpenAchievements = { navController.open(page, AchievementsPage) { launchSingleTop = true } },
                    onOpenReview = { navController.open(page, YearReviewPage(it)) { launchSingleTop = true } },
                    onOpenLogbook = { navController.open(page, Logbook()) },
                )
            }
        }
        composable<Logbook> { page -> ReadableWidth { LogbookRoute(onBack = { navController.back(page) }) } }
        composable<AchievementsPage> { page -> ReadableWidth { AchievementsRoute(onBack = { navController.back(page) }) } }
        // Over the whole window: the frame hides its tabs and the mini player (see isOnYearReview); the story centres itself.
        composable<YearReviewPage> { page -> YearReviewRoute(onClose = { navController.back(page) }) }
        // Library and Search are the ListDetailPane hosts (see isPaneHost): keep them in step.
        composable<Library> { page ->
            // Wide windows: the details of a title open beside the library (see ListDetailPane).
            ListDetailPane(navController, page, listShare = 0.45f, list = { open ->
                LibraryRoute(
                    requestedTab = page.savedStateHandle.request(LIBRARY_TAB), onRequestedTabShown = { page.savedStateHandle.answered(LIBRARY_TAB) },
                    onOpenItem = open.openItem,
                    onOpenCollection = open.openCollection,
                    onOpenDownloads = { navController.open(page, Downloads) { launchSingleTop = true } },
                )
            })
        }
        composable<Collection> { page -> CollectionRoute(onBack = { navController.back(page) }, onOpenItem = { navController.open(page, ItemDetail(it)) }) }
        composable<Discover> { page ->
            DiscoverRoute(
                onOpenItem = { navController.open(page, ItemDetail(it)) },
                onOpenBrowse = { kind, name -> navController.open(page, Browse(kind, name)) },
            )
        }
        composable<Search> { page ->
            ListDetailPane(navController, page, listShare = 0.4f, list = { open ->
                SearchRoute(
                    onOpenItem = open.openItem, onOpenBrowse = open.openBrowse,
                    requestedQuery = page.savedStateHandle.request(SEARCH_QUERY), onRequestedQueryShown = { page.savedStateHandle.answered(SEARCH_QUERY) },
                )
            })
        }
        composable<ItemDetail> { page ->
            ReadableWidth {
                ItemDetailEntry(
                    onBack = { navController.back(page) },
                    onOpenItem = { navController.open(page, ItemDetail(it)) },
                    onOpenBrowse = { kind, name -> navController.open(page, Browse(kind, name)) },
                    onOpenLogbook = { navController.open(page, Logbook(it)) },
                )
            }
        }
        composable<Browse> { page ->
            BrowseRoute(
                onBack = { navController.back(page) },
                onOpenItem = { navController.open(page, ItemDetail(it)) },
                onOpenBrowse = { kind, name -> navController.open(page, Browse(kind, name)) },
            )
        }
        // The player itself is PlayerOverlay, a layer above the whole frame (see AppRoot); this destination draws nothing.
        // Its fade-in (of nothing) lasts as long as the player's slide, which keeps the page beneath until it is covered.
        composable<Player>(
            enterTransition = { fadeIn(tween(PLAYER_SLIDE_MS + 50)) },
            popExitTransition = { ExitTransition.None },
        ) {
            Box(Modifier.fillMaxSize())
        }
        composable<Setup> { page ->
            ReadableWidth {
                SetupRoute(onDone = { navController.finishSetup(homeRoute) }, onBack = { navController.back(page) })
            }
        }
        composable<Welcome> { page ->
            WelcomeRoute(onDone = { navController.open(page, Setup()) { popUpTo<Welcome> { inclusive = true } } })
        }
        composable<ProfilePicker> { page ->
            ReadableWidth {
                ProfilePickerRoute(
                    onAdd = { navController.open(page, Setup(SetupMode.ADD_PROFILE)) { launchSingleTop = true } },
                    // The last one was removed here: only the sign-in is left.
                    onNoneLeft = { navController.open(page, Setup()) { popUpTo<ProfilePicker> { inclusive = true } } },
                    onSignIn = { navController.open(page, Setup.unlock(it)) { launchSingleTop = true } },
                )
            }
        }
    }
}

/** The player's own actions, used by [PlayerOverlay]: close, and details that replace the player. */
fun NavHostController.closePlayer() {
    // While it slides away it still takes taps: a second one must not close the page underneath.
    if (isOnPlayer()) popBackStack()
}

/** The details replace the player, so "back" from them returns to where the player was opened from. */
fun NavHostController.openDetailsFromPlayer(itemId: String) {
    if (isOnPlayer()) navigate(ItemDetail(PlayableKey.parse(itemId).libraryItemId)) { popUpTo<Player> { inclusive = true } }
}

private fun NavHostController.isOnPlayer(): Boolean = currentDestination?.hasRoute<Player>() == true

/**
 * After a sign-in. Re-auth (opened on top of the app): just go back. First setup: Setup is replaced by the user's start
 * screen [home], which also becomes the graph's start destination, so "back" from another tab returns to it and the
 * tab switches pop up to it instead of piling up.
 */
fun NavHostController.finishSetup(home: Any) {
    if (previousBackStackEntry != null) {
        popBackStack()
        return
    }
    graph.setStartDestination(home)
    navigate(home) { popUpTo<Setup> { inclusive = true } }
}

/** Outside the app's frame: the welcome, the sign-in or the question which profile, without tabs, mini player and hints over them. */
@Composable
fun NavHostController.isOnSetup(): Boolean =
    currentBackStackEntryAsState().value?.destination?.let { it.hasRoute<Setup>() || it.hasRoute<ProfilePicker>() || it.hasRoute<Welcome>() } == true

/** The year in review is shown: a story over the whole window, without the frame's tabs and mini player. */
@Composable
fun NavHostController.isOnYearReview(): Boolean =
    currentBackStackEntryAsState().value?.destination?.hasRoute<YearReviewPage>() == true

@Composable
fun NavHostController.currentTab(): TopLevelTab? {
    val dest = currentBackStackEntryAsState().value?.destination ?: return TopLevelTab.Start
    return dest.tabRoot()
}

/**
 * The root entry of the tab the user is in. A tab switch pops everything above the home tab (the graph's start), so the
 * stack holds the home root and at most one other tab root: that one if present, else home.
 */
private fun NavHostController.activeTabRoot(): NavBackStackEntry? {
    val home = graph.findStartDestination().tabRoot()
    val roots = TopLevelTab.entries.mapNotNull { t -> runCatching { getBackStackEntry(t.route()) }.getOrNull() }
    return roots.firstOrNull { it.destination.tabRoot() != home } ?: roots.firstOrNull()
}

/** The tab whose root page [this] is, null for any other page. */
private fun NavDestination.tabRoot(): TopLevelTab? = when {
    hasRoute<Start>() -> TopLevelTab.Start
    hasRoute<Library>() -> TopLevelTab.Library
    hasRoute<Discover>() -> TopLevelTab.Discover
    hasRoute<Search>() -> TopLevelTab.Search
    else -> null
}

/**
 * Opens [tab] with the pages it had (each tab keeps its own stack). Tapping the tab the user is in – also with a page
 * such as Settings or a title above its root – returns to its root instead (Material navigation): its own page, with
 * Library's and Search's detail pane (two panes) back to empty. At the root of a one-pane tab nothing changes.
 */
fun NavHostController.navigateToTab(tab: TopLevelTab) {
    val active = activeTabRoot()
    if (active != null && active.destination.tabRoot() == tab) {
        if (currentBackStackEntry != active) popBackStack(active.destination.id, inclusive = false)
        active.closeDetailPane()
        return
    }
    navigate(tab.route()) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** "See all" of "Continue listening": the library itself (not a page left open in it) on its tab "In progress". */
fun NavHostController.openInProgress() {
    openTabRoot(TopLevelTab.Library)?.savedStateHandle?.set(LIBRARY_TAB, LibraryTab.InProgress.name)
}

/** The search page itself with [query] in its field (a voice request that found nothing to play). */
fun NavHostController.openSearch(query: String) {
    openTabRoot(TopLevelTab.Search)?.savedStateHandle?.set(SEARCH_QUERY, query)
}

/** Shows the root page of [tab], whatever the tab had open above it, and returns its entry. */
private fun NavHostController.openTabRoot(tab: TopLevelTab): NavBackStackEntry? {
    navigateToTab(tab)
    val root = activeTabRoot()?.takeIf { it.destination.tabRoot() == tab } ?: return null
    if (currentBackStackEntry?.id != root.id) popBackStack(root.destination.id, inclusive = false)
    root.closeDetailPane()
    return root
}

/** What a tab's root page is asked to show, kept in its back stack entry until the page has taken it. */
private const val LIBRARY_TAB = "request.libraryTab"
private const val SEARCH_QUERY = "request.searchQuery"

@Composable
private fun SavedStateHandle.request(key: String): String? =
    remember(this, key) { getStateFlow<String?>(key, null) }.collectAsState().value

private fun SavedStateHandle.answered(key: String) = set<String?>(key, null)
