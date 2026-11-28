package io.wolftown.lauschig.net

import io.wolftown.lauschig.account.tlsKey
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Thrown instead of using a pooled connection whose certificate was only accepted through the exception, once that exception
 * no longer covers the server (switched off, or another account signed in). The connection is closed; the next request
 * makes a new one, which is checked again. The message names no server: it may end up in the diagnostic log.
 */
class InsecureTlsWithdrawnException : IOException("The certificate exception no longer applies to this connection")

/**
 * The certificate exception ("Zertifikatsfehler akzeptieren"): for exactly the servers `host:port` ([tlsKey]) that [allowed]
 * returns, a certificate the platform would refuse is accepted, and so is a certificate for another name. Everything else
 * (other hosts, other ports, redirect targets, third-party images) is checked by the platform as before.
 *
 * - [allowed] is asked at every handshake and before every request, never only when the client is built: an account switch
 *   or the exception switched off counts at once.
 * - Where the server of a handshake cannot be read from the handshake itself, the platform decides. In doubt, strict.
 * - A connection accepted only through the exception is remembered (server and certificate); should the exception no longer
 *   cover that server, the connection is closed before its next request ([InsecureTlsWithdrawnException]), and a resumed TLS
 *   session with that certificate is refused, so neither the connection pool nor session resumption keeps it alive.
 * - With [allowed] empty the client accepts the same certificates as a client without this function. It is not identical in
 *   every respect: OkHttp builds its certificate chain cleaner from the given trust manager, which on Android falls back to the
 *   basic cleaner (matters only for certificate pinning, which the app does not use), and the own socket factory makes the
 *   connections a pool entry of their own, so they are never shared or coalesced (HTTP/2) with connections of other clients.
 *
 * Call it once per builder. It sets the socket factory and the hostname verifier and adds one network interceptor.
 */
fun OkHttpClient.Builder.acceptingInsecureTls(allowed: () -> Set<String>): OkHttpClient.Builder {
    val trust = InsecureTlsTrust(allowed)
    return sslSocketFactory(trust.socketFactory, trust.trustManager)
        .hostnameVerifier(trust.hostnameVerifier)
        .addNetworkInterceptor(trust.withdrawnGuard)
}

/** True for a failure because the server's certificate (its chain or its name) was not accepted. */
fun Throwable.isCertificateFailure(): Boolean {
    var t: Throwable? = this
    var depth = 0
    while (t != null && depth < 10) {
        if (t is SSLPeerUnverifiedException || t is CertificateException) return true
        t = t.cause
        depth++
    }
    return false
}

/** The platform's own trust manager, as OkHttp itself uses it (system and user CAs, network security config). */
internal fun platformTrustManager(): X509TrustManager {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(null as KeyStore?)
    return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
}

/** The parts of one [acceptingInsecureTls]; internal for the tests. */
internal class InsecureTlsTrust(
    private val allowed: () -> Set<String>,
    /** The platform's trust manager; a seam for tests only. */
    private val platform: X509TrustManager = platformTrustManager(),
) {
    /** `host:port` + SHA-256 of the leaf certificate, for every server accepted only through the exception. */
    private val waived: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** For the tests: what is remembered right now. */
    internal val waivedEntries: Set<String> get() = waived.toSet()

    /** The current set; a failure to read it counts as an empty set (strict). */
    private fun allowedNow(): Set<String> = try {
        allowed()
    } catch (_: Exception) {
        emptySet()
    }

    val trustManager: X509ExtendedTrustManager = TrustManager()

    val socketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory!!

    val hostnameVerifier = HostnameVerifier { hostname, session ->
        val key = keyOf(hostname, session.peerPort)
        val leaf = session.leafOrNull()
        when {
            // A session resumed after the exception went: the certificate it was accepted with is refused (no trust check runs on resumption).
            key != null && leaf != null && key !in allowedNow() && waivedEntry(key, leaf) in waived -> {
                session.invalidate()
                false
            }
            defaultHostnameVerifier.verify(hostname, session) -> true
            key != null && leaf != null && key in allowedNow() -> {
                waived += waivedEntry(key, leaf)
                true
            }
            else -> false
        }
    }

    val withdrawnGuard = Interceptor { chain ->
        val connection = chain.connection()
        val url = chain.request().url
        if (url.isHttps && connection != null && waived.isNotEmpty()) {
            val key = url.tlsKey()
            // From the TLS session itself: OkHttp's Handshake lists no certificates for a chain the platform does not trust.
            val leaf = (connection.socket() as? SSLSocket)?.session?.leafOrNull()
            // A certificate that cannot be read counts as one accepted through the exception, if this server ever had one: in doubt, strict.
            val accepted = if (leaf != null) waivedEntry(key, leaf) in waived else waived.any { it.startsWith("$key|") }
            if (accepted && key !in allowedNow()) {
                try {
                    connection.socket().close()
                } catch (_: IOException) {
                }
                throw InsecureTlsWithdrawnException()
            }
        }
        chain.proceed(chain.request())
    }

    private fun waivedEntry(key: String, leaf: Certificate): String =
        key + "|" + MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) }

    /**
     * The platform decides; only a refusal for a server in [allowed] is turned into an acceptance, and remembered. A chain the
     * platform accepts in a full handshake is forgotten as waived: it has become valid (a user CA installed, the clock put
     * right), and must not stay refused after the exception goes.
     */
    private fun decide(chain: Array<out X509Certificate>, key: String?, platformCheck: () -> Unit) {
        try {
            platformCheck()
            if (key != null && chain.isNotEmpty()) waived -= waivedEntry(key, chain[0])
        } catch (e: CertificateException) {
            if (key == null || chain.isEmpty() || key !in allowedNow()) throw e
            waived += waivedEntry(key, chain[0])
        }
    }

    private inner class TrustManager : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket?) {
            val key = (socket as? SSLSocket)?.handshakeSession?.let { keyOf(it.peerHost, it.peerPort) }
            decide(chain, key) {
                if (platform is X509ExtendedTrustManager) platform.checkServerTrusted(chain, authType, socket)
                else platform.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine?) {
            val key = engine?.handshakeSession?.let { keyOf(it.peerHost, it.peerPort) }
            decide(chain, key) {
                if (platform is X509ExtendedTrustManager) platform.checkServerTrusted(chain, authType, engine)
                else platform.checkServerTrusted(chain, authType)
            }
        }

        /** Without a socket the server is unknown: always the platform. */
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) =
            platform.checkServerTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            platform.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket?) =
            if (platform is X509ExtendedTrustManager) platform.checkClientTrusted(chain, authType, socket) else platform.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine?) =
            if (platform is X509ExtendedTrustManager) platform.checkClientTrusted(chain, authType, engine) else platform.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = platform.acceptedIssuers
    }

    companion object {
        /** OkHttp's own hostname check, taken from a default client instead of its internal class. */
        private val defaultHostnameVerifier: HostnameVerifier by lazy { OkHttpClient.Builder().build().hostnameVerifier }

        /** `host:port` as [tlsKey] writes it; null when the handshake does not name the server. */
        fun keyOf(host: String?, port: Int): String? {
            val h = host?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT)
            if (h.isNullOrEmpty() || port !in 1..65535) return null
            return "$h:$port"
        }

        private fun SSLSession.leafOrNull(): Certificate? = try {
            peerCertificates.firstOrNull()
        } catch (_: SSLPeerUnverifiedException) {
            null
        }
    }
}
