package io.wolftown.lauschig.playback

import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.FakeProfileLocks
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.FakeAccountStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** How long the answer to "who is listening?" holds, and what waits for it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TvSessionTest {
    private var now = 1_000L
    private val playing = MutableStateFlow(false)

    private fun TestScope.session(activeProtected: Flow<Boolean> = flowOf(true)) =
        TvSession({ now }, playing, activeProtected, scope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)))

    private fun TvSession.away(ms: Long) {
        hidden()
        now += ms
    }

    @Test fun aShortTimeAway_keepsTheAnswer() = runTest {
        val s = session()
        s.shown()
        s.answer()
        val round = s.round
        s.away(TV_SESSION_AWAY_MS - 1)
        s.shown()
        assertTrue(s.answered)
        assertEquals(round, s.round)
    }

    @Test fun aLongTimeAway_endsTheAnswer_andStartsAnotherRound() = runTest {
        val s = session()
        s.shown()
        s.answer()
        val round = s.round
        s.away(TV_SESSION_AWAY_MS)
        s.shown()
        assertFalse(s.answered)
        assertNotEquals(round, s.round)
    }

    /** Someone is listening with the app in the background; the time away counts from when it stops. */
    @Test fun whileItPlays_theAnswerHolds_andTheTimeCountsFromTheStop() = runTest {
        val s = session()
        s.shown()
        s.answer()
        playing.value = true
        s.away(3 * TV_SESSION_AWAY_MS)
        assertFalse(s.lockedNow())
        playing.value = false
        now += TV_SESSION_AWAY_MS - 1
        assertFalse(s.lockedNow())
        now += 1
        assertTrue(s.lockedNow())
        s.shown()
        assertFalse(s.answered)
    }

    @Test fun onScreen_theAnswerNeverEnds() = runTest {
        val s = session()
        s.shown()
        s.answer()
        now += 10 * TV_SESSION_AWAY_MS
        assertFalse(s.lockedNow())
        assertFalse(s.locked())
    }

    /** The next activity can start before the last one has stopped. */
    @Test fun aSecondActivity_isNotAway_whenTheFirstOneStops() = runTest {
        val s = session()
        s.shown()
        s.answer()
        s.shown()
        s.hidden()
        now += TV_SESSION_AWAY_MS
        assertFalse(s.lockedNow())
    }

    @Test fun withoutAnAnswer_onlyAProtectedProfileIsLocked() = runTest {
        assertTrue(session().locked())
        assertTrue(session().lockedNow())
        assertFalse(session(flowOf(false)).locked())
        assertFalse(session(flowOf(false)).lockedNow())
        val s = session()
        s.answer()
        assertFalse(s.locked())
        s.ask()
        assertTrue(s.locked())
    }

    @Test fun aProtectionThatCannotBeRead_countsAsOne() = runTest {
        val s = session(flow { throw IOException("unreadable") })
        assertTrue(s.locked())
        assertTrue(s.lockedNow())
    }

    private fun account(id: String) = Account(id, "u-$id", "n-$id", false, ServerAddresses(null, null), emptySet())

    @Test fun theActiveProfileIsProtected_onlyWithSeveralProfiles() = runTest {
        val accounts = FakeAccountStore()
        val locks = FakeProfileLocks()
        val protection = activeProfileProtected(accounts, locks)
        accounts.acc.value = account("a")
        locks.pin("a")
        assertFalse("nobody is ever asked", protection.first())
        accounts.aside.value = listOf(FakeAccountStore.Aside(account("b"), null, null, false))
        assertTrue(protection.first())
        locks.remove("a")
        locks.pin("b")
        assertFalse("the other one is", protection.first())
        locks.unreadable("a")
        assertTrue(protection.first())
    }

    /** A stream that starts by itself once its server is back does not make the ended answer count again. */
    @Test fun playbackThatStartsAfterTheAnswerEnded_doesNotRenewIt() = runTest {
        val s = session()
        s.shown()
        s.answer()
        val round = s.round
        s.away(TV_SESSION_AWAY_MS)
        playing.value = true
        assertTrue(s.lockedNow())
        s.shown()
        assertFalse(s.answered)
        assertNotEquals(round, s.round)
    }

    /** A damaged file protects every profile, also those the flow for showing does not name. */
    @Test fun anyProtection_isReadPerProfile_notFromTheListForShowing() = runTest {
        val accounts = FakeAccountStore()
        val fake = FakeProfileLocks()
        val damaged = object : io.wolftown.lauschig.account.ProfileLocks by fake {
            override suspend fun kind(serverId: String) = io.wolftown.lauschig.account.ProfileLockKind.UNREADABLE
        }
        accounts.acc.value = account("a")
        accounts.aside.value = listOf(FakeAccountStore.Aside(account("b"), null, null, false))
        assertFalse(anyProfileProtected(accounts, fake).first())
        assertTrue(fake.kinds.first().isEmpty())
        assertTrue(anyProfileProtected(accounts, damaged).first())
        fake.pin("b")
        assertTrue("the other profile counts too", anyProfileProtected(accounts, fake).first())
    }
}
