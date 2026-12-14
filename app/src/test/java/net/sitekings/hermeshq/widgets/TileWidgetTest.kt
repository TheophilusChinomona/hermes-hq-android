package net.sitekings.hermeshq.widgets

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.onboarding.FirstRun
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import javax.crypto.KeyGenerator

/**
 * Ported from upstream Tests/Widgets/TileWidgetTests.swift (keys, order, the default tile, links, the writer's index)
 * plus the Android widget: its states drawn, the store, the tap's route, and Try the Demo's tiles in the picker.
 * Pictures go to build/shots/widgets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class TileWidgetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/widgets"
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun clean() { TileWidgetStore(app).clearForTests(); TileWidgetRoute.resetForTests(); TileWidgetWriter.resetForTests(); FirstRun.resetForTests() }
    @After fun after() { TileWidgetStore(app).clearForTests(); TileWidgetRoute.resetForTests(); TileWidgetWriter.drawPictures = true }

    private fun tile(id: String, page: String = TileWidgetIndex.MAIN_PAGE) = TileWidgetIndex.Tile(id, "pin-$id", id, "Otto", "otto", page, page, 0)
    private fun index(tiles: List<TileWidgetIndex.Tile>) = TileWidgetIndex(TileWidgetIndex.State.LIVE, TileWidgetIndex.key("acct"), tiles)

    @Test fun keysAreShortStableAndCarryNoPath() {
        val key = TileWidgetIndex.key("otto\u001F/Users/me/dashboards/agenda.html")
        assertEquals(16, key.length)
        assertTrue(key.all { it in "0123456789abcdef" })
        assertEquals(key, TileWidgetIndex.key("otto\u001F/Users/me/dashboards/agenda.html"))
        assertNotEquals(key, TileWidgetIndex.key("otto\u001F/Users/me/dashboards/agenda2.html"))
        assertTrue(WidgetLink.valid(key))
        // FNV-1a 64's own vectors: the same digits as iOS.
        assertEquals("cbf29ce484222325", TileWidgetIndex.key(""))
        assertEquals("af63dc4c8601ec8c", TileWidgetIndex.key("a"))
    }

    @Test fun tilesFollowTheTilesPageOrder() {
        val tiles = listOf(tile("p2a", "p2"), tile("m1"), tile("p1a", "p1"), tile("m2"), tile("p2b", "p2"), tile("lost", "deleted"))
        val ordered = TileWidgetIndex.ordered(tiles, listOf("main", "p1", "p2"))
        assertEquals(listOf("m1", "m2", "p1a", "p2a", "p2b", "lost"), ordered.map { it.id })
        assertEquals((0 until 6).toList(), ordered.map { it.order })
        assertEquals("the pages' own order", listOf("p2a", "p2b"), TileWidgetIndex.ordered(tiles, listOf("p2", "main", "p1")).take(2).map { it.id })
    }

    @Test fun aWidgetWithNoTileShowsMainsFirst() {
        assertEquals("m", index(listOf(tile("x", "p1"), tile("m"))).defaultTile?.id)
        assertEquals("x", index(listOf(tile("x", "p1"))).defaultTile?.id)
        assertNull(index(emptyList()).defaultTile)
        assertEquals("b", index(listOf(tile("a"), tile("b"))).tile("b")?.id)
        assertNull("a removed tile: none (the widget says so)", index(listOf(tile("a"))).tile("removed"))
    }

    @Test fun everyLinkRoundTrips() {
        for (link in listOf(WidgetLink.Tile("0123456789abcdef", "fedcba9876543210"), WidgetLink.Tiles, WidgetLink.Open)) {
            assertEquals(link, WidgetLink.parse(link.url()))
            assertEquals("the scheme in any case", link, WidgetLink.parse(link.url("HERMES")))
        }
    }

    @Test fun otherLinksAreNotOurs() {
        assertNull(WidgetLink.parse("hermes://widget/tile?id=abc&account=def", scheme = "hermesdev"))
        assertNull(WidgetLink.parse("hermes://job/tile?id=abc&account=def"))
        assertNull(WidgetLink.parse("hermes://widget/tile?id=../../etc&account=def"))
        assertNull("no account", WidgetLink.parse("hermes://widget/tile?id=abc"))
        assertNull(WidgetLink.parse("hermes://widget/reboot"))
        assertFalse(WidgetLink.valid("a".repeat(161)))
    }

    @Test fun theIndexHasThePageTilesInTheTilesOrder() {
        val doc = Tiles.decode(Json.parseToJsonElement("""{"data":{"pins":[
            {"id":"w","kind":"file","value":"/Users/me/dashboards/weather.html","profile":"ivy","page":"home"},
            {"id":"p","kind":"file","value":"/Users/me/photo.png","profile":"otto"},
            {"id":"a","kind":"file","value":"/Users/me/dashboards/agenda.html","profile":"otto","title":"Today's Agenda"},
            {"id":"s","kind":"link","value":"https://example.com/page.html","profile":"otto"}],
            "pages":[{"id":"main","name":"Main"},{"id":"home","name":"Home"}]}}"""))!!
        val index = TileWidgetIndex.of(doc, emptyList(), "https://hq.example.com|me")
        assertEquals(TileWidgetIndex.State.LIVE, index.state)
        assertEquals(TileWidgetIndex.key("https://hq.example.com|me"), index.account)
        assertEquals("pages only, Main first; a picture and a link left out", listOf("a", "w"), index.tiles.map { it.pin })
        assertEquals("Today's Agenda", index.tiles.first().name)
        assertEquals(TileWidgetIndex.MAIN_PAGE, index.tiles.first().page)
        assertEquals("Home", index.tiles.last().pageName)
        assertTrue("no path in a widget's settings", index.tiles.all { !it.id.contains("/") })
        val json = index.json().toString()
        assertFalse("no path, no address in the store", json.contains("/Users/") || json.contains("hq.example.com"))
        assertEquals(index.tiles.map { it.copy(pin = "") }, TileWidgetIndex.from(Json.parseToJsonElement(json))?.tiles)
        assertFalse("no pin id (it may hold a path)", json.contains("\"pin\""))
    }

    @Test fun everyStateHasIOSWords() {
        val idx = index(listOf(tile("a"), tile("b")))
        assertEquals(TileWidgetContent.SignedOut, TileWidgetContent.of(null, null) { true })
        assertEquals(TileWidgetContent.SignedOut, TileWidgetContent.of(TileWidgetIndex.signedOut(), "a") { true })
        assertEquals(TileWidgetContent.NoTiles, TileWidgetContent.of(index(emptyList()), null) { true })
        assertEquals(TileWidgetContent.Removed, TileWidgetContent.of(idx, "gone") { true })
        assertEquals(TileWidgetContent.Picture("b"), TileWidgetContent.of(idx, "b") { true })
        assertEquals(TileWidgetContent.NotDrawn("a", "Otto"), TileWidgetContent.of(idx, null) { false })
        assertEquals("Otto · Drawn when you open HQ", TileWidgetCopy.notDrawn("Otto"))
        assertEquals(WidgetLink.Tile("a", idx.account), TileWidgetContent.link(idx, null))
        assertEquals(WidgetLink.Tiles, TileWidgetContent.link(idx, "gone"))
        assertEquals(WidgetLink.Open, TileWidgetContent.link(null, null))
    }

    @Test fun theStoreKeepsOnlyTheAccountsPicturesAndSignOutLeavesNone() {
        val store = TileWidgetStore(app)
        val idx = index(listOf(tile("aaaa"), tile("bbbb")))
        assertTrue(store.write(idx))
        assertFalse("unchanged: nothing redrawn", store.write(idx))
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        assertTrue(store.savePicture("aaaa", false, jpeg))
        assertFalse("the same picture again: unchanged", store.savePicture("aaaa", false, jpeg))
        assertFalse("not a JPEG: refused", store.savePicture("bbbb", false, byteArrayOf(1, 2, 3, 4, 5)))
        assertFalse("a key that isn't one: refused", store.savePicture("../x", false, jpeg))
        assertTrue(store.hasPicture("aaaa")); assertFalse(store.hasPicture("bbbb"))
        store.write(index(listOf(tile("bbbb"))))
        assertFalse("a removed tile's picture goes", store.hasPicture("aaaa"))
        store.savePicture("bbbb", true, jpeg)
        store.signOut()
        assertEquals(TileWidgetIndex.State.SIGNED_OUT, store.index()?.state)
        assertFalse(store.hasPicture("bbbb"))
        store.choose(7, "bbbb"); assertEquals("bbbb", store.choice(7)); store.forget(7); assertNull(store.choice(7))
    }

    @Test fun theRemoteRouteAsksAsIOSAndKnowsWhenItIsMissing() {
        val q = TileWidgetRemote.query("/d/a.html", "otto", 40, 400, dark = true, scale = 5).toMap()
        assertEquals(mapOf("path" to "/d/a.html", "width" to "60", "height" to "400", "theme" to "dark", "scale" to "3", "profile" to "otto"), q)
        assertFalse("the default bot isn't named", TileWidgetRemote.query("/a.html", "default", 100, 100, false, 2).toMap().containsKey("profile"))
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 0)
        assertEquals(TileWidgetRemote.Outcome.UNSUPPORTED, TileWidgetRemote.outcome(404, null))
        assertEquals(TileWidgetRemote.Outcome.UNSUPPORTED, TileWidgetRemote.outcome(501, null))
        assertEquals(TileWidgetRemote.Outcome.UNSUPPORTED, TileWidgetRemote.outcome(405, null))
        assertEquals(TileWidgetRemote.Outcome.UNAVAILABLE, TileWidgetRemote.outcome(500, null))
        assertEquals(TileWidgetRemote.Outcome.UNAVAILABLE, TileWidgetRemote.outcome(200, byteArrayOf(1, 2, 3, 4, 5)))
        assertEquals(TileWidgetRemote.Outcome.PICTURE, TileWidgetRemote.outcome(200, jpeg))
    }

    @Test fun aTapOpensItsTileOnlyOnItsAccountAndOnlyWhileFresh() {
        val doc = Tiles.decode(Json.parseToJsonElement("""{"data":{"pins":[{"id":"pin-1","kind":"file","value":"/d/a.html","profile":"otto"}]}}"""))!!
        val account = "https://hq.example.com|me"
        val link = WidgetLink.Tile(TileWidgetIndex.key("pin-1"), TileWidgetIndex.key(account)).url()
        assertTrue(TileWidgetRoute.take(link, now = 1_000))
        assertTrue(TileWidgetRoute.showTiles(TileWidgetRoute.pending.value, now = 2_000))
        assertEquals("pin-1", TileWidgetRoute.pinFor(doc.pins, account, now = 2_000)?.id)
        assertNull("spent", TileWidgetRoute.pending.value)
        TileWidgetRoute.take(link, now = 1_000)
        assertNull("another account's: Tiles alone", TileWidgetRoute.pinFor(doc.pins, "https://other.example.com|me", now = 2_000))
        TileWidgetRoute.take(link, now = 1_000)
        assertFalse("a stale tap opens nothing", TileWidgetRoute.showTiles(TileWidgetRoute.pending.value, now = 1_000 + TileWidgetRoute.LIFETIME_MS))
        assertNull(TileWidgetRoute.pinFor(doc.pins, account, now = 1_000 + TileWidgetRoute.LIFETIME_MS))
        assertTrue("ours, even unread: never “isn't available”", TileWidgetRoute.take("hermes://widget/reboot"))
        assertNull(TileWidgetRoute.pending.value)
        assertTrue(TileWidgetRoute.take("hermes://widget/open")); assertNull("open: the app as it was", TileWidgetRoute.pending.value)
        assertFalse(TileWidgetRoute.take("hermes://session/abc"))
    }

    // MARK: Pictures

    private fun drawWidget(name: String, store: TileWidgetStore, widgetId: Int, wDp: Int = 170, hDp: Int = 170) {
        val activity = rule.activity
        val px = activity.resources.displayMetrics.density
        val holder = FrameLayout(activity)
        val parent = FrameLayout(activity).apply { setBackgroundColor(0xFF6B8FB5.toInt()); setPadding(40, 40, 40, 40) }
        rule.runOnUiThread {
            val view = TileWidgetProvider.views(activity, store, widgetId).apply(activity, holder)
            parent.addView(view, ViewGroup.LayoutParams((wDp * px).toInt(), (hDp * px).toInt()))
            activity.setContentView(parent)
        }
        rule.waitForIdle()
        parent.captureRoboImage("$dir/$name.png")
    }

    @Test fun theWidgetsStates() {
        val store = TileWidgetStore(app)
        drawWidget("1-signed-out", store, 1)
        val idx = index(listOf(TileWidgetIndex.Tile("aaaa", "pin-a", "Revenue This Week", "Ledger", "ledger", "main", "Main", 0)))
        store.write(idx)
        drawWidget("2-not-drawn", store, 1)
        store.choose(2, "gone")
        drawWidget("3-removed", store, 2)
        store.write(index(emptyList()))
        drawWidget("4-no-tiles", store, 1)
        store.write(idx)
        val bitmap = Bitmap.createBitmap(510, 510, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF30D158.toInt()) }
        assertTrue(store.savePicture("aaaa", false, bitmap))
        drawWidget("5-picture", store, 1, 350, 170)
        val shown = rule.activity.findViewById<View>(net.sitekings.hermeshq.R.id.widget_tile_picture)
        assertEquals(View.VISIBLE, shown.visibility)
    }

    private fun pump(seconds: Double, until: () -> Boolean = { false }): Boolean {
        repeat((seconds * 4).toInt().coerceAtLeast(1)) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    @Test fun tryTheDemoWritesItsTilesAndThePickerShowsThem() {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        AppPrefs.get(app).setThemeMode(ThemeMode.LIGHT)
        FirstRun.init(app); FirstRun.signedInBefore = true
        TileWidgetWriter.drawPictures = false
        val model = AppModel(app)
        rule.setContent { HermesTheme { AppHost(model) } }
        model.launch()
        assertTrue(pump(10.0) { model.phase.value is AppModel.Phase.SignedOut })
        rule.onAllNodesWithText("Try the Demo")[0].performClick()
        model.onForeground()
        assertTrue("the demo signs in", pump(20.0) { model.phase.value is AppModel.Phase.SignedIn })
        val store = TileWidgetStore(app)
        TileWidgetWriter.refresh(rule.activity, model)
        assertTrue("the demo's tiles are written", pump(20.0) { store.index()?.tiles?.isNotEmpty() == true })
        val index = store.index()!!
        assertEquals("the demo's two page tiles", 2, index.tiles.size)
        assertTrue(index.tiles.all { it.name.isNotBlank() && it.bot.isNotBlank() })
        assertTrue("its bot by name, not profile", index.tiles.none { it.bot == it.profile })
        assertTrue("only invented, no path", index.json().toString().let { !it.contains("/home/demo") })
        TileWidgetRoute.resetForTests()
        val picker = createPicker(index)
        assertTrue(picker)
    }

    private fun createPicker(index: TileWidgetIndex): Boolean {
        rule.activity.setContentView(androidx.compose.ui.platform.ComposeView(rule.activity).apply {
            setContent { HermesTheme { TileWidgetPicker(index, null, onPick = {}, onCancel = {}) } }
        })
        rule.waitForIdle()
        captureScreenRoboImage("$dir/6-picker-demo.png")
        return rule.onAllNodesWithText("Choose a Tile").fetchSemanticsNodes().isNotEmpty()
    }
}
