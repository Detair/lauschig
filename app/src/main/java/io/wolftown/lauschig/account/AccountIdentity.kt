package io.wolftown.lauschig.account

import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl

/**
 * Which account of this device a sign-in belongs to. [Account.serverId] is computed once, from the address of the first
 * sign-in, and stays when the addresses change ([AddressChange]): every download, listening position and setting hangs on it.
 * So a later sign-in may compute another id for the same account, and is recognised here by the user and an address instead.
 */
class AccountIdentity(private val accounts: AccountStore, private val kept: suspend () -> List<KeptAccount> = { emptyList() }) {

    /**
     * The server id [next], just built from a sign-in, belongs to. In this order:
     *
     * 1. the same user on an account that is signed in here (active or a saved profile) and has one of the same addresses;
     * 2. one that has this very id, whatever its addresses are now;
     * 3. with [activesForm] the active account, if it is the same user: its own form was sent with new addresses. User ids are
     *    random (UUIDs), so it is the same person on the same server, moved;
     * 4. an account that was signed out keeping its data, by the addresses it had last;
     * 5. a new one: its own id.
     *
     * Which addresses a form names proves nothing, only the one that let the user in does ([answeredAt]): any server could
     * claim to know this user, and would open a protected profile. So an account signed in here is only taken if it has that
     * address, or if [confirmed] says that its own server accepts the new session. Null: neither, and the sign-in must not be
     * stored. The active account's own form needs no such proof, whoever has it open is past the protection.
     */
    suspend fun of(next: Account, activesForm: Boolean, answeredAt: HttpUrl, confirmed: suspend (Account) -> Boolean): String? {
        val active = accounts.account.first()?.takeIf { it.userId == next.userId }
        val here = listOfNotNull(active) + accounts.saved.first().filter { it.userId == next.userId }
        val ids = next.addressIds
        val sameServer = here.filter { a -> a.addressIds.any { it in ids } }
        val own = active.takeIf { activesForm }
        val match = sameServer.firstOrNull { it.serverId == next.serverId } ?: sameServer.firstOrNull() ?: here.firstOrNull { it.serverId == next.serverId } ?: own
        if (match != null) {
            // Without a check of the certificate anyone can answer there: only as good as what the account itself accepts.
            val lax = answeredAt.isHttps && answeredAt.tlsKey() in next.effectiveInsecureTls && answeredAt.tlsKey() !in match.effectiveInsecureTls
            val atItsAddress = !lax && Account.idAt(answeredAt, next.userId) in match.addressIds
            val proven = match == own || atItsAddress || confirmed(match)
            return match.serverId.takeIf { proven }
        }
        // The one signed out last: its data is the newest.
        return kept().lastOrNull { k -> k.serverId == next.serverId || k.addressIds.any { it in ids } }?.serverId ?: next.serverId
    }

    /** Another account signed in here is the same user at one of these addresses: [account] must not move there. */
    suspend fun taken(account: Account): Boolean =
        (listOfNotNull(accounts.account.first()) + accounts.saved.first())
            .any { it.serverId != account.serverId && it.userId == account.userId && it.addressIds.any { id -> id in account.addressIds } }
}
