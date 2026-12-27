package io.wolftown.lauschig.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.R
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.ui.common.LocalBackdropReach
import io.wolftown.lauschig.ui.common.backdropReach
import kotlinx.coroutines.delay

/** The four top-level tabs; their order, visibility and the start screen are the user's (`TabLayout`). */
enum class TopLevelTab(@StringRes val label: Int, val icon: ImageVector) {
    Start(R.string.nav_start, Icons.Rounded.Home),
    Library(R.string.nav_library, Icons.Rounded.LibraryBooks),
    Discover(R.string.nav_discover, Icons.Rounded.Explore),
    Search(R.string.nav_search, Icons.Rounded.Search),
}

/**
 * Not-online must persist this long before a banner appears: the shared connection flow starts as
 * [ConnectionState.Offline] until the first probe resolves (and falls back to it when the app was in the background
 * for a while), which must not flash "offline". Going online hides it immediately.
 */
const val OFFLINE_BANNER_DELAY_MS = 3_000L

/** The connection hint on top of the app. */
enum class ConnectionBanner { OFFLINE, CONNECTING }

/**
 * The banner for [connection] once the app has not been online for [OFFLINE_BANNER_DELAY_MS]: [ConnectionBanner.OFFLINE]
 * only when a probe answered "offline", [ConnectionBanner.CONNECTING] while the first check since the start is still
 * running ([checking], see `ApiProvider.checking`); null when online (at once).
 */
@Composable
fun rememberConnectionBanner(connection: ConnectionState, checking: Boolean): ConnectionBanner? {
    val target = when {
        connection is ConnectionState.Online -> null
        checking -> ConnectionBanner.CONNECTING
        else -> ConnectionBanner.OFFLINE
    }
    val notOnline = target != null
    var delayElapsed by remember { mutableStateOf(false) }
    LaunchedEffect(notOnline) {
        delayElapsed = false
        if (notOnline) {
            delay(OFFLINE_BANNER_DELAY_MS)
            delayElapsed = true
        }
    }
    return if (notOnline && delayElapsed) target else null
}

/**
 * True once [connection] has been answered [ConnectionState.Offline] and the app was not online for
 * [OFFLINE_BANNER_DELAY_MS]; false immediately when online and while the first check runs ([checking]). Shared by the
 * banner and the tile dimming so both settle identically.
 */
@Composable
fun rememberSettledOffline(connection: ConnectionState, checking: Boolean = false): Boolean =
    rememberConnectionBanner(connection, checking) == ConnectionBanner.OFFLINE

/**
 * App frame: re-auth hint and offline banner on top, [content] in the middle, [miniPlayer] slot above the bottom bar.
 * [content] receives zero padding; this scaffold already applies the system-bar insets around it.
 */
