package net.sitekings.hermeshq.model

import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.str

/**
 * A robot head (spec 02 §10): a Shapes head (an outline, a fill and slit eyes), or one of the drawn themes (Robot, Dots,
 * Orb, Pixel, Emoji) carrying its whole record in [themed], drawn plain as upstream draws them.
 */
data class Head(
    val color: String,
    val form: String,
    val seed: Long,
    val tile: String = "none",
    /**
     * [photoheads] The bot (profile) whose photo, when it wears one, is drawn instead of this head (upstream `HeadImage`'s
     * `raw:profile:` entry point). Only [forBot] sets it: a head passed alone (Edit Head's preview) never shows a photo.
     */
    val photo: String? = null,
    /** [themes] A Robot, Dots, Orb, Pixel, Emoji or Matrix head's record (`HeadRecord`); null for a Shapes head. */
    val themed: net.sitekings.hermeshq.settings.bots.HeadRecord? = null,
) {
    /** [matrix] A dot-matrix head's design (its outline and LED colour), null for every other theme. */
    val matrix: MatrixDesign? get() = themed?.takeIf { it.theme == "matrix" }?.let { MatrixDesign.of(color, form) }

    companion object {
        val COLOURS = listOf(
            "red", "coral", "peach", "butter", "lime", "grass", "mint", "teal", "sky", "cobalt", "lilac",
            "grape", "rose", "pink", "magenta", "plum", "denim", "forest", "wine", "cocoa", "caramel",
        )
        val FORMS = listOf("round", "blob", "square", "pill", "hex", "cloud")
        private val KNOWN_FORMS = FORMS + listOf("triangle", "drop", "star", "heart")

        /** Fill colours, retired colours drawn as their replacement. */
        val FILL: Map<String, Long> = mapOf(
            "red" to 0xFFDE2627, "coral" to 0xFFCD422C, "peach" to 0xFFC15003, "butter" to 0xFFC15003,
            "lime" to 0xFF03843C, "grass" to 0xFF03843C, "mint" to 0xFF078267, "teal" to 0xFF057E93,
            "sky" to 0xFF2770D9, "cobalt" to 0xFF2E5BFF, "lilac" to 0xFF795CDF, "grape" to 0xFF7C3AED,
            "rose" to 0xFFCC3582, "pink" to 0xFFCC3582, "magenta" to 0xFFD91585, "plum" to 0xFF8A3F96,
            "denim" to 0xFF3A5BA8, "forest" to 0xFF23784E, "wine" to 0xFFB03055, "cocoa" to 0xFF8A5638,
            "caramel" to 0xFF8A5638, "slate" to 0xFF6B7688, "paper" to 0xFFEFE9DB,
        )

        /** FNV-1a 32-bit over code points, never 0. */
        fun hash(profile: String): Long {
            val key = profile.trim().lowercase().ifEmpty { "default" }
            var h = 2166136261L
            key.codePoints().forEach { c ->
                h = h xor c.toLong()
                h = (h * 16777619L) and 0xFFFFFFFFL
            }
            return if (h == 0L) 1L else h
        }

        /** mulberry32, as the web renderer seeds it. */
        class Mulberry(seed: Long) {
            private var state: Int = seed.toInt()
            fun next(): Double {
                state += 0x6D2B79F5
                var t = (state xor (state ushr 15)) * (1 or state)
                t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
                return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0
            }
        }

        fun default(profile: String): Head {
            val h = hash(profile)
            val rand = Mulberry(h)
            return Head(
                color = COLOURS[(h % COLOURS.size).toInt()],
                form = FORMS[(rand.next() * FORMS.size).toInt()],
                seed = (h % 2147483647L).takeIf { it != 0L } ?: 1L,
            )
        }

        /** The v6 record's lists (upstream App/Heads/HeadRecord.swift). */
        private val THEMES = setOf("robot", "persona", "dots", "orb", "pixel", "glyph", "shape", "matrix")
        private val OLD_SHAPES = setOf("dome", "blob", "puff", "pebble", "shield", "diamond", "cat", "ghost", "cloud", "heart", "star", "drop")
        private val FACES = setOf("visor", "pill", "dots", "surprised", "happy", "content", "wink", "sleepy", "bars", "side", "angry",
            "worried", "heart", "sparkle", "dizzy", "scanner")

        /**
         * `HeadRecord.parse`: null unless the record names a known theme, shape or face. A Shapes head is drawn by its
         * `form` (v6); a Robot, Dots, Orb, Pixel, Emoji or Matrix head by its record (upstream `Head(record:)`);
         * Character as the profile's default Shapes head.
         */
        fun parse(record: JsonObject?, profile: String): Head? {
            record ?: return null
            val theme = record.str("theme")
            val known = theme in THEMES || record.str("shape") in OLD_SHAPES || record.str("face") in FACES
            if (!known) return null
            if ((theme ?: "robot") != "shape") return themed(net.sitekings.hermeshq.settings.bots.HeadRecord.parse(record)) ?: default(profile)
            val color = record.str("color")?.takeIf { it in FILL || it == "ink" } ?: "mint"
            val form = record.str("form")?.takeIf { it in KNOWN_FORMS } ?: "round"
            val seed = record.long("seed")?.coerceIn(1, 2147483647) ?: 1
            val tile = record.str("tile")?.takeIf { it in TILES && (record.long("v") ?: 0) >= 6 } ?: "none"
            return Head(color, form, seed, tile)
        }

        /** A drawn theme's head from its record (Matrix included: [matrix]), null for Shapes and Character. */
        fun themed(record: net.sitekings.hermeshq.settings.bots.HeadRecord?): Head? {
            record ?: return null
            if (record.theme == "matrix") {
                val outline = MatrixSilhouette.stored(record.form).raw
                return Head(record.color, outline, record.seed.coerceIn(1, 2147483647), "none", themed = record.copy(form = outline))
            }
            if (record.theme !in net.sitekings.hermeshq.ui.heads.ThemeHeadSvg.DRAWN_THEMES) return null
            return Head(record.color, "round", record.seed.coerceIn(1, 2147483647), record.tile.takeIf { it != "none" } ?: "dark", themed = record)
        }

        /** A Shapes head's backdrop (v6 `tile`): none, or a rounded board behind it. */
        val TILES = setOf("dark", "light", "color", "none")

        fun forBot(bot: Bot): Head = (parse(bot.headRecord, bot.profile) ?: default(bot.profile)).copy(photo = bot.profile)
    }
}
