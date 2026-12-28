package io.wolftown.lauschig.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import io.wolftown.lauschig.settings.PlaybackSettings

private const val MIN_BUFFER_MS = 5 * 60_000
private const val MAX_BUFFER_MS = 10 * 60_000
private const val START_BUFFER_MS = 2_500
private const val REBUFFER_MS = 5_000
private const val TARGET_BUFFER_BYTES = 48 * 1024 * 1024

/** What was just heard stays loaded for the longest rewind after a pause ([rewindMs]), and a little more. */
private val BACK_BUFFER_MS = rewindMs(Long.MAX_VALUE, PlaybackSettings.REWIND_CHOICES.max()).toInt() + 5_000

/**
 * How much of a stream the player holds. Audio is small: a long read-ahead bridges dead spots and gives a throttled
 * download room (see StreamPriority). The byte cap wins over the time window, so high-bitrate files get a shorter
 * read-ahead instead of eating memory.
 *
 * By default the player drops what it has played, and the rewind after a pause asks the server again: with the server
 * gone, the title broke off although minutes of it were loaded.
 */
@OptIn(UnstableApi::class)
internal fun streamLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
    .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, START_BUFFER_MS, REBUFFER_MS)
    .setTargetBufferBytes(TARGET_BUFFER_BYTES)
    .setBackBuffer(BACK_BUFFER_MS, /* retainBackBufferFromKeyframe = */ false)
    .build()
