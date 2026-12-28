package io.wolftown.lauschig.account

import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.auth.LoginRequest
import io.wolftown.lauschig.absapi.auth.LoginResponse
import io.wolftown.lauschig.absapi.auth.StatusResponse
import io.wolftown.lauschig.account.AddressChange.Present
import io.wolftown.lauschig.account.AddressChange.Reason
import io.wolftown.lauschig.account.AddressChange.Result
import io.wolftown.lauschig.connection.LocalAddressRule
import io.wolftown.lauschig.connection.NetworkInfo
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.FakeAccountStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

class AddressChangeTest {
    /** A server: which access and refresh token it accepts, and whose they are. */
    private class Server(val access: MutableSet<String>, val refresh: MutableSet<String> = mutableSetOf(), val user: String = "u1", val badCertificate: Boolean = false)

    private class Net(var ssid: String?) : NetworkInfo {
        override val isConnected: Flow<Boolean> = flowOf(true)
        override suspend fun currentSsid() = ssid
    }

    private val servers = mutableMapOf<HttpUrl, Server>()
    private val sent = mutableListOf<String>()

    private val client = object : LoginClient {
        private fun at(url: HttpUrl, insecure: Set<String>): Server {
            val s = servers[url] ?: throw IOException("no answer")
            if (s.badCertificate && url.tlsKey() !in insecure) throw SSLHandshakeException("bad").apply { initCause(CertificateException("self-signed")) }
            return s
        }
        private fun refused() = HttpException(Response.error<Any>(401, "".toResponseBody(null)))
        override suspend fun login(baseUrl: HttpUrl, request: LoginRequest, insecureTls: Set<String>): LoginResponse = error("nobody signs in")
        override suspend fun status(baseUrl: HttpUrl, insecureTls: Set<String>): StatusResponse {
            at(baseUrl, insecureTls)
            return StatusResponse("2.37.1", listOf("local"))
        }
        override suspend fun refresh(baseUrl: HttpUrl, refreshToken: String, insecureTls: Set<String>): LoginResponse {
            sent += "refresh ${baseUrl.host}"
            val s = at(baseUrl, insecureTls)
            if (!s.refresh.remove(refreshToken)) throw refused()
            s.access += "a1"
            s.refresh += "r1"
            return LoginResponse(AbsUser(s.user, "fabian", "user", "a1", "r1"))
        }
        override suspend fun me(baseUrl: HttpUrl, accessToken: String, insecureTls: Set<String>): AbsUser {
            sent += "me ${baseUrl.host}"
            val s = at(baseUrl, insecureTls)
            if (accessToken !in s.access) throw refused()
            return AbsUser(s.user, "fabian", "user")
        }
    }

    private val store = FakeAccountStore()
    private val net = Net("HomeNet")
    private var freshen: suspend (String) -> Present = { Present.SILENT }
    private val change = AddressChange(store, client, LocalAddressRule(net)) { freshen(it) }

    private val oldLocal = "http://192.168.1.5:13378/".toHttpUrl()
    private val newLocal = "http://192.168.1.77:13378/".toHttpUrl()
    private val oldPublic = "https://alt.example.org/".toHttpUrl()
    private val newPublic = "https://neu.example.org/".toHttpUrl()
    private val before = ServerAddresses(oldLocal, oldPublic, setOf("HomeNet")).let {
        Account(Account.computeServerId(it, "u1"), "u1", "fabian", true, it, setOf(oldLocal.cleartextKey()))
    }

    @Before fun signedIn() {
        store.acc.value = before
        store.access = "a0"
        store.refresh = "r0"
    }

    private fun mine() = Server(mutableSetOf("a0"), mutableSetOf("r0"))
    private fun change(local: HttpUrl?, public: HttpUrl?, ssids: Set<String> = setOf("HomeNet"), insecure: Boolean = false, unchecked: Set<HttpUrl> = emptySet()) =
        runBlocking { change.change(ServerAddresses(local, public, if (local == null) emptySet() else ssids), insecure, unchecked) }

    private fun assertUnchanged() {
        assertEquals(before, store.acc.value)
        assertEquals("a0" to "r0", store.access to store.refresh)
    }

    @Test fun serverAtTheNewAddress_isStored_theAccountStaysTheSame() {
        servers[newLocal] = mine()
        servers[newPublic] = mine()
        assertEquals(Result.Saved, change(newLocal, newPublic))
        assertEquals(
            before.copy(addresses = ServerAddresses(newLocal, newPublic, setOf("HomeNet")), allowCleartext = setOf(newLocal.cleartextKey())),
            store.acc.value,
        )
        assertEquals("a0" to "r0", store.access to store.refresh)
    }

    @Test fun nothingNew_needsNoNetwork() {
        assertEquals(Result.Saved, change(oldLocal, null, setOf("Gast")))
        assertEquals(ServerAddresses(oldLocal, null, setOf("Gast")), store.acc.value!!.addresses)
        assertTrue(sent.isEmpty())
    }

    @Test fun noAnswerAnywhere_changesNothing() {
        assertEquals(Result.Failed(Reason.UNREACHABLE), change(null, newPublic))
        assertUnchanged()
    }

    @Test fun anotherUsersServer_changesNothing() {
        servers[newPublic] = Server(mutableSetOf("a0"), user = "u2")
        assertEquals(Result.Failed(Reason.OTHER_SERVER), change(oldLocal, newPublic))
        assertUnchanged()
    }

