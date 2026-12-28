package io.wolftown.lauschig.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.graphics.vector.ImageVector
import io.wolftown.lauschig.R

/** The four top-level tabs; their order, visibility and the start screen are the user's (`TabLayout`). */
enum class TopLevelTab(@StringRes val label: Int, val icon: ImageVector) {
    Start(R.string.nav_start, Icons.Rounded.Home),
    Library(R.string.nav_library, Icons.Rounded.LibraryBooks),
    Discover(R.string.nav_discover, Icons.Rounded.Explore),
    Search(R.string.nav_search, Icons.Rounded.Search),
}
