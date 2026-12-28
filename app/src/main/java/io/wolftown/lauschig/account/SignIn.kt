package io.wolftown.lauschig.account

import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.auth.LoginRequest
import io.wolftown.lauschig.absapi.auth.LoginResponse
import io.wolftown.lauschig.absapi.auth.StatusResponse
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.isCertificateFailure
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import retrofit2.HttpException
import java.io.IOException

/**
 * The rules of signing in at a server, the same for the form (phone and television), SSO and a phone's handover to a
 * television: which address is asked first, when refused credentials are final, which server gets the certificate exception,
 * how the account is built, and how a session nobody uses is ended. It holds no state and knows no screen; where the local
 * address may be used is [io.wolftown.lauschig.connection.LocalAddressRule]'s.
 */
class SignIn(private val client: LoginClient) {

    /** What `GET /status` said. */
    sealed interface Probe {
        class Found(val status: StatusResponse) : Probe

        /** An answer, but not Audiobookshelf's. */
        data object OtherAnswer : Probe

        /** The certificate was refused. */
        data object Certificate : Probe
        data object NoAnswer : Probe
    }

    enum class Reason { WRONG_LOGIN, CERTIFICATE, REDIRECT_TO_HTTPS, REDIRECT, TOO_MANY_TRIES, SERVER_ERROR, NOT_AUDIOBOOKSHELF, UNREACHABLE }

    sealed interface Result {
        /** [url]: the address that let the user in. */
        class SignedIn(val response: LoginResponse, val url: HttpUrl) : Result {
            override fun toString() = "SignedIn"
        }

        /** [answered]: the reason is an HTTP status, so a server was there. */
        data class Failed(val reason: Reason, val answered: Boolean) : Result
    }

    /**
     * `GET /status` at [url], strictly first. Only a refused certificate at an https address, with [acceptInsecure], asks
     * again with the exception for that one server.
     */
    suspend fun probe(url: HttpUrl, acceptInsecure: Boolean): Probe = try {
        client.status(url).probe()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        when {
            !url.isHttps || !e.isCertificateFailure() -> e.probe()
            !acceptInsecure -> Probe.Certificate
            else -> try {
                client.status(url, setOf(url.tlsKey())).probe()
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                e2.probe()
            }
        }
    }

    /** Any JSON object reads as a status; only Audiobookshelf's says a version or how to sign in. */
    private fun StatusResponse.probe(): Probe = if (serverVersion != null || authMethods.isNotEmpty()) Probe.Found(this) else Probe.OtherAnswer

    private fun Exception.probe(): Probe = if (this is IOException) Probe.NoAnswer else Probe.OtherAnswer

    /** A strict check, as without the exception, refuses the certificate of [url]. */
    suspend fun refusesCertificate(url: HttpUrl): Boolean = try {
        client.status(url)
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.isCertificateFailure()
    }

    /**
     * With the certificate exception switched on: the https addresses of [urls] that need it. Each is asked strictly first
     * (`GET /status` without it). One that passes stays checked, also in the sign-in itself. One whose certificate is refused
     * needs it. One that does not answer at all cannot be decided now; the person switched the exception on on purpose, so it
     * gets it. Nor can one that is not used here ([leftOut]): it is not asked at all, unless another address is the same
     * server, whose answer then counts.
     */
    suspend fun neededInsecureTls(urls: List<HttpUrl>, leftOut: HttpUrl?): Set<String> {
        // Removes it once: the other address may be the same one.
        val used = (if (leftOut == null) urls else urls - leftOut).filter { it.isHttps }
        val undecided = leftOut?.takeIf { it.isHttps }?.tlsKey()?.takeIf { key -> used.none { it.tlsKey() == key } }
        return used.filter { url ->
            try {
                client.status(url)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: HttpException) {
                false // the server answered over a strictly checked connection
            } catch (_: Exception) {
                true // the certificate was refused, or no answer
            }
        }.map { it.tlsKey() }.toSet() + setOfNotNull(undecided)
    }

    /** Where a sign-in goes first: a checked https address, then one with the certificate exception, then http. */
    fun inOrder(urls: List<HttpUrl>, insecure: Set<String>): List<HttpUrl> =
        urls.sortedBy { if (it.isProven(insecure)) 0 else if (it.isHttps) 1 else 2 }

    private fun HttpUrl.isProven(insecure: Set<String>) = isHttps && tlsKey() !in insecure

    /**
     * Refused credentials are final from a server that has proven itself, and at the last address; otherwise the next one has
     * its say. A 403 may also come from a proxy in front of the server.
     */
    private fun HttpException.isFinal(url: HttpUrl, urls: List<HttpUrl>, insecure: Set<String>) =
        url == urls.last() || (code() == 401 && url.isProven(insecure))

    /**
     * Name and password at [urls], in [inOrder]. [insecure]: the servers with the certificate exception; [exceptionOn]: the
     * person has it switched on, so a certificate refused all the same is no news to them.
     */
    suspend fun withPassword(urls: List<HttpUrl>, request: LoginRequest, insecure: Set<String> = emptySet(), exceptionOn: Boolean = false): Result =
        firstOf(urls, insecure, exceptionOn) { client.login(it, request, insecure) }

