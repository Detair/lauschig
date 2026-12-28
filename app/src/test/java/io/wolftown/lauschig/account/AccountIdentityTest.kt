package io.wolftown.lauschig.account

import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.FakeAccountStore
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountIdentityTest {
    private val store = FakeAccountStore()
    private var kept = emptyList<KeptAccount>()
    private val identity = AccountIdentity(store) { kept }

    private fun at(local: String? = null, public: String? = null, user: String = "u1"): Account {
        val a = ServerAddresses(local?.toHttpUrl(), public?.toHttpUrl())
        return Account(Account.computeServerId(a, user), user, "fabian", false, a, emptySet())
    }

    private fun Account.moved(to: Account) = copy(addresses = to.addresses)
    private fun aside(a: Account) = FakeAccountStore.Aside(a, "a", "r", false)
    private fun of(next: Account, activesForm: Boolean = false, at: String? = null, confirmed: Boolean = false) =
        runBlocking { identity.of(next, activesForm, at?.toHttpUrl() ?: (next.addresses.local ?: next.addresses.public)!!) { confirmed } }

    private val old = at(public = "https://alt.example.org")
    private val new = at(public = "https://neu.example.org")

    @Test fun nobodyHere_isANewAccount() = assertEquals(new.serverId, of(new))

    @Test fun movedAccount_isFoundAtItsNewAddress_activeAndSaved() {
        store.acc.value = old.moved(new)
        assertEquals(old.serverId, of(new))
        store.acc.value = at(public = "https://alt.example.org", user = "u2")
        store.aside.value = listOf(aside(old.moved(new)))
        assertEquals(old.serverId, of(new))
    }

    @Test fun movedAccount_isFoundAtItsOldAddress() {
        store.acc.value = old.moved(new)
        assertEquals(old.serverId, of(old, confirmed = true))
        assertNull("its own server did not say so", of(old))
    }

    /** A server of one's own that claims to know this user must not open a protected profile: naming its address is no proof. */
    @Test fun aSignInAtAnotherAddress_opensNoProfile_unlessItsServerConfirms() {
        store.aside.value = listOf(aside(old))
        val forged = at(local = "http://evil.lan", public = "https://alt.example.org")
        assertNull(of(forged, at = "http://evil.lan"))
        assertNull("nor on the form of someone else", of(forged, activesForm = true, at = "http://evil.lan"))
        assertEquals(old.serverId, of(forged, at = "http://evil.lan", confirmed = true))
        assertEquals(old.serverId, of(forged, at = "https://alt.example.org"))
    }

    /** Set up at home first, the public address comes with a later sign-in. */
    @Test fun oneSharedAddress_isTheSameAccount() {
        val home = at(local = "http://nas.lan")
        store.acc.value = home
        assertEquals(home.serverId, of(at(local = "http://nas.lan", public = "https://neu.example.org")))
    }

    /** The certificate exception of the new sign-in must not stand in for the check the profile insists on. */
    @Test fun anUncheckedCertificate_isNoProof_forAProfileThatChecksIt() {
        val exception = setOf("https://alt.example.org".toHttpUrl().tlsKey())
        val lax = old.copy(allowInsecureTls = exception)
        store.aside.value = listOf(aside(old))
        assertNull(of(lax))
        assertEquals(old.serverId, of(lax, confirmed = true))
        store.aside.value = listOf(aside(lax))
        assertEquals("the profile has the exception itself", old.serverId, of(lax))
    }

    @Test fun anotherUser_isNeverTheSame() {
        store.acc.value = old
        val other = at(public = "https://alt.example.org", user = "u2")
        assertEquals(other.serverId, of(other, activesForm = true))
    }

    @Test fun anotherAddress_isTheSameOnlyOnTheAccountsOwnForm() {
        store.acc.value = old
        assertEquals(old.serverId, of(new, activesForm = true))
        assertEquals(new.serverId, of(new, activesForm = false))
    }

    /** Two entries of one server from before: each sign-in still leads to its own. */
    @Test fun severalMatches_theExactIdWins() {
        val home = at(local = "http://nas.lan")
        val both = at(local = "http://nas.lan", public = "https://alt.example.org")
        store.acc.value = home
        store.aside.value = listOf(aside(both))
        assertEquals(both.serverId, of(both))
    }

    @Test fun kept_isFoundByItsLastAddress_theNewestFirst() {
        fun entry(a: Account) = KeptAccount(a.serverId, "fabian", "h", userId = "u1", addressIds = a.addressIds)
        kept = listOf(entry(new), entry(old.moved(new)))
        assertEquals("signed out last, so its data is the newest", old.serverId, of(new))
        kept = listOf(KeptAccount(old.serverId, "fabian", "h"))
        assertEquals("an entry from before the address ids", old.serverId, of(old))
        assertEquals(new.serverId, of(new))
    }

    @Test fun taken_onlyByAnotherAccountOfTheSameUser() = runBlocking {
        store.acc.value = old
        store.aside.value = listOf(aside(new), aside(at(public = "https://drei.example.org", user = "u2")))
        assertTrue(identity.taken(old.moved(new)))
        assertFalse(identity.taken(old))
        assertFalse(identity.taken(old.moved(at(public = "https://drei.example.org"))))
    }

    @Test fun addressIds_areTheServerIdsOfEachAddress() {
        val both = at(local = "http://nas.lan/", public = "https://alt.example.org")
        assertEquals(setOf(old.serverId, at(local = "http://nas.lan").serverId), both.addressIds)
        assertNotEquals(old.serverId, new.serverId)
    }
}
