package io.wolftown.lauschig.account

import io.wolftown.lauschig.connection.LocalAddressRule
import io.wolftown.lauschig.connection.LocalAddressUse
import io.wolftown.lauschig.connection.ServerAddresses
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import retrofit2.HttpException
import java.io.IOException

/**
 * New addresses for the active account, whose server has moved or got another one. The account keeps its server id
 * ([AccountIdentity]), so downloads, listening positions, changes not uploaded yet and settings stay where they are. Nothing
 * is stored before the server at the new address has shown that it knows this account: it accepts the account's session and
 * names the same user. A refusal changes nothing.
 */
class AddressChange(
    private val accounts: AccountStore,
    private val client: LoginClient,
    private val rule: LocalAddressRule,
    /** Uses the session at the account's present server; if it is accepted, the access token in the store is a valid one. */
    private val freshen: suspend (serverId: String) -> Present = { Present.SILENT },
) {
    private val signIn = SignIn(client)
    private val identity = AccountIdentity(accounts)

    /** What the account's present server says about the session. */
    enum class Present {
        ACCEPTS, REFUSES,

        /** No answer, or none from Audiobookshelf: the server may have moved. */
        SILENT,
    }

    sealed interface Result {
        data object Saved : Result

        /** The account's server answers, but not at [urls]: no answer there, or not used in this network. Nothing is stored. */
        data class Unchecked(val urls: List<HttpUrl>) : Result
        data class Failed(val reason: Reason) : Result
    }

    enum class Reason {
        UNREACHABLE, CERTIFICATE, NOT_AUDIOBOOKSHELF,

        /** An Audiobookshelf server, but not this account's. */
        OTHER_SERVER,

        /** The session is not accepted there and could not be used elsewhere: it has run out, or it is another server. */
        SESSION_REFUSED,

        /** Another profile of this device is this user at one of the addresses. */
        TAKEN,

        /** The account is no longer signed in, or it could not be stored. */
        NOT_SAVED,
    }

    /**
     * Checks [addresses] and stores them for the active account. An address it already has is not asked again; without a new one
     * (an address removed, another Wi-Fi) no network is needed. [acceptInsecure]: "Zertifikatsfehler akzeptieren";
     * [unchecked]: addresses the person wants although they could not be checked ([Result.Unchecked]).
     */
    suspend fun change(addresses: ServerAddresses, acceptInsecure: Boolean, unchecked: Set<HttpUrl> = emptySet()): Result {
        val account = accounts.account.first() ?: return Result.Failed(Reason.NOT_SAVED)
        val all = listOfNotNull(addresses.local, addresses.public).distinct()
        if (all.isEmpty()) return Result.Failed(Reason.NOT_SAVED)
        if (identity.taken(account.copy(addresses = addresses))) return Result.Failed(Reason.TAKEN)

        val here = addresses.local?.takeIf { rule.use(addresses) == LocalAddressUse.USED }
        val known = setOfNotNull(account.addresses.local, account.addresses.public)
        val insecure = if (acceptInsecure) insecureTls(account, all, known, leftOut = addresses.local.takeIf { here == null }) else emptySet()
        // Also one that is now checked differently than before.
        val new = all.filter { it !in known || (it.isHttps && (it.tlsKey() in insecure) != (it.tlsKey() in account.effectiveInsecureTls)) }
        val usable = all.filter { it == here || it == addresses.public }

        val session = Session(account)
        val silent = new.filter { it !in usable }.toMutableList()
        for (url in signIn.inOrder(new.filter { it in usable }, insecure)) {
            when (val answer = session.ask(url, insecure)) {
                null -> Unit
                Reason.UNREACHABLE -> silent += url
                else -> return Result.Failed(answer)
            }
        }
        if (silent.isNotEmpty()) {
            val confirmed = silent.size < new.size || signIn.inOrder(usable - new.toSet(), insecure).any { session.ask(it, insecure) == null }
            if (!confirmed) return Result.Failed(Reason.UNREACHABLE)
            if (!unchecked.containsAll(silent)) return Result.Unchecked(silent)
        }
        return if (store(account, addresses, all, insecure)) Result.Saved else Result.Failed(Reason.NOT_SAVED)
    }

    /** As in a sign-in ([SignIn.neededInsecureTls]), but what the account already has stays without asking again. */
    private suspend fun insecureTls(account: Account, all: List<HttpUrl>, known: Set<HttpUrl>, leftOut: HttpUrl?): Set<String> {
        val before = account.effectiveInsecureTls
        // Switched on just now: every address may need it.
        val ask = if (before.isEmpty()) all else all.filter { it !in known }
        val stays = (all - ask.toSet()).filter { it.isHttps && it.tlsKey() in before }.map { it.tlsKey() }
        return stays.toSet() + signIn.neededInsecureTls(ask, leftOut.takeIf { it in ask })
    }

    private suspend fun store(account: Account, addresses: ServerAddresses, all: List<HttpUrl>, insecure: Set<String>): Boolean = withContext(NonCancellable) {
        try {
            accounts.updateAddresses(account.serverId, addresses, all.filter { !it.isHttps }.map { it.cleartextKey() }.toSet(), insecure)
        } catch (_: Exception) {
            false
        }
    }

    /** The account's session during one change. */
    private inner class Session(private val account: Account) {
        /** Null: not asked yet. */
        private var present: Present? = null

        /** Null: the account's server is at [url]. */
        suspend fun ask(url: HttpUrl, insecure: Set<String>): Reason? {
            val exception = setOf(url.tlsKey()).filter { url.isHttps && it in insecure }.toSet()
            // Without credentials first: they go to nothing that is not an Audiobookshelf server.
            when (signIn.probe(url, acceptInsecure = exception.isNotEmpty())) {
                is SignIn.Probe.Found -> Unit
                SignIn.Probe.OtherAnswer -> return Reason.NOT_AUDIOBOOKSHELF
                SignIn.Probe.Certificate -> return Reason.CERTIFICATE
                SignIn.Probe.NoAnswer -> return Reason.UNREACHABLE
            }
            return try {
                val sent = token() ?: return Reason.SESSION_REFUSED
                user(url, sent, exception)?.let { return verdict(it) }
                // Refused. An access token lives for an hour, so it may only have run out: the present server renews it.
                val said = present ?: freshen(account.serverId).also { present = it }
                val now = token() ?: return Reason.SESSION_REFUSED
                if (now != sent) user(url, now, exception)?.let { return verdict(it) }
                // The refresh token goes to the new address only when nothing answers at the present one.
                when (said) {
                    Present.ACCEPTS -> Reason.OTHER_SERVER // the account's server accepts what this one refuses
                    Present.REFUSES -> Reason.SESSION_REFUSED // run out everywhere
                    Present.SILENT -> renewAt(url, exception)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                Reason.UNREACHABLE
            } catch (_: Exception) {
                Reason.NOT_AUDIOBOOKSHELF
            }
        }

        private fun verdict(userId: String): Reason? = if (userId == account.userId) null else Reason.OTHER_SERVER

        private suspend fun token(): String? = accounts.credentials()?.takeIf { it.serverId == account.serverId }?.accessToken

        /** Whose session [token] is at [url]; null: refused. */
        private suspend fun user(url: HttpUrl, token: String, exception: Set<String>): String? = try {
            client.me(url, token, exception).id
        } catch (e: HttpException) {
            if (e.code() == 401) null else throw e
        }

        /** The old address no longer answers: the session is renewed at the new one, and the new tokens are stored at once. */
        private suspend fun renewAt(url: HttpUrl, exception: Set<String>): Reason? = withContext(NonCancellable) {
            val refresh = accounts.credentials()?.takeIf { it.serverId == account.serverId }?.refreshToken ?: return@withContext Reason.SESSION_REFUSED
            val user = try {
                client.refresh(url, refresh, exception).user
            } catch (e: HttpException) {
                if (e.code() == 401) return@withContext Reason.SESSION_REFUSED else throw e
            }
            if (user.id != account.userId) return@withContext Reason.OTHER_SERVER
            // From here on only the new refresh token counts at the server, also if the change goes no further.
            user.accessToken?.let { accounts.updateTokens(account.serverId, it, user.refreshToken ?: refresh) }
            present = Present.ACCEPTS
            null
        }
    }
}
