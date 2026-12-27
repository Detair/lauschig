package io.wolftown.lauschig.playback

import androidx.media3.common.Player
import io.wolftown.lauschig.db.entities.AudioFileEntity

/**
 * The lengths (ms) of the files in the player's queue, 0 where unknown. Tells a title from the same title with other files:
 * the server merged, split or replaced them while the old ones stayed loaded.
 */
internal fun Player.fileLengthsMs(): List<Long> =
    (0 until mediaItemCount).map { getMediaItemAt(it).mediaMetadata.extras?.getLong(MediaItemFactory.EXTRA_FILE_DURATION_MS) ?: 0L }

/**
 * The timeline of a queue with files of [lengthsMs]: that of [files] (exact lengths) if they are the queue's. If the database
 * already knows other files than the player holds, the queue's own lengths count, since positions refer to them.
 */
internal fun queueTimeline(files: List<AudioFileEntity>, lengthsMs: List<Long>): TimelineMapper {
    val known = files.sortedBy { it.index }.map { (it.durationSec * 1000).toLong() }
    return if (known == lengthsMs || lengthsMs.isEmpty() || lengthsMs.any { it <= 0 }) TimelineMapper(files)
    else TimelineMapper.ofLengths(lengthsMs.map { it / 1000.0 })
}
