package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.ui.theme.Spacing

/** A bottom sheet of actions or controls below a [title]; what does not fit (landscape, large text) scrolls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollingSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    /** Opens at its full height at once instead of halfway up the screen. */
    fullHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = fullHeight)
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier, sheetState = state) { SheetColumn(title, contentPadding = contentPadding, content = content) }
}

/**
 * The inside of a [ScrollingSheet]. [contentPadding] is the inset of everything on both sides; without one the content
 * runs from edge to edge (rows with their own inset) and only the title is inset.
 */
@Composable
fun SheetColumn(title: String, modifier: Modifier = Modifier, contentPadding: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = contentPadding, end = contentPadding, bottom = Spacing.l),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = if (contentPadding > 0.dp) 0.dp else Spacing.l).padding(bottom = Spacing.s)
                .semantics { heading() },
        )
        content()
    }
}
