package net.sitekings.hermeshq.screen

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The words for taking over a bot's screen or browser and giving it back (upstream `ControlWords`): Watch Browser and
 * the Screen say the same thing.
 */
object ControlWords {
    const val TAKE = "Take Control"
    const val GIVE = "Give Back"
    const val END_OTHER = "End Their Control"
    /** A hold this phone lost track of (docs/spec/3x-screen.md §5.8). */
    const val RESUME = "Resume Control"
    const val SHOW_KEYBOARD = "Show Keyboard"
    const val HIDE_KEYBOARD = "Hide Keyboard"
    const val NOTHING_TO_PASTE = "There’s no text to paste."
    const val BROWSER_GESTURES = "Drag anywhere to move the pointer. Tap to click. Hold or double-tap and drag to grab and slide. Two fingers scroll; pinch to zoom."
    const val SCREEN_GESTURES = "Drag anywhere to move · Tap to click at the cursor · Hold then move to drag · Hold to right-click · Two fingers scroll · Pinch to zoom"
    const val HELD_NOTE = "You were in control of this screen. $RESUME, or give it back to the bot."
    const val OTHER_NOTE = "Another viewer has control. $END_OTHER gives it back to the bot."
    const val TAKEN = "Another viewer took control. Watching only."
    const val BROWSER_OTHER = "Another viewer has control. You can take control once they give it back."

    /** The Take button's words: Resume Control while an earlier hold of this phone's is still on the screen. */
    fun take(held: Boolean): String = if (held) RESUME else TAKE

    /** The Screen's control row caption for who holds the lease. */
    fun screenCaption(lease: ScreenLease?, mine: Boolean, bot: String, held: Boolean = false): String = when {
        mine -> "You are in control"
        held -> "You were in control"
        lease?.holder == ScreenHolder.HUMAN -> "Another viewer is in control"
        bot.isBlank() -> "The bot is in control"
        else -> "$bot is in control"
    }
}

/**
 * Keys for a controlled screen (upstream `ScreenKeys`, docs/spec/3x-screen.md §5.6): Latin-1 maps to itself, anything
 * else is 0x01000000 + code point; modifiers go down in the order shift, ctrl, alt, meta and come up in reverse; ⌘ is
 * Super_L and ⌥ is Alt_L, as the Mac helper maps them.
 */
object ScreenKeys {
    enum class Mod(val keysym: Int) { SHIFT(0xFFE1), CTRL(0xFFE3), ALT(0xFFE9), META(0xFFEB) }

    const val BACKSPACE = 0xFF08
    const val TAB = 0xFF09
    const val ENTER = 0xFF0D
    const val ESCAPE = 0xFF1B
    const val DELETE = 0xFFFF
    const val LEFT = 0xFF51
    const val UP = 0xFF52
    const val RIGHT = 0xFF53
    const val DOWN = 0xFF54
    /** Typed text goes out this many characters at a time. */
    const val TYPING_SLICE = 500

    fun keysym(codePoint: Int): Int = if (codePoint in 0x20..0x7E || codePoint in 0xA0..0xFF) codePoint else 0x0100_0000 + codePoint

    /** The key pressed and released under [mods]: modifiers down in order, the key, modifiers up in reverse. */
    fun chord(keysym: Int, mods: Set<Mod> = emptySet()): List<ByteArray> {
        val held = Mod.entries.filter { it in mods }
        return held.map { RfbMessage.key(it.keysym, true) } + RfbMessage.key(keysym, true) + RfbMessage.key(keysym, false) +
            held.reversed().map { RfbMessage.key(it.keysym, false) }
    }

    /** Typed text: one key press per code point under the held modifiers; a line break is Return, a tab is Tab, CR is dropped. */
    fun text(text: String, mods: Set<Mod> = emptySet()): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                0x0D -> Unit
                0x0A -> out += chord(ENTER, mods)
                0x09 -> out += chord(TAB, mods)
                else -> out += chord(keysym(cp), mods)
            }
        }
        return out
    }

    /** The text as Latin-1 bytes when every code point is at most U+00FF and it fits a ClientCutText; null otherwise. */
    fun latin1(text: String): ByteArray? {
        if (text.any { it.code > 0xFF } || text.length > RfbMessage.MAX_CUT_TEXT) return null
        return ByteArray(text.length) { text[it].code.toByte() }
    }

    sealed class Paste {
        data object Empty : Paste()
        /** A Mac host and Latin-1 text: the remote clipboard is set, then ⌘V. */
        class Clipboard(val messages: List<ByteArray>) : Paste()
        /** Anything else is typed key by key. */
        data class Typed(val text: String) : Paste()
    }

    fun paste(text: String?, mac: Boolean): Paste {
        if (text.isNullOrEmpty()) return Paste.Empty
        if (mac) latin1(text)?.let { return Paste.Clipboard(listOf(RfbMessage.cutText(it)) + chord('v'.code, setOf(Mod.META))) }
        return Paste.Typed(text)
    }
}

