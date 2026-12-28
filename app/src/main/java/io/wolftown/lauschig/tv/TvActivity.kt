package io.wolftown.lauschig.tv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.wolftown.lauschig.connection.AddressResolver
import io.wolftown.lauschig.MainActivity
import io.wolftown.lauschig.MainViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.auto.VoicePlayer
import io.wolftown.lauschig.links.IncomingIntents
import io.wolftown.lauschig.playback.TvSession
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

/**
 * The app on a television, started from the TV launcher. It shares everything below the interface with the phone's
 * [io.wolftown.lauschig.MainActivity]: accounts, library, playback.
 *
 * Unlike the phone it neither applies the in-app text size (a TV sets its own for the viewing distance) nor follows the
 * appearance settings: it is always dark. No device lock prompt either: a TV does not offer that protection (TV spec E12).
 */
@AndroidEntryPoint
class TvActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    @Inject lateinit var voicePlayer: VoicePlayer
    @Inject lateinit var session: TvSession
    @Inject lateinit var addresses: AddressResolver

    /** A request to show a page (the media session's "open the player"); TvRoot takes it once and clears it. */
    private val openRequest = MutableStateFlow<String?>(null)

    /** "Play X in Lauschig", until TvRoot runs it: not before "who is listening?" is answered (TV spec E8). */
    private val voiceInbox = TvVoiceInbox(lifecycleScope)

    /** Why a voice request played nothing; TvRoot says it once and clears it. */
    private val voiceNotice = MutableStateFlow<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No "continue on start" here, unlike the phone: a TV belongs to everyone in the room, and it must not play the last
        // title of a profile, perhaps a protected one, before "who is listening?" has been answered (TV spec E8).
        handleOpen(intent, replay = IncomingIntents.isReplay(intent, recreated = savedInstanceState != null))
        setContent {
            // Not with the lifecycle: the first frame after a pause must already belong to the account that is active now.
            val pages by viewModel.pages.collectAsState()
            val open by openRequest.collectAsStateWithLifecycle()
            val voice by voiceInbox.pending.collectAsStateWithLifecycle()
            val notice by voiceNotice.collectAsStateWithLifecycle()
            pages?.let {
                TvRoot(
                    pages = it,
                    openRequest = open,
                    onOpenHandled = { openRequest.value = null },
                    voice = voice,
                    onVoiceDone = voiceInbox::done,
                    // Once a title plays, its player page opens, as from the now-playing card.
                    playVoice = { v ->
                        voicePlayer.playFromSearch(
                            v.query, v.extras,
                            onNothing = { words -> voiceNotice.value = if (words.isBlank()) R.string.car_error_nothing_to_resume else R.string.car_error_nothing_found },
                        ) { openRequest.value = MainActivity.OPEN_PLAYER }
                    },
                    voiceNotice = notice,
                    onVoiceNoticeDone = { voiceNotice.value = null },
                    session = session,
                )
            }
        }
    }

    // Before the pages draw again: after a long time away "who is listening?" is the first thing on screen, not the last page.
    override fun onStart() {
        session.shown()
        super.onStart()
        addresses.watched(true)
    }

    override fun onStop() {
        super.onStop()
        addresses.watched(false)
        session.hidden()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    /**
     * As in MainActivity, which hands its intents on to this one on a TV. Web links and the SSO redirect are let go: the TV
     * has no browser to sign in with and no page to open a link on.
     */
    private fun handleOpen(intent: Intent?, replay: Boolean = false) {
        val incoming = IncomingIntents.consume(intent, replay)
        incoming.open?.let { openRequest.value = it }
        // "Spiel X in Lauschig" (Assistant): TvRoot runs it once "who is listening?" is answered.
        incoming.voice?.let(voiceInbox::offer)
    }
}
