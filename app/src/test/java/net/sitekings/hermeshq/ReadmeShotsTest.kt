package net.sitekings.hermeshq

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.Color as AColor
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.crypto.KeyGenerator

/**
 * The README's pictures (.github/readme/), taken from the real app in demo mode: Try the Demo on the sign-in screen,
 * then the Bots list, a chat, Sessions, a project, Jobs, a group chat, More, Capabilities and Status & Maintenance,
 * all from the built-in demo gateway's invented data. Each is framed as a phone; five make the wide hero.
 *
 * Skipped in the normal suite. Run:
 *   HQ_READMESHOTS=1 ./gradlew testDirectDebugUnitTest --tests '*ReadmeShotsTest*' --rerun
 * Raw captures go to app/build/readmeshots; the framed pictures to .github/readme. hero.png is then cut to 256 colours:
 *   ffmpeg -i hero.png -vf "split[a][b];[a]palettegen=reserve_transparent=1:stats_mode=full[p];[b][p]paletteuse=dither=sierra2_4a" out.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ReadmeShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val raw = File("build/readmeshots")
    private val out: File = listOf(File(".github"), File("../.github")).firstOrNull { it.isDirectory }?.let { File(it, "readme") }
        ?: File("build/readme")

    @Before fun gate() {
        assumeTrue("README screenshots: set HQ_READMESHOTS=1", System.getenv("HQ_READMESHOTS") == "1")
        raw.mkdirs(); out.mkdirs()
    }

    // ---- Driving the app ------------------------------------------------------------------------------------------

    /** Robolectric's main looper keeps its own clock: run it forward while the demo gateway answers on its threads. */
    private fun pump(seconds: Double, until: () -> Boolean = { false }): Boolean {
        repeat((seconds * 4).toInt().coerceAtLeast(1)) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String, seconds: Double = 30.0) = check(pump(seconds) { shows(text) }) { "\"$text\" never showed" }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text)[0].performClick()
        pump(1.5)
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tab(label: String) {
        rule.onAllNodes(isTab and hasText(label, substring = true))[0].performClick()
        pump(1.5)
    }

    /** The chat's activity pill (its content description is its words). */
    private val pill = SemanticsMatcher("activity pill") { node ->
        node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.any { "needs you" in it || "helper" in it.lowercase() } == true
    }

    private fun back() {
        androidx.test.espresso.Espresso.pressBack()
        pump(2.0)
    }

    private fun shot(name: String, settle: Double = 2.0) {
        pump(settle)
        rule.waitForIdle()
        captureScreenRoboImage(File(raw, "$name.png").path)
    }

    @Test fun a_tour() {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.DARK)
        net.sitekings.hermeshq.settings.AppearancePrefs.get(app).setWorkingRing(true)
        // The README shows the sign-in form: this phone has signed in before (no welcome, no arrival).
        net.sitekings.hermeshq.onboarding.FirstRun.resetForTests()
        net.sitekings.hermeshq.onboarding.FirstRun.init(app)
        net.sitekings.hermeshq.onboarding.FirstRun.signedInBefore = true
        val model = AppModel(app)
        rule.setContent { HermesTheme { AppHost(model) } }
        model.launch()
        check(pump(10.0) { model.phase.value is AppModel.Phase.SignedOut }) { "never signed out" }
        shot("signin")

        tap("Try the Demo")
        model.onForeground()
        check(pump(30.0) { model.roster.value.bots.isNotEmpty() && model.sessions.value.rows.isNotEmpty() }) { "demo did not load" }
        waitFor("Launch crew")
        shot("bots", 3.0)

        // The homepage chat is still at work when the demo opens (it finishes after 90 s): its activity pill opens
        // the shelf with the teammates it waits on.
        tab("Sessions")
        waitFor("Homepage hero refresh")
        shot("sessions")
        tap("Homepage hero refresh")
        waitFor("Write three new headlines")
        check(pump(20.0) { rule.onAllNodes(pill).fetchSemanticsNodes().isNotEmpty() }) { "no activity pill" }
        rule.onAllNodes(pill)[0].performClick()
        pump(8.0) { shows("Draft three hero headlines") }
        shot("shelf")
        repeat(3) { if (rule.onAllNodesWithTag("sessions.pills.projects").fetchSemanticsNodes().isEmpty()) back() }
        pump(1.0)

        rule.onAllNodesWithTag("sessions.pills.projects")[0].performClick()
        pump(1.5)
        shot("projects")
        tap("Website")
        shot("project")
        back()
        rule.onAllNodesWithTag("sessions.pills.chats")[0].performClick()
        pump(1.0)

        tab("Bots")
        tap("Atlas")
        waitFor("Perfect, thank you!")
        shot("chat")
        back()

        tap("Launch crew")
        pump(4.0)
        shot("group")
        back()

        tab("Jobs")
        waitFor("Morning brief")
        shot("jobs")

        tab("More")
        shot("more", 3.0)
        tap("Tasks")
        pump(10.0) { shows("Pay invoice #1042") }
        shot("tasks")
        back()
        tap("Capabilities")
        pump(15.0) { shows("summarize") }
        shot("capabilities")
        back()
        rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Status & Maintenance"))
        pump(1.0)
        tap("Status & Maintenance")
        shot("status", 4.0)
        back()

        prefs.setThemeMode(ThemeMode.LIGHT)
        tab("Bots")
        shot("bots-light", 3.0)
    }

    // ---- Framing (android.graphics, drawn by Robolectric's native graphics) -----------------------------------

    @Test fun b_frames() {
        val shots = raw.listFiles { f -> f.extension == "png" }?.associateBy { it.nameWithoutExtension } ?: emptyMap()
        assumeTrue("no raw shots; run a_tour first", shots.isNotEmpty())
        val framed = shots.mapValues { (_, f) -> phone(decode(f)) }
        for ((name, img) in framed) save(scaled(img, 672), File(out, "$name.png"))
        val heroNames = listOf("bots-light", "sessions", "chat", "jobs", "group").filter { it in framed }
        if (heroNames.isNotEmpty()) save(hero(heroNames.map { framed.getValue(it) }), File(out, "hero.png"))
        icon()
    }

    private fun decode(file: File): Bitmap = file.readBytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private fun save(bitmap: Bitmap, file: File) = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.color = color }

    private fun luma(c: Int) = (AColor.red(c) * 299 + AColor.green(c) * 587 + AColor.blue(c) * 114) / 1000

    /** The screen with a status bar drawn above it and a gesture handle, in a rounded black phone body. */
    private fun phone(screen: Bitmap): Bitmap {
        val w = screen.width
        val bar = (w * 0.105f).toInt()
        val foot = (w * 0.06f).toInt()
        val sh = screen.height + bar + foot
        val bezel = (w * 0.035f).toInt()
        val img = Bitmap.createBitmap(w + 2 * bezel, sh + 2 * bezel, Bitmap.Config.ARGB_8888)
        val c = Canvas(img)
        val outerR = w * 0.16f
        c.drawRoundRect(RectF(0f, 0f, img.width.toFloat(), img.height.toFloat()), outerR, outerR, paint(0xFF1C1C1E.toInt()))
        val rim = w * 0.007f / 2
        c.drawRoundRect(RectF(rim, rim, img.width - rim, img.height - rim), outerR, outerR,
            paint(0xFF6E6E73.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = w * 0.007f })
        val innerR = outerR - bezel
        val inner = RectF(bezel.toFloat(), bezel.toFloat(), (bezel + w).toFloat(), (bezel + sh).toFloat())
        // The screen, cut to the inner rounded corners through a mask layer so the edge stays smooth.
        val layer = c.saveLayer(inner, null)
        c.drawRoundRect(inner, innerR, innerR, paint(AColor.BLACK))
        val srcIn = paint(AColor.BLACK).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
        val top = screen.getPixel(2, 2)
        val bottom = screen.getPixel(2, screen.height - 2)
        c.drawRect(RectF(inner.left, inner.top, inner.right, inner.top + bar), srcIn.apply { color = top or 0xFF000000.toInt() })
        c.drawRect(RectF(inner.left, inner.bottom - foot, inner.right, inner.bottom), srcIn.apply { color = bottom or 0xFF000000.toInt() })
        c.drawBitmap(screen, bezel.toFloat(), (bezel + bar).toFloat(), paint(AColor.BLACK).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        c.restoreToCount(layer)

        // Status bar: the time, a punch-hole camera, Wi-Fi, signal and battery.
        val ink = if (luma(top) < 128) AColor.WHITE else 0xFF111111.toInt()
        val baseline = bezel + bar * 0.66f
        c.drawText("9:41", bezel + w * 0.085f, baseline, paint(ink).apply { textSize = bar * 0.36f; typeface = Typeface.DEFAULT_BOLD })
        c.drawCircle(bezel + w / 2f, bezel + bar * 0.5f, bar * 0.15f, paint(0xFF050505.toInt()))
        val u = bar * 0.11f
        val right = bezel + w - w * 0.085f
        val bw = u * 4.2f; val bh = u * 2.1f
        val bx = right - bw; val by = baseline - bh
        c.drawRoundRect(RectF(bx, by, bx + bw, by + bh), u * 0.6f, u * 0.6f, paint(ink).apply { style = Paint.Style.STROKE; strokeWidth = u * 0.28f })
        c.drawRoundRect(RectF(bx + u * 0.45f, by + u * 0.45f, bx + u * 0.45f + bw * 0.72f, by + bh - u * 0.45f), u * 0.3f, u * 0.3f, paint(ink))
        c.drawRect(RectF(bx + bw + u * 0.15f, by + bh * 0.3f, bx + bw + u * 0.5f, by + bh * 0.7f), paint(ink))
        var sx = bx - u * 5.0f
        for (i in 0 until 4) {
            val hgt = bh * (0.35f + 0.22f * i)
            c.drawRoundRect(RectF(sx, baseline - hgt, sx + u * 0.7f, baseline), u * 0.3f, u * 0.3f, paint(ink)); sx += u * 1.05f
        }
        val wr = bh * 1.3f
        val wx = bx - u * 7.4f
        c.drawArc(RectF(wx - wr, baseline - wr, wx + wr, baseline + wr), 225f, 90f, true, paint(ink))
        // Gesture handle in the strip under the screen.
        val handle = if (luma(bottom) < 128) 0xFFE5E5EA.toInt() else 0xFF1C1C1E.toInt()
        val hw = w * 0.33f; val hh = w * 0.012f
        val hx = bezel + (w - hw) / 2; val hy = bezel + sh - foot / 2f - hh / 2
        c.drawRoundRect(RectF(hx, hy, hx + hw, hy + hh), hh, hh, paint(handle))
        return img
    }

    private fun scaled(src: Bitmap, width: Int): Bitmap {
        var img = src
        // Halve in steps for a smooth result, then finish with a filtered scale.
        while (img.width / 2 >= width) img = Bitmap.createScaledBitmap(img, img.width / 2, img.height / 2, true)
        return Bitmap.createScaledBitmap(img, width, (src.height.toLong() * width / src.width).toInt(), true)
    }

    /** Five phones side by side on a soft card, the middle one a little larger and in front. */
    private fun hero(phones: List<Bitmap>): Bitmap {
        val width = 2400; val height = 1100
        val img = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(img)
        val bg = paint(AColor.BLACK).apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0xFFEEF1FA.toInt(), 0xFFD9DFF0.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 56f, 56f, bg)
        val n = phones.size
        val mid = n / 2
        val slot = width / n.toFloat()
        for (i in phones.indices.sortedByDescending { kotlin.math.abs(it - mid) }) { // far ones first, the middle last
            val ph = if (i == mid) height * 0.92f else height * 0.80f
            val p = scaled(phones[i], (phones[i].width * ph / phones[i].height).toInt())
            val x = slot * i + slot / 2 - p.width / 2f
            val y = (height - p.height) / 2f
            val shadow = paint(0x40000000).apply { maskFilter = android.graphics.BlurMaskFilter(28f, android.graphics.BlurMaskFilter.Blur.NORMAL) }
            c.drawRoundRect(RectF(x + 4f, y + 20f, x + p.width + 4f, y + p.height + 20f), p.width * 0.15f, p.width * 0.15f, shadow)
            c.drawBitmap(p, x, y, paint(AColor.BLACK))
        }
        return img
    }

    /** icon.png: the Play icon with rounded corners, 224 px. */
    private fun icon() {
        val src = listOf(File("docs/play/icon-512.png"), File("../docs/play/icon-512.png")).firstOrNull { it.isFile } ?: return
        val s = scaled(decode(src), 224)
        val img = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
        val c = Canvas(img)
        c.drawRoundRect(RectF(0f, 0f, 224f, 224f), 50f, 50f, paint(AColor.BLACK))
        c.drawBitmap(s, 0f, 0f, paint(AColor.BLACK).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        save(img, File(out, "icon.png"))
    }
}
