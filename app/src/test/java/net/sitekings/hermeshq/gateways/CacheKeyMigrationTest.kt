package net.sitekings.hermeshq.gateways

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Caches once named by a 32-bit `hashCode()` move to full-key names: a name one saved gateway owns moves to it; a name two
 * saved gateways share (a real collision) or no saved gateway owns is dropped, never handed to either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CacheKeyMigrationTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    // "Aa" and "BB" share a Java hashCode: two account keys that collide.
    private val twinA = "https://a.example.com\nAa"
    private val twinB = "https://a.example.com\nBB"
    private val solo = "https://solo.example.com\nqa"

    @Before fun clean() {
        app.filesDir.deleteRecursively(); app.filesDir.mkdirs()
        listOf("session_unread", "unread", CacheKeyMigration.MARKER_PREFS).forEach { prefs(it).edit().clear().commit() }
    }

    private fun file(path: String, text: String) = File(app.filesDir, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test fun keysCollideAsTheTestAssumes() {
        assertEquals(twinA.hashCode(), twinB.hashCode())
        assertNotEquals(AccountScope.id(twinA), AccountScope.id(twinB))
        assertEquals(64, AccountScope.id(solo).length)
    }

    @Test fun movesWhatOneGatewayOwnsAndDropsWhatIsAmbiguous() {
        val soloOld = solo.hashCode(); val twinOld = twinA.hashCode(); val orphan = "https://gone.example.com\nqa".hashCode()
        file("lists/roster-$soloOld.json", "solo-roster")
        file("lists/latest-$soloOld.json", "solo-latest")
        file("botphotos-$soloOld/index.json", "solo-photos")
        file("lists/roster-$twinOld.json", "twin-roster")
        file("botphotos-$twinOld/index.json", "twin-photos")
        file("lists/roster-$orphan.json", "orphan")
        file("lists/notes.json", "not a cache")
        prefs("session_unread").edit().putString("$soloOld", "solo-read").putString("$twinOld", "twin-read").commit()
        prefs("unread").edit()
            .putBoolean("u|$soloOld|default", true).putLong("b|$soloOld|default", 42L)
            .putBoolean("u|$twinOld|default", true).putLong("b|$twinOld|default", 7L).commit()

        val report = CacheKeyMigration(app).runIfNeeded(listOf(solo, twinA, twinB))!!

        val s = AccountScope.id(solo)
        assertEquals("solo-roster", File(app.filesDir, "lists/roster-$s.json").readText())
        assertEquals("solo-latest", File(app.filesDir, "lists/latest-$s.json").readText())
        assertEquals("solo-photos", File(app.filesDir, "botphotos-$s/index.json").readText())
        assertEquals("solo-read", prefs("session_unread").getString(s, null))
        assertTrue(prefs("unread").getBoolean("u|$s|default", false))
        assertEquals(42L, prefs("unread").getLong("b|$s|default", -1))

        // The collided name is gone and neither twin got it.
        for (twin in listOf(twinA, twinB)) {
            val t = AccountScope.id(twin)
            assertFalse(File(app.filesDir, "lists/roster-$t.json").exists())
            assertFalse(File(app.filesDir, "botphotos-$t").exists())
            assertNull(prefs("session_unread").getString(t, null))
            assertFalse(prefs("unread").contains("u|$t|default"))
            assertFalse(prefs("unread").contains("b|$t|default"))
        }
        // No old names are left; unrelated files stay.
        assertFalse(File(app.filesDir, "lists/roster-$twinOld.json").exists())
        assertFalse(File(app.filesDir, "botphotos-$twinOld").exists())
        assertFalse(File(app.filesDir, "lists/roster-$orphan.json").exists())
        assertTrue(File(app.filesDir, "lists/notes.json").exists())
        assertTrue(prefs("session_unread").all.keys.none { it == "$soloOld" || it == "$twinOld" })
        assertTrue(prefs("unread").all.keys.none { it.contains("|$soloOld|") || it.contains("|$twinOld|") })
        assertEquals(CacheKeyMigration.Report(moved = 6, dropped = 6), report)
    }

    @Test fun runsOnceAndAnExistingNewCacheWins() {
        val s = AccountScope.id(solo)
        file("lists/roster-${solo.hashCode()}.json", "old")
        file("lists/roster-$s.json", "new")
        val m = CacheKeyMigration(app)
        assertNull(m.runIfNeeded(emptyList()))                  // nothing saved yet: waits
        assertTrue(File(app.filesDir, "lists/roster-${solo.hashCode()}.json").exists())
        m.runIfNeeded(listOf(solo))
        assertEquals("new", File(app.filesDir, "lists/roster-$s.json").readText())
        assertFalse(File(app.filesDir, "lists/roster-${solo.hashCode()}.json").exists())
        // A second run does nothing, even with an old-named file back.
        file("lists/roster-${solo.hashCode()}.json", "late")
        assertNull(m.runIfNeeded(listOf(solo)))
        assertEquals("new", File(app.filesDir, "lists/roster-$s.json").readText())
    }
}
