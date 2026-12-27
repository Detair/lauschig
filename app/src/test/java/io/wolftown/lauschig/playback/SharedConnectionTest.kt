package io.wolftown.lauschig.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SharedConnectionTest {
    /** The service starts a title and the user taps another at the same moment: both share one connection. */
    @Test fun askedTwiceWhileOpening_opensOnce() = runTest {
        var opened = 0
        val ready = CompletableDeferred<Unit>()
        val c = SharedConnection { opened++; ready.await(); Any() }
        val first = async { c.get() }
        val second = async { c.get() }
        runCurrent()
        ready.complete(Unit)
        assertSame(first.await(), second.await())
        assertEquals(1, opened)
    }

    @Test fun aFailedOrLostConnection_isOpenedAgain() = runTest {
        var fail = true
        val c = SharedConnection { if (fail) error("no service") else Any() }
        assertEquals("no service", runCatching { c.get() }.exceptionOrNull()?.message)
        fail = false
        val first = c.get()
        c.lost(Any()) // an older one, long replaced
        assertSame(first, c.current)
        c.lost(first)
        assertNull(c.current)
        assert(c.get() !== first)
    }
}
