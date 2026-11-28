package io.wolftown.lauschig.net

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.wolftown.lauschig.account.tlsKey
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The certificate exception on Android itself (Conscrypt), not only on the JVM: does the handshake name its server, and does
 * every rule of `InsecureTls.kt` hold there. Needs no server and no account: a MockWebServer with a self-signed certificate
 * runs in the test process. What Conscrypt reports (trust manager variant, peerHost, peerPort) goes to logcat under [TAG]
 * and into the assertion messages.
 */
@RunWith(AndroidJUnit4::class)
class InsecureTlsDeviceTest {
    private val servers = mutableListOf<MockWebServer>()

    @After fun tearDown() = servers.forEach { runCatching { it.shutdown() } }

    /** A started https server on [bind], self-signed for [names]. */
    private fun selfSigned(bind: String = "127.0.0.1", vararg names: String = arrayOf(bind)): MockWebServer {
        val held = HeldCertificate.Builder().apply { names.forEach { addSubjectAlternativeName(it) } }.build()
        return MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), tunnelProxy = false)
            start(InetAddress.getByName(bind), 0)
            servers += this
        }
    }

    /** The server's URL with [host] as written in a form (IPv6 in brackets, as HttpUrl takes it). */
    private fun MockWebServer.at(host: String, path: String = "/"): HttpUrl = url(path).newBuilder().host(host).build()

    private fun MockWebServer.answers(vararg bodies: String) = bodies.forEach { enqueue(MockResponse().setBody(it)) }

    private fun OkHttpClient.get(url: HttpUrl): String = newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }

    private fun client(allowed: () -> Set<String>) =
        OkHttpClient.Builder().acceptingInsecureTls(allowed).retryOnConnectionFailure(false).build()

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

    @Test fun a_theExceptionForHostAndPort_letsTheRequestThrough() {
        val server = selfSigned().apply { answers("ok") }
        val url = server.at("127.0.0.1")
        assertEquals("ok", client { setOf(url.tlsKey()) }.get(url))
    }

    @Test fun b_withoutTheException_theHandshakeFails() {
        val server = selfSigned().apply { answers("ok") }
        assertFails<SSLHandshakeException> { client { emptySet() }.get(server.at("127.0.0.1")) }
        assertEquals(0, server.requestCount)
    }

    @Test fun c_anExceptionForAnotherPort_doesNotCount() {
        val server = selfSigned().apply { answers("ok") }
        val url = server.at("127.0.0.1")
        assertFails<SSLHandshakeException> { client { setOf("127.0.0.1:${url.port + 1}") }.get(url) }
        assertFails<SSLHandshakeException> { client { setOf("localhost:${url.port}") }.get(url) }
        assertEquals(0, server.requestCount)
    }

    @Test fun d_aCertificateForAnotherName_isAcceptedWithTheException() {
        val server = selfSigned("127.0.0.1", "wrong.example").apply { answers("ok") }
        val url = server.at("127.0.0.1")
        assertEquals("ok", client { setOf(url.tlsKey()) }.get(url))
    }

    private fun withdrawn(bind: String, host: String) {
        val server = selfSigned(bind).apply { answers("1", "2", "3") }
        val url = server.at(host)
        val allowed = CopyOnWriteArraySet(setOf(url.tlsKey()))
        val c = client { allowed.toSet() }
        assertEquals("1", c.get(url))
        assertEquals("2", c.get(url))
        assertEquals("the second request reused the connection", 1, c.connectionPool.connectionCount())
        allowed.clear()
        assertFails<InsecureTlsWithdrawnException> { c.get(url) }
        // A new connection, which may try to resume the TLS session: refused at the certificate.
        val again = assertFails<IOException> { c.get(url) }
        assertTrue("refused at the certificate, got $again", again.isCertificateFailure())
        val third = assertFails<IOException> { c.get(url) }
        assertTrue("still refused, got $third", third.isCertificateFailure())
        assertEquals(2, server.requestCount)
    }

    @Test fun e_switchedOff_thePooledConnectionGoes_andANewOneIsRefused() = withdrawn("127.0.0.1", "127.0.0.1")

    @Test fun f_theSameOverIpv6Loopback() {
        val ipv6 = runCatching { selfSigned("::1").also { it.shutdown(); servers -= it } }.isSuccess
        assumeTrue("no ::1 on this device", ipv6)
        val server = selfSigned("::1").apply { answers("ok") }
        val url = server.at("::1")
        assertEquals("[::1]", url.toString().substringAfter("//").substringBefore(":${url.port}"))
        assertEquals("ok", client { setOf(url.tlsKey()) }.get(url))
        assertFails<SSLHandshakeException> { client { emptySet() }.get(server.at("::1")) }
        withdrawn("::1", "::1")
    }

    /** One call of the platform's trust manager as Conscrypt made it. */
    private data class Seen(val variant: String, val peerHost: String?, val peerPort: Int?)

    @Test fun g_whatConscryptReports() {
        val seen = CopyOnWriteArrayList<Seen>()
        val platform = platformTrustManager() as X509ExtendedTrustManager
        val recording = object : X509ExtendedTrustManager() {
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String, s: Socket?) {
                val session = (s as? SSLSocket)?.handshakeSession
                seen += Seen("socket(${s?.javaClass?.simpleName})", session?.peerHost, session?.peerPort)
                platform.checkServerTrusted(c, a, s)
            }
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String, e: SSLEngine?) {
                seen += Seen("engine(${e?.javaClass?.simpleName})", e?.handshakeSession?.peerHost, e?.handshakeSession?.peerPort)
                platform.checkServerTrusted(c, a, e)
            }
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String) {
                seen += Seen("plain", null, null)
                platform.checkServerTrusted(c, a)
            }
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String, s: Socket?) = platform.checkClientTrusted(c, a, s)
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String, e: SSLEngine?) = platform.checkClientTrusted(c, a, e)
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String) = platform.checkClientTrusted(c, a)
            override fun getAcceptedIssuers(): Array<X509Certificate> = platform.acceptedIssuers
        }
        val server = selfSigned().apply { answers("ok") }
        val url = server.at("127.0.0.1")
        val trust = InsecureTlsTrust({ setOf(url.tlsKey()) }, recording)
        val c = OkHttpClient.Builder()
            .sslSocketFactory(trust.socketFactory, trust.trustManager)
            .hostnameVerifier(trust.hostnameVerifier)
            .addNetworkInterceptor(trust.withdrawnGuard)
            .build()
        val answer = runCatching { c.get(url) }
        Log.i(TAG, "platform trust manager: ${platform.javaClass.name}; calls: $seen; url port ${url.port}; result: $answer")
        assertEquals("one trust check: $seen", 1, seen.size)
        val call = seen.single()
        assertTrue("Conscrypt calls a variant that names the server: $call", call.variant != "plain")
        assertEquals("peerHost: $call", "127.0.0.1", call.peerHost)
        assertEquals("peerPort: $call (url port ${url.port})", url.port, call.peerPort)
        assertEquals("ok", answer.getOrThrow())
    }

    private companion object {
        const val TAG = "InsecureTlsDeviceTest"
    }
}