/**
 * The picture as a relative trackpad while this phone is in control (upstream `ScreenViewMath` + `ScreenGesture`,
 * docs/spec/3x-screen.md §5.5). The pointer is kept as fractions of the desktop, starts at the centre (the stream has
 * no cursor-position messages), and is clamped to `[0, 1 − 1/width] × [0, 1 − 1/height]`.
 */
class ScreenPointer(var fx: Double = 0.5, var fy: Double = 0.5) {
    /** Moves by finger travel over the drawn desktop's size. */
    fun moveBy(dx: Float, dy: Float, drawnW: Float, drawnH: Float, fbW: Int, fbH: Int) {
        if (drawnW <= 0f || drawnH <= 0f || fbW <= 0 || fbH <= 0) return
        fx = (fx + dx / drawnW).coerceIn(0.0, 1.0 - 1.0 / fbW)
        fy = (fy + dy / drawnH).coerceIn(0.0, 1.0 - 1.0 / fbH)
    }

    /** The framebuffer pixel under the pointer. */
    fun wire(fbW: Int, fbH: Int): Pair<Int, Int> =
        minOf(fbW - 1, (fx * fbW).roundToInt()).coerceAtLeast(0) to minOf(fbH - 1, (fy * fbH).roundToInt()).coerceAtLeast(0)
}

/** One finger on the controlled picture: what goes to the screen as it lands, holds, travels and lifts. Pure. */
class ScreenGesture {
    enum class Out { HAPTIC, PRESS, RELEASE, CLICK, RIGHT_CLICK }

    /** The still hold ran (550 ms): a lift now right-clicks, a move now drags. */
    var armed = false; private set
    var moved = false; private set
    var dragging = false; private set

    fun held(): List<Out> {
        if (moved || armed) return emptyList()
        armed = true
        return listOf(Out.HAPTIC)
    }

    /** The finger passed the tap slop: after a hold, the left button goes down (a drag). */
    fun travelled(): List<Out> {
        if (moved) return emptyList()
        moved = true
        if (!armed) return emptyList()
        dragging = true
        return listOf(Out.PRESS)
    }

    fun lifted(): List<Out> = when {
        dragging -> { dragging = false; listOf(Out.RELEASE) }
        moved -> emptyList()
        armed -> listOf(Out.RIGHT_CLICK)
        else -> listOf(Out.CLICK)
    }

    /** A second finger or a cancelled touch: a drag ends where it is, nothing clicks. */
    fun cancelled(): List<Out> {
        moved = true
        return if (dragging) { dragging = false; listOf(Out.RELEASE) } else emptyList()
    }

    companion object {
        const val TAP_SLOP_DP = 10f
        const val LONG_PRESS_MS = 550L
        const val WHEEL_TRAVEL_DP = 24f
        const val PINCH_START = 0.08f

        /** Two fingers' vertical travel as wheel steps: one per 24 pt; fingers up scroll down (+ = down). */
        fun wheelSteps(travel: Float, stepPx: Float): Int = if (stepPx <= 0f) 0 else (-travel / stepPx).toInt()

        /** A two-finger move is a zoom once it has spread or squeezed past 8 %. */
        fun isPinch(zoom: Float): Boolean = abs(zoom - 1f) > PINCH_START
    }
}

/** The RFB pointer messages for a gesture's outputs at the pointer (spec §5.5 "Pointer → wire"). */
object ScreenPointerWire {
    fun messages(out: ScreenGesture.Out, x: Int, y: Int): List<ByteArray> = when (out) {
        ScreenGesture.Out.HAPTIC -> emptyList()
        ScreenGesture.Out.PRESS -> listOf(RfbMessage.pointer(1, x, y))
        ScreenGesture.Out.RELEASE -> listOf(RfbMessage.pointer(0, x, y))
        ScreenGesture.Out.CLICK -> listOf(RfbMessage.pointer(0, x, y), RfbMessage.pointer(1, x, y), RfbMessage.pointer(0, x, y))
        ScreenGesture.Out.RIGHT_CLICK -> listOf(RfbMessage.pointer(0, x, y), RfbMessage.pointer(4, x, y), RfbMessage.pointer(0, x, y))
    }

    /** One wheel step at the pointer: `mask | 16` then `mask` (down) or `mask | 8` then `mask` (up). */
    fun wheel(down: Boolean, mask: Int, x: Int, y: Int): List<ByteArray> =
        listOf(RfbMessage.pointer(mask or (if (down) 16 else 8), x, y), RfbMessage.pointer(mask, x, y))
}
