package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.wolftown.lauschig.R
import io.wolftown.lauschig.catalog.Facet
import io.wolftown.lauschig.ui.theme.Spacing

/** So many chips show before the "+n" chip: a library can have hundreds of genres and tags. */
private const val CHIPS_COLLAPSED = 12

/** Genres, tags, people or series as chips: the first [CHIPS_COLLAPSED] until [expanded] by the "+n" chip; tapping one opens it. */
@Composable
fun FacetChips(
    list: List<Facet>, onOpen: (name: String) -> Unit, expanded: Boolean, onExpand: () -> Unit, modifier: Modifier = Modifier,
    label: (Facet) -> String = { it.name },
) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val shown = if (expanded) list else list.take(CHIPS_COLLAPSED)
        shown.forEach { f -> AssistChip(onClick = { onOpen(f.name) }, label = { Text(label(f)) }) }
        if (shown.size < list.size) {
            AssistChip(onClick = onExpand, label = { Text(stringResource(R.string.search_more_chip, list.size - shown.size)) }, modifier = Modifier.testTag("moreChips"))
        }
    }
}
