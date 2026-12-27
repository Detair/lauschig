package io.wolftown.lauschig.net

import io.wolftown.lauschig.absapi.AbsClientFactory
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.auth.AuthApi
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.effectiveInsecureTls
import io.wolftown.lauschig.account.tlsKey
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.connection.isAddressOf
import io.wolftown.lauschig.connection.isLocalAddressOf
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException

/**
 * On 401 refreshes the tokens once and retries the request.
 *
 * - Refresh rejected (401/403): [AccountStore.markNeedsReauth]; account and data stay untouched.
 * - Network error during refresh: nothing is flagged, the 401 just propagates.
 * - Concurrent 401s are serialized – per account, across its addresses ([lock]); later ones reuse the token the first one
 *   obtained.
 * - Only for the account the client was made for ([madeFor], see [AuthInterceptor]), while it is the signed-in one and
 *   [baseUrl] is one of its addresses: after a switch nothing is retried or refreshed (and nobody is flagged), and no
 *   refresh token goes to another account's server. A refresh that was already running stores its tokens with its own
 *   account ([AccountStore.updateTokens] by server id), wherever that account is by then.
 *
 * - At an address whose server cannot prove itself (http, or the certificate exception), an account that also has a public
 *   https address refreshes there first: that server's answer counts. If it cannot be reached, the refresh goes to [baseUrl].
 *   If [baseUrl] then still refuses the token the public server just issued, it is another server ([onRefused]).
 *
 * [refreshClient] must NOT contain this authenticator (avoids recursion). Redirects are never followed for the
 * refresh call: a 3xx would replay the refresh token (307/308 keep the body) to wherever the Location points.
 */
class TokenAuthenticator(
    private val store: AccountStore,
    private val refreshClient: OkHttpClient,
    private val baseUrl: HttpUrl,
    private val madeFor: String?,
    /**
     * Serialises refreshes; shared by all clients of one account (its local and its public address), so two 401s on
     * different addresses never refresh twice with the same refresh token.
     */
    private val lock: Any = Any(),
    /** [baseUrl] refuses a token that the account's public server has just issued. */
    private val onRefused: (HttpUrl) -> Unit = {},
    /** As in [AuthInterceptor]: where not, neither token goes to the local address. */
    private val localAllowed: suspend (ServerAddresses) -> Boolean = { true },
) : Authenticator {
    private val authApi = refreshApi(baseUrl)

    /** The last access token the public server issued for a request to [baseUrl]. */
    @Volatile private var issuedByPublic: String? = null

    private fun refreshApi(url: HttpUrl, change: OkHttpClient.Builder.() -> Unit = {}) = AbsClientFactory.retrofit(
        url,
        refreshClient.newBuilder().followRedirects(false).followSslRedirects(false).apply(change).build(),
    ).create(AuthApi::class.java)

    override fun authenticate(route: Route?, response: Response): Request? {
        if (madeFor == null) return null // no account's token went out
        if (!response.request.url.sameOrigin(baseUrl)) return null // never send the ABS token elsewhere
        val sentToken = response.request.header("Authorization")?.removePrefix("Bearer ")
        if (response.priorResponse != null) { // already retried once
            if (sentToken != null && sentToken == issuedByPublic) onRefused(baseUrl)
            return null
        }
        return synchronized(lock) { runBlocking { refreshAndRetry(response.request, sentToken) } }
    }

    private suspend fun refreshAndRetry(request: Request, sentToken: String?): Request? {
        val owner = madeFor ?: return null
        val now = store.credentials()
        val account = store.account.first()
        suspend fun leftOut() = account != null && baseUrl.isLocalAddressOf(account.addresses) && !localAllowed(account.addresses)
        // Another account (or none) since, or not its server: not ours to answer.
        if (now?.serverId != owner || account?.serverId != owner || !baseUrl.isAddressOf(account.addresses)) return null
        if (leftOut()) return null
        val current = now.accessToken
        if (current != null && current != sentToken) return request.withToken(current) // someone else refreshed
        val refresh = now.refreshToken
        if (refresh == null) {
            // Signed in but no usable refresh token (e.g. undecryptable after keystore loss): ask for re-login.
            store.markNeedsReauth(owner)
            return null
        }
        val public = account.publicToAskFirst()
        val fromPublic = public?.let { askPublic(it, refresh) }?.takeIf { it != Answer.None }
        // Asking the public server may have taken a while.
        if (fromPublic == null && public != null && leftOut()) return null
        val user = when (val answer = fromPublic ?: ask(authApi, refresh)) {
            Answer.None, Answer.Lost -> return null
            Answer.Refused -> {
                store.markNeedsReauth(owner)
                return null
            }
            is Answer.Tokens -> answer.user
        }
        val access = user.accessToken ?: return null
        issuedByPublic = access.takeIf { fromPublic != null }
        try {
            store.updateTokens(owner, access, user.refreshToken ?: refresh)
        } catch (_: Exception) {
            return null // storage failure: no crash, no reauth flag
        }
        // Switched while refreshing: the tokens went to their account (now set aside); its request is not sent again.
        if (store.account.first()?.serverId != owner) return null
        return if (leftOut()) null else request.withToken(access)
    }

    /** The account's public address, if its server proves itself (https with a checked certificate) and the one at [baseUrl] does not. */
    private fun Account.publicToAskFirst(): HttpUrl? {
        fun HttpUrl.isProven() = isHttps && tlsKey() !in effectiveInsecureTls
        return addresses.public?.takeIf { !baseUrl.isProven() && it.isProven() }
    }

    private sealed interface Answer {
        class Tokens(val user: AbsUser) : Answer {
            override fun toString() = "Tokens"
        }
        data object Refused : Answer

        /** No answer, or one that says nothing about the token. */
        data object None : Answer

        /** The server may have exchanged the token, but its answer did not arrive: the token is not tried elsewhere right away. */
        data object Lost : Answer
    }

    private suspend fun askPublic(url: HttpUrl, refresh: String): Answer {
        var sent = false
        val api = refreshApi(url) {
            connectTimeout(PUBLIC_CONNECT_MS, TimeUnit.MILLISECONDS)
            eventListener(object : EventListener() {
                override fun requestHeadersStart(call: Call) { sent = true }
                // An error came from something in between, or says that nothing was exchanged.
                override fun responseHeadersEnd(call: Call, response: Response) { sent = response.isSuccessful }
            })
        }
        val answer = ask(api, refresh, refusals = setOf(401))
        return if (answer == Answer.Lost && !sent) Answer.None else answer
    }

    /** [refusals]: at the public address a 403 may come from a proxy in front of the server. */
    private suspend fun ask(api: AuthApi, refresh: String, refusals: Set<Int> = setOf(401, 403)): Answer = try {
        Answer.Tokens(api.refresh(refresh).user)
    } catch (e: HttpException) {
        if (e.code() in refusals) Answer.Refused else Answer.None
    } catch (_: IOException) {
        Answer.Lost
    } catch (_: Exception) {
        Answer.None
    }

    private companion object {
        /** At home the public address may lead nowhere; the request waits this long for a connection. */
        const val PUBLIC_CONNECT_MS = 5_000L
    }

    private fun Request.withToken(token: String) =
        newBuilder().header("Authorization", "Bearer $token").build()
}

/** True when scheme, host and port match, i.e. the request goes to the same server origin. */
internal fun HttpUrl.sameOrigin(other: HttpUrl) =
    scheme == other.scheme && host == other.host && port == other.port
