package net.sitekings.hermeshq.chat.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `Tests/Chat/Transcript/LinkAndMathTests` (parsing) and the public-host rules. */
class LinkPreviewParsingTest {
    @Test fun titles() {
        assertEquals("Example Domain", LinkPreviewParsing.titleFromHtml("<html><head><title> Example \n Domain </title></head>"))
        assertEquals("Tom & Jerry — 😀 — caf&eacute;", LinkPreviewParsing.titleFromHtml("<title>Tom &amp; Jerry &#8212; &#x1F600; &mdash; caf&eacute;</title>"))
        assertEquals("From OG", LinkPreviewParsing.titleFromHtml("<title></title><meta property=\"og:title\" content=\"From OG\">"))
        assertEquals("From Twitter", LinkPreviewParsing.titleFromHtml("<meta name='twitter:title' content='From Twitter'>"))
        for (bad in listOf("Just a moment...", "Sign in - Google Accounts", "404 Error", "Access Denied")) {
            assertEquals("", LinkPreviewParsing.titleFromHtml("<title>$bad</title>"))
        }
        assertEquals("", LinkPreviewParsing.titleFromHtml(""))
        assertEquals(240, LinkPreviewParsing.titleFromHtml("<title>" + "t".repeat(500) + "</title>").length)
        assertEquals("abcgnp.exe", LinkPreviewParsing.titleFromHtml("<title>abc‮gnp.exe</title>"))
        assertEquals("", LinkPreviewParsing.titleFromHtml(" ".repeat(256 * 1024) + "<title>Too late</title>"))
        assertTrue(LinkPreviewParsing.isSignInArrival("accounts.google.com", "/x"))
        assertTrue(LinkPreviewParsing.isSignInArrival("example.com", "/login"))
        assertFalse(LinkPreviewParsing.isSignInArrival("example.com", "/blog"))
    }

    @Test fun iconCandidatesAreRankedAndHttpsOnly() {
        val html = """
            <link rel="icon" href="/small.png" sizes="16x16">
            <link rel="icon" href="/big.png" sizes="192x192">
            <link rel="apple-touch-icon" href="touch.png">
            <link rel="mask-icon" href="/mask.svg">
            <link rel="icon" href="http://insecure.example/i.png">
            <link rel="stylesheet" href="/s.css">
        """.trimIndent()
        assertEquals(listOf("https://example.com/mask.svg", "https://example.com/big.png", "https://example.com/a/touch.png",
            "https://example.com/apple-touch-icon.png", "https://example.com/favicon.ico"),
            LinkPreviewParsing.iconCandidates(html, "https://example.com/a/page"))
        assertEquals(listOf("https://example.com/apple-touch-icon.png", "https://example.com/favicon.ico", "https://example.com/favicon.png"),
            LinkPreviewParsing.iconCandidates("", "https://example.com/x"))
    }

    @Test fun imageMagic() {
        fun padded(vararg b: Int) = ByteArray(64).also { a -> b.forEachIndexed { i, v -> a[i] = v.toByte() } }
        assertEquals("image/png", LinkPreviewParsing.imageMime(padded(0x89, 0x50, 0x4E, 0x47)))
        assertEquals("image/jpeg", LinkPreviewParsing.imageMime(padded(0xFF, 0xD8, 0xFF)))
        assertEquals("image/gif", LinkPreviewParsing.imageMime(padded(0x47, 0x49, 0x46, 0x38)))
        assertEquals("image/x-icon", LinkPreviewParsing.imageMime(padded(0, 0, 1, 0)))
        assertEquals("image/webp", LinkPreviewParsing.imageMime(padded(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)))
        assertEquals("", LinkPreviewParsing.imageMime(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        assertEquals("", LinkPreviewParsing.imageMime("<html><body>blocked</body></html>                         ".toByteArray(), "image/png"))
        assertEquals("image/svg+xml", LinkPreviewParsing.imageMime("<svg xmlns='http://www.w3.org/2000/svg'></svg>            ".toByteArray()))
    }

    @Test fun bareLinkLabels() {
        assertEquals("example.com/docs/guide…", LinkPreviewParsing.bareLinkLabel(null, "https://www.example.com/docs/guide/?a=1#top"))
        assertEquals("example.com", LinkPreviewParsing.bareLinkLabel(null, "https://example.com/"))
        assertEquals("example.com:8443/x", LinkPreviewParsing.bareLinkLabel(null, "https://example.com:8443/x"))
        assertEquals("Example Domain · example.com", LinkPreviewParsing.bareLinkLabel("Example Domain", "https://example.com/"))
        assertEquals("Docs | example.com", LinkPreviewParsing.bareLinkLabel("Docs | example.com", "https://www.example.com/x"))
        assertEquals("example.com/a", LinkPreviewParsing.bareLinkLabel(" ", "https://example.com/a"))
        assertEquals("example.com/a b", LinkPreviewParsing.bareLinkLabel(null, "https://example.com/a%20b"))
        assertEquals("example.com/日本", LinkPreviewParsing.bareLinkLabel(null, "https://example.com/%E6%97%A5%E6%9C%AC"))
    }

    @Test fun loneAddresses() {
        assertEquals("https://example.com/docs", LinkPreviewParsing.loneWebAddress("  https://example.com/docs \n"))
        assertNull(LinkPreviewParsing.loneWebAddress("See https://example.com/docs"))
        assertNull(LinkPreviewParsing.loneWebAddress("http://example.com/"))
        assertNull(LinkPreviewParsing.loneWebAddress("https://localhost/"))
    }

    @Test fun onlyPublicHttpsHosts() {
        assertTrue(PublicHosts.publicHttps("https://example.com/"))
        assertTrue(PublicHosts.publicHttps("https://93.184.216.34/"))
        for (no in listOf("http://example.com/", "https://printer.local/", "https://box.tail1234.ts.net/", "https://10.0.0.1/",
            "https://127.0.0.1/", "https://192.168.1.2/", "https://100.64.1.1/", "https://example.com:8443/", "https://user@example.com/",
            "https://localhost/", "https://router.lan./")) assertFalse(no, PublicHosts.publicHttps(no))
    }
}
