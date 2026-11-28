package io.wolftown.lauschig.net

import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.tlsKey
import io.wolftown.lauschig.connection.OkHttpReachabilityProbe
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.external.AudibleClient
import io.wolftown.lauschig.ui.setup.AbsLoginClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.CopyOnWriteArraySet
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509ExtendedTrustManager
import java.security.cert.X509Certificate

private const val LOOPBACK = "127.0.0.1"

/**
 * The certificate exception against real TLS (MockWebServer with a self-signed certificate, which the JVM's platform trust
 * refuses). The numbers are those of the spec's tests for Paket 2 (`docs/superpowers/specs/2026-11-28-adresse-tls-logbuch-design.md`).
 */
class InsecureTlsTest {
    private val servers = mutableListOf<MockWebServer>()

    @After fun tearDown() = servers.forEach { runCatching { it.shutdown() } }

    /**
     * A started https server whose certificate is self-signed for [names] (default: 127.0.0.1). The tests address it as
     * 127.0.0.1 ([at]): `localhost` would also resolve to ::1, and OkHttp would report the failure of that second route.
     */
    private fun selfSigned(vararg names: String): MockWebServer {
        val server = MockWebServer()
        server.start()
        val held = HeldCertificate.Builder().apply {
            (if (names.isEmpty()) arrayOf(LOOPBACK) else names).forEach { addSubjectAlternativeName(it) }
        }.build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), tunnelProxy = false)
        servers += server
        return server
    }

    private fun MockWebServer.at(path: String) = url(path).newBuilder().host(LOOPBACK).build()

    private fun MockWebServer.key() = at("/").tlsKey()

    private fun client(allowed: () -> Set<String>) = OkHttpClient.Builder().acceptingInsecureTls(allowed).build()

    /** Without OkHttp's own retry: each test sees the first failure of a request, not that of a second try. */
    private fun noRetryClient(allowed: () -> Set<String>) =
        OkHttpClient.Builder().acceptingInsecureTls(allowed).retryOnConnectionFailure(false).build()

    /** OkHttp's default hostname check, as a client without the exception has it. */
    private val defaultVerifier = OkHttpClient().hostnameVerifier

    private fun OkHttpClient.get(server: MockWebServer, path: String = "/"): String =
        newCall(Request.Builder().url(server.at(path)).build()).execute().use { it.body.string() }

    private fun MockWebServer.answers(vararg bodies: String) = bodies.forEach { enqueue(MockResponse().setBody(it)) }

    private inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("expected ${T::class.java.simpleName}, got $e", e)
        }
        fail("expected ${T::class.java.simpleName}, the request went through")
        throw AssertionError()
    }

    @Test fun t1_theExceptionForHostAndPort_letsTheRequestThrough() {
        val server = selfSigned().apply { answers("ok") }
        assertEquals("ok", client { setOf(server.key()) }.get(server))
    }

    @Test fun t2_withoutTheException_theHandshakeFails() {
        val server = selfSigned().apply { answers("ok") }
        assertFails<SSLHandshakeException> { client { emptySet() }.get(server) }
        assertEquals(0, server.requestCount)
    }

    @Test fun emptySet_behavesLikeAClientWithoutTheFunction() {
        val server = selfSigned().apply { answers("a", "b") }
        val plain = assertFails<IOException> { OkHttpClient().get(server) }
        val wrapped = assertFails<IOException> { client { emptySet() }.get(server) }
        assertEquals(plain.javaClass, wrapped.javaClass)
        assertTrue(wrapped.isCertificateFailure())
        // A wrong name with an empty set: refused as well (here already by the trust check, as without the function).
        val misnamed = selfSigned("wrong.example").apply { answers("x") }
        assertEquals(
            assertFails<IOException> { OkHttpClient().get(misnamed) }.javaClass,
            assertFails<IOException> { client { emptySet() }.get(misnamed) }.javaClass,
        )
    }

    @Test fun t3_anExceptionForAnotherPortOrHost_doesNotCount() {
        val server = selfSigned().apply { answers("ok", "ok") }
        val url = server.at("/")
        assertFails<SSLHandshakeException> { client { setOf("${url.host}:${url.port + 1}") }.get(server) }
        assertFails<SSLHandshakeException> { client { setOf("other.example:${url.port}") }.get(server) }
        // The same machine under another name is another server.
        assertFails<SSLHandshakeException> { client { setOf("localhost:${url.port}") }.get(server) }
        assertEquals(0, server.requestCount)
    }

    @Test fun t4_aCertificateForAnotherName_isAcceptedWithTheException() {
        val server = selfSigned("wrong.example").apply { answers("ok") }
        assertEquals("ok", client { setOf(server.key()) }.get(server))
    }

    @Test fun theNameCheck_withoutTheException_isOkHttpsOwn() {
        // A session whose certificate names another host: without the exception the verifier refuses it like OkHttp's own.
        val server = selfSigned("wrong.example").apply { answers("ok") }
        val session = sessionOf(server)
        assertFalse(defaultVerifier.verify(LOOPBACK, session))
        assertFalse(InsecureTlsTrust({ emptySet() }).hostnameVerifier.verify(LOOPBACK, session))
    }

    @Test fun theNameCheck_withTheKeyOfAnotherHost_refuses() {
        val server = selfSigned("wrong.example").apply { answers("ok") }
        val session = sessionOf(server)
        assertFalse(InsecureTlsTrust({ setOf("other.example:${server.at("/").port}") }).hostnameVerifier.verify(LOOPBACK, session))
    }

    @Test fun theNameCheck_withTheSameHostButAnotherPort_refuses() {
        val server = selfSigned("wrong.example").apply { answers("ok") }
        val session = sessionOf(server)
        assertFalse(InsecureTlsTrust({ setOf("$LOOPBACK:${server.at("/").port + 1}") }).hostnameVerifier.verify(LOOPBACK, session))
    }

    @Test fun theNameCheck_refusesASessionItAcceptedBefore_onceTheKeyIsGone() {
        val server = selfSigned("wrong.example").apply { answers("ok") }
        val session = sessionOf(server)
        val allowed = CopyOnWriteArraySet(setOf(server.key()))
        val verifier = InsecureTlsTrust({ allowed.toSet() }).hostnameVerifier
        assertTrue(verifier.verify(LOOPBACK, session))
        allowed.clear()
        assertFalse(verifier.verify(LOOPBACK, session))
    }

    @Test fun aSetThatCannotBeRead_isStrict() {
        val server = selfSigned("wrong.example").apply { answers("ok") }
        val session = sessionOf(server)
        assertFalse(InsecureTlsTrust({ throw IllegalStateException("store unreadable") }).hostnameVerifier.verify(LOOPBACK, session))
        val other = selfSigned().apply { answers("ok") }
        assertFails<SSLHandshakeException> { noRetryClient { throw IllegalStateException("store unreadable") }.get(other) }
        assertEquals(0, other.requestCount)
    }

    @Test fun aCertificateThatBecomesValid_isNotRefusedAfterTheExceptionGoes() {
        // A server certificate signed by a root the platform does not know yet (later: a user CA installed, the clock put right).
        val root = HeldCertificate.Builder().certificateAuthority(0).build()
        val leaf = HeldCertificate.Builder().addSubjectAlternativeName(LOOPBACK).signedBy(root).build()
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory(), tunnelProxy = false)
            start()
            servers += this
            answers("1", "2", "3", "4", "5")
        }
        val jvm = platformTrustManager() as X509ExtendedTrustManager
        val withRoot = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build().trustManager as X509ExtendedTrustManager
        var rootInstalled = false
        val platform = object : X509ExtendedTrustManager() {
            val now get() = if (rootInstalled) withRoot else jvm
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String, s: java.net.Socket?) = now.checkServerTrusted(c, a, s)
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String, e: javax.net.ssl.SSLEngine?) = now.checkServerTrusted(c, a, e)
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String) = now.checkServerTrusted(c, a)
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String, s: java.net.Socket?) = now.checkClientTrusted(c, a, s)
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String, e: javax.net.ssl.SSLEngine?) = now.checkClientTrusted(c, a, e)
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String) = now.checkClientTrusted(c, a)
            override fun getAcceptedIssuers(): Array<X509Certificate> = now.acceptedIssuers
        }
        val allowed = CopyOnWriteArraySet(setOf(server.key()))
        val trust = InsecureTlsTrust({ allowed.toSet() }, platform)
        val c = OkHttpClient.Builder()
            .sslSocketFactory(trust.socketFactory, trust.trustManager)
            .hostnameVerifier(trust.hostnameVerifier)
            .addNetworkInterceptor(trust.withdrawnGuard)
            .retryOnConnectionFailure(false)
            .build()
        assertEquals("1", c.get(server))
        assertEquals(1, trust.waivedEntries.size)
        // The exception goes: refused.
        allowed.clear()
        c.connectionPool.evictAll()
        assertTrue(assertFails<IOException> { c.get(server) }.isCertificateFailure())
        // The root becomes trusted: a full handshake passes the platform, and the certificate is no longer held against the server.
        rootInstalled = true
        c.connectionPool.evictAll()
        // A resumed session (no trust check) may still be refused once; it is invalidated then, and the next is a full handshake.
        val answer = runCatching { c.get(server) }.getOrElse { first ->
            assertTrue("only a resumed session may be refused, got $first", first is SSLPeerUnverifiedException)
            c.connectionPool.evictAll()
            c.get(server)
        }
        assertEquals("2", answer)
        assertEquals(emptySet<String>(), trust.waivedEntries)
        c.connectionPool.evictAll()
        assertEquals("3", c.get(server))
    }

    @Test fun t5_aRedirectFromAServerWithTheExceptionToOneWithout_fails() {
        val target = selfSigned().apply { answers("secret") }
        val start = selfSigned().apply { enqueue(MockResponse().setResponseCode(302).addHeader("Location", target.at("/elsewhere"))) }
        assertFails<SSLHandshakeException> { client { setOf(start.key()) }.get(start) }
        assertEquals(1, start.requestCount)
        assertEquals(0, target.requestCount)
    }

    @Test fun t6_theSetIsAskedAtEveryHandshake_notWhenTheClientIsBuilt() {
        val server = selfSigned().apply { answers("1", "2") }
        val allowed = CopyOnWriteArraySet<String>()
        var asked = 0
        val c = client { asked++; allowed.toSet() }
        assertFails<SSLHandshakeException> { c.get(server) }
        allowed += server.key()
        assertEquals("1", c.get(server))
        assertTrue("asked during the handshakes", asked >= 2)
    }

    @Test fun t6b_aPooledConnection_isNotUsedOnceTheExceptionIsGone() {
        val server = selfSigned().apply { answers("1", "2", "3", "4") }
        val allowed = CopyOnWriteArraySet(setOf(server.key()))
        val c = noRetryClient { allowed.toSet() }
        assertEquals("1", c.get(server))
        assertEquals("2", c.get(server))
        assertEquals("the second request reused the connection", 1, c.connectionPool.connectionCount())
        // Switched off (or another account signed in): the open connection must not carry on.
        allowed.clear()
        assertFails<InsecureTlsWithdrawnException> { c.get(server) }
        // And a new connection (also one that would resume the TLS session) is checked again, and refused.
        val again = assertFails<IOException> { c.get(server) }
        assertTrue("refused at the certificate, got $again", again.isCertificateFailure())
        assertEquals(2, server.requestCount)
        // Back on: works again.
        allowed += server.key()
        assertEquals("3", c.get(server))
    }

    @Test fun accountSwitch_inApiProvider_countsAtOnce() {
        val server = selfSigned().apply { answers("1", "2", "3") }
        val store = FakeAccountStore()
        val withException = Account(
            "aaaaaaaaaaaaaaaa", "u1", "fabian", false, ServerAddresses(null, server.at("/")), emptySet(), setOf(server.key()),
        )
        store.acc.value = withException
        val noRetry = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        val api = ApiProvider(flowOf(), noRetry, store, CoroutineScope(Dispatchers.Unconfined))
        assertEquals("1", api.unauthenticatedClient().get(server))
        // Another account on the same server, without the exception.
        store.acc.value = withException.copy(serverId = "bbbbbbbbbbbbbbbb", userId = "u2", allowInsecureTls = emptySet())
        assertFails<InsecureTlsWithdrawnException> { api.unauthenticatedClient().get(server) }
        assertTrue(assertFails<IOException> { api.unauthenticatedClient().get(server) }.isCertificateFailure())
        assertEquals(1, server.requestCount)
        // The client for a saved profile follows that profile, not the signed-in account.
        assertEquals("2", api.unauthenticatedClient(withException).get(server))
        assertFails<SSLHandshakeException> { api.unauthenticatedClient(withException.copy(allowInsecureTls = emptySet())).get(server) }
    }

    @Test fun theLoginClient_usesTheSetOfTheCallOnly() {
        val server = selfSigned().apply { enqueue(MockResponse().setResponseCode(307).addHeader("Location", "https://elsewhere.example/")) }
        assertFails<SSLHandshakeException> { runBlocking { AbsLoginClient().refresh(server.at("/"), "t") } }
        // Reached (the 307 is the server's answer, not followed): the handshake went through.
        val e = assertFails<HttpException> { runBlocking { AbsLoginClient().refresh(server.at("/"), "t", setOf(server.key())) } }
        assertEquals(307, e.code())
    }

    @Test fun theReachabilityProbe_followsItsSet() {
        val server = selfSigned().apply { answers("""{"success":true}""") }
        val allowed = CopyOnWriteArraySet<String>()
        val probe = OkHttpReachabilityProbe { allowed.toSet() }
        assertFalse(runBlocking { probe.isReachable(server.at("/")) })
        allowed += server.key()
        assertTrue(runBlocking { probe.isReachable(server.at("/")) })
    }

    @Test fun theAudibleClient_hasNoTrustManagerOfItsOwn() {
        val audible = AudibleClient.okHttp()
        assertFalse(audible.x509TrustManager?.javaClass?.name.orEmpty().contains("InsecureTls"))
        assertSame(defaultVerifier, audible.hostnameVerifier)
        assertTrue(audible.networkInterceptors.isEmpty())
    }

    @Test fun aKeyThatIsNotOneOfTheAccountsAddresses_countsForNothing_inApiProvider() {
        val server = selfSigned().apply { answers("1") }
        val store = FakeAccountStore()
        // Stored exception for this server, but the account's address is another one.
        store.acc.value = Account(
            "aaaaaaaaaaaaaaaa", "u1", "fabian", false, ServerAddresses(null, "https://abs.example.org/".toHttpUrl()), emptySet(), setOf(server.key()),
        )
        val api = ApiProvider(flowOf(), OkHttpClient.Builder().retryOnConnectionFailure(false).build(), store, CoroutineScope(Dispatchers.Unconfined))
        assertFails<SSLHandshakeException> { api.unauthenticatedClient().get(server) }
        assertEquals(0, server.requestCount)
    }

    @Test fun theWithdrawnMessage_namesNoServer() {
        assertFalse(InsecureTlsWithdrawnException().message.orEmpty().contains("127.0.0.1"))
    }

    @Test fun certificateFailures_areToldApartFromOtherFailures() {
        assertTrue(SSLHandshakeException("x").apply { initCause(java.security.cert.CertificateException("y")) }.isCertificateFailure())
        assertTrue(SSLPeerUnverifiedException("Hostname not verified").isCertificateFailure())
        assertFalse(ConnectException("refused").isCertificateFailure())
        assertFalse(IOException("closed").isCertificateFailure())
    }

    @Test fun keyOf_isTlsKeyAndStrictOnMissingParts() {
        assertEquals("abs.example.org:443", InsecureTlsTrust.keyOf("ABS.example.org", 443))
        assertEquals("::1:8443", InsecureTlsTrust.keyOf("[::1]", 8443))
        assertEquals(null, InsecureTlsTrust.keyOf(null, 443))
        assertEquals(null, InsecureTlsTrust.keyOf("abs.example.org", -1))
        assertEquals("abs.example.org:443", okhttp3.HttpUrl.Builder().scheme("https").host("abs.example.org").build().tlsKey())
    }

    /** The session a real handshake with [server] produces, read through a client that accepts it. */
    private fun sessionOf(server: MockWebServer): javax.net.ssl.SSLSession {
        var session: javax.net.ssl.SSLSession? = null
        val c = OkHttpClient.Builder()
            .acceptingInsecureTls { setOf(server.key()) }
            .addNetworkInterceptor { chain -> session = (chain.connection()!!.socket() as javax.net.ssl.SSLSocket).session; chain.proceed(chain.request()) }
            .build()
        c.get(server)
        return session!!
    }
}
