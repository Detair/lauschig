package io.wolftown.lauschig.ui.podcast

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.ui.common.LocalOfflineDimming
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "No episodes" only when that is known. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w400dp-h1200dp")
class PodcastScreenTest {
    @get:Rule val rule = createComposeRule()
    private var retries = 0
    private val empty = PodcastUiState(found = true, itemId = "pod", title = "The Podcast")

    private fun show(state: PodcastUiState, offline: Boolean = false) = rule.setContent {
        CompositionLocalProvider(LocalOfflineDimming provides offline) {
            LauschigTheme { PodcastScreen(state, {}, {}, onRetry = { retries++ }) { Text(it.title) } }
        }
    }

    private fun noEpisodes() = rule.onNodeWithText("No episodes to show.")

    @Test fun nothingThere_saysSo() {
        show(empty)
        noEpisodes().assertExists()
    }

    @Test fun opening_isNotNotAvailable() {
        show(PodcastUiState(itemId = "pod", opening = true))
        rule.onNodeWithText("This podcast is not available.").assertDoesNotExist()
        rule.onNodeWithTag("loadingState").assertExists()
    }

    @Test fun offlineAndIncomplete_onlyTheHintAboutMore() {
        show(empty.copy(incomplete = true), offline = true)
        rule.onNodeWithTag("moreWhenOnline").assertExists()
        noEpisodes().assertDoesNotExist()
    }

    @Test fun offline_noneDownloaded_isKnown() {
        show(empty.copy(incomplete = true, filter = EpisodeFilter.DOWNLOADED), offline = true)
        noEpisodes().assertExists()
    }

    @Test fun failed_offersARetry() {
        show(empty.copy(incomplete = true, loadFailed = true))
        noEpisodes().assertDoesNotExist()
        rule.onNodeWithText("The episodes could not be loaded.").assertExists()
        rule.onNodeWithTag("retryLoad").performClick()
        assertEquals(1, retries)
    }
}
