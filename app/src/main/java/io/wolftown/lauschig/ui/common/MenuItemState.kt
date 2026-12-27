package io.wolftown.lauschig.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** The title whose menu is open, null for none. It stays open when the device is turned or the app is brought back. */
@Composable
fun rememberMenuItem(): MutableState<ItemSummary?> = rememberSaveable(stateSaver = ItemSummarySaver) { mutableStateOf(null) }

/** A tile as plain values; null saves nothing. */
internal val ItemSummarySaver: Saver<ItemSummary?, Any> = listSaver(
    save = { i ->
        if (i == null) emptyList()
        else listOf(
            i.serverId, i.id, i.title, i.author, i.seriesName, i.seriesSequence, i.coverPath, i.progress, i.isDownloaded, i.isFinished,
            i.isDownloading, i.coverVersion, i.remainingSec,
        )
    },
    restore = { v ->
        ItemSummary(
            serverId = v[0] as String, id = v[1] as String, title = v[2] as String, author = v[3] as String?, seriesName = v[4] as String?,
            seriesSequence = v[5] as String?, coverPath = v[6] as String?, progress = v[7] as Float, isDownloaded = v[8] as Boolean,
            isFinished = v[9] as Boolean, isDownloading = v[10] as Boolean, coverVersion = v[11] as Long, remainingSec = v[12] as Double?,
        )
    },
)
