package io.wolftown.lauschig.connection

import io.wolftown.lauschig.account.Account
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ConnectionStatusTest {
    private val local = "http://192.168.1.5:13378/".toHttpUrl()
    private val public = "https://fabian:geheim@abs.example.org/".toHttpUrl()
    private val account = Account("0123456789abcdef", "u1", "fabian", false, ServerAddresses(local, public, setOf("Home")), emptySet())
    private val log = ConnectionLogState(
        probes = mapOf(
            local.toString() to ProbeRecord(local, false, 3_001, 10_000, "SocketTimeoutException: connect timed out"),
            public.toString() to ProbeRecord(public, true, 120, 11_000),
        ),
        resolved = ConnectionState.Online(public, ConnectionState.Via.PUBLIC),
        resolvedAt = 11_000,
    )
    private val wifi = NetworkDescription(setOf(NetworkDescription.Transport.WIFI, NetworkDescription.Transport.VPN), metered = false, validated = true)

    private fun ui(
        connection: ConnectionState = ConnectionState.Online(public, ConnectionState.Via.PUBLIC),
        checking: Boolean = false,
        reconnect: ReconnectState? = null,
        onHome: Boolean? = false,
    ) = ConnectionStatusMapper.map(account, connection, checking, log, wifi, if (onHome == true) LocalAddressUse.USED else LocalAddressUse.NOT_HOME_WIFI, SyncInfo(9_000, 2, 1), reconnect)

    @Test fun state_followsTheConnection() {
        assertEquals(LinkState.PUBLIC, ui().state)
        assertEquals(LinkState.LOCAL, ui(ConnectionState.Online(local, ConnectionState.Via.LOCAL)).state)
        assertEquals(LinkState.OFFLINE, ui(ConnectionState.Offline).state)
        assertEquals(LinkState.CHECKING, ui(ConnectionState.Offline, checking = true).state)
        assertEquals(LinkState.CHECKING, ui(ConnectionState.Offline, reconnect = ReconnectState.Running).state)
    }

    @Test fun addresses_showProbe_inUse_andHomeBinding() {
        val rows = ui().addresses
        assertEquals(2, rows.size)
        val l = rows.first { it.via == ConnectionState.Via.LOCAL }
        val p = rows.first { it.via == ConnectionState.Via.PUBLIC }
        assertFalse(l.inUse)
        assertEquals(LocalAddressUse.NOT_HOME_WIFI, l.skipped)
        assertEquals("SocketTimeoutException: connect timed out", l.probe!!.error)
        assertTrue(p.inUse)
        assertNull(ui(onHome = true).addresses.first { it.via == ConnectionState.Via.LOCAL }.skipped)
    }

    @Test fun theServerQrCode_isTheTwoAddresses_andNothingElseOfTheAccount() {
        val code = ui().serverQr!!
        assertEquals("lauschig://server?v=1&local=http%3A%2F%2F192.168.1.5%3A13378&public=https%3A%2F%2Fabs.example.org", code.text)
        assertEquals(listOf("http://192.168.1.5:13378", "https://abs.example.org"), code.addresses)
        listOf("fabian", "geheim", "Home", "u1", "0123456789abcdef").forEach { assertFalse(it, code.toString().contains(it)) }
    }

    @Test fun theCertificateException_isShown_andTheServerQrCodeDoesNotCarryIt() {
        assertFalse(ui().insecureTls)
        val insecure = ConnectionStatusMapper.map(
            account.copy(allowInsecureTls = setOf("abs.example.org:443")), ConnectionState.Offline, false, log, wifi, null, null, null,
        )
        assertTrue(insecure.insecureTls)
        assertEquals(ui().serverQr, insecure.serverQr)
        assertTrue(ConnectionDiagnostics.text(insecure, "0.1.0 (1)", "15 (API 35)", 12_000, ZoneId.of("UTC")).contains("Certificate check: off"))
        assertFalse(ConnectionDiagnostics.text(ui(), "0.1.0 (1)", "15 (API 35)", 12_000, ZoneId.of("UTC")).contains("Certificate check"))
    }

    @Test fun withoutAServer_thereIsNoServerQrCode() {
        assertEquals(null, ConnectionStatusMapper.map(null, ConnectionState.Offline, false, ConnectionLogState(), null, null, null, null).serverQr)
        val nowhere = account.copy(addresses = ServerAddresses(null, null, setOf("Home")))
        assertEquals(null, ConnectionStatusMapper.map(nowhere, ConnectionState.Offline, false, ConnectionLogState(), null, null, null, null).serverQr)
    }

    @Test fun notSignedIn_hasNoAddresses() {
        val u = ConnectionStatusMapper.map(null, ConnectionState.Offline, false, ConnectionLogState(), null, null, null, null)
        assertFalse(u.signedIn)
        assertTrue(u.addresses.isEmpty())
    }

    @Test fun diagnostics_coverEverySection_withoutSecrets() {
        val text = ConnectionDiagnostics.text(ui(), "0.1.0 (1)", "15 (API 35)", 12_000, ZoneId.of("UTC"))
        listOf(
            "Lauschig 0.1.0 (1) – Android 15 (API 35)", "Account: fabian (server 0123456789abcdef)",
            "State: online, public address – https://abs.example.org/",
            "Local address: http://192.168.1.5:13378/ (only on home Wi-Fi, not there now) – no answer after 3001 ms",
            "SocketTimeoutException: connect timed out", "Public address: https://abs.example.org/ (in use) – answered in 120 ms",
            "Home Wi-Fi: Home", "Network: wifi+vpn, not metered, internet validated", "Socket: none",
            "Progress sync: last 1970-01-01 00:00:09, waiting: 2 progress, 1 sessions",
        ).forEach { assertTrue("missing: $it\n$text", text.contains(it)) }
        assertFalse(text.contains("geheim"))
        assertFalse(text.contains("fabian:"))
    }

    @Test fun theBinding_isAdvised_forAnUnencryptedLocalAddressWithoutOne() {
        fun advised(a: ServerAddresses) =
            ConnectionStatusMapper.map(account.copy(addresses = a), ConnectionState.Offline, false, log, wifi, LocalAddressUse.USED, null, null).bindingAdvised
        assertTrue(advised(ServerAddresses(local, public)))
        assertFalse(advised(ServerAddresses(local, public, setOf("Home"))))
        assertFalse(advised(ServerAddresses("https://nas.lan/".toHttpUrl(), public)))
        assertFalse(advised(ServerAddresses(null, public)))
    }
}
