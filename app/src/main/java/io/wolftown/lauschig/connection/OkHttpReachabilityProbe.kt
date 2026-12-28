package io.wolftown.lauschig.connection

import io.wolftown.lauschig.absapi.AbsClientFactory
import io.wolftown.lauschig.absapi.auth.AuthApi
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.effectiveInsecureTls
import io.wolftown.lauschig.account.tlsKey
import io.wolftown.lauschig.net.acceptingInsecureTls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.HttpException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * `GET ping`: 3 s to connect (an unreachable address fails fast), 8 s overall, so a link saturated by a running
 * download still counts as reachable. Any failure counts as unreachable.
 */
@Singleton
class OkHttpReachabilityProbe(
    /** Servers whose certificate is not checked, read at each handshake ([probeInsecureTls]). */
    insecureTls: () -> Set<String> = { emptySet() },
) : ReachabilityProbe {
    @Inject constructor(store: AccountStore) : this({
        try {
            runBlocking { probeInsecureTls(store.account.first(), store.saved.first()) }
        } catch (_: Exception) {
            emptySet()
        }
    })

    private val client = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .connectTimeout(3, TimeUnit.SECONDS)
        .acceptingInsecureTls(insecureTls)
        .build()

    override suspend fun isReachable(url: HttpUrl): Boolean = check(url).ok

    /** The failure as "<exception>: <message>" or "HTTP <code>"; the ping is unauthenticated, nothing secret in it. */
    override suspend fun check(url: HttpUrl): ProbeOutcome = try {
        if (AbsClientFactory.retrofit(url, client).create(AuthApi::class.java).ping().success) ProbeOutcome(true)
        else ProbeOutcome(false, "ping: success=false")
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        ProbeOutcome(false, "HTTP ${e.code()}")
    } catch (e: Exception) {
        ProbeOutcome(false, listOfNotNull(e.javaClass.simpleName, e.message?.take(MAX_ERROR)).joinToString(": "))
    }

    private companion object {
        const val MAX_ERROR = 200
    }
}

/**
 * The servers the probe asks without checking the certificate. The probe only gets a URL, not the account it belongs to, so a
 * key counts only for the accounts that have that server among their own addresses:
 * - a server of the signed-in account: as that account has it (its own decision, whatever a saved profile on the same server says);
 * - a server only saved profiles have (the logout of a removed one): only if every saved profile with that server has the
 *   exception for it. In doubt, strict.
 */
internal fun probeInsecureTls(active: Account?, saved: List<Account>): Set<String> {
    fun Account.ownKeys() = listOfNotNull(addresses.local, addresses.public).filter { it.isHttps }.map { it.tlsKey() }.toSet()
    val activeOwn = active?.ownKeys().orEmpty()
    val fromSaved = saved.flatMap { it.ownKeys() }.toSet()
        .filter { it !in activeOwn }
        .filter { key -> saved.filter { key in it.ownKeys() }.all { key in it.effectiveInsecureTls } }
    return active?.effectiveInsecureTls.orEmpty() + fromSaved
}
