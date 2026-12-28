package io.wolftown.lauschig.account

import kotlinx.coroutines.flow.first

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
     */
    suspend fun of(next: Account, activesForm: Boolean): String {
        val active = accounts.account.first()?.takeIf { it.userId == next.userId }
        val here = listOfNotNull(active) + accounts.saved.first().filter { it.userId == next.userId }
        val ids = next.addressIds
        val sameServer = here.filter { a -> a.addressIds.any { it in ids } }
        (sameServer.firstOrNull { it.serverId == next.serverId } ?: sameServer.firstOrNull())?.let { return it.serverId }
        if (here.any { it.serverId == next.serverId }) return next.serverId
        if (activesForm && active != null) return active.serverId
        // The one signed out last: its data is the newest.
        return kept().lastOrNull { k -> k.serverId == next.serverId || k.addressIds.any { it in ids } }?.serverId ?: next.serverId
    }

    /** Another account signed in here is the same user at one of these addresses: [account] must not move there. */
    suspend fun taken(account: Account): Boolean =
        (listOfNotNull(accounts.account.first()) + accounts.saved.first())
            .any { it.serverId != account.serverId && it.userId == account.userId && it.addressIds.any { id -> id in account.addressIds } }
}
