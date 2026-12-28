package io.wolftown.lauschig.settings

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.cleanup.FinishedDownloadCleaner
import io.wolftown.lauschig.cleanup.FinishedDownloadCleanerTest
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.download.AutoDeleteMode
import io.wolftown.lauschig.download.DefaultDownloadManager
import io.wolftown.lauschig.download.DownloadFiles
import io.wolftown.lauschig.download.DownloadSettings
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.scope.guardedScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Turning the automatic clean-up on asks when it would delete something; cancel leaves the setting as it was. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AutoDeleteConfirmViewModelTest {
    private val s = "aaaaaaaaaaaaaaaa"
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val viewModels = TestViewModels()
    private lateinit var db: LauschigDatabase
    private lateinit var root: File
    private lateinit var download: DownloadSettings
    private lateinit var vm: SettingsViewModel
    private lateinit var app: AppSettings
    private lateinit var accounts: FakeAccountStore

    @Before fun setUp(): Unit = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = Room.inMemoryDatabaseBuilder(ctx, LauschigDatabase::class.java).allowMainThreadQueries().build()
        root = File(ctx.cacheDir, "adc-${System.nanoTime()}/downloads").apply { mkdirs() }
        val files = DownloadFiles(root, db.audioFileDao())
        download = DownloadSettings(ctx)
        app = AppSettings(ctx)
        accounts = FakeAccountStore().apply { acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet()) }
        val seen = FinishedDownloadCleanerTest.InMemorySeen()
        val cleaner = FinishedDownloadCleaner(
            accounts, db.downloadDao(), db.progressDao()::observeFinishedKeys, download, app,
            DefaultDownloadManager(ctx, db.downloadDao(), db.audioFileDao(), files, download, guardedScope(Dispatchers.Default)), files::completedAt, seen,
            MutableStateFlow(null), { null }, { MutableStateFlow(emptyList()) }, db.audioFileDao()::observeLocalBytes,
        )
        // One heard title downloaded before it was finished: turning the clean-up on would delete it.
        val f = File(File(File(root, s), "b1"), "1.mp3").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(5)); setLastModified(System.currentTimeMillis() - 86_400_000) }
        db.audioFileDao().replaceFromServer(s, "b1", listOf(AudioFileEntity(s, "b1", 1, "i", 1.0, 5, "mp3")))
        db.audioFileDao().setLocal(s, "b1", 1, f.absolutePath, 5)
        db.downloadDao().upsert(DownloadEntity(s, "b1", DownloadState.COMPLETE, 1))
        db.progressDao().replaceFromServer(ProgressEntity(s, "b1", 1.0, 1.0, true, 1))
        vm = viewModels.own(SettingsViewModel(app, download, PlaybackSettings(ctx), UiSettings(ctx), cleaner, accounts))
    }

    @After fun tearDown(): Unit = runBlocking {
        viewModels.clear()
        download.setAutoDeleteFinished(s, AutoDeleteMode.NEVER)
        db.close()
        root.parentFile!!.deleteRecursively()
        Dispatchers.resetMain()
    }

    private suspend fun await(p: (SettingsUiState) -> Boolean) = withTimeout(10_000) { vm.state.first(p) }

    @Test fun cancel_leavesTheSettingUnchanged(): Unit = runBlocking {
        vm.setAutoDelete(AutoDeleteMode.IMMEDIATELY)
        assertEquals(AutoDeleteConfirm(AutoDeleteMode.IMMEDIATELY, 1, 5, s), await { it.autoDeleteConfirm != null }.autoDeleteConfirm)
        vm.cancelAutoDelete()
        assertNull(await { it.autoDeleteConfirm == null }.autoDeleteConfirm)
        assertEquals(AutoDeleteMode.NEVER, download.autoDeleteFinished(s).first())
    }

    @Test fun confirm_switchesItOn_andTurningItOffNeverAsks(): Unit = runBlocking {
        vm.setAutoDelete(AutoDeleteMode.AFTER_3_DAYS)
        await { it.autoDeleteConfirm != null }
        vm.confirmAutoDelete()
        await { it.autoDeleteMode() == AutoDeleteMode.AFTER_3_DAYS && it.autoDeleteConfirm == null }
        // Already on: another delay is no new decision; off never deletes anything.
        vm.setAutoDelete(AutoDeleteMode.AFTER_7_DAYS)
        await { it.autoDeleteMode() == AutoDeleteMode.AFTER_7_DAYS }
        vm.setAutoDelete(AutoDeleteMode.NEVER)
        await { it.autoDeleteMode() == AutoDeleteMode.NEVER && it.autoDeleteConfirm == null }
    }

    private fun SettingsUiState.autoDeleteMode() = autoDelete

    // --- The final review's Minor 1: the switch shows, and sets, the active account's answer ---

    private val other = "bbbbbbbbbbbbbbbb"

    @Test fun theAudibleSwitch_isTheActiveAccounts(): Unit = runBlocking {
        // The DataStore outlives a test within the JVM.
        app.clearMissingVolumes(s)
        app.clearMissingVolumes(other)
        await { !it.missingVolumes }
        vm.setMissingVolumes(true)
        await { it.missingVolumes }
        assertEquals(true, app.missingVolumesEnabled(s).first())
        assertEquals(true, app.missingVolumesUndecided(other).first())

        accounts.acc.value = accounts.acc.value!!.copy(serverId = other)
        assertFalse("the next account has not answered", await { !it.missingVolumes }.missingVolumes)
        vm.setMissingVolumes(true)
        await { it.missingVolumes }
        vm.setMissingVolumes(false)
        await { !it.missingVolumes }
        assertEquals(false, app.missingVolumesEnabled(other).first())
        assertEquals("its answer is its own", true, app.missingVolumesEnabled(s).first())
    }

    /** The region below the switch stays one for the device. */
    @Test fun theAudibleRegion_doesNotFollowTheAccount(): Unit = runBlocking {
        vm.setAudibleRegion("uk")
        await { it.audibleRegion == "uk" }
        accounts.acc.value = accounts.acc.value!!.copy(serverId = other)
        assertEquals("uk", await { it.audibleRegion == "uk" }.audibleRegion)
        app.setAudibleRegion("de")
    }

    /** „Fernseher einrichten“ needs someone signed in: the row follows the account. */
    @Test fun theTvRow_followsTheAccount(): Unit = runBlocking {
        await { it.signedIn }
        accounts.acc.value = null
        await { !it.signedIn }
    }

    @Test fun theCompressor_isTheSameSettingAsInThePlayer(): Unit = runBlocking {
        val player = PlaybackSettings(ApplicationProvider.getApplicationContext<android.content.Context>())
        player.setSpeechCompressor(false)
        await { !it.playback.speechCompressor }
        vm.playbackActions.onSpeechCompressor(true)
        await { it.playback.speechCompressor }
        assertEquals(true, player.speechCompressor.first())
        player.setSpeechCompressor(false)
    }
}
