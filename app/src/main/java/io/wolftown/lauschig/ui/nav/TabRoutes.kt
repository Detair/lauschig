package io.wolftown.lauschig.ui.nav

import io.wolftown.lauschig.settings.TopLevelTab


/** The navigation route of a tab. */
fun TopLevelTab.route(): Any = when (this) {
    TopLevelTab.Start -> Start
    TopLevelTab.Library -> Library
    TopLevelTab.Discover -> Discover
    TopLevelTab.Search -> Search
}
