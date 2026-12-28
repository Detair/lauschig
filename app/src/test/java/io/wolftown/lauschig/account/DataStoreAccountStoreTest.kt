package io.wolftown.lauschig.account

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.wolftown.lauschig.connection.ServerAddresses
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreAccountStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cipher = object : TokenCipher {
        override fun encrypt(plain: String) = "enc:$plain"
        override fun decrypt(encrypted: String) = encrypted.removePrefix("enc:")
    }
    private val store by lazy { DataStoreAccountStore(PreferenceDataStoreFactory.create(scope = scope) { tmp.root.resolve("account.preferences_pb") }, cipher) }
    private val account = Account("aaaaaaaaaaaaaaaa", "u1", "fabian", false, ServerAddresses("http://10.0.0.2:13378".toHttpUrl(), null), emptySet())

    @After fun tearDown() = scope.cancel()

    @Test fun aRefreshThatLandsAfterTheSignOut_writesNoTokens() = runTest {
        store.save(account, "a1", "r1")
        store.clear()
        // A request that was in flight during the sign-out got a 401 and refreshed: nothing comes back.
        store.updateTokens(account.serverId, "a2", "r2")
        store.markNeedsReauth(account.serverId)
        assertNull(store.account.first())
        assertNull(store.credentials()?.accessToken)
        assertNull(store.credentials()?.refreshToken)
        assertEquals(false, store.needsReauth.first())
    }

    @Test fun theSignInHint_isThereForASavedAccount_andGoesWithItsTokens() = runTest {
        val other = account.copy(serverId = "bbbbbbbbbbbbbbbb", userId = "u2", username = "kind")
        store.save(other, "a2", "r2")
        store.add(account, "a1", "r1") // the other one is set aside
        assertEquals(emptySet<String>(), store.savedNeedingReauth.first())
        store.markNeedsReauth(other.serverId)
        assertEquals(setOf(other.serverId), store.savedNeedingReauth.first())
        assertEquals("the active one stays clear", false, store.needsReauth.first())
        store.updateTokens(other.serverId, "a3", "r3")
        assertEquals(emptySet<String>(), store.savedNeedingReauth.first())
    }

    @Test fun whileSignedIn_refreshAndReauthWork() = runTest {
        store.save(account, "a1", "r1")
        store.updateTokens(account.serverId, "a2", "r2")
        assertEquals("a2", store.credentials()?.accessToken)
        assertEquals("r2", store.credentials()?.refreshToken)
        store.markNeedsReauth(account.serverId)
        assertEquals(true, store.needsReauth.first())
        assertEquals(account, store.account.first())
    }

    @Test fun newAddresses_changeNothingElse_activeOrSaved() = runTest {
        val other = account.copy(serverId = "bbbbbbbbbbbbbbbb", userId = "u2", username = "kind")
        store.save(other, "a2", "r2")
        store.add(account, "a1", "r1") // the other one is set aside
        store.markNeedsReauth(account.serverId)
        val moved = ServerAddresses("http://10.0.0.9:13378".toHttpUrl(), "https://neu.example.org".toHttpUrl(), setOf("HomeNet"))
        for (a in listOf(account, other)) {
            assertEquals(true, store.updateAddresses(a.serverId, moved, setOf("http://10.0.0.9:13378"), setOf("neu.example.org:443")))
        }
        fun expected(a: Account) = a.copy(addresses = moved, allowCleartext = setOf("http://10.0.0.9:13378"), allowInsecureTls = setOf("neu.example.org:443"))
        assertEquals(expected(account), store.account.first())
        assertEquals(listOf(expected(other)), store.saved.first())
        assertEquals(Credentials(account.serverId, "a1", "r1"), store.credentials())
        assertEquals(Credentials(other.serverId, "a2", "r2"), store.savedCredentials(other.serverId))
        assertEquals("signing in again is still due", true, store.needsReauth.first())
    }

    @Test fun newAddresses_afterTheSignOut_bringNoAccountBack() = runTest {
        store.save(account, "a1", "r1")
        store.clear()
        assertEquals(false, store.updateAddresses(account.serverId, account.addresses, emptySet(), emptySet()))
        assertNull(store.account.first())
    }
}
