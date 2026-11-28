package io.wolftown.lauschig.ui.logbook

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.ui.common.EmptyState
import io.wolftown.lauschig.ui.common.LoadingState
import io.wolftown.lauschig.ui.common.StatePage
import io.wolftown.lauschig.ui.theme.Spacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun LogbookRoute(onBack: () -> Unit, viewModel: LogbookViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LogbookScreen(state, onBack, onFilter = viewModel::setFiltered, onLoadOlder = viewModel::loadOlder, onJump = viewModel::jump)
}

/** "Today", "Yesterday", else the date in full ("Tuesday, 3 November 2026"). */
@Composable
internal fun dayLabel(date: LocalDate, today: LocalDate?): String = when (date) {
    today -> stringResource(R.string.logbook_today)
    today?.minusDays(1) -> stringResource(R.string.logbook_yesterday)
    else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
}

/**
 * The listening log: newest entries first under their day, "only this title" when opened from one, "load older" at the
 * end, a hint while offline (other devices' entries may be missing). A tap on an entry opens [LogbookEntrySheet].
 */
@Composable
fun LogbookScreen(
    state: LogbookUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onFilter: (Boolean) -> Unit = {},
    onLoadOlder: () -> Unit = {},
    onJump: (LogbookItem, fromStart: Boolean) -> Unit = { _, _ -> },
) {
    var open by remember { mutableStateOf<LogbookItem?>(null) }
    Column(modifier.fillMaxSize().testTag("logbookScreen")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.detail_back)) }
            Text(stringResource(R.string.logbook_title), style = MaterialTheme.typography.titleLarge)
        }
        if (state.canFilter) {
            FilterChip(
                selected = state.filtered,
                onClick = { onFilter(!state.filtered) },
                label = { Text(stringResource(R.string.logbook_only_this_title)) },
                leadingIcon = if (state.filtered) { { Icon(Icons.Rounded.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
                modifier = Modifier.padding(horizontal = Spacing.gutter).testTag("logbookFilter"),
            )
        }
        if (!state.online) {
            Text(
                stringResource(R.string.logbook_offline_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.xs).testTag("logbookOffline"),
            )
        }
        when {
            state.loading -> StatePage { LoadingState(verticalPadding = it) }
            state.days.isEmpty() && !state.hasOlder -> StatePage { padding ->
                EmptyState(
                    Icons.Rounded.History, stringResource(R.string.logbook_empty), Modifier.testTag("logbookEmpty"),
                    supporting = stringResource(R.string.logbook_empty_hint), verticalPadding = padding,
                )
            }
            else -> LazyColumn(Modifier.fillMaxSize().testTag("logbookList"), contentPadding = PaddingValues(bottom = Spacing.l)) {
                for (day in state.days) {
                    item(key = "day:${day.date}", contentType = "day") {
                        Text(
                            dayLabel(day.date, state.today),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.l, bottom = Spacing.xs)
                                .semantics { heading() }
                                .testTag("logbookDay:${day.date}"),
                        )
                    }
                    items(day.items, key = { "log:${it.entry.id}" }, contentType = { "logbook" }) { item ->
                        LogbookRow(item, withTitle = true, onOpen = { open = item }, onJump = { onJump(item, it) })
                    }
                }
                if (state.hasOlder) {
                    item(key = "older", contentType = "older") {
                        Box(Modifier.fillMaxWidth().padding(top = Spacing.s), contentAlignment = Alignment.Center) {
                            TextButton(onClick = onLoadOlder, modifier = Modifier.testTag("logbookOlder")) { Text(stringResource(R.string.logbook_load_older)) }
                        }
                    }
                }
            }
        }
    }
    open?.let { item -> LogbookEntrySheet(item, onJump = { onJump(item, it) }, onDismiss = { open = null }) }
}
