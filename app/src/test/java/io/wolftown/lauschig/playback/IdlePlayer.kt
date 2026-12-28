package io.wolftown.lauschig.playback

import kotlinx.coroutines.flow.MutableStateFlow

/** A player that does nothing: [state] is the test's to set. A test overrides only what it records. */
open class IdlePlayer(initial: PlayerUiState = PlayerUiState()) : PlayerController {
    final override val state = MutableStateFlow(initial)
    override fun play(serverId: String, itemId: String, startSec: Double?) {}
    override fun togglePlayPause() {}
    override fun pause() {}
    override fun seekBy(deltaSec: Int) {}
    override fun seekTo(globalSec: Double) {}
    override fun seekToChapter(index: Int) {}
    override fun setSpeed(speed: Float) {}
}
