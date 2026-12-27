package io.wolftown.lauschig.connection

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionWaitTest {
    private val online = ConnectionState.Online("https://abs.example.org/".toHttpUrl(), ConnectionState.Via.PUBLIC)
    private val connection = MutableStateFlow<ConnectionState>(ConnectionState.Offline)
    private val checking = MutableStateFlow(true)

    @Test fun firstCheckAnswersOnline_afterAFewSeconds() = runTest {
        val r = async { awaitConnectionAnswer(connection, checking, 10_000) }
        advanceTimeBy(4_000)
        runCurrent()
        assertFalse(r.isCompleted)
        connection.value = online
        checking.value = false
        runCurrent()
        assertTrue(r.await())
    }

    @Test fun firstCheckAnswersOffline() = runTest {
        val r = async { awaitConnectionAnswer(connection, checking, 10_000) }
        advanceTimeBy(6_000)
        checking.value = false
        runCurrent()
        assertFalse(r.await())
        assertEquals(6_000, testScheduler.currentTime)
    }

    @Test fun theCheckEndsBeforeTheWaiterSawTheStatePublishedEarlier_itStillCounts() = runTest {
        // combine collects the two flows separately: "no longer checking" can overtake the newer state on another thread.
        val lagging = connection.onEach { if (it is ConnectionState.Online) delay(1) }
        val r = async { awaitOnlineAnswer(lagging, checking, 10_000) }
        runCurrent()
        connection.value = online
        checking.value = false
        runCurrent()
        assertEquals(online, r.await())
    }

    @Test fun aCheckThatNeverAnswers_givesUpAfterTheMaximum() = runTest {
        val r = async { awaitConnectionAnswer(connection, checking, 10_000) }
        advanceTimeBy(10_001)
        runCurrent()
        assertFalse(r.await())
    }

    @Test fun anAnsweredState_decidesAtOnce() = runTest {
        checking.value = false
        assertFalse(awaitConnectionAnswer(connection, checking, 10_000))
        connection.value = online
        assertTrue(awaitConnectionAnswer(connection, checking, 10_000))
        assertEquals(0, testScheduler.currentTime)
    }

    @Test fun theAnsweredOnlineState_isHandedOver_forStreams() = runTest {
        val r = async { awaitOnlineAnswer(connection, checking, CONNECTION_ANSWER_WAIT_MS) }
        advanceTimeBy(5_000)
        connection.value = online
        checking.value = false
        runCurrent()
        assertEquals(online, r.await())
        checking.value = false
        connection.value = ConnectionState.Offline
        assertEquals(null, awaitOnlineAnswer(connection, checking, CONNECTION_ANSWER_WAIT_MS))
        assertEquals(10_000L, CONNECTION_ANSWER_WAIT_MS)
    }

    private val home = ConnectionState.Online("http://192.0.2.1".toHttpUrl(), ConnectionState.Via.LOCAL)
    private val outside = ConnectionState.Online("https://abs.example.org".toHttpUrl(), ConnectionState.Via.PUBLIC)

    /** The shared state still says "online" for a server that has just stopped. */
    @Test fun reachNow_aServerThatIsGone_isNotTakenForReachable() = runTest {
        var rechecks = 0
        assertFalse(reachServerNow({ ConnectionState.Offline }, MutableStateFlow(home), { rechecks++ }, 8_000))
        assertEquals("the shared state finds out too", 1, rechecks)
        assertTrue("within seconds", testScheduler.currentTime <= 8_000)
    }

    @Test fun reachNow_noAnswerAtAll_endsInTime() = runTest {
        assertFalse(reachServerNow({ awaitCancellation() }, MutableStateFlow(home), {}, 8_000))
        assertEquals(8_000, testScheduler.currentTime)
    }

    @Test fun reachNow_oneFailedProbe_isAskedAgain_andNothingIsRechecked() = runTest {
        val answers = ArrayDeque(listOf(ConnectionState.Offline, home))
        assertTrue(reachServerNow({ answers.removeFirst() }, MutableStateFlow(home), { fail("nothing changed") }, 8_000))
    }

    @Test fun reachNow_atAnotherAddress_waitsUntilRequestsGoThere() = runTest {
        val shared = MutableStateFlow<ConnectionState>(home)
        assertTrue(reachServerNow({ outside }, shared, { backgroundScope.launch { delay(500); shared.value = outside } }, 8_000))
        assertEquals(outside, shared.value)
    }
}
