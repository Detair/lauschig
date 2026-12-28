package io.wolftown.lauschig.cleanup

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.download.IdleDownloads
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.settings.AppSettings
import io.wolftown.lauschig.ui.LauschigTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the clean-up page lists and deletes: only the signed-in account's finished downloads, and never a kept one. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CleanupViewModelTest {
    private val s = "aaaaaaaaaaaaaaaa"
    private val other = "bbbbbbbbbbbbbbbb"
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: LauschigDatabase
    private lateinit var settings: AppSettings
    private val viewModels = TestViewModels()
    private val accounts = FakeAccountStore()
    private val deleted = mutableListOf<Triple<String, String, Boolean>>()
    private val downloads = object : IdleDownloads() {
        override suspend fun cancel(serverId: String, itemId: String, deleteFiles: Boolean) { deleted += Triple(serverId, itemId, deleteFiles) }
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ctx, LauschigDatabase::class.java).allowMainThreadQueries().build()
        settings = AppSettings(ctx)
        accounts.acc.value = account(s)
    }

    @After fun tearDown() {
        viewModels.clear()
        runBlocking { settings.cleanupIgnored.first().forEach { settings.setCleanupIgnored(it, false) } }
        db.close()
        Dispatchers.resetMain()
    }

    private fun account(sid: String) = Account(sid, "u", "n", false, ServerAddresses(null, null), emptySet())

    private suspend fun finished(sid: String, key: String, bytes: Long) {
        db.itemDao().upsertDetails(ItemEntity(sid, key, "l", "Title $key"))
        db.audioFileDao().replaceFromServer(sid, key, listOf(AudioFileEntity(sid, key, 1, "i", 10.0, bytes, "mp3")))
        db.audioFileDao().setLocal(sid, key, 1, "/x/$key.mp3", bytes)
        db.downloadDao().upsert(DownloadEntity(sid, key, DownloadState.COMPLETE, 1))
        db.progressDao().replaceFromServer(ProgressEntity(sid, key, 10.0, 10.0, true, 1))
    }

    private fun vm() = viewModels.own(CleanupViewModel(accounts, db.downloadDao(), db.audioFileDao(), settings, downloads))

    private suspend fun CleanupViewModel.await(p: (CleanupUiState) -> Boolean) = withTimeout(10_000) { state.first { it.loaded && p(it) } }

    @Test fun lists_theAccountsOwnFinishedDownloads_withTheirSize_andWhatIsKept(): Unit = runBlocking {
        finished(s, "a", 1_000)
        finished(s, "b", 2_000)
        finished(other, "c", 4_000)
        settings.setCleanupIgnored("$s:b", true)
        settings.setCleanupIgnored("$other:a", true) // the other account's choice about the same title
        val rows = vm().await { it.rows.size == 2 }.rows
        assertEquals(listOf(CleanupRow("a", "Title a", 1_000, false), CleanupRow("b", "Title b", 2_000, true)), rows)
    }

    @Test fun keepingATitle_isRemembered_forThisAccount_andCanBeUndone(): Unit = runBlocking {
        finished(s, "a", 1_000)
        val vm = vm()
        vm.await { it.rows.isNotEmpty() }
        vm.setIgnored("a", true)
        vm.await { it.rows.single().ignored }
        assertEquals(setOf("$s:a"), settings.cleanupIgnored.first())
        vm.setIgnored("a", false)
        vm.await { !it.rows.single().ignored }
    }

    @Test fun delete_removesTheFilesOfTheGivenTitles_ofTheSignedInAccount(): Unit = runBlocking {
        finished(s, "a", 1_000)
        val vm = vm()
        vm.await { it.rows.isNotEmpty() }
        vm.delete(listOf("a", "b"))
        assertEquals(listOf(Triple(s, "a", true), Triple(s, "b", true)), deleted)
    }

    @Test fun signedOut_thePageIsEmpty_andDeletesNothing(): Unit = runBlocking {
        accounts.acc.value = null
        finished(s, "a", 1_000)
        val vm = vm()
        assertEquals(emptyList<CleanupRow>(), vm.await { true }.rows)
        vm.delete(listOf("a"))
        assertEquals(emptyList<Any>(), deleted)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CleanupScreenTest {
    @get:Rule val rule = createComposeRule()
    private var state by mutableStateOf(
        CleanupUiState(listOf(CleanupRow("a", "A", 1_000, false), CleanupRow("b", "B", 2_000, false), CleanupRow("kept", "K", 4_000, true)), loaded = true),
    )
    private val deleted = mutableListOf<List<String>>()
    private val kept = mutableListOf<Pair<String, Boolean>>()

    private fun show() = rule.setContent { LauschigTheme { CleanupScreen(state, {}, { id, on -> kept += id to on }, { deleted += it.toList() }) } }

    @Test fun everythingButTheKeptIsSelected_andDeleted() {
        show()
        rule.onNodeWithTag("delete:a").assertIsOn()
        rule.onNodeWithTag("delete:b").assertIsOn()
        rule.onNodeWithTag("delete:kept").assertIsOff().assertIsNotEnabled()
        rule.onNodeWithTag("cleanupDelete").performClick()
        assertEquals(listOf(listOf("a", "b")), deleted)
    }

    @Test fun aDeselectedTitleStays_andWithNoneSelectedNothingCanBeDeleted() {
        show()
        rule.onNodeWithTag("delete:a").performClick()
        rule.onNodeWithTag("cleanupDelete").performClick()
        assertEquals(listOf(listOf("b")), deleted)
        rule.onNodeWithTag("delete:b").performClick()
        rule.onNodeWithTag("cleanupDelete").assertIsNotEnabled()
        rule.onNodeWithTag("delete:a").performClick()
        rule.onNodeWithTag("cleanupDelete").assertIsEnabled()
    }

    @Test fun aTitleKeptWhileThePageIsOpen_isNoLongerDeleted() {
        show()
        rule.onNodeWithTag("ignore:a").performClick()
        assertEquals(listOf("a" to true), kept)
        rule.runOnIdle { state = state.copy(rows = state.rows.map { if (it.itemId == "a") it.copy(ignored = true) else it }) }
        rule.onNodeWithTag("cleanupDelete").performClick()
        assertEquals(listOf(listOf("b")), deleted)
    }
}