@Composable
fun AppScaffold(
    connection: ConnectionState,
    miniPlayer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selectedTab: TopLevelTab? = TopLevelTab.Start,
    /** The visible tabs in their order (see `TabLayout`). */
    tabs: List<TopLevelTab> = TopLevelTab.entries,
    /** Whether the tabs are shown at all (bottom bar or rail). */
    showBottomBar: Boolean = true,
    /** Medium/expanded widths: the tabs in a navigation rail on the start side, the mini player at the bottom of the content. */
    navigationRail: Boolean = false,
    showOfflineBanner: Boolean = true,
    showReauthBanner: Boolean = false,
    onReauth: () -> Unit = {},
    /** The first connection check since the start is still running (see [rememberConnectionBanner]). */
    connectionChecking: Boolean = false,
    /** Tapping the offline/connecting banner opens the Verbindungsstatus window. */
    onOpenConnection: () -> Unit = {},
    onTabSelected: (TopLevelTab) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** False while a layer above the frame (the player) shows the snackbars instead. */
    showSnackbars: Boolean = true,
    /** The connection hint; a caller that shows it elsewhere too (the player layer) passes its own, so both agree. */
    connectionBanner: ConnectionBanner? = rememberConnectionBanner(connection, connectionChecking),
    content: @Composable (PaddingValues) -> Unit,
) {
    // Derived, so going online hides the banner in the same composition (no effect round trip).
    val banner = connectionBanner.takeIf { showOfflineBanner }

    val body: @Composable (PaddingValues) -> Unit = { inner ->
        // A page's backdrop may reach over the status bar only while no banner sits between them.
        val reach = backdropReach(inner, LocalLayoutDirection.current, bannerShown = showReauthBanner || banner != null, barsBelow = showBottomBar)
        // Consumed: a page that keeps clear of the keyboard must not add the bars below it once more.
        Column(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner)) {
            FrameBanners(banner, showReauthBanner, onReauth, onOpenConnection)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CompositionLocalProvider(LocalBackdropReach provides reach) { content(PaddingValues()) }
            }
        }
    }
    // One Scaffold call for both layouts, the rail only added in front of it: the pages keep their place in the
    // composition, so turning a phone (bottom bar ↔ rail) restores their saved state – scroll positions and the like.
    // System bars and a display cutout (phones in landscape), not the keyboard: screens with a text field handle it.
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Row(modifier.fillMaxSize()) {
        if (navigationRail && showBottomBar) {
            NavigationRail(Modifier.testTag("navRail"), windowInsets = safe.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                // Centred on the side, easy to reach with a thumb holding a tablet.
                Spacer(Modifier.weight(1f))
                tabs.forEach { tab ->
                    NavigationRailItem(
                        selected = tab == selectedTab,
                        onClick = { onTabSelected(tab) },
                        icon = { Icon(tab.icon, contentDescription = null, modifier = Modifier.testTag("navIcon")) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
                Spacer(Modifier.weight(1f))
            }
        }
        val railSides = if (showBottomBar) WindowInsetsSides.Vertical + WindowInsetsSides.End else WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal
        Scaffold(
            modifier = Modifier.weight(1f),
            snackbarHost = { if (showSnackbars) SnackbarHost(snackbarHostState) },
            contentWindowInsets = if (navigationRail) safe.only(railSides) else ScaffoldDefaults.contentWindowInsets,
            bottomBar = {
                if (navigationRail) {
                    // Without a bottom bar the mini player keeps clear of the navigation bar itself.
                    Column(Modifier.windowInsetsPadding(safe.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))) { miniPlayer() }
                } else if (showBottomBar) {
                    Column {
                        miniPlayer()
                        NavigationBar {
                            tabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = tab == selectedTab,
                                    onClick = { onTabSelected(tab) },
                                    icon = { Icon(tab.icon, contentDescription = null, modifier = Modifier.testTag("navIcon")) },
                                    label = { Text(stringResource(tab.label)) },
                                )
                            }
                        }
                    }
                }
            },
            content = body,
        )
    }
}

/** The banners on top of a page: "sign in again" first, then the offline / connecting hint. */
@Composable
fun FrameBanners(banner: ConnectionBanner?, showReauthBanner: Boolean, onReauth: () -> Unit, onOpenConnection: () -> Unit) {
    if (showReauthBanner) ReauthBanner(onReauth)
    ConnectionHint(banner, onOpenConnection)
}

/**
 * The offline / connecting hint, a button to the connection page. TalkBack reads it out as it appears, which it does only
 * for a node that was there before (see [AnnouncedLine]): without a [banner] a sliver without words stays, which takes no room.
 */
@Composable
private fun ConnectionHint(banner: ConnectionBanner?, onClick: () -> Unit) {
    val offline = banner == ConnectionBanner.OFFLINE
    val text = banner?.let { stringResource(if (offline) R.string.offline_banner else R.string.connecting_banner) }
    Box(
        Modifier.fillMaxWidth()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, if (banner == null) 0 else placeable.height) { placeable.place(0, 0) }
            }
            .heightIn(min = 1.dp)
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                if (text != null) {
                    this[SemanticsProperties.TestTag] = if (offline) "offlineBanner" else "connectingBanner"
                    contentDescription = text
                    role = Role.Button
                    onClick { onClick(); true }
                }
            },
    ) {
        if (text != null) {
            Surface(
                color = if (offline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (offline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Persistent hint after a refresh failed with 401: local data and playback keep working, sign-in is offered. */
@Composable
private fun ReauthBanner(onReauth: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth().testTag("reauthBanner"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
        ) {
            Text(
                stringResource(R.string.reauth_banner),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            TextButton(onClick = onReauth) { Text(stringResource(R.string.reauth_action)) }
        }
    }
}
