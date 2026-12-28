package io.wolftown.lauschig.scope

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class AppScopesTest {
    @Test fun anUncaughtException_isLogged_andTheScopeGoesOn() = runBlocking {
        ShadowLog.clear()
        val scope = guardedScope(Dispatchers.Default)
        try {
            scope.launch { throw IllegalStateException("disk") }.join()
            val entry = ShadowLog.getLogs().single { it.tag == "AppScopes" }
            assertEquals("disk", entry.throwable.message)
            assertTrue(scope.isActive)
            val later = CompletableDeferred<Unit>()
            scope.launch { later.complete(Unit) }
            withTimeout(10_000) { later.await() }
        } finally {
            scope.cancel()
        }
    }
}
