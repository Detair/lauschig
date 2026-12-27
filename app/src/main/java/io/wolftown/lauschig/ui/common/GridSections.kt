package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.wolftown.lauschig.ui.theme.Spacing

/** An item across the whole width of a grid of tiles. */
fun LazyGridScope.full(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }
}

/** The title of a section of a grid. */
fun LazyGridScope.header(key: String, title: Int) = full(key) {
    SectionTitle(stringResource(title), Modifier.padding(top = Spacing.s))
}
