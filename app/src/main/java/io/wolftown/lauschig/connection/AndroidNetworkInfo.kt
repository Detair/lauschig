package io.wolftown.lauschig.connection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.channels.awaitClose
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidNetworkInfo @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
) : NetworkInfo {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /**
     * Emits once per real change: another default network or the internet capability toggling. Capability updates
     * that only carry a new bandwidth estimate or signal strength (frequent on mobile data) are dropped, so they do
     * not trigger a re-probe of the server each time.
     */
    override val isConnected: Flow<Boolean> = callbackFlow {
        fun connected(caps: NetworkCapabilities?) =
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(network to connected(cm.getNetworkCapabilities(network)))
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(network to connected(caps))
            }

            override fun onLost(network: Network) {
                trySend(null to false)
            }
        }
        val active = cm.activeNetwork
        trySend(active to connected(cm.getNetworkCapabilities(active)))
        cm.registerDefaultNetworkCallback(callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged().map { it.second }

    override fun describe(): NetworkDescription? {
        val caps = try {
            cm.getNetworkCapabilities(cm.activeNetwork ?: return null) ?: return null
        } catch (e: SecurityException) {
            return null
        }
        val map = listOf(
            NetworkCapabilities.TRANSPORT_WIFI to NetworkDescription.Transport.WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR to NetworkDescription.Transport.CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET to NetworkDescription.Transport.ETHERNET,
            NetworkCapabilities.TRANSPORT_VPN to NetworkDescription.Transport.VPN,
            NetworkCapabilities.TRANSPORT_BLUETOOTH to NetworkDescription.Transport.BLUETOOTH,
        )
        val transports = map.filter { caps.hasTransport(it.first) }.map { it.second }.toSet()
            .ifEmpty { setOf(NetworkDescription.Transport.OTHER) }
        return NetworkDescription(
            transports = transports,
            metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        )
    }

    override fun networkId(): Long? = cm.activeNetwork?.networkHandle

    override fun wifiId(): Long? {
        // allNetworks is deprecated for callbacks, but a one-off look at the current networks is what this needs.
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }?.networkHandle
    }

    /** Only called when SSID binding is active. Returns null without permission or when not on Wi-Fi. */
    @Suppress("DEPRECATION")
    override suspend fun currentSsid(): String? {
        // Android counts the Wi-Fi's name as a location and gives it only with the precise one.
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return null
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val ssid = wm.connectionInfo?.ssid ?: return null
        if (ssid == WifiManager.UNKNOWN_SSID) return null
        return ssid.removeSurrounding("\"").ifEmpty { null }
    }
}
