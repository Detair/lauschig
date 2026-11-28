package io.wolftown.lauschig.connection

import io.wolftown.lauschig.account.Account
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which servers the reachability probe asks without checking the certificate: always per account, never a plain union. */
class ProbeInsecureTlsTest {
    private fun account(id: String, public: String, local: String? = null, insecure: Set<String> = emptySet()) =
        Account(id.padEnd(16, '0'), "u$id", "name$id", false, ServerAddresses(local?.toHttpUrl(), public.toHttpUrl()), emptySet(), insecure)

    @Test fun theSignedInAccount_decidesForItsOwnServers() {
        val fabian = account("a", "https://abs.example.org", insecure = setOf("abs.example.org:443"))
        assertEquals(setOf("abs.example.org:443"), probeInsecureTls(fabian, emptyList()))
        // A saved profile on the same server with the exception does not switch it on for a signed-in account without it.
        val strict = fabian.copy(serverId = "b".padEnd(16, '0'), allowInsecureTls = emptySet())
        assertEquals(emptySet<String>(), probeInsecureTls(strict, listOf(fabian)))
    }

    @Test fun aServerOfSavedProfilesOnly_needsTheExceptionInEveryOneOfThem() {
        val withIt = account("a", "https://other.example", insecure = setOf("other.example:443"))
        val without = account("b", "https://other.example")
        assertEquals(setOf("other.example:443"), probeInsecureTls(null, listOf(withIt)))
        assertEquals(emptySet<String>(), probeInsecureTls(null, listOf(withIt, without)))
    }

    @Test fun aStoredKeyThatIsNotAnAddressOfTheAccount_countsForNothing() {
        val odd = account("a", "https://abs.example.org", insecure = setOf("elsewhere.example:443"))
        assertEquals(emptySet<String>(), probeInsecureTls(odd, emptyList()))
        assertEquals(emptySet<String>(), probeInsecureTls(null, listOf(odd)))
    }

    @Test fun eachServerOfTheSignedInAccount_counts_onlyAsStored() {
        val two = account("a", "https://abs.example.org", local = "https://nas.lan:13378", insecure = setOf("nas.lan:13378"))
        assertEquals(setOf("nas.lan:13378"), probeInsecureTls(two, emptyList()))
    }
}
