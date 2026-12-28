package io.wolftown.lauschig.connection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.wolftown.lauschig.connection.NetworkDescription.Transport
import okhttp3.HttpUrl
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import javax.inject.Inject

/** Whether the local address is used in the network the device is in now, and if not, why. */
enum class LocalAddressUse {
    USED,

    /** Bound to home Wi-Fi names, and the device is not on one of them. */
    NOT_HOME_WIFI,

    /** Bound to home Wi-Fi names, and Android does not tell the name of this Wi-Fi. */
    WIFI_UNKNOWN,

    /** Mobile data only: the home network cannot be there. */
    MOBILE_DATA,

    /** Android 17+: the app may not reach the local network ([LocalNetworkPermission]). */
    NOT_ALLOWED,

    /** In this network another server answers there ([LocalAddressRule.refused]). */
    OTHER_SERVER,
}

/**
 * Android 17 (for apps that target it) closes the local network, incoming and outgoing, until the user allows
 * `ACCESS_LOCAL_NETWORK`. A blocked connection just times out. VPN and mobile data are not affected.
 */
fun interface LocalNetworkPermission {
    /** This Android asks for the permission, and the app does not have it. */
    fun missing(): Boolean
}

class AndroidLocalNetworkPermission @Inject constructor(@ApplicationContext private val context: Context) : LocalNetworkPermission {
    override fun missing(): Boolean = Build.VERSION.SDK_INT >= FIRST_SDK &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    companion object {
        /** Android 17. */
        const val FIRST_SDK = 37
    }
}

/**
 * The one rule for the local server address: may it be used in the network the device is in now? The connection
 * ([AddressResolver]) and the sign-in form both ask here.
 */
class LocalAddressRule(
    private val network: NetworkInfo,
    private val permission: LocalNetworkPermission = LocalNetworkPermission { false },
    /** The addresses behind a host name; only for [needsPermission]. */
    private val lookup: suspend (String) -> List<InetAddress> = { emptyList() },
) {
    /** The Wi-Fi whose name was read last. In the background Android keeps the name back, but it is still the same network. */
    @Volatile private var named: Pair<Long, String>? = null

    /** The network and the local address where another server answered. */
    @Volatile private var refused: Pair<Long, HttpUrl>? = null

    suspend fun use(a: ServerAddresses): LocalAddressUse {
        val local = a.local ?: return LocalAddressUse.USED
        val transports = network.describe()?.transports.orEmpty()
        val id = network.networkId()
        if (id != null && refused == id to local) return LocalAddressUse.OTHER_SERVER
        val mobileOnly = Transport.CELLULAR in transports && HOME_TRANSPORTS.none { it in transports }
        // The only address, and a name on the internet: then it is not a home address, whatever field it is in.
        if (mobileOnly && (a.public != null || local.isHomeNetworkHost())) return LocalAddressUse.MOBILE_DATA
        if (a.homeSsids.isNotEmpty()) {
            val ssid = ssid() ?: return if (Transport.WIFI in transports) LocalAddressUse.WIFI_UNKNOWN else LocalAddressUse.NOT_HOME_WIFI
            if (ssid !in a.homeSsids) return LocalAddressUse.NOT_HOME_WIFI
        }
        // Without the permission the attempt would only time out. Through a VPN it may work.
        if (Transport.VPN !in transports && local.isHomeNetworkHost() && permission.missing()) return LocalAddressUse.NOT_ALLOWED
        return LocalAddressUse.USED
    }

    /** The Wi-Fi's name; once read it counts until the device changes to another network. */
    private suspend fun ssid(): String? {
        val id = network.wifiId()
        val ssid = network.currentSsid()
        if (ssid != null) {
            // Only if the network did not change in between.
            if (id != null && id == network.wifiId()) named = id to ssid
            return ssid
        }
        return named?.takeIf { id != null && it.first == id }?.second
    }

    /** The server at [local] is not the account's: not used again until the device changes to another network. */
    fun refused(local: HttpUrl) {
        refused = (network.networkId() ?: return) to local
    }

    /**
     * True if a server at [a] needs the local network permission and it is missing: a local address, or a public one that
     * leads into the home network (many home networks answer their public name with the server's own address).
     */
    suspend fun needsPermission(a: ServerAddresses): Boolean {
        if (!permission.missing()) return false
        if (a.local != null) return true
        val public = a.public ?: return false
        if (public.isHomeNetworkHost()) return true
        if (Transport.VPN in network.describe()?.transports.orEmpty()) return false
        return try {
            lookup(public.host).any { it.isHomeNetwork() }
        } catch (_: IOException) {
            false
        }
    }

    private companion object {
        val HOME_TRANSPORTS = setOf(Transport.WIFI, Transport.ETHERNET, Transport.VPN)
    }
}

private val HOME_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".fritz.box")

/** The host is written as one of a home network: a private IP address, a name without a dot, or a usual home domain. */
internal fun HttpUrl.isHomeNetworkHost(): Boolean {
    if (host == "localhost") return false
    // In a HttpUrl only a complete IPv6 address has a colon, so this parses it and asks no name server.
    if (':' in host) return try { InetAddress.getByName(host).isHomeNetwork() } catch (_: IOException) { false }
    // For an incomplete IPv4 address ("192.168", still being typed) Android would ask a name server, and on the main thread
    // that ends the app. No name on the internet looks like that, so it counts as home: the stricter answer.
    if (host.all { it.isDigit() || it == '.' }) return ipv4(host)?.isHomeNetwork() ?: true
    return '.' !in host || HOME_SUFFIXES.any { host.endsWith(it) }
}

/** [host] as an IPv4 address of four numbers; null if it is not one. */
private fun ipv4(host: String): InetAddress? {
    val bytes = host.split('.').map { part -> part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null }
    return if (bytes.size == 4) InetAddress.getByAddress(ByteArray(4) { bytes[it].toByte() }) else null
}

/** The ranges Android counts as local network, without the device itself. */
internal fun InetAddress.isHomeNetwork(): Boolean = when (this) {
    // Besides the private and link-local ranges also 100.64.0.0/10.
    is Inet4Address -> isSiteLocalAddress || isLinkLocalAddress || (address[0] == 100.toByte() && (address[1].toInt() and 0xC0) == 0x40)
    // fc00::/7 are the private addresses of IPv6.
    is Inet6Address -> isLinkLocalAddress || isSiteLocalAddress || (address[0].toInt() and 0xFE) == 0xFC
    else -> false
}
