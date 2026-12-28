package io.wolftown.lauschig.ui.extras

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.bookmarks.BookmarkRules
import io.wolftown.lauschig.db.entities.BookmarkEntity
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.ui.common.SectionTitle
import io.wolftown.lauschig.ui.detail.formatClock
import io.wolftown.lauschig.ui.logbook.LogbookEntrySheet
import io.wolftown.lauschig.ui.logbook.logbookItems

/** "1 h 5 min", "12 min", "40 s". */
@Composable
fun listenedText(sec: Double): String {
    val total = sec.coerceAtLeast(0.0).toLong()
    val h = (total / 3600).toInt()
    val m = (total % 3600 / 60).toInt()
    return when {
        h > 0 -> stringResource(R.string.history_duration_h_m, h, m)
        m > 0 -> stringResource(R.string.history_duration_m, m)
        else -> stringResource(R.string.history_duration_s, total.toInt())
    }
}

/** Note editor for a new or existing bookmark; an empty note is fine. */
@Composable
fun BookmarkNoteDialog(title: String, initial: String?, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.bookmark_note_label)) },
                singleLine = false,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("bookmarkNote"),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim().ifEmpty { null }) }, modifier = Modifier.testTag("bookmarkSave")) { Text(stringResource(R.string.bookmark_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.bookmark_cancel)) } },
    )
}

/** Bookmark rows: tap jumps there, pencil edits the note, bin deletes. */
fun LazyListScope.bookmarkItems(
    rows: List<BookmarkEntity>,
    onJump: (BookmarkEntity) -> Unit,
    onEdit: (BookmarkEntity) -> Unit,
    onDelete: (BookmarkEntity) -> Unit,
) {
    items(rows, key = { "bm:${it.itemKey}:${it.timeSec}" }, contentType = { "bookmark" }) { b ->
        ListItem(
            headlineContent = { Text(formatClock(b.timeSec)) },
            supportingContent = b.note?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
            leadingContent = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
            trailingContent = {
                Row {
                    IconButton(onClick = { onEdit(b) }) { Icon(Icons.Rounded.Edit, stringResource(R.string.bookmark_edit)) }
                    IconButton(onClick = { onDelete(b) }, modifier = Modifier.testTag("bookmarkDelete")) { Icon(Icons.Rounded.Delete, stringResource(R.string.bookmark_delete)) }
                }
            },
            modifier = Modifier.fillMaxWidth().clickable { onJump(b) }.testTag("bookmark:${BookmarkRules.defaultTitle(b.timeSec)}"),
        )
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

/**
 * Bookmarks of the playing title (a tab of the player's contents sheet): add one at [positionSec] (optional note),
 * jump ([onDone] closes the sheet), edit, delete.
 */
@Composable
fun BookmarksContent(key: String, positionSec: Double, onDone: () -> Unit, viewModel: TitleExtrasViewModel = hiltViewModel()) {
    val rows by remember(key) { viewModel.bookmarks(key) }.collectAsStateWithLifecycle(emptyList())
    // The places in the title: an open dialog survives a rotation.
    var adding by rememberSaveable { mutableStateOf<Double?>(null) }
    var editing by rememberSaveable { mutableStateOf<Double?>(null) }
    Column(Modifier.fillMaxWidth().testTag("bookmarksTab")) {
        FilledTonalButton(
            onClick = { adding = kotlin.math.floor(positionSec) },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag("bookmarkAdd"),
        ) {
            Icon(Icons.Rounded.BookmarkAdd, contentDescription = null)
            Text(stringResource(R.string.bookmark_add_here, formatClock(positionSec)), Modifier.padding(start = 8.dp))
        }
        if (DeviceLibrary.isLocalKey(key)) Hint(stringResource(R.string.bookmarks_device_only))
        else if (!BookmarkRules.isSyncable(key)) Hint(stringResource(R.string.bookmarks_local_only))
        if (rows.isEmpty()) Hint(stringResource(R.string.bookmarks_empty))
        LazyColumn {
            bookmarkItems(rows, onJump = { viewModel.jumpTo(key, it.timeSec); onDone() }, onEdit = { editing = it.timeSec }, onDelete = viewModel::deleteBookmark)
        }
    }
    adding?.let { at ->
        BookmarkNoteDialog(stringResource(R.string.bookmark_new, formatClock(at)), null, onSave = { viewModel.addBookmark(key, at, it); adding = null }, onDismiss = { adding = null })
    }
    rows.firstOrNull { it.timeSec == editing }?.let { row ->
        BookmarkNoteDialog(stringResource(R.string.bookmark_edit_title), row.note, onSave = { viewModel.editBookmark(row, it); editing = null }, onDismiss = { editing = null })
    }
}

/**
 * The listening log of [key] (a tab of the contents sheet); refreshed from the server when online, else what is stored.
 * A tap on an entry offers to play from its start or end ([LogbookEntrySheet]; a jump closes the sheet, [onDone]);
 * "show all" opens the log page ([onShowAll]).
 */
@Composable
fun LogbookContent(key: String, onDone: () -> Unit, onShowAll: () -> Unit, viewModel: TitleExtrasViewModel = hiltViewModel()) {
    LaunchedEffect(key) { viewModel.refreshLogbook(key) }
    val entries by remember(key) { viewModel.logbook(key) }.collectAsStateWithLifecycle(emptyList())
    val online by viewModel.online.collectAsStateWithLifecycle(true)
    var open by rememberSaveable { mutableStateOf<String?>(null) } // the entry's id
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).testTag("historyTab")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { LogbookSummary(entries, online) }
            TextButton(onClick = onShowAll, modifier = Modifier.padding(end = 8.dp).testTag("logbookShowAll")) { Text(stringResource(R.string.logbook_show_all)) }
        }
        LazyColumn { logbookItems(entries, onOpen = { open = it.entry.id }, onJump = { item, fromStart -> viewModel.jumpFromLog(item, fromStart); onDone() }) }
    }
    entries.firstOrNull { it.entry.id == open }?.let { item ->
        LogbookEntrySheet(item, onJump = { viewModel.jumpFromLog(item, it); onDone() }, onDismiss = { open = null })
    }
}

