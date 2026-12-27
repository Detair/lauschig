package io.wolftown.lauschig.connection

import okhttp3.HttpUrl

sealed interface ConnectionState {
    data class Online(val baseUrl: HttpUrl, val via: Via) : ConnectionState
    data object Offline : ConnectionState
    enum class Via { LOCAL, PUBLIC }
}

/**
 * True if this state is about one of [addresses] (same scheme, host and port): a state of the current account's
 * server. Right after an account switch a shared state may still replay the previous server's Online for a moment.
 */
fun ConnectionState.Online.belongsTo(addresses: ServerAddresses): Boolean = baseUrl.isAddressOf(addresses)

/** True if this (base) URL is one of [addresses]: same scheme, host and port. */
fun HttpUrl.isAddressOf(addresses: ServerAddresses): Boolean = listOfNotNull(addresses.local, addresses.public).any(::isSameServer)

/** True if this (base) URL is only the local address of [addresses], where [LocalAddressRule] decides. */
fun HttpUrl.isLocalAddressOf(addresses: ServerAddresses): Boolean =
    addresses.local?.let(::isSameServer) == true && addresses.public?.let(::isSameServer) != true

private fun HttpUrl.isSameServer(other: HttpUrl) = scheme == other.scheme && host == other.host && port == other.port
