package io.wolftown.lauschig.ui.common

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.wolftown.lauschig.R
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.scope.guardedScope
import io.wolftown.lauschig.sync.NowSync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRefreshViewModelTest {
    private val viewModels = TestViewModels()
    private val running = MutableStateFlow(NowSync())
    private val empty = MutableStateFlow(false)
    private val messages = AppMessages(guardedScope(Dispatchers.Default))
    private var syncs = 0

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() {
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun vm(connect: suspend () -> Boolean = { true }) = viewModels.get(
        viewModelFactory { initializer { LibraryRefreshViewModel({ syncs++; running.value = WORKING }, running, empty, connect, messages) } },
        LibraryRefreshViewModel::class,
    )

    @Test fun refresh_startsOneSync_andShowsItUntilItHasRun() = runTest {
        val v = vm()
        v.refreshLibrary()
        assertTrue(v.refreshing.value)
        v.refreshLibrary() // a second pull while it runs
        assertEquals(1, syncs)
        running.value = NowSync()
        v.refreshing.first { !it }
    }

    /** The server goes away during the sync, which then waits to try again: the page does not just stop turning. */
    @Test fun refresh_whoseSyncNeverEnds_saysThatTheServerIsGone() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val answers = ArrayDeque(listOf(true, false))
        val v = vm { answers.removeFirst() }
        v.refreshLibrary()
        testScheduler.advanceTimeBy(LibraryRefreshViewModel.REFRESH_TIMEOUT_MS + 1)
        assertFalse(v.refreshing.value)
        assertEquals(R.string.library_refresh_offline, messages.current.value?.text)
    }

    /** The server is there but slow: the refresh is no longer shown, which must not look as if it were done. */
    @Test fun refresh_ofASlowServer_saysThatItGoesOnInTheBackground() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val v = vm()
        v.refreshLibrary()
        testScheduler.advanceTimeBy(LibraryRefreshViewModel.REFRESH_TIMEOUT_MS - 1)
        assertTrue(v.refreshing.value)
        assertNull(messages.current.value)
        testScheduler.advanceTimeBy(2)
        assertFalse(v.refreshing.value)
        assertEquals(R.string.library_refresh_slow, messages.current.value?.text)
    }

    @Test fun refresh_whenTheServerDoesNotAnswer_saysSo_andStartsNoSync() = runTest {
        val answer = CompletableDeferred<Boolean>()
        val v = vm { answer.await() }
        v.refreshLibrary()
        assertTrue("shown while it tries", v.refreshing.value)
        assertNull(messages.current.value)
        answer.complete(false)
        v.refreshing.first { !it }
        assertEquals(R.string.library_refresh_offline, messages.current.value?.text)
        assertEquals(0, syncs)
    }

    @Test fun syncing_followsAnySync_notOnlyOneStartedHere() = runTest {
        val v = vm()
        assertFalse(v.syncing.first())
        running.value = WORKING // e.g. the first sync after a sign-in
        v.syncing.first { it }
        running.value = NowSync()
        v.syncing.first { !it }
    }

    @Test fun firstLoad_onlyWhileTheLibraryIsEmpty_andASyncRuns() = runTest {
        empty.value = true
        val v = vm()
        assertFalse(v.firstLoad.first())
        running.value = WORKING
        v.firstLoad.first { it }
        empty.value = false // the first titles are there
        v.firstLoad.first { !it }
    }

    /** A server too slow for the lists: the sync fails and waits for its next try, again and again. */
    @Test fun firstLoad_thatFailed_isNoLongerLoading_butFailed_alsoDuringTheNextTry() = runTest {
        empty.value = true
        running.value = WORKING
        val v = vm()
        v.firstLoad.first { it }
        assertFalse(v.firstLoadFailed.first())
        for (state in listOf(FAILED, WORKING_AGAIN)) {
            running.value = state
            v.firstLoadFailed.first { it }
            v.firstLoad.first { !it }
        }
        empty.value = false // a later try got through
        v.firstLoadFailed.first { !it }
    }

    @Test fun retryAfterAFailedFirstLoad_showsItLoading_untilThatTryIsOver() = runTest {
        empty.value = true
        running.value = FAILED
        val v = vm()
        v.firstLoadFailed.first { it }
        v.refreshLibrary()
        v.firstLoad.first { it }
        v.firstLoadFailed.first { !it }
        running.value = FAILED
        v.refreshing.first { !it }
        v.firstLoadFailed.first { it }
        assertNull("the server is there; the page says the rest", messages.current.value)
    }

    @Test fun refresh_whoseSyncFails_saysAtOnceThatTheServerIsGone() = runTest {
        val answers = ArrayDeque(listOf(true, false))
        val v = vm { answers.removeFirst() }
        v.refreshLibrary()
        running.value = FAILED
        v.refreshing.first { !it }
        assertEquals(R.string.library_refresh_offline, messages.current.value?.text)
    }

    private companion object {
        val WORKING = NowSync(pending = true, running = true)
        val FAILED = NowSync(pending = true, failedBefore = true)
        val WORKING_AGAIN = NowSync(pending = true, running = true, failedBefore = true)
    }
}
