package io.wolftown.lauschig.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.entities.LibraryKind
import io.wolftown.lauschig.ui.LauschigTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w400dp-h1200dp")
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryKindsSectionTest {
    @get:Rule val rule = createComposeRule()
    private val s = "aaaaaaaaaaaaaaaa"
    private val viewModels = TestViewModels()

    @Test fun showsTheKind_andOffersBoth() {
        val calls = mutableListOf<Pair<String, LibraryKind>>()
        val library = LibraryEntity(s, "l1", "Kinder", "book", 0)
        rule.setContent { LauschigTheme { Column { LibraryKindsSectionContent(listOf(library)) { l, k -> calls += l.id to k } } } }
        rule.onNodeWithText("Kinder").assertExists()
        rule.onNodeWithTag("libraryKind:l1").performClick()
        rule.onNodeWithTag("libraryKind:l1:HOERSPIEL").performClick()
        assertEquals(listOf("l1" to LibraryKind.HOERSPIEL), calls)
    }

    @Test fun withoutABookLibrary_thereIsNoSection() {
        rule.setContent { LauschigTheme { Column { LibraryKindsSectionContent(emptyList()) { _, _ -> } } } }
        rule.onNodeWithText("Libraries").assertDoesNotExist()
    }

    @Test fun theChoice_isStored_survivesASync_andGoesWithTheNamesOwnKind() = runBlocking {
        // runBlocking holds the main thread the view model works on.
        Dispatchers.setMain(Dispatchers.Unconfined)
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java).allowMainThreadQueries().build()
        try {
            val rows = listOf(LibraryEntity(s, "l1", "Kinder", "book", 0), LibraryEntity(s, "p", "Podcasts", "podcast", 1))
            db.libraryDao().upsertFromServer(rows)
            val accounts = FakeAccountStore().apply { acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet()) }
            val vm = viewModels.own(LibraryKindsViewModel(accounts, db.libraryDao()))
            suspend fun shown() = vm.state.first { it.isNotEmpty() }.also { list -> assertEquals(listOf("l1"), list.map { it.id }) }.single()
            suspend fun stored(test: (LibraryEntity) -> Boolean) = db.libraryDao().observeAll(s).first { all -> test(all.first { it.id == "l1" }) }.first { it.id == "l1" }

            vm.choose(shown(), LibraryKind.HOERSPIEL)
            stored { it.effectiveKind == LibraryKind.HOERSPIEL }
            db.libraryDao().upsertFromServer(rows)
            val row = stored { true }
            assertEquals(LibraryKind.HOERSPIEL, row.effectiveKind)
            vm.choose(row, LibraryKind.AUDIOBOOK)
            assertNull(stored { it.effectiveKind == LibraryKind.AUDIOBOOK }.kindOverride)
        } finally {
            // Its list still watches the database, also without a collector: first it, then the database.
            viewModels.clear()
            db.close()
            Dispatchers.resetMain()
        }
    }
}
