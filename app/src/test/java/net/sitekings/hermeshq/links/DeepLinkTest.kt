package net.sitekings.hermeshq.links

import net.sitekings.hermeshq.links.DeepLink.Param
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of upstream Tests/Chat/Transcript/TranscriptPortsTests.swift DeepLinkTests, plus the connect link's rules. */
class DeepLinkTest {
    private fun parse(text: String?) = DeepLink.parse(text)

    @Test fun sessionAndConnectKeepTheirRules() {
        assertEquals(DeepLink.Session("abc_123-x"), parse("hermes://session/abc_123-x"))
        assertNull(parse("hermes://session/abc?x=1"))
        assertNull(parse("hermes://session/a%2Fb"))
        assertNull(parse("hermes://session/" + "a".repeat(161)))
        assertEquals(DeepLink.Connect("https://gw.example.com"), parse("hermes://connect?url=https://gw.example.com"))
        assertNull(parse("https://example.com/session/abc"))
    }

    @Test fun otherKindsAreParsedWithinTheBounds() {
        assertEquals(DeepLink.Other("blueprint", "weekly", listOf(Param("team", "core"))), parse("hermes://blueprint/weekly?team=core"))
        assertEquals(DeepLink.Other("nonsense", "x", emptyList()), parse("hermes://nonsense/x"))
        assertEquals(DeepLink.Other("skill", "install", listOf(Param("identifier", "acme/tool"))), parse("hermes://skill/install?identifier=acme/tool"))
        assertNull(parse("hermes://Bad_Kind/x"))
        assertNull(parse("hermes://-bad/x"))
        assertNotNull(parse("hermes://" + "k".repeat(64) + "/x"))
        assertNull(parse("hermes://" + "k".repeat(65) + "/x"))
        assertNotNull(parse("hermes://open/" + "n".repeat(1024)))
        assertNull(parse("hermes://open/" + "n".repeat(1025)))
        assertNotNull(parse("hermes://x/y?" + (0 until 32).joinToString("&") { "k$it=v" }))
        assertNull(parse("hermes://x/y?" + (0 until 33).joinToString("&") { "k$it=v" }))
        assertNull(parse("hermes://x/y?" + "k".repeat(65) + "=v"))
        assertNotNull(parse("hermes://x/y?k=" + "v".repeat(16_384)))
        assertNull(parse("hermes://x/y?k=" + "v".repeat(16_385)))
        assertNull(parse("hermes://x/y?a=" + "v".repeat(16_000) + "&b=" + "v".repeat(16_000) + "&c=" + "v".repeat(2_000))) // over 32,768 bytes
        assertNull(parse("hermes://x/y?k=a%00b"))
        assertNull(parse("hermes://x/y%0Az"))
        assertNull(parse("hermes://x/y#frag"))
    }

    @Test fun aBlueprintLinkBecomesACommand() {
        assertEquals("/blueprint weekly team=core", DeepLink.blueprintCommand("weekly", listOf(Param("team", "core"))))
        assertEquals("/blueprint weekly b=\"two words\" a=1", DeepLink.blueprintCommand("weekly", listOf(Param("b", "two words"), Param("a", "1"))))
        assertNull(DeepLink.blueprintCommand("", emptyList()))
        assertEquals("That isn’t available on Android yet.", DeepLink.unavailable("Android"))
    }

    @Test fun theLastFourLinksWaitForSignIn() {
        val queue = DeepLinkQueue()
        for (n in 0 until 6) queue.hold("hermes://x/$n")
        assertEquals(listOf("2", "3", "4", "5"), queue.drain().map { it.substringAfterLast('/') })
        assertTrue(queue.drain().isEmpty())
    }

    /** A connect link only ever carries a plain https address (upstream NotificationRules.connectAddress). */
    @Test fun aConnectLinkCarriesOnlyAPlainHttpsAddress() {
        assertEquals(DeepLink.Connect("https://gw.example.com:8443"), parse("hermes://connect?url=https%3A%2F%2FGW.example.com%3A8443%2F"))
        assertEquals(DeepLink.Connect("https://gw.example.com"), parse("hermes://connect/?other=1&url=https://gw.example.com"))
        assertNull(parse("hermes://connect?url=http://gw.example.com"))
        assertNull(parse("hermes://connect?url=https://localhost"))
        assertNull(parse("hermes://connect?url=https://user:pw@gw.example.com"))
        assertNull(parse("hermes://connect?url=https://gw.example.com/path"))
        assertNull(parse("hermes://connect?url=https://gw.example.com/../etc"))
        assertNull(parse("hermes://connect?url=https://gw.example.com?x=1"))
        assertNull(parse("hermes://connect?url=https://gw.example.com%23frag"))
        assertNull(parse("hermes://connect?url=javascript:alert(1)"))
        assertNull(parse("hermes://connect?url=https://" + "a".repeat(300) + ".com"))
        assertNull(parse("hermes://connect"))
        assertNull(parse("hermes://connect?url=https://gw.example.com%0A"))
    }

    @Test fun brokenOrHostileInputIsIgnored() {
        assertNull(parse(null))
        assertNull(parse("hermes:session/abc"))
        assertNull(parse("hermes://session/abc def"))
        assertNull(parse("hermes://x/y?k=%zz"))
        assertNull(parse("hermes://x/y?k=%C3"))           // half a UTF-8 character
        assertNull(parse("hermes://user@session/abc"))
        assertNull(parse("hermes://session:80/abc"))
        assertNull(parse("hermes://session/../../data"))
        assertEquals(DeepLink.Session("abc"), parse("HERMES://session/abc"))
        assertEquals(DeepLink.Other("x", "a/b", emptyList()), parse("hermes://x/a%2Fb"))
    }
}