@Composable
private fun LogbookSummary(entries: List<LogbookItem>, online: Boolean) {
    Column {
        if (entries.isEmpty()) Hint(stringResource(R.string.logbook_empty))
        else Hint(stringResource(R.string.history_total, listenedText(entries.sumOf { it.entry.listenedSec })))
        if (!online) Hint(stringResource(R.string.logbook_offline_hint))
    }
}

/** The "play next" queue (a tab of the contents sheet): tap plays now ([onDone] closes the sheet), arrows reorder, cross removes. */
@Composable
fun QueueContent(onDone: () -> Unit, viewModel: TitleExtrasViewModel = hiltViewModel()) {
    val rows by viewModel.queueRows.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().testTag("queueTab")) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Hint(stringResource(if (rows.isEmpty()) R.string.queue_empty else R.string.queue_hint), Modifier.weight(1f))
            if (rows.isNotEmpty()) TextButton(onClick = viewModel::clearQueue, modifier = Modifier.padding(end = 8.dp)) { Text(stringResource(R.string.queue_clear)) }
        }
        LazyColumn {
            items(rows, key = { "q:${it.key}" }) { r ->
                val i = rows.indexOf(r)
                ListItem(
                    headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = r.subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { viewModel.moveInQueue(r.key, -1) }, enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.queue_move_up, r.title)) }
                            IconButton(onClick = { viewModel.moveInQueue(r.key, 1) }, enabled = i < rows.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.queue_move_down, r.title)) }
                            IconButton(onClick = { viewModel.removeFromQueue(r.key) }) { Icon(Icons.Rounded.Close, stringResource(R.string.queue_remove, r.title)) }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.playFromQueue(r.key); onDone() }.testTag("queue:${r.key}"),
                )
            }
        }
    }
}

/**
 * Detail-page sections: the title's bookmarks (jump/edit/delete; new ones are set in the player) and its listening log
 * (the newest [LOGBOOK_PREVIEW] entries, then "show more", which opens the log page filtered to the title). A tap on an
 * entry opens its sheet ([onOpenEntry]). Nothing is shown for a title without either.
 */
fun LazyListScope.titleExtrasSections(
    key: String,
    bookmarks: List<BookmarkEntity>,
    logbook: List<LogbookItem>,
    online: Boolean,
    onShowLogbook: () -> Unit,
    onOpenEntry: (LogbookItem) -> Unit,
    onJumpEntry: (LogbookItem, fromStart: Boolean) -> Unit,
    onJump: (Double) -> Unit,
    onEditBookmark: (BookmarkEntity) -> Unit,
    onDeleteBookmark: (BookmarkEntity) -> Unit,
) {
    if (bookmarks.isNotEmpty()) {
        item("bookmarks-title") { SectionTitle(stringResource(R.string.bookmarks_title), Modifier.padding(DETAIL_SECTION_PADDING)) }
        bookmarkItems(bookmarks, onJump = { onJump(it.timeSec) }, onEdit = onEditBookmark, onDelete = onDeleteBookmark)
    }
    if (logbook.isNotEmpty()) {
        item("history-title") {
            Column {
                SectionTitle(stringResource(R.string.logbook_title), Modifier.padding(DETAIL_SECTION_PADDING))
                LogbookSummary(logbook, online)
            }
        }
        val shown = logbook.take(LOGBOOK_PREVIEW)
        logbookItems(shown, onOpen = onOpenEntry, onJump = onJumpEntry)
        if (shown.size < logbook.size) {
            item("history-more") {
                TextButton(onClick = onShowLogbook, modifier = Modifier.padding(horizontal = 8.dp).testTag("logbookMore")) { Text(stringResource(R.string.history_show_more)) }
            }
        }
    }
}

const val LOGBOOK_PREVIEW = 5

/** Around the titles of the detail page's sections. */
internal val DETAIL_SECTION_PADDING = PaddingValues(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