    /** The present server has just accepted the session, the new one does not: the refresh token never goes there. */
    @Test fun anotherServer_neverGetsTheRefreshToken() {
        freshen = { Present.ACCEPTS }
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf())
        assertEquals(Result.Failed(Reason.OTHER_SERVER), change(oldLocal, newPublic))
        assertEquals(listOf("me neu.example.org"), sent)
        assertUnchanged()
    }

    /** The present server answers and refuses: the session has run out, and no other address gets the refresh token. */
    @Test fun sessionRunOutAtThePresentServer_neverSendsTheRefreshToken() {
        freshen = { Present.REFUSES }
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf("r0"))
        assertEquals(Result.Failed(Reason.SESSION_REFUSED), change(oldLocal, newPublic))
        assertEquals(listOf("me neu.example.org"), sent)
        assertUnchanged()
    }

    @Test fun accessTokenRunOut_isRenewedAtThePresentServer() {
        servers[newPublic] = Server(mutableSetOf("a9"))
        freshen = { store.updateTokens(it, "a9", "r9"); Present.ACCEPTS }
        assertEquals(Result.Saved, change(oldLocal, newPublic))
        assertEquals("a9" to "r9", store.access to store.refresh)
        assertTrue(sent.none { it.startsWith("refresh") })
    }

    /** The usual case of a move: the old address is gone and the access token has run out. */
    @Test fun accessTokenRunOut_andTheOldAddressGone_isRenewedAtTheNewOne() {
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf("r0"))
        store.reauth.value = true
        assertEquals(Result.Saved, change(null, newPublic))
        assertEquals("a1" to "r1", store.access to store.refresh)
        assertEquals(before.serverId, store.acc.value!!.serverId)
        assertTrue(!store.reauth.value)
    }

    /** The server counts only the new refresh token from then on: it is kept even if the change itself fails. */
    @Test fun renewedTokens_areKept_whenTheOtherAddressFails() {
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf("r0"))
        servers[newLocal] = Server(mutableSetOf(), user = "u2")
        assertEquals(Result.Failed(Reason.OTHER_SERVER), change(newLocal, newPublic))
        assertEquals(before, store.acc.value)
        assertEquals("a1" to "r1", store.access to store.refresh)
    }

    @Test fun sessionRunOut_saysSo() {
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf())
        assertEquals(Result.Failed(Reason.SESSION_REFUSED), change(oldLocal, newPublic))
        assertUnchanged()
    }

    @Test fun oneSilentAddress_isAsked_andSavedOnlyOnTheUsersWord() {
        servers[newLocal] = mine()
        assertEquals(Result.Unchecked(listOf(newPublic)), change(newLocal, newPublic))
        assertUnchanged()
        assertEquals(Result.Saved, change(newLocal, newPublic, unchecked = setOf(newPublic)))
        assertEquals(newPublic, store.acc.value!!.addresses.public)
    }

    @Test fun silentAddress_withoutTheAccountsServerAnywhere_isNotSavedEvenThen() {
        assertEquals(Result.Failed(Reason.UNREACHABLE), change(oldLocal, newPublic, unchecked = setOf(newPublic)))
        assertUnchanged()
    }

    /** Away from home the new local address is not asked: whatever has it here is not the user's server. */
    @Test fun localAddress_awayFromHome_isNotAsked() {
        net.ssid = "Cafe"
        servers[newLocal] = mine()
        servers[oldPublic] = mine()
        assertEquals(Result.Unchecked(listOf(newLocal)), change(newLocal, oldPublic))
        assertEquals(listOf("me alt.example.org"), sent)
    }

    @Test fun certificate_needsTheException_andOnlyThatServerGetsIt() {
        servers[newPublic] = Server(mutableSetOf("a0"), badCertificate = true)
        assertEquals(Result.Failed(Reason.CERTIFICATE), change(oldLocal, newPublic))
        assertUnchanged()
        assertEquals(Result.Saved, change(oldLocal, newPublic, insecure = true))
        assertEquals(setOf(newPublic.tlsKey()), store.acc.value!!.allowInsecureTls)
    }

    /** Without the exception an address it was needed for is a new one: it has to pass now. */
    @Test fun certificateExceptionSwitchedOff_isChecked() {
        store.acc.value = before.copy(allowInsecureTls = setOf(oldPublic.tlsKey()))
        servers[oldPublic] = Server(mutableSetOf("a0"), badCertificate = true)
        assertEquals(Result.Failed(Reason.CERTIFICATE), change(oldLocal, oldPublic))
        servers[oldPublic] = mine()
        assertEquals(Result.Saved, change(oldLocal, oldPublic))
        assertTrue(store.acc.value!!.allowInsecureTls.isEmpty())
    }

    @Test fun addressOfAnotherProfileOfThisUser_isRefused() {
        val other = ServerAddresses(null, newPublic).let { Account(Account.computeServerId(it, "u1"), "u1", "fabian", true, it, emptySet()) }
        store.aside.value = listOf(FakeAccountStore.Aside(other, "x", "y", false))
        assertEquals(Result.Failed(Reason.TAKEN), change(oldLocal, newPublic))
        assertTrue(sent.isEmpty())
        assertUnchanged()
    }

    @Test fun signedOutMeanwhile_bringsNoAccountBack() {
        servers[newPublic] = Server(mutableSetOf(), mutableSetOf("r0"))
        freshen = { store.clear(); Present.SILENT }
        assertEquals(Result.Failed(Reason.SESSION_REFUSED), change(oldLocal, newPublic))
        assertNull(store.acc.value)
    }

    @Test fun storageFailure_saysSo() {
        servers[newPublic] = mine()
        store.failUpdate = true
        assertEquals(Result.Failed(Reason.NOT_SAVED), change(oldLocal, newPublic))
        assertUnchanged()
    }
}
