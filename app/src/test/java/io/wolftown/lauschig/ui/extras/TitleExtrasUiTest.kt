package io.wolftown.lauschig.ui.extras

import android.app.Application
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.db.entities.BookmarkEntity
import io.wolftown.lauschig.history.LogbookEntry
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.ui.LauschigTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h2000dp")
class TitleExtrasUiTest {
    @get:Rule val rule = createComposeRule()

    private val bookmark = BookmarkEntity("s", "b1", 125.0, "Wichtige Stelle")
    private fun entry(i: Int) = LogbookItem(
        LogbookEntry("h$i", "s", "b1", 1_700_000_000_000L - i * 86_400_000L, 1_700_000_100_000L - i * 86_400_000L, 10.0, 130.0 + i, 3_900.0, "Pixel", thisDevice = i == 0),
        title = "Buch", coverPath = null, coverVersion = 0, chapterTitle = "Kapitel $i", known = true,
    )

    /** No tap jumps to the end of an entry on its own: a tap opens the entry, "show more" opens the log page. */
    @Test fun detailSections_showBookmarksAndTheLog_tapOpensTheEntry_moreOpensTheLog() {
        val jumps = mutableListOf<Double>()
        val deleted = mutableListOf<BookmarkEntity>()
        val opened = mutableListOf<String>()
        var more = false
        val log = (0 until 7).map(::entry)
        rule.setContent {
            LauschigTheme {
                LazyColumn {
                    titleExtrasSections(
                        "b1", listOf(bookmark), log, online = true,
                        onShowLogbook = { more = true }, onOpenEntry = { opened += it.entry.id }, onJumpEntry = { _, _ -> error("no jump on a tap") },
                        onJump = { jumps += it }, onEditBookmark = {}, onDeleteBookmark = { deleted += it },
                    )
                }
            }
        }
        rule.onNodeWithText("Bookmarks").assertExists()
        rule.onNodeWithText("Wichtige Stelle").assertExists()
        rule.onNodeWithText("02:05").performClick()
        rule.onNodeWithText("Listening log").assertExists()
        rule.onNodeWithText("7 h 35 min listened in total").assertExists()
        rule.onNodeWithTag("logbook:h0").performClick()
        rule.onNodeWithTag("logbook:h4").assertExists()
        rule.onNodeWithTag("logbook:h5").assertDoesNotExist()
        rule.onNodeWithTag("logbookMore").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("bookmarkDelete").performClick()
        assertEquals(listOf(125.0), jumps)
        assertEquals(listOf("h0"), opened)
        assertEquals(listOf(bookmark), deleted)
        assertEquals(true, more)
    }
}
