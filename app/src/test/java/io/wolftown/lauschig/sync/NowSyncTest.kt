package io.wolftown.lauschig.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NowSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Fails once the test lets it. */
    class Failing(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            fail.await()
            return Result.retry()
        }
    }

    @Before fun setUp() {
        fail = CompletableDeferred()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    /** What WorkManager itself says of a run during its first try and after it. */
    @Test fun aRunThatFails_countsAsFailedOnlyAfterItsFirstTry() {
        val work = OneTimeWorkRequestBuilder<Failing>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(SyncScheduler.NOW, ExistingWorkPolicy.REPLACE, work)
        assertEquals(NowSync(pending = true, running = true), await(work.id, WorkInfo.State.RUNNING))
        fail.complete(Unit)
        assertEquals(NowSync(pending = true, failedBefore = true), await(work.id, WorkInfo.State.ENQUEUED))
    }

    private fun await(id: UUID, state: WorkInfo.State): NowSync {
        repeat(500) {
            val info = WorkManager.getInstance(context).getWorkInfoById(id).get(5, TimeUnit.SECONDS)!!
            if (info.state == state) return SyncScheduler.nowSync(info.state, info.runAttemptCount)
            Thread.sleep(10)
        }
        throw AssertionError("never $state")
    }

    @Test fun aNewRun_hasNotBeenTried_aFailedOrDoneOneHas() {
        assertFalse(SyncScheduler.nowSync(WorkInfo.State.ENQUEUED, 0).tried)
        assertFalse(SyncScheduler.nowSync(WorkInfo.State.RUNNING, 3).tried)
        assertTrue(SyncScheduler.nowSync(WorkInfo.State.ENQUEUED, 1).tried)
        assertTrue(NowSync().tried)
    }

    private companion object { var fail = CompletableDeferred<Unit>() }
}
