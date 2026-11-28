package io.wolftown.lauschig.ui.logbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.coverModel
import io.wolftown.lauschig.ui.detail.formatClock
import io.wolftown.lauschig.ui.extras.listenedText
import io.wolftown.lauschig.ui.theme.Spacing
import java.text.DateFormat
import java.util.Date

/** "21:04 – 23:10" in the device's clock format. */
@Composable
private fun timeRange(startedAt: Long, endedAt: Long): String {
    val context = LocalContext.current
    val format = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    return stringResource(R.string.logbook_time_range, format.format(Date(startedAt)), format.format(Date(endedAt)))
}

/** "2:10:05 → 3:12:05", with "about" before an estimated start. */
@Composable
private fun placeRange(item: LogbookItem): String {
    val start = formatClock(item.entry.startSec).let { if (item.entry.startApproximate) stringResource(R.string.logbook_approx, it) else it }
    return stringResource(R.string.history_range, start, formatClock(item.entry.endSec))
}

/** "Sleep timer", "Heard to the end" or null. */
@Composable
private fun endReasonText(reason: String?): String? = when (reason) {
    ListenLogEntity.END_SLEEP_TIMER -> stringResource(R.string.logbook_sleep_timer)
    ListenLogEntity.END_FINISHED -> stringResource(R.string.logbook_finished)
    else -> null
}

@Composable
private fun deviceText(item: LogbookItem): String? =
    if (item.entry.thisDevice) stringResource(R.string.history_this_device) else item.entry.deviceName

@Composable
private fun titleText(item: LogbookItem): String = item.title ?: stringResource(R.string.logbook_unknown)

/** The second line: chapter, listening time, device, end reason. */
@Composable
private fun detailLine(item: LogbookItem): String = listOfNotNull(
    item.chapterTitle,
    stringResource(R.string.history_listened, listenedText(item.entry.listenedSec)),
    deviceText(item),
    endReasonText(item.entry.endReason),
).joinToString(" · ")

/**
 * One entry. [withTitle]: the log page (cover and title, under a day heading); without, a title's own list (the date and
 * time lead instead). A tap opens [LogbookEntrySheet]; for TalkBack the row reads as one sentence and offers both jumps
 * as actions of their own (none for a title the device does not know).
 */
@Composable
fun LogbookRow(
    item: LogbookItem,
    withTitle: Boolean,
    onOpen: () -> Unit,
    onJump: (fromStart: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val e = item.entry
    val title = titleText(item)
    val time = timeRange(e.startedAt, e.endedAt)
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val headline = if (withTitle) title else "${dateFormat.format(Date(e.startedAt))}, $time"
    val places = placeRange(item)
    val first = if (withTitle) "$time · $places" else places
    val second = detailLine(item)
    val summary = listOf(headline, first, second).joinToString(". ")
    val fromStart = stringResource(R.string.logbook_from_start)
    val fromEnd = stringResource(R.string.logbook_from_end)
    ListItem(
        headlineContent = { Text(headline, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(first, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(second, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        leadingContent = {
            if (withTitle) {
                CoverArt(
                    coverModel(LocalServerBaseUrl.current, e.itemKey, item.coverPath, item.coverVersion), title, Modifier.size(48.dp),
                    initialsStyle = MaterialTheme.typography.labelLarge,
                )
            } else {
                Icon(Icons.Rounded.History, contentDescription = null)
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("logbook:${e.id}")
            .clickable(onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = summary
                onClick { onOpen(); true }
                if (item.known) {
                    customActions = listOf(
                        CustomAccessibilityAction(fromStart) { onJump(true); true },
                        CustomAccessibilityAction(fromEnd) { onJump(false); true },
                    )
                }
            },
    )
}

/** Rows of a title's own list (detail page, contents sheet), newest first. */
fun LazyListScope.logbookItems(items: List<LogbookItem>, onOpen: (LogbookItem) -> Unit, onJump: (LogbookItem, Boolean) -> Unit) {
    items(items, key = { "log:${it.entry.id}" }, contentType = { "logbook" }) { item ->
        LogbookRow(item, withTitle = false, onOpen = { onOpen(item) }, onJump = { onJump(item, it) })
    }
}

/**
 * What a tap on an entry offers: "listen from the start of this entry" (the main action) and "from its end". Both are
 * off for a title the device does not know (any more), with a word why.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogbookEntrySheet(item: LogbookItem, onJump: (fromStart: Boolean) -> Unit, onDismiss: () -> Unit) {
    val e = item.entry
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("logbookSheet")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding()) {
            Text(titleText(item), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${timeRange(e.startedAt, e.endedAt)} · ${placeRange(item)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            Text(detailLine(item), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!item.known) {
                Text(
                    stringResource(R.string.logbook_unknown_title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = Spacing.s),
                )
            }
            Spacer(Modifier.height(Spacing.l))
            Button(
                onClick = { onJump(true); onDismiss() }, enabled = item.known,
                modifier = Modifier.fillMaxWidth().testTag("logbookFromStart"),
            ) {
                Text(stringResource(R.string.logbook_from_start) + " (" + formatClock(e.startSec) + ")")
            }
            OutlinedButton(
                onClick = { onJump(false); onDismiss() }, enabled = item.known,
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.s).testTag("logbookFromEnd"),
            ) {
                Text(stringResource(R.string.logbook_from_end) + " (" + formatClock(e.endSec) + ")")
            }
        }
    }
}
