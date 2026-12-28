package io.wolftown.lauschig.tv

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import io.wolftown.lauschig.tv.setup.TvLocalNetworkQuestion
import io.wolftown.lauschig.ui.common.LocalNetworkViewModel
import io.wolftown.lauschig.ui.nav.Setup
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import io.wolftown.lauschig.AppPages
import io.wolftown.lauschig.MainActivity
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.links.VoiceRequest
import io.wolftown.lauschig.playback.TvSession
import io.wolftown.lauschig.tv.profiles.TvNoticeDialog
import io.wolftown.lauschig.ui.profiles.profileOutcomeText
import io.wolftown.lauschig.tv.nav.TvNavHost
import io.wolftown.lauschig.tv.nav.openPlayer
import io.wolftown.lauschig.tv.nav.TvProfiles
import io.wolftown.lauschig.tv.nav.tvStart
import io.wolftown.lauschig.ui.AppViewModel
import io.wolftown.lauschig.ui.WindowBackground
import io.wolftown.lauschig.ui.common.LocalOfflineDimming
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.nav.AccountNavigation
import io.wolftown.lauschig.ui.nav.AccountPages
import io.wolftown.lauschig.ui.nav.AccountPagesScope
import io.wolftown.lauschig.ui.profiles.ProfileOutcome
import io.wolftown.lauschig.ui.profiles.ProfilesViewModel
import io.wolftown.lauschig.ui.rememberSettledOffline
import androidx.compose.material3.LocalContentColor as Material3ContentColor

/**
 * The TV interface's frame: what the pages read from above (the server for covers, whether to dim what needs it), the theme,
 * and the pages of the account on screen.
 *
 * [openRequest] comes from the media session or the launcher's now-playing card
 * ([io.wolftown.lauschig.MainActivity.EXTRA_OPEN]): "player" opens the player once "who is listening?" is answered (see
 * [TvOpenRequest]); anything else has no page on the TV and is let go.
 */
@Composable
fun TvRoot(
    pages: AppPages,
    openRequest: String?,
    onOpenHandled: () -> Unit,
    voice: TvVoice? = null,
    onVoiceDone: (TvVoice) -> Unit = {},
    playVoice: (VoiceRequest) -> Unit = {},
    /** Why the last voice request played nothing (a text), until [onVoiceNoticeDone]. */
    @StringRes voiceNotice: Int? = null,
    onVoiceNoticeDone: () -> Unit = {},
    questions: TvQuestions = remember { TvQuestions() },
    session: TvSession = remember { TvSession() },
    viewModel: AppViewModel = hiltViewModel(),
    pagesScope: AccountPagesScope = hiltViewModel(),
    profiles: ProfilesViewModel = hiltViewModel(),
    localNetwork: LocalNetworkViewModel = hiltViewModel(),
) {
    val connection by viewModel.connection.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    val baseUrl = (connection as? ConnectionState.Online)?.baseUrl
    val dimOffline = rememberSettledOffline(connection, checking)
    val rows by profiles.profiles.collectAsStateWithLifecycle()
    val outcome by profiles.outcome.collectAsStateWithLifecycle()
    // A switch that worked shows itself: the next profile's pages are there. Taken off here, as the page that started it is
    // gone by then; a failure stays for "who is listening?" to show, an unlock is said below (its protection is off now).
    LaunchedEffect(outcome) { outcome?.takeIf { it.kind in SHOWN_BY_THEIR_PAGES }?.let(profiles::shown) }
    CompositionLocalProvider(LocalServerBaseUrl provides baseUrl, LocalOfflineDimming provides dimOffline) {
        TvTheme {
            WindowBackground()
            // Opaque, and the content colour for both kinds of components: text without its own colour would be black.
            Surface(Modifier.fillMaxSize(), colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.background)) {
                CompositionLocalProvider(Material3ContentColor provides MaterialTheme.colorScheme.onBackground, LocalTvQuestions provides questions) {
                    val anyProtected by session.asksAgain.collectAsStateWithLifecycle()
                    val titleLoaded = remember(viewModel) { viewModel.player.state.map { it.itemId != null }.distinctUntilChanged() }
                        .collectAsStateWithLifecycle(false)
                    TvAccountPages(pages, rows?.size, pagesScope, session, anyProtected) { account, start ->
                        TvNavHost(account, start, titleLoaded = titleLoaded)
                        TvOpenRequest(account.controller, openRequest, onOpenHandled, questionOpen = questions.open, playerLoaded = viewModel::awaitLoadedTitle)
                        TvLocalNetworkOnce(account.controller, localNetwork, questionOpen = questions.open)
                        TvVoiceRequest(account.controller, voice, questions, onVoiceDone, playVoice)
                    }
                    TvUnlockedNotice(outcome, profiles::shown)
                    voiceNotice?.let { TvNoticeDialog(stringResource(it), onOk = onVoiceNoticeDone) }
                }
            }
        }
    }
}

/**
 * An unlock through the sign-in (a forgotten PIN) took the profile's protection off: said once, as the phone does, as that
 * is not what anybody sees on the pages.
 */
@Composable
internal fun TvUnlockedNotice(outcome: ProfileOutcome?, onShown: (ProfileOutcome) -> Unit) {
    outcome?.takeIf { it.kind == ProfileOutcome.Kind.UNLOCKED }?.let { unlocked ->
        TvNoticeDialog(profileOutcomeText(unlocked), onOk = { onShown(unlocked) })
    }
}

/**
 * The pages of the account on screen, and where they start. With more than one profile on the device, the TV asks "who is
 * listening?" first (TV spec E8), once per start of the app: a recreation of the activity does not ask again, a new start
 * does. If one of them is protected ([anyProtected]), it asks again once the answer has ended ([TvSession]: a long time away,
 * another process); the pages from before are gone then, so that nothing of them shows behind the question. A switch of the
 * profile there brings the next profile's pages, which start on their start page. Until the profiles have been read
 * ([profileCount], and for a second question [anyProtected], null) nothing shows, as the first page cannot change once it is there.
 */
