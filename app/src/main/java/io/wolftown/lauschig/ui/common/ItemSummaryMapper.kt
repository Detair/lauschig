package io.wolftown.lauschig.ui.common

import io.wolftown.lauschig.covers.CoverPathCache
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.ProgressEntity

/** Builds the tile model; [covers] may hit the file system once per item, so call it off the main thread. */
fun ItemEntity.toSummary(covers: CoverPathCache, progress: ProgressEntity?, downloaded: Boolean, downloading: Boolean = false): ItemSummary {
    val duration = progress?.durationSec?.takeIf { it > 0 } ?: durationSec
    val fraction = when {
        progress == null -> 0f
        progress.isFinished -> 1f
        duration > 0 -> (progress.currentTimeSec / duration).toFloat().coerceIn(0f, 1f)
        else -> 0f
    }
    return ItemSummary(
        serverId, id, title, author, seriesName, seriesSequence,
        coverPath = if (downloaded) covers.pathFor(serverId, id) else null,
        progress = fraction,
        isDownloaded = downloaded,
        isFinished = progress?.isFinished == true,
        isDownloading = downloading && !downloaded,
        coverVersion = coverUpdatedAt,
        remainingSec = if (progress != null && !progress.isFinished && duration > 0) (duration - progress.currentTimeSec).coerceAtLeast(0.0) else null,
    )
}
