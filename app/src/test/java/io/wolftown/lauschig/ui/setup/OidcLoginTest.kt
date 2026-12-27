package io.wolftown.lauschig.ui.setup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.wolftown.lauschig.account.TokenCipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import io.wolftown.lauschig.account.tlsKey
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OidcLoginTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var store: DataStore<Preferences>
    private var now = 1_000_000L

    private val cipher = object : TokenCipher {
        override fun encrypt(plain: String) = "enc:$plain"
        override fun decrypt(encrypted: String) = encrypted.removePrefix("enc:")
    }

    private val loginJson = """{"user":{"id":"u1","username":"fabian","type":"user","accessToken":"acc","refreshToken":"ref"},"userDefaultLibraryId":"l1"}"""

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "oidc_pending.preferences_pb") }
    }

    @After fun tearDown() {
        server.shutdown()
        scope.cancel()
    }

    /**
     * Ends [store] and waits until it has let go of its file; a second DataStore on the file is refused before that. It does so
     * in a completion handler of the scope's job, after everything still running there. Handlers run in the order they were
     * added, so this one runs after it. A plain join could return between the end of the job and its handlers.
     */
    private suspend fun closeStore() {
        val released = CompletableDeferred<Unit>()
        scope.coroutineContext.job.invokeOnCompletion { released.complete(Unit) }
        scope.cancel()
        released.await()
    }

    private fun oidc() = OidcLogin(store, cipher, OkHttpClient(), nowMs = { now })
    private val base get() = server.url("/")

    private fun enqueueStart() = server.enqueue(
        MockResponse().setResponseCode(302).setHeader("Location", "https://idp.example/auth?x=1")
            .addHeader("Set-Cookie", "connect.sid=sess123; Path=/; HttpOnly")
            .addHeader("Set-Cookie", "auth_method=openid-mobile; Path=/"),
    )

    @Test fun start_returnsLocation_andKeepsCookies() = runBlocking {
        enqueueStart()
        val r = oidc().start(base)
        assertEquals(OidcStart.Launch("https://idp.example/auth?x=1"), r)

        val req = server.takeRequest()
        assertEquals("/auth/openid", req.requestUrl!!.encodedPath)
        val q = req.requestUrl!!
        assertEquals("code", q.queryParameter("response_type"))
        assertEquals("Lauschig", q.queryParameter("client_id"))
        assertEquals("lauschig://oauth", q.queryParameter("redirect_uri"))
        assertEquals("S256", q.queryParameter("code_challenge_method"))
        assertNotNull(q.queryParameter("state"))
        val prefs = store.data.first()
        val saved = prefs.asMap().entries.single { it.key.name == "cookies" }.value as String
        assertTrue(saved.startsWith("enc:"))
        assertTrue(saved.contains("connect.sid=sess123") && saved.contains("auth_method=openid-mobile"))
        val verifier = (prefs.asMap().entries.single { it.key.name == "verifier" }.value as String).removePrefix("enc:")
        assertEquals(64, verifier.length)
        assertEquals(OidcLogin.challenge(verifier), q.queryParameter("code_challenge"))
    }

    @Test fun start_serverUnderSubPath_keepsThePath() = runBlocking {
        enqueueStart()
        oidc().start(server.url("/audiobookshelf"))
        assertEquals("/audiobookshelf/auth/openid", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun start_400_isRedirectNotAllowed_and_networkError_isUnreachable() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("Invalid redirect_uri"))
        assertEquals(OidcStart.RedirectNotAllowed, oidc().start(base))
        server.enqueue(MockResponse().setResponseCode(200))
        assertEquals(OidcStart.Unreachable, oidc().start(base))
        val dead = base
        server.shutdown()
        assertEquals(OidcStart.Unreachable, oidc().start(dead))
        Unit
    }

    private suspend fun startAndState(o: OidcLogin): String {
        enqueueStart()
        o.start(base)
        return server.takeRequest().requestUrl!!.queryParameter("state")!!
    }

    /** A self-signed https server, addressed as 127.0.0.1 (only one route, so its own failure is the one reported). */
    private fun selfSignedServer(): MockWebServer {
        val held = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        return MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), tunnelProxy = false)
            start()
        }
    }

    @Test fun theCertificateException_ofTheAttempt_coversStartAndFinish_andNothingElse() = runBlocking {
        val tls = selfSignedServer()
        try {
            val tlsBase = tls.url("/").newBuilder().host("127.0.0.1").build()
            val o = oidc()
            // Without the exception: the server is not reached.
            assertEquals(OidcStart.Unreachable, o.start(tlsBase))
            assertEquals(0, tls.requestCount)
            // With it (saved in the attempt): start and finish both go through, also after the process came back.
            tls.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://idp.example/auth"))
            val flow = OidcFlowContext(public = tlsBase.toString(), insecureTls = setOf(tlsBase.tlsKey()))
            assertEquals(OidcStart.Launch("https://idp.example/auth"), o.start(tlsBase, flow))
            val state = tls.takeRequest().requestUrl!!.queryParameter("state")!!
            tls.enqueue(MockResponse().setBody(loginJson))
            val result = oidc().finish(OidcCallback("code", state, null))
            assertEquals("acc", result.response.user.accessToken)
            assertEquals(setOf(tlsBase.tlsKey()), result.flow.insecureTls)
        } finally {
            tls.shutdown()
        }
    }

    @Test fun finish_wrongState_rejected() = runBlocking {
        val o = oidc()
        val state = startAndState(o)
        try {
            o.finish(OidcCallback("code", "forged", null))
            fail("expected rejection")
        } catch (e: OidcException) {
            assertEquals(OidcException.Reason.STATE_MISMATCH, e.reason)
        }
        assertEquals("no request to the server", 1, server.requestCount)
        // the real callback still works afterwards
        server.enqueue(MockResponse().setBody(loginJson))
        assertEquals("acc", o.finish(OidcCallback("code", state, null)).response.user.accessToken)
    }

    @Test fun finish_sendsVerifierAndSessionCookie() = runBlocking {
        val o = oidc()
        val state = startAndState(o)
        val verifier = (store.data.first().asMap().entries.single { it.key.name == "verifier" }.value as String).removePrefix("enc:")
        server.enqueue(MockResponse().setBody(loginJson))
        val res = o.finish(OidcCallback("the-code", state, null))
        assertEquals("refresh", "ref", res.response.user.refreshToken)
        assertEquals(base, res.baseUrl)

        val req = server.takeRequest()
        assertEquals("/auth/openid/callback", req.requestUrl!!.encodedPath)
        assertEquals(state, req.requestUrl!!.queryParameter("state"))
        assertEquals("the-code", req.requestUrl!!.queryParameter("code"))
        assertEquals(verifier, req.requestUrl!!.queryParameter("code_verifier"))
        val cookie = req.getHeader("Cookie")!!
        assertTrue(cookie, cookie.contains("connect.sid=sess123") && cookie.contains("auth_method=openid-mobile"))
        assertTrue("pending cleared after success", store.data.first().asMap().isEmpty())
    }

    @Test fun finish_serverRejects_clearsPending_andThrows() = runBlocking {
        val o = oidc()
        val state = startAndState(o)
        server.enqueue(MockResponse().setResponseCode(400).setBody("No session"))
        try {
            o.finish(OidcCallback("c", state, null))
            fail()
        } catch (e: OidcException) {
            assertEquals(OidcException.Reason.REJECTED, e.reason)
        }
        assertTrue(store.data.first().asMap().isEmpty())
    }

    @Test fun finish_idpError_clearsPending() = runBlocking {
        val o = oidc()
        val state = startAndState(o)
        try { o.finish(OidcCallback(null, state, "access_denied")); fail() } catch (e: OidcException) {
            assertEquals(OidcException.Reason.REJECTED, e.reason)
        }
        assertTrue(store.data.first().asMap().isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test fun matchesPending_onlyForOurState() = runBlocking {
        val o = oidc()
        assertFalse(o.matchesPending(OidcCallback("c", "x", null)))
        val state = startAndState(o)
        assertTrue(o.matchesPending(OidcCallback("c", state, null)))
        assertFalse(o.matchesPending(OidcCallback("c", "forged", null)))
        assertFalse(o.matchesPending(OidcCallback("c", null, null)))
    }

    @Test fun start_locationNotHttp_isUnreachable_andRelativeIsResolved() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "javascript:alert(1)"))
        assertEquals(OidcStart.Unreachable, oidc().start(base))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/realms/x/auth"))
        assertEquals(OidcStart.Launch(base.resolve("/realms/x/auth").toString()), oidc().start(base))
    }

    @Test fun theModeOfThePendingAttempt_canBeAsked_beforeItIsFinished() = runBlocking {
        assertEquals("nothing pending", false, oidc().pendingAddsProfile())
        enqueueStart()
        oidc().start(base, OidcFlowContext(null, "https://abs.example.org/", addProfile = true))
        assertEquals(true, oidc().pendingAddsProfile())
        enqueueStart()
        oidc().start(base, OidcFlowContext(null, "https://abs.example.org/"))
        assertEquals(false, oidc().pendingAddsProfile())
    }

    @Test fun flowContext_theAddMode_survivesInPending() = runBlocking {
        enqueueStart()
        oidc().start(base, OidcFlowContext(null, "https://abs.example.org/", addProfile = true))
        val state = server.takeRequest().requestUrl!!.queryParameter("state")!!
        server.enqueue(MockResponse().setBody(loginJson))
        assertEquals(true, oidc().finish(OidcCallback("c", state, null)).flow.addProfile)
    }

    @Test fun flowContext_survivesInPending() = runBlocking {
        enqueueStart()
        val flow = OidcFlowContext("http://nas.lan:13378/", "https://abs.example.org/", true, "HomeNet", setOf("Old"))
        oidc().start(base, flow)
        val state = server.takeRequest().requestUrl!!.queryParameter("state")!!
        server.enqueue(MockResponse().setBody(loginJson))
        assertEquals(flow, oidc().finish(OidcCallback("c", state, null)).flow)
    }

    @Test fun finish_withoutPendingOrAfterTtl_isRejected() = runBlocking {
        try { oidc().finish(OidcCallback("c", "s", null)); fail() } catch (e: OidcException) { assertEquals(OidcException.Reason.NO_PENDING, e.reason) }
        val o = oidc()
        val state = startAndState(o)
        now += OidcLogin.TTL_MS + 1
        try { o.finish(OidcCallback("c", state, null)); fail() } catch (e: OidcException) { assertEquals(OidcException.Reason.NO_PENDING, e.reason) }
    }

    @Test fun pending_survivesRecreate() = runBlocking {
        val state = startAndState(oidc())
        // New instance, new DataStore on the same file = process restart while the Custom Tab was open.
        closeStore()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "oidc_pending.preferences_pb") }
        server.enqueue(MockResponse().setBody(loginJson))
        val res = oidc().finish(OidcCallback("c", state, null))
        assertEquals("acc", res.response.user.accessToken)
        assertTrue(server.takeRequest().getHeader("Cookie")!!.contains("connect.sid=sess123"))
    }

    /** Task 3.6: whose attempt it is survives with the attempt, also in a new process; a later plain attempt has no one. */
    @Test fun whoseForgottenPinItIs_isInTheAttempt() = runBlocking {
        assertEquals("nothing pending", null, oidc().pendingUnlock())
        enqueueStart()
        oidc().start(base, OidcFlowContext(null, "https://abs.example.org/", unlockServerId = "aaaaaaaaaaaaaaaa"))
        assertEquals("aaaaaaaaaaaaaaaa", oidc().pendingUnlock())
        assertEquals(false, oidc().pendingAddsProfile())
        enqueueStart()
        oidc().start(base, OidcFlowContext(null, "https://abs.example.org/"))
        assertEquals(null, oidc().pendingUnlock())
    }

    // --- Task 3, C1: a session the browser still has at the provider is no proof ---

    private fun redirectTo(location: String) = server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", location))

    private suspend fun opened(flow: OidcFlowContext) = (oidc().start(base, flow) as OidcStart.Launch).url

    @Test fun aFreshLogin_isAskedOfTheProvider_onTheUrlThatIsOpened() = runBlocking {
        redirectTo("https://idp.example/auth?x=1")
        val url = opened(OidcFlowContext(freshLogin = true)).toHttpUrl()
        assertEquals("login", url.queryParameter("prompt"))
        assertEquals("0", url.queryParameter("max_age"))
        assertEquals("the provider's own stay", "1", url.queryParameter("x"))
        assertEquals("idp.example", url.host)
    }

    /** A single account's sign-in stays exactly as it was. */
    @Test fun aPlainSignIn_opensTheUrlAsTheServerGaveIt() = runBlocking {
        redirectTo("https://idp.example/auth?x=1")
        assertEquals("https://idp.example/auth?x=1", opened(OidcFlowContext()))
    }

    /** What the callback will check is the provider's URL as the server made it: to the byte, whatever is added. */
    @Test fun aFreshLogin_leavesWhatTheCallbackChecksToTheByte() = runBlocking {
        val query = "client_id=abs&redirect_uri=lauschig%3A%2F%2Foauth&response_type=code&scope=openid%20profile&state=a%2Bb&code_challenge=x-y_z&code_challenge_method=S256"
        redirectTo("https://idp.example/application/o/authorize/?$query")
        val url = opened(OidcFlowContext(freshLogin = true))
        assertTrue(url, url.startsWith("https://idp.example/application/o/authorize/?$query"))
        assertEquals("$query&prompt=login&max_age=0", url.substringAfter('?'))
    }

    @Test fun aFreshLogin_replacesWhatTheServerAskedOfTheProvider() = runBlocking {
        redirectTo("https://idp.example/auth?prompt=none&max_age=3600&x=1")
        val url = opened(OidcFlowContext(freshLogin = true)).toHttpUrl()
        assertEquals(listOf("login"), url.queryParameterValues("prompt"))
        assertEquals(listOf("0"), url.queryParameterValues("max_age"))
        assertEquals("1", url.queryParameter("x"))
    }

    /** The added parameters are for the provider's page. The way back is the same: state, code and verifier, and nothing else. */
    @Test fun aFreshLogin_theCallbackIsTheSame() = runBlocking {
        redirectTo("https://idp.example/auth?x=1")
        opened(OidcFlowContext(null, "https://abs.example.org/", freshLogin = true))
        val first = server.takeRequest()
        val state = first.requestUrl!!.queryParameter("state")!!
        assertEquals("the server is not told", null, first.requestUrl!!.queryParameter("prompt"))
        server.enqueue(MockResponse().setBody(loginJson))
        val result = oidc().finish(OidcCallback("the-code", state, null))
        assertEquals("u1", result.response.user.id)
        val callback = server.takeRequest().requestUrl!!
        assertEquals(setOf("state", "code", "code_verifier"), callback.queryParameterNames)
        assertEquals(state, callback.queryParameter("state"))
        assertEquals("the-code", callback.queryParameter("code"))
    }

    /** A provider that answers with an error to the fresh login (OIDC: `login_required`): a failed attempt, nobody comes in. */
    @Test fun aRefusedFreshLogin_isARejection() = runBlocking {
        redirectTo("https://idp.example/auth?x=1")
        opened(OidcFlowContext(freshLogin = true))
        val state = server.takeRequest().requestUrl!!.queryParameter("state")!!
        try {
            oidc().finish(OidcCallback(null, state, "login_required"))
            org.junit.Assert.fail("nobody comes in")
        } catch (e: OidcException) {
            assertEquals(OidcException.Reason.REJECTED, e.reason)
        }
        assertEquals("only the start reached the server", 1, server.requestCount)
    }
}
