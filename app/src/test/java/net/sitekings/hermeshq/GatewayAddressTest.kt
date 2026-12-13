package net.sitekings.hermeshq

import net.sitekings.hermeshq.net.GatewayAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayAddressTest {
    @Test fun typedAddressesPickScheme() {
        assertEquals("https://hermes.example.com", GatewayAddress.normalizeTyped("hermes.example.com"))
        assertEquals("http://192.168.1.20:9119", GatewayAddress.normalizeTyped("192.168.1.20:9119"))
        assertEquals("http://box.local", GatewayAddress.normalizeTyped(" box.local "))
        assertEquals("https://Host.example.com", GatewayAddress.normalizeTyped("HTTPS://Host.example.com"))
    }

    @Test fun cleartextOnlyForPrivateHosts() {
        listOf("127.0.0.1", "10.0.0.5", "172.16.0.1", "192.168.0.9", "100.64.1.1", "localhost", "box.local", "node.tail1234.ts.net", "[::1]", "fd00::1")
            .forEach { assertTrue(it, GatewayAddress.cleartextAllowed(it)) }
        listOf("example.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "2001:db8::1")
            .forEach { assertFalse(it, GatewayAddress.cleartextAllowed(it)) }
    }

    @Test fun validation() {
        assertEquals("https://hermes.example.com/proxy", GatewayAddress.validated("https://Hermes.Example.com/proxy/"))
        assertEquals("insecure-url", assertThrows(GatewayAddress.Invalid::class.java) { GatewayAddress.validated("http://example.com") }.code)
        assertEquals("invalid-url", assertThrows(GatewayAddress.Invalid::class.java) { GatewayAddress.validated("https://u:p@example.com") }.code)
        assertEquals("invalid-url", assertThrows(GatewayAddress.Invalid::class.java) { GatewayAddress.validated("https://example.com/?x=1") }.code)
        assertEquals("invalid-url", assertThrows(GatewayAddress.Invalid::class.java) { GatewayAddress.validated("ftp://example.com") }.code)
    }

    @Test fun endpointsStayUnderBase() {
        assertEquals(
            "https://example.com/proxy/api/sessions?profile=a%2Bb&q=x%20y",
            GatewayAddress.endpoint("https://example.com/proxy", "/api/sessions", listOf("profile" to "a+b", "q" to "x y")).toString(),
        )
        assertThrows(IllegalArgumentException::class.java) { GatewayAddress.endpoint("https://example.com", "//evil.example.net/x") }
        assertThrows(IllegalArgumentException::class.java) { GatewayAddress.endpoint("https://example.com/proxy", "/../api") }
        assertEquals("wss://example.com/api/ws?profile=default&ticket=t1", GatewayAddress.socketUrl("https://example.com", "default", "t1"))
        assertEquals("ws://10.0.2.2:9720/api/ws?profile=ivy&ticket=t2", GatewayAddress.socketUrl("http://10.0.2.2:9720", "ivy", "t2"))
    }

    @Test fun tailnetOnly() {
        assertTrue(GatewayAddress.isTailnetOnly("http://100.101.102.103:9119"))
        assertTrue(GatewayAddress.isTailnetOnly("http://box.tail1234.ts.net"))
        assertFalse(GatewayAddress.isTailnetOnly("https://box.tail1234.ts.net"))
        assertFalse(GatewayAddress.isTailnetOnly("http://192.168.1.2"))
    }
}
