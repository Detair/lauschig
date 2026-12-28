package io.wolftown.lauschig.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressSchemeTest {
    private val http = AddressScheme.HTTP
    private val https = AddressScheme.HTTPS

    @Test fun withoutAScheme_nothingMoves() {
        assertEquals(https to "abs.example.org:13378/abs", splitAddress("abs.example.org:13378/abs", https))
        assertEquals(http to "192.168.1.5:13378", splitAddress("192.168.1.5:13378", http))
    }

    @Test fun aHttpScheme_movesIntoTheChoice() {
        assertEquals(http to "192.168.1.5:13378", splitAddress("http://192.168.1.5:13378", https))
    }

    @Test fun aHttpsScheme_movesIntoTheChoice_inAnyCase() {
        assertEquals(https to "abs.example.org", splitAddress("https://abs.example.org", http))
        assertEquals(https to "abs.example.org", splitAddress("HTTPS://abs.example.org", http))
        assertEquals(http to "nas.lan", splitAddress("  Http://nas.lan", https))
    }

    @Test fun anotherScheme_staysInTheField() {
        assertEquals(https to "ftp://abs.example.org", splitAddress("ftp://abs.example.org", https))
    }

    @Test fun empty_keepsTheChoice() {
        assertEquals(https to "", splitAddress("", https))
        assertEquals(http to "", splitAddress("", http))
    }

    @Test fun onlyAScheme_leavesAnEmptyField() {
        assertEquals(http to "", splitAddress("http://", https))
        assertEquals(https to "", splitAddress("https://", http))
    }
}
