package io.wolftown.lauschig.ui.nav

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavOptionsBuilder

/*
 * How a page leads on and back. A page that was left stays on screen while it fades out and still takes taps then: the
 * second tap of a double tap would leave the page underneath too, or open a title twice. So a page only navigates while it
 * is the one on top. Asked of the back stack and not of the page's lifecycle, as a page that is only just fading in must
 * already react.
 */

/** "Back" of [page]: nothing if it has been left already, and never past the last page (that would leave an empty app). */
fun NavController.back(page: NavBackStackEntry) {
    if (isOnTop(page) && previousBackStackEntry != null) popBackStack()
}

/** Opens [route] from [page]: nothing if [page] has led somewhere already. */
fun NavController.open(page: NavBackStackEntry, route: Any, options: NavOptionsBuilder.() -> Unit = {}) {
    if (isOnTop(page)) navigate(route, options)
}

private fun NavController.isOnTop(page: NavBackStackEntry): Boolean = currentBackStackEntry?.id == page.id
