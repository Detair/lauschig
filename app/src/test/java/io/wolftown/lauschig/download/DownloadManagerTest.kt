package io.wolftown.lauschig.download

import io.wolftown.lauschig.scope.guardedScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.DownloadState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DownloadManagerTest {
    private val s = "aaaaaaaaaaaaaaaa"
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: LauschigDatabase
    private lateinit var mgr: DefaultDownloadManager

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ctx, LauschigDatabase::class.java).allowMainThreadQueries().build()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        val files = DownloadFiles(File(ctx.cacheDir, "dm-test-${System.nanoTime()}"), db.audioFileDao())
        mgr = DefaultDownloadManager(ctx, db.downloadDao(), db.audioFileDao(), files, DownloadSettings(ctx), guardedScope(Dispatchers.Default))
    }

    @After fun tearDown() = db.close()

    private fun waiting(): WorkInfo =
        WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("download-$s-it").get().single { !it.state.isFinished }

    @Test fun override_setsTheNetworkConstraint() = runBlocking {
        mgr.enqueue(s, "it", NetworkType.CONNECTED)
        assertEquals(NetworkType.CONNECTED, waiting().constraints.requiredNetworkType)
        assertEquals(DownloadState.QUEUED, db.downloadDao().get(s, "it")!!.state)
        // Sign-out cancels every download of a server by this tag.
        assertTrue(DefaultDownloadManager.serverTag(s) in waiting().tags)
    }

    @Test fun override_replacesWaitingWorkWithAnotherNetwork() = runBlocking {
        mgr.enqueue(s, "it", NetworkType.UNMETERED)
        val first = waiting()
        mgr.enqueue(s, "it", NetworkType.CONNECTED)
        val second = waiting()
        assertNotEquals(first.id, second.id)
        assertEquals(NetworkType.CONNECTED, second.constraints.requiredNetworkType)
    }

    @Test fun sameNetwork_orNoOverride_keepsWaitingWork() = runBlocking {
        mgr.enqueue(s, "it", NetworkType.UNMETERED)
        val first = waiting()
        mgr.enqueue(s, "it", NetworkType.UNMETERED)
        mgr.enqueue(s, "it")
        assertEquals(first.id, waiting().id)
    }

    @Test fun replaceDecision_onlyForWaitingWork() {
        assertTrue(DefaultDownloadManager.replaces(WorkInfo.State.ENQUEUED, NetworkType.UNMETERED, NetworkType.CONNECTED))
        assertTrue(DefaultDownloadManager.replaces(WorkInfo.State.BLOCKED, NetworkType.UNMETERED, NetworkType.CONNECTED))
        assertFalse(DefaultDownloadManager.replaces(WorkInfo.State.RUNNING, NetworkType.UNMETERED, NetworkType.CONNECTED))
        assertFalse(DefaultDownloadManager.replaces(WorkInfo.State.ENQUEUED, NetworkType.CONNECTED, NetworkType.CONNECTED))
        assertFalse(DefaultDownloadManager.replaces(WorkInfo.State.ENQUEUED, NetworkType.UNMETERED, null))
        assertFalse(DefaultDownloadManager.replaces(null, NetworkType.UNMETERED, NetworkType.CONNECTED))
    }
    @Test fun cancelWithFiles_deletesThemOnTheIoDispatcher_notOnTheCaller() = runBlocking {
        val root = File(ctx.cacheDir, "dm-io-${System.nanoTime()}")
        val files = DownloadFiles(root, db.audioFileDao())
        var dispatched = 0
        val io = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { dispatched++; kotlinx.coroutines.Dispatchers.IO.dispatch(context, block) }
        }
        val m = DefaultDownloadManager(ctx, db.downloadDao(), db.audioFileDao(), files, DownloadSettings(ctx), io)
        val dir = files.itemDir(s, "it").apply { mkdirs() }
        File(dir, "1.mp3").writeText("x")
        m.enqueue(s, "it")
        m.cancel(s, "it", deleteFiles = true)
        assertFalse(dir.exists())
        assertTrue("file deletion must run on the IO dispatcher", dispatched > 0)
    }

    /** Behind a VPN that counts as metered the system's own condition would never be met: the worker looks itself. */
    @Test fun onlyOverWifi_behindAVpn_waitsForAnyNetwork_andAnOverrideStillReplacesIt() = runBlocking {
        val files = DownloadFiles(File(ctx.cacheDir, "dm-vpn"), db.audioFileDao())
        val m = DefaultDownloadManager(ctx, db.downloadDao(), db.audioFileDao(), files, DownloadSettings(ctx), kotlinx.coroutines.Dispatchers.IO) { true }
        m.enqueue(s, "it", NetworkType.UNMETERED)
        val first = waiting()
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        m.enqueue(s, "it", NetworkType.UNMETERED)
        assertEquals("the same wish keeps it", first.id, waiting().id)
        m.enqueue(s, "it", NetworkType.CONNECTED)
        assertTrue("now, over any network", first.id != waiting().id)
    }

    private fun manager(wifi: kotlinx.coroutines.flow.Flow<Boolean>, vpn: Boolean = false) = DefaultDownloadManager(
        ctx, db.downloadDao(), db.audioFileDao(), DownloadFiles(File(ctx.cacheDir, "dm-wifi"), db.audioFileDao()), DownloadSettings(ctx),
        kotlinx.coroutines.Dispatchers.IO, unmetered = wifi,
    ) { vpn }

    private suspend fun DefaultDownloadManager.awaitWaits(expected: Boolean) =
        kotlinx.coroutines.withTimeout(10_000) { observe(s, "it").first { it?.waitsForWifi == expected } }

    @Test fun waitsForWifi_onlyWhileWifiIsMissing() = runBlocking {
        val wifi = kotlinx.coroutines.flow.MutableStateFlow(false)
        val m = manager(wifi)
        m.enqueue(s, "it", NetworkType.UNMETERED)
        m.awaitWaits(true)
        wifi.value = true
        m.awaitWaits(false)
        wifi.value = false
        m.awaitWaits(true)
        // "Now over mobile data": it waits for nothing any more.
        m.enqueue(s, "it", NetworkType.CONNECTED)
        m.awaitWaits(false)
        Unit
    }

    @Test fun waitsForWifi_alsoBehindAVpn() = runBlocking {
        val m = manager(kotlinx.coroutines.flow.flowOf(false), vpn = true)
        m.enqueue(s, "it", NetworkType.UNMETERED)
        m.awaitWaits(true)
        Unit
    }
}
