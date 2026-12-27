package io.wolftown.lauschig.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import io.wolftown.lauschig.playback.ProgressActions
import io.wolftown.lauschig.sync.PositionJump
import io.wolftown.lauschig.sync.PositionJumpBus
import io.wolftown.lauschig.ui.detail.formatClock
import javax.inject.Inject
import kotlinx.coroutines.launch

/** Picks the pending jump to show: the loaded item's, or the first pending one if nothing is loaded. */
internal fun jumpToShow(pending: List<PositionJump>, loadedItemId: String?): PositionJump? =
    if (loadedItemId == null) pending.firstOrNull() else pending.firstOrNull { it.itemId == loadedItemId }

/** Back to [PositionJump.fromSec]: the loaded title jumps there; of any other only the position is put back ([goBack]), nothing starts playing. */
internal fun undoPositionJump(
    jump: PositionJump, player: PlayerController, state: PlayerUiState, serverId: String?, goBack: (serverId: String, jump: PositionJump) -> Unit,
) {
    if (state.itemId == jump.itemId) player.seekTo(jump.fromSec) else if (serverId != null) goBack(serverId, jump)
}

/** What [PositionJumpSnackbar] needs to know of a title, and its way back for one that is not loaded. */
@HiltViewModel
class PositionJumpViewModel @Inject constructor(
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val actions: ProgressActions,
) : ViewModel() {
    /** A book's title, or an episode's own; null for one this device does not know. */
    suspend fun titleOf(serverId: String, key: String): String? {
        val parsed = PlayableKey.parse(key)
        val episodeId = parsed.episodeId
        return if (episodeId != null) episodes.get(serverId, parsed.libraryItemId, episodeId)?.title else items.get(serverId, key)?.title
    }

    fun goBack(serverId: String, jump: PositionJump) {
        viewModelScope.launch { actions.returnTo(serverId, jump.itemId, jump.fromSec) }
    }
}

/**
 * Shows "„title“ continued on another device, go back to hh:mm:ss?" for a pending [PositionJump] and consumes it
 * once it was answered or dismissed. Renders nothing itself; the snackbar appears in [hostState]'s host.
 */
@Composable
fun PositionJumpSnackbar(
    bus: PositionJumpBus,
    player: PlayerController,
    serverId: String?,
    hostState: SnackbarHostState,
    titleOf: suspend (serverId: String, key: String) -> String?,
    goBack: (serverId: String, jump: PositionJump) -> Unit,
) {
    val pending by bus.pending.collectAsStateWithLifecycle()
    val playerState by player.state.collectAsStateWithLifecycle()
    val jump = jumpToShow(pending, playerState.itemId)
    val currentState by rememberUpdatedState(playerState)
    val resources = LocalResources.current

    LaunchedEffect(jump, serverId) {
        if (jump == null || serverId == null) return@LaunchedEffect
        val title = titleOf(serverId, jump.itemId)
        val place = formatClock(jump.fromSec)
        val message = if (title == null) resources.getString(R.string.position_jump, place) else resources.getString(R.string.position_jump_title, title, place)
        val result = hostState.showSnackbar(message, resources.getString(R.string.position_jump_undo), withDismissAction = true, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) undoPositionJump(jump, player, currentState, serverId, goBack)
        bus.consume(jump.itemId)
    }
}
