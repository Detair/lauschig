package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.R

/** The title of a page; TalkBack finds it as a heading. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleLarge) {
    Text(text, style = style, modifier = modifier.semantics { heading() })
}

/**
 * The head of every page behind another one: the back arrow, the page's [title] and, on the end side, its [actions].
 * A page whose title belongs to its content (a book, a podcast) has none here.
 */
@Composable
fun PageHeader(
    title: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backModifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.titleLarge,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = backModifier) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.detail_back))
        }
        if (title != null) PageTitle(title, Modifier.weight(1f), titleStyle) else Spacer(Modifier.weight(1f))
        actions()
    }
}

/** The title above a group of settings (also in the status and server pages): small, in the accent colour, a heading for TalkBack. */
@Composable
fun SettingsSection(title: Int, modifier: Modifier = Modifier) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
    )
}
