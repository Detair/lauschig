package io.wolftown.lauschig.connection

import io.wolftown.lauschig.connection.NetworkDescription.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class LocalAddressRuleTest {
    private val local = "http://192.168.1.5:13378/".toHttpUrl()
    private val public = "https://abs.example.org/".toHttpUrl()
    private val both = ServerAddresses(local, public)
    private val bound = ServerAddresses(local, public, setOf("Home"))

    private class Net(var transports: Set<Transport>, var ssid: String? = null, var id: Long? = 1, var wifi: Long? = 1) : NetworkInfo {
        override val isConnected = MutableStateFlow(true)
        override suspend fun currentSsid() = ssid
        override fun describe() = NetworkDescription(transports, metered = false, validated = true)
        override fun networkId() = id
        override fun wifiId() = wifi
    }

    private val wifi = setOf(Transport.WIFI)
    private val mobile = setOf(Transport.CELLULAR)

    @Test fun onWifi_withoutABinding_theLocalAddressIsUsed() = runTest {
        assertEquals(LocalAddressUse.USED, LocalAddressRule(Net(wifi)).use(both))
    }

    @Test fun overMobileDataAlone_itIsNot() = runTest {
        val rule = LocalAddressRule(Net(mobile))
        assertEquals(LocalAddressUse.MOBILE_DATA, rule.use(both))
        assertEquals(LocalAddressUse.MOBILE_DATA, rule.use(ServerAddresses(local, null)))
    }

    @Test fun overMobileDataWithAVpn_itIs() = runTest {
        assertEquals(LocalAddressUse.USED, LocalAddressRule(Net(mobile + Transport.VPN)).use(both))
    }

    @Test fun theOnlyAddress_withANameOnTheInternet_isUsedOverMobileData() = runTest {
        assertEquals(LocalAddressUse.USED, LocalAddressRule(Net(mobile)).use(ServerAddresses(public, null)))
    }

    @Test fun bound_onlyOnTheHomeWifi() = runTest {
        val net = Net(wifi, ssid = "Home")
        val rule = LocalAddressRule(net)
        assertEquals(LocalAddressUse.USED, rule.use(bound))
        net.ssid = "Cafe"; net.id = 2; net.wifi = 2
        assertEquals(LocalAddressUse.NOT_HOME_WIFI, rule.use(bound))
        net.transports = setOf(Transport.ETHERNET); net.ssid = null; net.wifi = null
        assertEquals(LocalAddressUse.NOT_HOME_WIFI, rule.use(bound))
    }

    @Test fun bound_theNameReadOnce_countsUntilTheNetworkChanges() = runTest {
        val net = Net(wifi)
        val rule = LocalAddressRule(net)
        assertEquals("never read", LocalAddressUse.WIFI_UNKNOWN, rule.use(bound))
        net.ssid = "Home"
        assertEquals(LocalAddressUse.USED, rule.use(bound))
        net.ssid = null // in the background
        assertEquals(LocalAddressUse.USED, rule.use(bound))
        net.id = 2; net.wifi = 2
        assertEquals("another Wi-Fi", LocalAddressUse.WIFI_UNKNOWN, rule.use(bound))
    }

    @Test fun bound_behindAVpn_theWifiCounts_notTheVpn() = runTest {
        val net = Net(wifi + Transport.VPN, ssid = "Home", id = 9, wifi = 1)
        val rule = LocalAddressRule(net)
        assertEquals(LocalAddressUse.USED, rule.use(bound))
        net.ssid = null
        assertEquals(LocalAddressUse.USED, rule.use(bound))
        net.wifi = 2 // the VPN stays, the Wi-Fi below it is another
        assertEquals(LocalAddressUse.WIFI_UNKNOWN, rule.use(bound))
    }

    @Test fun whereAnotherServerAnswered_notUntilTheNetworkChanges() = runTest {
        val net = Net(wifi)
        val rule = LocalAddressRule(net)
        rule.refused(local)
        assertEquals(LocalAddressUse.OTHER_SERVER, rule.use(both))
        assertEquals("another address there", LocalAddressUse.USED, rule.use(ServerAddresses("http://192.168.1.6/".toHttpUrl(), public)))
        net.id = 2
        assertEquals(LocalAddressUse.USED, rule.use(both))
    }

    @Test fun withoutThePermission_aHomeAddressIsLeftOut_exceptThroughAVpn() = runTest {
        val net = Net(wifi)
        val rule = LocalAddressRule(net, { true })
        assertEquals(LocalAddressUse.NOT_ALLOWED, rule.use(both))
        assertEquals("may well be on the internet", LocalAddressUse.USED, rule.use(ServerAddresses(public, null)))
        net.transports = wifi + Transport.VPN
        assertEquals(LocalAddressUse.USED, rule.use(both))
    }

    @Test fun thePermission_isNeededForALocalAddress_andAPublicNameThatLeadsHome() = runTest {
        var behind = "93.184.216.34"
        val net = Net(wifi)
        val rule = LocalAddressRule(net, { true }, { listOf(InetAddress.getByName(behind)) })
        assertTrue(rule.needsPermission(both))
        assertTrue(rule.needsPermission(ServerAddresses(null, "https://10.0.0.4/".toHttpUrl())))
        assertFalse(rule.needsPermission(ServerAddresses(null, public)))
        behind = "192.168.1.5"
        assertTrue(rule.needsPermission(ServerAddresses(null, public)))
        net.transports = wifi + Transport.VPN
        assertFalse(rule.needsPermission(ServerAddresses(null, public)))
    }

    @Test fun thePermission_givenOrUnknownName_isNotNeeded() = runTest {
        assertFalse(LocalAddressRule(Net(wifi), { false }).needsPermission(both))
        assertFalse(LocalAddressRule(Net(wifi), { true }, { throw UnknownHostException(it) }).needsPermission(ServerAddresses(null, public)))
    }

    @Test fun homeNetworkHosts() {
        listOf(
            "10.1.2.3", "172.16.0.1", "172.31.255.1", "192.168.0.9", "169.254.1.1", "100.64.0.1", "100.127.0.1", "[fe80::1]", "[fd00::5]",
            "nas", "nas.local", "nas.lan", "abs.fritz.box", "abs.home.arpa",
        ).forEach { assertTrue(it, "http://$it/".toHttpUrl().isHomeNetworkHost()) }
        listOf("172.32.0.1", "100.128.0.1", "100.63.0.1", "8.8.8.8", "127.0.0.1", "localhost", "[2001:db8::1]", "[::1]", "abs.example.org", "local.example.org")
            .forEach { assertFalse(it, "http://$it/".toHttpUrl().isHomeNetworkHost()) }
    }

    /** While an address is typed. Android asks a name server for these, on the main thread; they count as home without asking. */
    @Test fun anIncompleteIpAddress_isNotLookedUp_andCountsAsHome() {
        listOf("1", "127", "192.168", "192.168.1", "8.8.8", "192.168.1.", "192.168.1.300", "1.2.3.4.5", "99999999999")
            .forEach { host -> "http://$host/".toHttpUrlOrNull()?.let { assertTrue(host, it.isHomeNetworkHost()) } }
        listOf("127", "192.168", "192.168.1").forEach { assertTrue(it, "http://$it/".toHttpUrl().isHomeNetworkHost()) }
    }
}
