package io.wolftown.lauschig.ui.common

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.wolftown.lauschig.R
import io.wolftown.lauschig.TestViewModels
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
    private val running = MutableStateFlow(false)
    private val empty = MutableStateFlow(false)
    private val messages = AppMessages()
    private var syncs = 0

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() {
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun vm(connect: suspend () -> Boolean = { true }) = viewModels.get(
        viewModelFactory { initializer { LibraryRefreshViewModel({ syncs++; running.value = true }, running, empty, connect, messages) } },
        LibraryRefreshViewModel::class,
    )

    @Test fun refresh_startsOneSync_andShowsItUntilItHasRun() = runTest {
        val v = vm()
        v.refreshLibrary()
        assertTrue(v.refreshing.value)
        v.refreshLibrary() // a second pull while it runs
        assertEquals(1, syncs)
        running.value = false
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
        running.value = true // e.g. the first sync after a sign-in
        v.syncing.first { it }
        running.value = false
        v.syncing.first { !it }
    }

    @Test fun firstLoad_onlyWhileTheLibraryIsEmpty_andASyncRuns() = runTest {
        empty.value = true
        val v = vm()
        assertFalse(v.firstLoad.first())
        running.value = true
        v.firstLoad.first { it }
        empty.value = false // the first titles are there
        v.firstLoad.first { !it }
    }
}
