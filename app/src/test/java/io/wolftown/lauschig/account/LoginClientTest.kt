package io.wolftown.lauschig.account

import io.wolftown.lauschig.absapi.auth.LoginRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class LoginClientTest {
    @Test
    fun loginRedirect_isNotFollowed_credentialsNotResent() {
        val b = MockWebServer().apply { enqueue(MockResponse().setBody("{}")); start() }
        val a = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(307).addHeader("Location", b.url("/login").toString()))
            start()
        }
        try {
            val e = runCatching { runBlocking { AbsLoginClient().login(a.url("/"), LoginRequest("u", "pw")) } }.exceptionOrNull()
            assertTrue("expected HttpException(307), got $e", e is HttpException && e.code() == 307)
            assertEquals(1, a.requestCount)
            assertEquals(0, b.requestCount)
        } finally { a.shutdown(); b.shutdown() }
    }

    @Test
    fun refresh_sendsTheTokenOnce_toTheOneAddress_andFollowsNoRedirect() {
        val b = MockWebServer().apply { enqueue(MockResponse().setBody("{}")); start() }
        val a = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(307).addHeader("Location", b.url("/auth/refresh").toString()))
            start()
        }
        try {
            val e = runCatching { runBlocking { AbsLoginClient().refresh(a.url("/"), "phone-ref") } }.exceptionOrNull()
            assertTrue("expected HttpException(307), got $e", e is HttpException && e.code() == 307)
            val request = a.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/auth/refresh", request.path)
            assertEquals("phone-ref", request.getHeader("x-refresh-token"))
            assertEquals(0, b.requestCount)
        } finally { a.shutdown(); b.shutdown() }
    }

    @Test
    fun me_sendsTheTokenOnce_toTheOneAddress_andFollowsNoRedirect() {
        val b = MockWebServer().apply { enqueue(MockResponse().setBody("{}")); start() }
        val a = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(307).addHeader("Location", b.url("/api/me").toString()))
            enqueue(MockResponse().setBody("""{"id":"u1","username":"fabian","type":"user"}"""))
            start()
        }
        try {
            val e = runCatching { runBlocking { AbsLoginClient().me(a.url("/"), "acc") } }.exceptionOrNull()
            assertTrue("expected HttpException(307), got $e", e is HttpException && e.code() == 307)
            assertEquals("u1", runBlocking { AbsLoginClient().me(a.url("/"), "acc") }.id)
            repeat(2) {
                val request = a.takeRequest()
                assertEquals("/api/me", request.path)
                assertEquals("Bearer acc", request.getHeader("Authorization"))
            }
            assertEquals(0, b.requestCount)
        } finally { a.shutdown(); b.shutdown() }
    }
}