    /**
     * A session another device handed over: exchanged for one of this device. Never with the certificate exception: a handover
     * must not switch the check off.
     */
    suspend fun withHandedOver(urls: List<HttpUrl>, refreshToken: String): Result =
        firstOf(urls, insecure = emptySet(), exceptionOn = false) { client.refresh(it, refreshToken) }

    private suspend fun firstOf(urls: List<HttpUrl>, insecure: Set<String>, exceptionOn: Boolean, ask: suspend (HttpUrl) -> LoginResponse): Result {
        val ordered = inOrder(urls, insecure)
        var failure = Result.Failed(Reason.UNREACHABLE, answered = false)
        // The first thing a server said counts more than that another address did not answer.
        fun note(reason: Reason, answered: Boolean) {
            if (failure.reason == Reason.UNREACHABLE) failure = Result.Failed(reason, answered)
        }
        for (url in ordered) {
            try {
                return Result.SignedIn(ask(url), url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                val refused = e.code() == 401 || e.code() == 403
                if (refused && e.isFinal(url, ordered, insecure)) return Result.Failed(Reason.WRONG_LOGIN, answered = true)
                note(if (refused) Reason.WRONG_LOGIN else e.reason(url), answered = true)
            } catch (e: IOException) {
                // A refused certificate says so, unless another address answered.
                if (url.isHttps && !exceptionOn && e.isCertificateFailure()) note(Reason.CERTIFICATE, answered = false)
            } catch (_: Exception) {
                note(Reason.NOT_AUDIOBOOKSHELF, answered = false) // an answer that cannot be read
            }
        }
        return failure
    }

    /** An error status other than refused credentials, from the server at [url]. */
    private fun HttpException.reason(url: HttpUrl): Reason = when (code()) {
        // Not followed ([AbsLoginClient]), but worth saying where it leads.
        in 300..399 -> {
            val target = response()?.headers()?.get("Location")?.let(url::resolve)
            if (!url.isHttps && target?.isHttps == true) Reason.REDIRECT_TO_HTTPS else Reason.REDIRECT
        }
        429 -> Reason.TOO_MANY_TRIES
        in 500..599 -> Reason.SERVER_ERROR
        else -> Reason.NOT_AUDIOBOOKSHELF
    }

    /** The account of [user] at [addresses]. [insecure]: the servers that need the certificate exception ([neededInsecureTls]). */
    fun accountFor(addresses: ServerAddresses, user: AbsUser, insecure: Set<String>): Account = Account(
        serverId = Account.computeServerId(addresses, user.id),
        userId = user.id,
        username = user.username,
        isAdmin = user.type == "admin" || user.type == "root",
        addresses = addresses,
        allowCleartext = listOfNotNull(addresses.local, addresses.public).filter { !it.isHttps }.map { it.cleartextKey() }.toSet(),
        allowInsecureTls = insecure,
    )

    /**
     * Ends a session that was handed to another device and not taken. Audiobookshelf logs out only the session whose current
     * refresh token is sent, and whoever exchanged the handed-over token [handed] has rotated it. For 10 minutes after a
     * rotation the old token still yields the current one, without rotating again: so exchange it once more and log out with
     * what comes back. `/logout` answers 200 even when it deleted nothing, so each logout is checked by one more exchange of
     * the token just logged out: refused (401/403) means gone. A new token means the session still lives (someone rotated in
     * between): log that one out and check again, at most [END_ROUNDS] times. True only when a check said gone. If the first
     * exchange fails, a logout with [handed] still covers a token nobody exchanged, but nothing confirms it. The tokens seen
     * here are used for nothing else.
     */
    suspend fun endHandedOver(baseUrl: HttpUrl, handed: String, logout: suspend (refreshToken: String) -> Unit): Boolean {
        var current = when (val first = exchange(baseUrl, handed)) {
            is Exchange.Alive -> first.token
            else -> {
                logout(handed)
                return false
            }
        }
        repeat(END_ROUNDS) {
            logout(current)
            when (val check = exchange(baseUrl, current)) {
                Exchange.Gone -> return true
                is Exchange.Alive -> current = check.token
                Exchange.Unknown -> return false
            }
        }
        return false
    }

    private sealed interface Exchange {
        /** The server refused the token: its session no longer exists. */
        data object Gone : Exchange
        class Alive(val token: String) : Exchange {
            override fun toString() = "Alive"
        }
        /** No answer, or one that says nothing about the session. */
        data object Unknown : Exchange
    }

    private suspend fun exchange(baseUrl: HttpUrl, token: String): Exchange = try {
        client.refresh(baseUrl, token).user.refreshToken?.let { Exchange.Alive(it) } ?: Exchange.Unknown
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        if (e.code() == 401 || e.code() == 403) Exchange.Gone else Exchange.Unknown
    } catch (_: Exception) {
        Exchange.Unknown
    }

    private companion object {
        /** Logout-and-check rounds before the page says the session may be open. */
        const val END_ROUNDS = 3
    }
}
