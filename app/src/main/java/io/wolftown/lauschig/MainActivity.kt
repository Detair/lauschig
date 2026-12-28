package io.wolftown.lauschig

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.wolftown.lauschig.account.OidcCallback
import io.wolftown.lauschig.account.OidcCallbackBus
import io.wolftown.lauschig.auto.VoicePlayer
import io.wolftown.lauschig.device.isTelevision
import io.wolftown.lauschig.links.IncomingIntents
import io.wolftown.lauschig.settings.Appearance
import io.wolftown.lauschig.settings.FontScaleBoot
import io.wolftown.lauschig.tv.tvForwardIntent
import io.wolftown.lauschig.ui.AppRoot
import io.wolftown.lauschig.ui.common.AppMessages
import io.wolftown.lauschig.ui.isDarkTheme
import io.wolftown.lauschig.ui.profiles.AndroidDeviceLockPrompter
import io.wolftown.lauschig.ui.profiles.LocalDeviceLockPrompter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    private val viewModel: MainViewModel by viewModels()
    @Inject lateinit var oidcCallbacks: OidcCallbackBus
    @Inject lateinit var voicePlayer: VoicePlayer
    @Inject lateinit var messages: AppMessages

    /** The app text size this activity was created with (see [FontScaleBoot]). */
    private var appliedFontScale = 100

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        appliedFontScale = FontScaleBoot.read(newBase)
        FontScaleBoot.overrideFor(newBase.resources.configuration, appliedFontScale)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (isTelevision()) {
            forwardToTv(savedInstanceState)
            return
        }
        // Held only until the local account and appearance reads finish; these are the only things the start waits for.
        installSplashScreen().setKeepOnScreenCondition { viewModel.startDestination.value == null || viewModel.appearance.value == null }
        super.onCreate(savedInstanceState)
        // Here and not later: the prompt's answer can come right after a recreation (see the class).
        val deviceLock = AndroidDeviceLockPrompter(this)
        enableEdgeToEdge()
        // A new text size in the settings: remember it for attachBaseContext and rebuild the activity with it.
        lifecycleScope.launch {
            viewModel.appearance.filterNotNull().map { it.fontScalePercent }.distinctUntilChanged().collect { percent ->
                if (FontScaleBoot.needsRecreate(this@MainActivity, appliedFontScale, percent)) recreate()
            }
        }
        // Before handleOpen strips the extras it consumes.
        if (isLauncherStart(intent, recreated = savedInstanceState != null)) viewModel.continueOnLauncherStart()
        // A recreation (rotation, process restart, Recents after a process death) or a relaunch from Recents hands us the
        // old intent again; its one-shot requests (open the player, links, voice, SSO) were already used.
        handleOpen(intent, replay = IncomingIntents.isReplay(intent, recreated = savedInstanceState != null))
        setContent {
            val appearance = viewModel.appearance.collectAsStateWithLifecycle().value ?: Appearance()
            val dark = isDarkTheme(appearance)
            // Status and navigation bar icons follow the app's theme, not the system's.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
                onDispose {}
            }
            // Not with the lifecycle: the first frame after a pause must already belong to the account that is active now.
            val pages by viewModel.pages.collectAsState()
            val tabs by viewModel.tabLayout.collectAsStateWithLifecycle()
            val open by openRequest.collectAsStateWithLifecycle()
            val link by linkRequest.collectAsStateWithLifecycle()
            val search by searchRequest.collectAsStateWithLifecycle()
            val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalDeviceLockPrompter provides deviceLock) {
                pages?.let {
                    AppRoot(
                        pages = it, appearance = appearance, tabs = tabs.visible, startTab = tabs.start, openRequest = open, onOpenHandled = { openRequest.value = null },
                        linkRequest = link, onLinkHandled = { linkRequest.value = null }, signedIn = signedIn,
                        searchRequest = search, onSearchHandled = { searchRequest.value = null },
                    )
                }
            }
        }
        keepContentRootEdgeToEdge()
    }

    /**
     * A TV opened the phone's interface (a notification, the widget's target, a phone launcher on the TV): the TV interface
     * takes over with the same request, and this one ends before it draws anything.
     */
    private fun forwardToTv(savedInstanceState: Bundle?) {
        // The window this activity still gets is dark like the TV's. On Android 12+ the system may already have drawn the
        // phone's splash before onCreate (any start but the TV launcher's); that cannot be prevented from here.
        setTheme(R.style.Theme_Lauschig_Tv)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            startActivity(tvForwardIntent(this, intent))
        }
        finish()
    }

    /**
     * After [recreate] (a new text size) Android keeps the old window, and the freshly inflated content root then pads
     * itself by the system bars (legacy `fitsSystemWindows`) although the app draws edge to edge – white bars on top
     * and bottom in a dark theme. Compose handles all insets, so the root never fits them.
     */
    private fun keepContentRootEdgeToEdge() {
        (findViewById<View>(android.R.id.content)?.parent as? View)?.apply {
            fitsSystemWindows = false
            setPadding(0, 0, 0, 0)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    /** A notification asked for a screen (e.g. "Clean up"); AppRoot navigates once and clears it. */
    private val openRequest = MutableStateFlow<String?>(null)

    /** An Audiobookshelf web link (opened or shared); AppRoot opens its title once and clears it. */
    private val linkRequest = MutableStateFlow<String?>(null)

    /** What a voice request looked for in vain; AppRoot opens the search with it once and clears it. */
    private val searchRequest = MutableStateFlow<String?>(null)

    /** Routing in [IncomingIntents.consume]; a recreation must not repeat voice, links or the SSO redirect. */
    private fun handleOpen(intent: Intent?, replay: Boolean = false) {
        val incoming = IncomingIntents.consume(intent, replay)
        incoming.open?.let { openRequest.value = it }
        // "Spiel X in Lauschig" (Assistant).
        incoming.voice?.let { voicePlayer.playFromSearch(it.query, it.extras, onNothing = ::voiceFoundNothing) }
        // A web link of the server (VIEW) or a shared one (SEND).
        incoming.link?.let { linkRequest.value = it }
        // SSO: lauschig://oauth?code=..&state=.. comes back from the Custom Tab.
        incoming.oidc?.let { oidcCallbacks.post(OidcCallback.from(it)) }
    }

    /** The search shows what there is for [words] (also a title that needs the server while offline); without words a message has to do. */
    private fun voiceFoundNothing(words: String) {
        if (words.isNotBlank()) searchRequest.value = words
        else if (viewModel.signedIn.value == true) messages.show(R.string.car_error_nothing_to_resume)
    }

    companion object {
        // The scrims enableEdgeToEdge() uses by default for 3-button navigation.
        private val LIGHT_SCRIM = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)

        const val EXTRA_OPEN = "open"
        const val OPEN_CLEANUP = "cleanup"
        /** The player, if a title is loaded (the widget's cover and title). */
        const val OPEN_PLAYER = "player"
    }
}
