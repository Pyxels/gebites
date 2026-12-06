package de.gebites.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClientAddressTest {
    private val local = ServerConfig.DEFAULT_TRUSTED_PROXIES

    @Test
    fun canonicalForms() {
        assertEquals("127.0.0.1", canonicalIp(" 127.0.0.1 "))
        assertEquals(canonicalIp("::1"), canonicalIp("0:0:0:0:0:0:0:1"))
        assertEquals(canonicalIp("::1"), canonicalIp("[::1]"))
        assertEquals("127.0.0.1", canonicalIp("::ffff:127.0.0.1"))
        assertEquals(canonicalIp("2001:db8::1"), canonicalIp("2001:DB8:0:0:0:0:0:1"))
        listOf("", "localhost", "example.org", "256.1.1.1", "1.2.3", "1.2.3.4:80", "::g", "unknown", "_hidden")
            .forEach { assertNull(canonicalIp(it), it) }
    }

    @Test
    fun anUntrustedPeerIsTheClientWhateverItSends() {
        assertEquals("6.6.6.6", clientAddress("6.6.6.6", listOf("1.2.3.4"), local))
        assertEquals("6.6.6.6", clientAddress("6.6.6.6", null, local))
    }

    @Test
    fun aTrustedPeerWithoutTheHeaderIsTheClient() {
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", null, local))
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", listOf(" , "), local))
    }

    @Test
    fun behindAProxyTheRightmostUntrustedHopCounts() {
        assertEquals("1.2.3.4", clientAddress("127.0.0.1", listOf("1.2.3.4"), local))
        // The client wrote 6.6.6.6 itself; the proxy appended what it saw
        assertEquals("1.2.3.4", clientAddress("127.0.0.1", listOf("6.6.6.6, 1.2.3.4"), local))
        // Several header lines are one list
        assertEquals("1.2.3.4", clientAddress("127.0.0.1", listOf("6.6.6.6", "1.2.3.4"), local))
        // Trusted hops on the right are skipped
        assertEquals("1.2.3.4", clientAddress("127.0.0.1", listOf("6.6.6.6, 1.2.3.4, 127.0.0.1"), local))
    }

    @Test
    fun ipv6LoopbackIsTrustedInEveryForm() {
        assertEquals("1.2.3.4", clientAddress("0:0:0:0:0:0:0:1", listOf("1.2.3.4"), local))
        assertEquals("1.2.3.4", clientAddress("::1", listOf("1.2.3.4"), local))
        assertEquals("1.2.3.4", clientAddress("::ffff:127.0.0.1", listOf("1.2.3.4"), local))
        assertEquals(canonicalIp("2001:db8::1"), clientAddress("::1", listOf("[2001:db8::1]"), local))
    }

    @Test
    fun allHopsTrustedGivesTheLeftmost() {
        assertEquals("127.0.0.1", clientAddress("::1", listOf("127.0.0.1, ::1"), local))
    }

    @Test
    fun garbageAndNamesAreKeysAsTheyAre() {
        assertEquals("unknown", clientAddress("127.0.0.1", listOf("1.2.3.4, unknown"), local))
        // Never resolved: a name stays a name
        assertEquals("localhost", clientAddress("127.0.0.1", listOf("localhost"), local))
        assertEquals("not-an-ip", clientAddress("not-an-ip", listOf("1.2.3.4"), local))
    }

    @Test
    fun nobodyTrusted() {
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", listOf("1.2.3.4"), emptySet()))
    }
}
