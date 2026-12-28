package io.wolftown.lauschig.account

import io.wolftown.lauschig.connection.ServerAddresses
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The signed-in accounts of this device: one active account (everything in the app works with it) and, for a profile
 * switch on a shared tablet (Phase 7), accounts set aside that stay signed in ([saved]). Tokens are only ever stored
 * encrypted; switching moves them as they are stored.
 */
interface AccountStore {
    /** The active account. */
    val account: Flow<Account?>
    val needsReauth: Flow<Boolean>

    /** Stores the account and tokens as the active one (replacing the active account) and clears the re-auth flag. */
    suspend fun save(a: Account, accessToken: String, refreshToken: String)

    /** The active account's server id with its tokens, read together: a switch in between cannot mix two accounts. */
    suspend fun credentials(): Credentials?

    /**
     * Replaces both tokens of [serverId] and clears its re-auth flag – the active account, or a saved one if it was set
     * aside since the refresh started. Nothing if it is neither: a refresh that lands after a sign-out never writes
     * tokens back.
     */
    suspend fun updateTokens(serverId: String, access: String, refresh: String)

    /**
     * Gives [serverId] (active or saved) other addresses with what the user agreed to for them; its id, tokens and re-auth flag
     * stay. False, changing nothing, if it is neither: a change that lands after a sign-out never brings an account back.
     */
    suspend fun updateAddresses(serverId: String, addresses: ServerAddresses, allowCleartext: Set<String>, allowInsecureTls: Set<String>): Boolean

    /** Flags that [serverId] (active or saved) should sign in again. Never removes an account or any data. */
    suspend fun markNeedsReauth(serverId: String)

    /**
     * Removes the active account and its tokens; saved accounts stay. Its downloads and Room data are the sign-out's
     * ([SignOut]), and whether they are kept is in [KeptAccountStore].
     */
    suspend fun clear()

    /** Accounts set aside that stay signed in, without tokens, in the order they were set aside. Never the active one. */
    val saved: Flow<List<Account>>

    /** The saved accounts flagged by [markNeedsReauth]: they ask to sign in again when they are back. */
    val savedNeedingReauth: Flow<Set<String>> get() = flowOf(emptySet())

    /**
     * Stores [a] as the active account like [save], but the active account (another server id) is set aside into [saved]
     * with its tokens and re-auth flag instead of being replaced. [a] itself is no longer a saved one.
     */
    suspend fun add(a: Account, accessToken: String, refreshToken: String)

    /**
     * Makes the saved account [serverId] the active one in one write; the active account (if any) is set aside in its
     * place. False, changing nothing, if [serverId] is not saved.
     */
    suspend fun activate(serverId: String): Boolean

    /**
     * Removes the saved account [serverId] with its tokens; the active account is never touched here. Only the store's
     * last step of removing a profile: [ProfileSwitch.removeProfile] owes the account's purge first (as a sign-out does),
     * so its rows and downloads never stay without an owner. True if it was a saved account and is gone now (decided
     * in the same write).
     */
    suspend fun forget(serverId: String): Boolean

    /** The saved account [serverId]'s tokens (decrypted), for its server logout when it is removed; null if not saved. */
    suspend fun savedCredentials(serverId: String): Credentials?
}

/** The active account's server id and tokens (null: none or undecryptable). Its text never shows the tokens. */
class Credentials(val serverId: String, val accessToken: String?, val refreshToken: String?) {
    override fun equals(other: Any?) =
        other is Credentials && other.serverId == serverId && other.accessToken == accessToken && other.refreshToken == refreshToken

    override fun hashCode() = serverId.hashCode()

    override fun toString() = "Credentials($serverId, access=${if (accessToken == null) "none" else "…"}, refresh=${if (refreshToken == null) "none" else "…"})"
}
