package io.wolftown.lauschig.connection

import io.wolftown.lauschig.absapi.AbsClientFactory
import io.wolftown.lauschig.absapi.auth.AuthApi
import io.wolftown.lauschig.account.AccountStore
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
    /** Servers whose certificate is not checked: those of the signed-in and of every saved account, read at each handshake. */
    insecureTls: () -> Set<String> = { emptySet() },
) : ReachabilityProbe {
    // The probe also asks the servers of saved profiles (the logout of a removed one), so every account's exception counts here.
    @Inject constructor(store: AccountStore) : this({
        try {
            runBlocking { store.account.first()?.allowInsecureTls.orEmpty() + store.saved.first().flatMap { it.allowInsecureTls } }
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
