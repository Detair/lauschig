package io.wolftown.lauschig.tv.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.tv.TvDimens
import io.wolftown.lauschig.tv.nav.LocalRailHasFocus

/**
 * A grid of cards that remembers which one had the focus ([rememberCardFocus]), as [TvCardRow] does: coming back into the grid
 * (from above, or from another page) lands on it.
 *
 * With [takeFocus] the grid takes the focus when it appears (unless the rail has it): on entering a page, but not when the
 * person switches what the grid shows with a control above it.
 */
@Composable
internal fun <T> TvCardGrid(
    items: List<T>,
    key: (T) -> String,
    modifier: Modifier = Modifier,
    takeFocus: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    state: LazyGridState = rememberLazyGridState(),
    card: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    val keys = remember(items) { items.map(key) }
    val focus = rememberCardFocus(keys, focusRequester, state::bringIntoReach)
    val railHasFocus = LocalRailHasFocus.current
    LaunchedEffect(Unit) {
        if (takeFocus && items.isNotEmpty() && !railHasFocus()) {
            state.bringIntoReach(focus.target)
            focusRequester.requestFocusWhenPlaced()
        }
    }
    LazyVerticalGrid(
        // As many columns as fit at the cards' width, then the cards widen to fill the row (no empty strip on the right).
        columns = GridCells.Adaptive(TvDimens.cardWidth),
        modifier = modifier.then(focus.list()),
        state = state,
        // Room for a focused card to grow without being cut off.
        contentPadding = PaddingValues(vertical = 16.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(TvDimens.gap),
        verticalArrangement = Arrangement.spacedBy(TvDimens.gap),
    ) {
        itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
            card(item, Modifier.fillMaxWidth().then(focus.card(index, keys[index])))
        }
    }
}
