package io.wolftown.lauschig.account

import io.wolftown.lauschig.connection.ServerAddresses
import okhttp3.HttpUrl
import java.security.MessageDigest

/**
 * The signed-in user on one server.
 *
 * @property serverId stable id used as part of every Room primary key; see [computeServerId]. It stays when the addresses
 *   change ([AddressChange]), so it says nothing about where the server is now; [AccountIdentity] finds the account again.
 * @property allowCleartext addresses (normalized URL strings) for which the user explicitly confirmed plain HTTP.
 * @property allowInsecureTls the account's https servers ([tlsKey], `host:port`) whose certificate is not checked: the user
 *   switched on "Zertifikatsfehler akzeptieren" when signing in. Empty for every other account. See `net/InsecureTls.kt`.
 */
data class Account(
    val serverId: String,
    val userId: String,
    val username: String,
    val isAdmin: Boolean,
    val addresses: ServerAddresses,
    val allowCleartext: Set<String>,
    val allowInsecureTls: Set<String> = emptySet(),
) {
    companion object {
        /**
         * `serverId` = first 16 hex chars of SHA-256 over `"<primary address>|<userId>"`, where the
         * primary address is the public address if set, otherwise the local one, normalized by OkHttp
         * (lowercase scheme/host) with trailing slashes removed. Stable across restarts and token refreshes.
         * Only for an account that is new on this device ([AccountIdentity]).
         */
        fun computeServerId(addresses: ServerAddresses, userId: String): String {
            val primary = (addresses.public ?: addresses.local)
                ?: throw IllegalArgumentException("At least one server address is required")
            return idAt(primary, userId)
        }

        /** One user at one address, as a short hash. */
        internal fun idAt(url: HttpUrl, userId: String): String {
            val normalized = url.toString().trimEnd('/')
            val digest = MessageDigest.getInstance("SHA-256").digest("$normalized|$userId".toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}

/** The account's user at each of its present addresses ([Account.computeServerId]'s hash): two accounts that share one are the same. */
val Account.addressIds: Set<String>
    get() = listOfNotNull(addresses.local, addresses.public).mapTo(HashSet()) { Account.idAt(it, userId) }

/**
 * The server as the user knows it (settings, sign-out questions): the public address's host, else the local one's,
 * with the port only when it is not the scheme's default. Empty without any address.
 */
val Account.displayHost: String
    get() {
        val url = addresses.public ?: addresses.local ?: return ""
        return if (url.port == HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"
    }

/**
 * The form in which a cleartext (http://) server is stored in [Account.allowCleartext]:
 * `scheme://host:port` (no path), so every URL on a confirmed server matches.
 */
fun HttpUrl.cleartextKey(): String = "$scheme://$host:$port"

/**
 * The form in which an https server is stored in [Account.allowInsecureTls]: `host:port` (no scheme, no path), the way a TLS
 * handshake names its server. The port is always written, also the default 443.
 */
fun HttpUrl.tlsKey(): String = "$host:$port"

/**
 * [Account.allowInsecureTls] limited to the account's current https addresses: a key that is not one of its own servers
 * counts for nothing, whatever is stored. What every client uses.
 */
val Account.effectiveInsecureTls: Set<String>
    get() {
        if (allowInsecureTls.isEmpty()) return emptySet()
        val own = listOfNotNull(addresses.local, addresses.public).filter { it.isHttps }.map { it.tlsKey() }.toSet()
        return allowInsecureTls intersect own
    }