@Composable
internal fun TvAccountPages(
    pages: AppPages,
    profileCount: Int?,
    scope: AccountPagesScope,
    session: TvSession = remember { TvSession() },
    anyProtected: Boolean? = false,
    host: @Composable (account: AccountNavigation, start: Any) -> Unit,
) {
    // The session's round the question was last decided for; saved, so that a recreation does not ask again. Null: a new start.
    var decidedFor by rememberSaveable { mutableStateOf<String?>(null) }
    val ended = decidedFor != session.round && !session.answered
    if ((decidedFor == null || ended) && profileCount == null) return
    if (decidedFor != null && ended && anyProtected == null) return
    val several = (profileCount ?: 0) > 1
    val due = decidedFor == null || (ended && several && anyProtected == true)
    // Another round, other pages: nothing of the old ones is kept or restored.
    val round = if (due) session.round else decidedFor
    key(round) {
        remember { pages.owner.also { if (due) scope.renew(it) } }
        AccountPages(pages.owner, scope) { account ->
            // Per account and saved with its pages: their back stack after a recreation was built on this start.
            val askFirst = rememberSaveable { due && several }
            host(account, if (askFirst) TvProfiles else tvStart(pages.start))
            TvAnswered(account.controller, session)
        }
    }
    SideEffect {
        if (due) {
            decidedFor = round
            if (several) session.ask()
        }
    }
}

/** A page past "who is listening?" and the sign-in is on screen, so the question has its answer, or there was none to ask. */
@Composable
private fun TvAnswered(nav: NavHostController, session: TvSession) {
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    LaunchedEffect(destination, session.answered) {
        if (destination != null && !waitsForAnAnswer(destination)) session.answer()
    }
}

private val SHOWN_BY_THEIR_PAGES = setOf(ProfileOutcome.Kind.SWITCHED, ProfileOutcome.Kind.REMOVED)

/**
 * Carries out [request] on the pages [nav] shows. The player ([MainActivity.OPEN_PLAYER]) waits while "who is listening?" or
 * the sign-in is on screen: it must not jump over the question (TV spec E8), and it opens on top of whatever page comes
 * after it, so Back leads there; opened at the start, that is the start page (review focus 3). It opens only if a title is
 * loaded ([playerLoaded]), as on the phone. A request the TV has no page for is let go.
 */
@Composable
internal fun TvOpenRequest(
    nav: NavHostController,
    request: String?,
    onHandled: () -> Unit,
    /** A PIN or protection step is open inside a page ([TvQuestions.open]): the player waits for it too. */
    questionOpen: Boolean = false,
    playerLoaded: suspend () -> Boolean,
) {
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val handled by rememberUpdatedState(onHandled)
    val loaded by rememberUpdatedState(playerLoaded)
    LaunchedEffect(request, destination, questionOpen) {
        if (request == null || destination == null) return@LaunchedEffect
        if (request != MainActivity.OPEN_PLAYER) return@LaunchedEffect handled()
        if (waitsForAnAnswer(destination) || questionOpen) return@LaunchedEffect
        if (loaded()) nav.openPlayer()
        handled()
    }
}

/** Android 17+, once for an account from before the update: not over "who is listening?", the sign-in or a PIN. */
@Composable
private fun TvLocalNetworkOnce(nav: NavHostController, localNetwork: LocalNetworkViewModel, questionOpen: Boolean) {
    LifecycleResumeEffect(localNetwork) {
        localNetwork.onResumed()
        onPauseOrDispose {}
    }
    val entry by nav.currentBackStackEntryAsState()
    val ask by localNetwork.question.collectAsStateWithLifecycle()
    val destination = entry?.destination ?: return
    if (ask && !questionOpen && !waitsForAnAnswer(destination)) TvLocalNetworkQuestion(localNetwork::answered)
}

/** "Who is listening?" or the sign-in is on screen: nothing may jump over them (TV spec E8). */
private fun waitsForAnAnswer(destination: NavDestination): Boolean = destination.hasRoute<TvProfiles>() || destination.hasRoute<Setup>()

/**
 * "Play X in Lauschig" from the Assistant ([MainActivity] hands it on to the TV), decided by [voiceStep]: it waits while "who
 * is listening?" or the sign-in is on screen, or a PIN or protection step is open in a page, so that a voice neither plays a
 * protected profile's titles before its PIN nor throws someone typing a PIN into the player; it is let go when "who is
 * listening?" is left without an answer after it came. Then [play] runs it once ([io.wolftown.lauschig.auto.VoicePlayer],
 * which also opens the player once something plays). [onDone] takes it off either way; [TvVoiceInbox] ends one that waits too
 * long.
 */
@Composable
internal fun TvVoiceRequest(nav: NavHostController, voice: TvVoice?, questions: TvQuestions, onDone: (TvVoice) -> Unit, play: (VoiceRequest) -> Unit) {
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val done by rememberUpdatedState(onDone)
    val run by rememberUpdatedState(play)
    if (voice == null) return
    val step = voiceStep(
        onQuestionPage = destination == null || waitsForAnAnswer(destination),
        questionOpen = questions.open,
        cancelledSinceRequest = questions.cancelledAt >= voice.receivedAt,
    )
    LaunchedEffect(voice, step) {
        when (step) {
            VoiceStep.WAIT -> Unit
            VoiceStep.DROP -> done(voice)
            VoiceStep.RUN -> {
                // Taken off first: whatever comes of it, it runs once.
                done(voice)
                run(voice.request)
            }
        }
    }
}
