package net.sitekings.hermeshq

import net.sitekings.hermeshq.update.UpdateFeed
import net.sitekings.hermeshq.update.UpdateInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class UpdateFeedTest {
    private val sha = "a".repeat(64)

    private fun feed(apk: String = "hq-500.apk", extra: String = "", sha256: String = sha, code: String = "500") =
        """{"versionCode": $code, "versionName": "0.1.0 (20261213.1200)", "apk": "$apk", "sha256": "$sha256", "size": 1234$extra}"""

    @Test fun goodFeedParses() {
        val info = UpdateFeed.parse(feed(extra = ""","notes":"Fixes.","minSdk":28,"future":true"""), "https://files.example.com/hq/update.json")
        assertEquals(500, info.versionCode)
        assertEquals("0.1.0 (20261213.1200)", info.versionName)
        assertEquals("https://files.example.com/hq/hq-500.apk", info.apkUrl)
        assertEquals(sha, info.sha256)
        assertEquals(1234L, info.size)
        assertEquals("Fixes.", info.notes)
        assertEquals(28, info.minSdk)
    }

    @Test fun optionalFieldsMayBeNullOrAbsent() {
        val info = UpdateFeed.parse(feed(extra = ""","notes":null"""), "https://files.example.com/hq/update.json")
        assertNull(info.notes)
        assertNull(info.minSdk)
    }

    @Test fun relativeAndAbsoluteApkAddresses() {
        val base = "http://10.0.0.5/hq/update.json"
        assertEquals("http://10.0.0.5/hq/hq-500.apk", UpdateFeed.parse(feed(), base).apkUrl)
        assertEquals("http://10.0.0.5/builds/hq.apk", UpdateFeed.parse(feed(apk = "../builds/hq.apk"), base).apkUrl)
        assertEquals("http://10.0.0.5/x.apk", UpdateFeed.parse(feed(apk = "/x.apk"), base).apkUrl)
        assertEquals("https://cdn.example.com/hq.apk", UpdateFeed.parse(feed(apk = "https://cdn.example.com/hq.apk"), base).apkUrl)
    }

    @Test fun httpOnlyOnTheLan() {
        listOf("http://10.0.0.5/hq/update.json", "http://172.16.4.2/u.json", "http://172.31.0.1/u.json", "http://192.168.1.20:8080/u.json", "http://mac-studio.local/hq/update.json")
            .forEach { assertEquals(it, UpdateFeed.checkUrl(it).toString()) }
        listOf("http://example.com/update.json", "http://8.8.8.8/u.json", "http://172.32.0.1/u.json", "http://100.64.0.1/u.json", "http://localhost/u.json", "http://192.169.0.1/u.json", "http://.local/u.json")
            .forEach { url -> assertThrows(url, UpdateFeed.Invalid::class.java) { UpdateFeed.checkUrl(url) } }
        // An http APK named by an https feed on the public internet is refused too.
        assertThrows(UpdateFeed.Invalid::class.java) { UpdateFeed.parse(feed(apk = "http://example.com/hq.apk"), "https://files.example.com/hq/update.json") }
    }

    @Test fun badAddressesRejected() {
        listOf("ftp://10.0.0.5/u.json", "update.json", "https://user:pw@example.com/u.json", "file:///sdcard/u.json", "", "https://")
            .forEach { url -> assertThrows(url, UpdateFeed.Invalid::class.java) { UpdateFeed.checkUrl(url) } }
    }

    @Test fun badFeedsRejected() {
        val base = "https://files.example.com/hq/update.json"
        listOf(
            feed(sha256 = "abc"), feed(sha256 = "g".repeat(64)), feed(sha256 = sha + "0"),
            feed(code = "0"), feed(code = "-3"), feed(code = "\"500\""), feed(code = "1.5"), feed(code = "99999999999"),
            feed(apk = ""),
            """{"versionCode":1,"versionName":"x","apk":"a.apk","sha256":"$sha","size":0}""",
            """{"versionCode":1,"versionName":"x","apk":"a.apk","sha256":"$sha","size":"12"}""",
            """{"versionCode":1,"versionName":"","apk":"a.apk","sha256":"$sha","size":12}""",
            """{"versionCode":1,"apk":"a.apk","sha256":"$sha","size":12}""",
            feed(extra = ""","minSdk":"28""""), feed(extra = ""","notes":["x"]"""),
            "[]", "not json", "",
        ).forEach { text -> assertThrows(text, UpdateFeed.Invalid::class.java) { UpdateFeed.parse(text, base) } }
        // The feed's own address is checked too.
        assertThrows(UpdateFeed.Invalid::class.java) { UpdateFeed.parse(feed(), "http://example.com/update.json") }
    }

    @Test fun upperCaseShaIsNormalised() {
        assertEquals("ab".repeat(32), UpdateFeed.parse(feed(sha256 = "AB".repeat(32)), "https://e.com/u.json").sha256)
    }

    @Test fun versionComparison() {
        val info = UpdateInfo(500, "n", "https://e.com/a.apk", sha, 1, null, null)
        assertTrue(UpdateFeed.isNewer(info, 499, 34))
        assertFalse(UpdateFeed.isNewer(info, 500, 34))
        assertFalse(UpdateFeed.isNewer(info, 501, 34))
        assertTrue(UpdateFeed.isNewer(info.copy(minSdk = 34), 1, 34))
        assertFalse(UpdateFeed.isNewer(info.copy(minSdk = 35), 1, 34))
    }

    @Test fun hostOnlyForDisplay() {
        assertEquals("files.example.com", UpdateFeed.displayHost("https://files.example.com/hq/update.json?token=secret"))
        assertEquals("Not Set", UpdateFeed.displayHost("nonsense"))
    }

    /**
     * The update.json tools/publish-update.sh wrote parses, and its size and SHA-256 match the APK beside it.
     * HQ_PUBLISHED_FEED=<dir>/update.json; skipped without it.
     */
    @Test fun publishedFeedMatchesItsApk() {
        val path = System.getenv("HQ_PUBLISHED_FEED")
        assumeTrue("HQ_PUBLISHED_FEED not set", !path.isNullOrBlank())
        val file = File(path!!)
        val text = file.readText()
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(text).let { it as kotlinx.serialization.json.JsonObject }.keys
        assertEquals(setOf("versionCode", "versionName", "apk", "sha256", "size", "notes", "minSdk"), keys)
        val info = UpdateFeed.parse(text, "http://10.0.0.5/hq/update.json")
        assertTrue(info.apkUrl, info.apkUrl.matches(Regex("""http://10\.0\.0\.5/hq/hq-\d+\.apk""")))
        assertTrue(info.versionName, info.versionName.matches(Regex("""\d+\.\d+\.\d+""")))
        assertTrue("notes from CHANGELOG.md", !info.notes.isNullOrBlank())
        val apk = File(file.parentFile, "hq-${info.versionCode}.apk")
        assertTrue("APK beside the feed", apk.isFile)
        assertEquals(apk.length(), info.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(apk.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(digest, info.sha256)
    }
}
