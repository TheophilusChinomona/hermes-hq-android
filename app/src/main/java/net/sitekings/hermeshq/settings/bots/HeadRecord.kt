package net.sitekings.hermeshq.settings.bots

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.model.Head
import java.text.BreakIterator
import kotlin.math.ceil
import kotlin.math.floor

/**
 * A head as the gateway stores it (spec 1x-settings §7; upstream `App/Heads/HeadRecord.swift`): every field of the
 * web's v6 head, so a save writes exactly what the web would (`stored`) and a seeded idea or Shuffle draws the same
 * `random()` sequence as `rollHead`. Pure value code.
 */
data class HeadRecord(
    val theme: String = "robot",
    val color: String = "ink",
    val seed: Long = 1,
    val shape: String = "dome",
    val face: String = "visor",
    val visor: String = "band",
    val shell: String = "ink",
    val antenna: String = "bulb",
    val ears: String = "headset",
    val mouth: String = "none",
    val blush: Boolean = false,
    val hair: String = "bob",
    val pattern: String = "face",
    val tile: String = "dark",
    val eyes: Boolean = true,
    val glyph: String = "✨",
    val form: String = "round",
    val look: String = "slits",
    val specs: String = "none",
    val hat: String = "none",
) {
    /** `storedHead(head)`: every field, `v: 6`, plus `headset` for builds from before Ears. */
    val stored: JsonObject
        get() = JsonObject(
            linkedMapOf(
                "v" to JsonPrimitive(VERSION), "theme" to JsonPrimitive(theme), "color" to JsonPrimitive(color),
                "seed" to JsonPrimitive(seed), "shape" to JsonPrimitive(shape), "face" to JsonPrimitive(face),
                "visor" to JsonPrimitive(visor), "shell" to JsonPrimitive(shell), "antenna" to JsonPrimitive(antenna),
                "ears" to JsonPrimitive(ears), "mouth" to JsonPrimitive(mouth), "blush" to JsonPrimitive(blush),
                "hair" to JsonPrimitive(hair), "pattern" to JsonPrimitive(pattern), "tile" to JsonPrimitive(tile),
                "eyes" to JsonPrimitive(eyes), "glyph" to JsonPrimitive(glyph), "form" to JsonPrimitive(form),
                "look" to JsonPrimitive(look), "specs" to JsonPrimitive(specs), "hat" to JsonPrimitive(hat),
                "headset" to JsonPrimitive(ears == "headset"),
            ),
        )

    /**
     * The record a save writes (spec §7.5–7.6): never a hat, and never Character, which becomes a Shapes head. A
     * dot-matrix head's form is its outline, with no glasses, antenna or ears.
     */
    val forSaving: HeadRecord
        get() {
            val record = (if (theme == "persona") themedAsShape else this).copy(hat = "none")
            if (record.theme != "matrix") return record
            return record.copy(form = net.sitekings.hermeshq.model.MatrixSilhouette.stored(record.form).raw, specs = "none", antenna = "none", ears = "none")
        }

    /** A saved head in another theme becomes a Shapes head with no board (`themed`, the editor's opening rule). */
    val themedAsShape: HeadRecord
        get() = copy(
            theme = "shape", tile = if (theme != "shape") "none" else tile,
            form = when {
                theme == "matrix" -> net.sitekings.hermeshq.model.MatrixSilhouette.stored(form).shapesForm
                form in FORMS -> form
                else -> "round"
            },
        )

    /**
     * The picture the app draws: a drawn theme's record (Robot, Dots, Orb, Pixel, Emoji), else its Shapes colour, form,
     * seed and backdrop (plain: slit eyes, no mouth or glasses).
     */
    val head: Head get() = Head.themed(this) ?: Head(color, if (form in FORMS) form else "round", seed.coerceIn(1, 2147483647), tile)

    /**
     * `Head.plain` for a record (upstream `HeadRecord.plain`): a robot's own icon eyes, a Dots face's two tall lamp eyes,
     * slits on a Shapes head; no mouth, cheeks or glasses. The saved record keeps its fields.
     */
    val plain: HeadRecord get() = copy(face = if (theme == "dots") "pill" else "visor", mouth = "none", blush = false, look = "slits", specs = "none", hat = "none")

    /** My Style applied to this bot: the style's look, this bot's colour, seed and glyph. */
    fun applyingStyle(style: HeadRecord): HeadRecord = style.copy(color = color, seed = seed, glyph = glyph, hat = "none").forSaving

    /**
     * A topic's robot words as a dot-matrix head's parts (upstream `applyMatrix`): the eyes it suits and, with [outline]
     * (the first idea), the outline. The robot's antenna and ears and any mouth stay off.
     */
    fun applyingMatrix(topic: Map<String, String>, outline: Boolean): HeadRecord {
        val outlines = mapOf("🛡️" to "shield", "🌵" to "leaf", "⛅️" to "cloud", "🌙" to "cloud", "🪐" to "round", "🧭" to "round",
            "💻" to "square", "📊" to "square", "📅" to "square", "✉️" to "wide", "🕹️" to "wide", "🏡" to "arch", "🚀" to "drop",
            "🍳" to "pebble", "🛠️" to "hex")
        val looks = mapOf("happy" to "happy", "sleepy" to "sleepy", "heart" to "hearts", "sparkle" to "stars", "dots" to "dots", "surprised" to "ovals")
        return copy(
            form = topic["glyph"]?.let { outlines[it] }?.takeIf { outline } ?: form,
            antenna = "none", ears = "none", mouth = "none",
            look = topic["face"]?.let { looks[it] } ?: look,
        )
    }

    fun apply(parts: Map<String, String>): HeadRecord {
        var r = this
        for ((key, value) in parts) {
            r = when (key) {
                "glyph" -> r.copy(glyph = value)
                "color" -> r.copy(color = value)
                "face" -> r.copy(face = value)
                "pattern" -> r.copy(pattern = value)
                "visor" -> r.copy(visor = value)
                "hair" -> r.copy(hair = value)
                "ears" -> r.copy(ears = value)
                "mouth" -> r.copy(mouth = value)
                "shape" -> r.copy(shape = value)
                "antenna" -> r.copy(antenna = value)
                "tile" -> r.copy(tile = value)
                else -> r
            }
        }
        return r
    }

    companion object {
        const val VERSION = 6
        val THEMES = listOf("robot", "persona", "dots", "orb", "pixel", "glyph", "shape", "matrix")
        val SHAPES = listOf("dome", "blob", "puff", "pebble", "shield", "diamond", "cat", "ghost", "cloud", "heart", "star", "drop")
        val OFFERED_SHAPES = SHAPES.take(8)
        val FACES = listOf("visor", "pill", "dots", "surprised", "happy", "content", "wink", "sleepy", "bars", "side", "angry",
            "worried", "heart", "sparkle", "dizzy", "scanner")
        val VISORS = listOf("band", "goggles", "screen", "none")
        val SHELLS = listOf("ink", "color", "duo", "chrome")
        val COLORS = listOf("ink", "mint", "teal", "sky", "lilac", "pink", "coral", "peach", "butter", "lime", "paper",
            "red", "grass", "forest", "cobalt", "denim", "grape", "plum", "magenta", "rose", "wine", "caramel", "cocoa", "slate")
        val THEME_COLORS = COLORS.take(11)
        /** The editor's order, six to a row (`SHAPE_COLORS`). */
        val SHAPE_COLORS = listOf("red", "coral", "peach", "butter", "lime", "grass", "mint", "teal", "sky", "cobalt", "lilac", "grape",
            "rose", "pink", "magenta", "plum", "denim", "forest", "wine", "cocoa", "caramel", "ink", "slate", "paper")
        /** Colours out of the picker, each with the colour a head that has one is drawn in. */
        val RETIRED = mapOf("butter" to "peach", "lime" to "grass", "rose" to "pink", "caramel" to "cocoa")
        fun offered(colour: String): String = RETIRED[colour] ?: colour
        val PICKER_SHAPE_COLORS = SHAPE_COLORS.filter { it !in RETIRED }
        /** The other themes' colours: the first eleven, less the retired ones (`pickerThemeColors`). */
        val PICKER_THEME_COLORS = THEME_COLORS.filter { it !in RETIRED }
        /** The themes Edit Head offers, in its order (upstream `offeredThemes`). */
        val OFFERED_THEMES = listOf("shape", "matrix", "robot", "dots", "orb", "pixel", "glyph")
        val ANTENNAS = listOf("none", "bulb", "twin", "bolt", "ring")
        val EARS = listOf("none", "headset", "bolts", "fins")
        val MOUTHS = listOf("none", "smile", "open", "cat", "grille")
        val HAIRS = listOf("bob", "long", "twin", "pixie", "buns", "pony")
        val PATTERNS = listOf("face", "grid", "bloom", "ring", "spark", "wave")
        val TILES = listOf("dark", "light", "color", "none")
        val FORMS = listOf("round", "blob", "square", "pill", "triangle", "hex", "cloud", "drop", "star", "heart")
        val LOOKS = listOf("slits", "dots", "ovals", "googly", "happy", "sleepy", "stars", "hearts")
        val SPECS = listOf("none", "shades", "aviators", "round", "monocle")
        val HATS = listOf("none", "crown", "halo", "sprout", "party", "bow", "beanie")
        val GLYPHS = listOf("✨", "🦊", "🧠", "🛰️", "🌵", "🐙", "⚡️", "🍋", "🪐", "🔧", "📚", "🎧", "🦉", "🧪", "🚀", "🎨", "🧭", "🫧")
        /** The dot-matrix outlines (native only, in `form`). */
        val OUTLINES: List<String> = net.sitekings.hermeshq.model.MatrixSilhouette.RAW

        /** FNV-1a 32-bit over the text's code points (`head.ts:185-189`). */
        fun nameHash(text: String): Long {
            var h = 2166136261L
            text.codePoints().forEach { c -> h = ((h xor c.toLong()) * 16777619L) and 0xFFFFFFFFL }
            return h
        }

        // MARK: parseHead (`head.ts:122-160`)

        fun parse(raw: JsonElement?): HeadRecord? {
            val value = raw as? JsonObject ?: return null
            fun str(field: String): String? = (value[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun known(list: List<String>, field: String) = str(field)?.let { it in list } == true
            if (!(known(THEMES, "theme") || known(SHAPES, "shape") || known(FACES, "face"))) return null
            fun pick(list: List<String>, field: String, fallback: String) = str(field)?.takeIf { it in list } ?: fallback
            fun bool(field: String): Boolean? = (value[field] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            val n = (value["seed"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            val seed = if (n != null && n.isFinite() && floor(n) == n) n.coerceIn(1.0, 2147483647.0).toLong() else 1L
            val theme = pick(THEMES, "theme", "robot")
            var head = HeadRecord(
                theme = theme, color = pick(COLORS, "color", "mint"), seed = seed, shape = pick(SHAPES, "shape", "blob"),
                face = pick(FACES, "face", "pill"), visor = pick(VISORS, "visor", "band"), shell = pick(SHELLS, "shell", "ink"),
                antenna = pick(ANTENNAS, "antenna", "none"),
                ears = pick(EARS, "ears", if (bool("headset") == true) "headset" else "none"),
                mouth = pick(MOUTHS, "mouth", "none"), blush = bool("blush") == true, hair = pick(HAIRS, "hair", "bob"),
                pattern = pick(PATTERNS, "pattern", "face"), tile = pick(TILES, "tile", "dark"), eyes = bool("eyes") != false,
                glyph = cleanGlyph(value["glyph"]),
                form = if (theme == "matrix") pick(OUTLINES, "form", "round") else pick(FORMS, "form", "round"),
                look = pick(LOOKS, "look", "slits"), specs = pick(SPECS, "specs", "none"), hat = pick(HATS, "hat", "none"),
            )
            val version = (value["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: 0.0
            if (head.theme == "dots" && head.pattern == "face" && version < 4) {
                val seedFaces = listOf("pill" to "smile", "happy" to "smile", "surprised" to "open", "wink" to "smile", "sleepy" to "grille", "pill" to "cat")
                val random = Head.Companion.Mulberry(head.seed and 0xFFFFFFFFL)
                random.next()
                val f = seedFaces[floor(random.next() * seedFaces.size).toInt()]
                head = head.copy(face = f.first, mouth = f.second)
            }
            if (head.theme == "shape" && version < 5) head = head.copy(mouth = "none", blush = false)
            if (head.theme == "shape" && version < 6) head = head.copy(tile = "none")
            return head
        }

        /** One emoji, or up to two letters (`cleanGlyph`). */
        fun cleanGlyph(raw: JsonElement?): String {
            val text = (raw as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "✨"
            val cut = text.trim().take(64)
            val it = BreakIterator.getCharacterInstance()
            it.setText(cut)
            val parts = mutableListOf<String>()
            var start = it.first()
            var end = it.next()
            while (end != BreakIterator.DONE) { parts += cut.substring(start, end); start = end; end = it.next() }
            parts.firstOrNull(::isEmoji)?.let { return it }
            val letters = parts.filter { p -> p.codePointCount(0, p.length) == 1 && Character.isLetterOrDigit(p.codePointAt(0)) }
            return letters.take(2).joinToString("").ifEmpty { "✨" }
        }

        internal fun isEmoji(part: String): Boolean = part.codePoints().anyMatch { c ->
            c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF || c in 0x2190..0x21FF ||
                c in 0x25A0..0x25FF || c == 0x00A9 || c == 0x00AE || c == 0x203C || c == 0x2049 || c == 0x2122 || c == 0x2139 ||
                c == 0x3030 || c == 0x303D || c == 0x3297 || c == 0x3299 || c == 0x2934 || c == 0x2935
        }

        /** `defaultHead(profile)`: ICON_HEAD dressed as the name's plain Shapes head (the web's default). */
        fun defaultShapeRecord(profile: String): HeadRecord {
            val h = Head.default(profile)
            return HeadRecord().copy(
                theme = "shape", color = h.color, seed = h.seed, form = h.form, look = "slits", specs = "none",
                mouth = "none", blush = false, tile = "none", hat = "none",
            )
        }

        /** The record a bot's roster row carries, else its default. */
        fun forBot(profile: String, record: JsonObject?): HeadRecord = parse(record) ?: defaultShapeRecord(profile)

        // MARK: rollHead (`head.ts:207-242`)

        private fun <T> any(random: () -> Double, list: List<T>): T = list[floor(random() * list.size).toInt()]

        private fun weighted(random: () -> Double, list: List<Pair<String, Double>>): String {
            var left = random() * list.sumOf { it.second }
            for ((value, weight) in list) {
                left -= weight
                if (left < 0) return value
            }
            return list[0].first
        }

        /** A fresh head in a theme, drawing `random()` in exactly the web's order. Hats are drawn and then dropped. */
        fun roll(random: () -> Double, theme: String = "shape"): HeadRecord {
            val persona = theme == "persona"
            val color = offered(any(random, if (theme == "shape") SHAPE_COLORS else THEME_COLORS))
            val seed = 1 + floor(random() * 1e6).toLong()
            val shape = any(random, OFFERED_SHAPES)
            val face = if (persona) {
                weighted(random, listOf("visor" to 5.0, "happy" to 2.0, "content" to 1.5, "wink" to 1.5, "surprised" to 1.0, "side" to 1.0,
                    "sleepy" to 0.8, "sparkle" to 0.8, "angry" to 0.6, "worried" to 0.6, "heart" to 0.5))
            } else {
                weighted(random, listOf("visor" to 3.0, "pill" to 3.0, "dots" to 2.0, "happy" to 2.0, "content" to 1.5, "bars" to 1.2,
                    "side" to 1.0, "wink" to 1.0, "angry" to 0.8, "worried" to 0.8, "surprised" to 1.0, "sleepy" to 0.8, "sparkle" to 0.7,
                    "heart" to 0.5, "dizzy" to 0.4, "scanner" to 0.8))
            }
            val visor = weighted(random, listOf("band" to 5.0, "goggles" to 2.0, "screen" to 2.0, "none" to 1.0))
            val shell = if (persona) weighted(random, listOf("ink" to 4.0, "color" to 4.0, "chrome" to 1.5, "duo" to 2.0))
            else weighted(random, listOf("ink" to 5.0, "color" to 2.0, "duo" to 1.5, "chrome" to 1.0))
            val antenna = weighted(random, listOf("bulb" to 4.0, "none" to 2.5, "twin" to 1.5, "bolt" to 1.0, "ring" to 1.0))
            val ears = weighted(random, listOf("none" to 4.0, "headset" to 3.0, "bolts" to 1.5, "fins" to 1.5))
            var mouth = if (persona) weighted(random, listOf("smile" to 4.0, "none" to 2.0, "cat" to 1.5, "open" to 1.0))
            else weighted(random, listOf("none" to 7.0, "smile" to 1.5, "grille" to 1.0, "open" to 0.5, "cat" to 0.5))
            var blush = random() < (if (persona) 0.5 else 0.15)
            val hair = any(random, HAIRS)
            var pattern = any(random, PATTERNS)
            var tile = weighted(random, listOf("dark" to 3.0, "light" to 2.0, "color" to 2.0))
            val eyes = random() < 0.5
            val glyph = any(random, GLYPHS)
            val form = any(random, FORMS)
            var look = weighted(random, listOf("slits" to 6.0, "dots" to 2.0, "ovals" to 2.0))
            var specs = "none"
            if (theme == "shape") {
                tile = weighted(random, listOf("none" to 8.0, "dark" to 1.5, "color" to 1.0, "light" to 0.5))
                look = weighted(random, listOf("slits" to 5.0, "dots" to 1.5, "ovals" to 1.5, "googly" to 1.5, "happy" to 1.0, "sleepy" to 0.7,
                    "stars" to 0.6, "hearts" to 0.6))
                specs = weighted(random, listOf("none" to 6.0, "shades" to 1.5, "aviators" to 0.7, "round" to 0.9, "monocle" to 0.5))
                weighted(random, listOf("none" to 5.0, "crown" to 1.0, "halo" to 0.8, "sprout" to 1.0, "party" to 0.8, "bow" to 0.8, "beanie" to 0.8))
                mouth = weighted(random, listOf("none" to 5.0, "smile" to 2.5, "open" to 0.7, "cat" to 0.7, "grille" to 0.5))
                blush = random() < 0.25
            }
            if (theme == "dots") {
                if (random() < 0.45) pattern = "face"
                mouth = weighted(random, listOf("smile" to 4.0, "none" to 2.0, "cat" to 1.0, "open" to 1.0, "grille" to 1.0))
                blush = random() < 0.2
            }
            if (theme == "matrix") {
                // Native only: drawn after every other field, so the other themes' sequences are the web's. Every
                // outline equally; no glasses, antenna, ears or mouth.
                val colour = offered(any(random, SHAPE_COLORS.filter { it != "slate" && it != "paper" }))
                val outline = any(random, OUTLINES)
                val matrixLook = weighted(random, listOf("slits" to 5.0, "ovals" to 2.0, "dots" to 2.0, "happy" to 1.0, "googly" to 1.0,
                    "sleepy" to 0.7, "stars" to 0.6, "hearts" to 0.6))
                weighted(random, listOf("none" to 6.0, "smile" to 2.0, "open" to 0.6, "cat" to 0.6, "grille" to 0.6))
                val matrixBlush = random() < 0.15
                return HeadRecord(theme, colour, seed, shape, face, visor, shell, "none", "none", "none", matrixBlush, hair, pattern, "none",
                    eyes, glyph, outline, matrixLook, "none", "none")
            }
            return HeadRecord(theme, color, seed, shape, face, visor, shell, antenna, ears, mouth, blush, hair, pattern, tile, eyes,
                glyph, form, look, specs, "none")
        }

        /** `ideasFor(theme, about, random, count)`: fresh heads; the first half take what the bot is about. */
        fun ideas(theme: String = "shape", about: String, random: () -> Double, count: Int = 10): List<HeadRecord> {
            val topic = HeadTopics.topic(about)
            val half = ceil(count / 2.0).toInt()
            return (0 until count).map { index ->
                val head = roll(random, theme)
                if (topic == null || index >= half) head
                else {
                    val applied = head.apply(topic).copy(theme = theme, tile = if (theme == "shape" || theme == "matrix") head.tile else head.apply(topic).tile)
                    if (theme == "matrix") applied.applyingMatrix(topic, outline = index == 0) else applied
                }
            }
        }

        /** The editor's seeded ideas for a bot: `seededRandom(nameHash("<profile>|<theme>|<round>"))`. */
        fun ideas(profile: String, about: String, round: Int, theme: String = "shape"): List<HeadRecord> {
            val random = Head.Companion.Mulberry(nameHash("$profile|$theme|$round"))
            return ideas(theme, about, { random.next() })
        }

        const val MIRROR_SIZE = 288
    }
}

/** What a bot is about, from its name and description (`S/ui-heads/topics.ts`): the parts that suit it. */
object HeadTopics {
    private fun rx(p: String) = Regex(p)
    val entries: List<Pair<Regex, Map<String, String>>> = listOf(
        rx("""\b(deploy\w*|ship\w*|release\w*|launch\w*|ci|cd|build\w*|pipeline)\b""") to mapOf("glyph" to "🚀", "color" to "coral", "face" to "scanner", "pattern" to "ring"),
        rx("""\b(mail|inbox|email\w*|letter\w*|repl(y|ies))\b""") to mapOf("glyph" to "✉️", "color" to "sky", "face" to "content", "pattern" to "wave"),
        rx("""\b(research\w*|paper\w*|stud(y|ies)|scholar\w*|read\w*|librar\w*|book\w*)\b""") to mapOf("glyph" to "📚", "color" to "lilac", "visor" to "goggles", "face" to "pill", "hair" to "long"),
        rx("""\b(code\w*|coding|dev\w*|engineer\w*|program\w*|bug\w*|debug\w*|review\w*|repo\w*)\b""") to mapOf("glyph" to "💻", "color" to "teal", "visor" to "screen", "face" to "bars", "pattern" to "grid"),
        rx("""\b(writ\w*|draft\w*|blog\w*|editor\w*|copy|muse|idea\w*|stor(y|ies)|poet\w*)\b""") to mapOf("glyph" to "✍️", "color" to "pink", "face" to "sparkle", "pattern" to "bloom"),
        rx("""\b(ops|server\w*|infra\w*|sysadmin|devops|home\s?lab|network\w*|monitor\w*|uptime)\b""") to mapOf("glyph" to "🛠️", "color" to "peach", "ears" to "bolts", "face" to "bars", "pattern" to "grid"),
        rx("""\b(garden\w*|plant\w*|water\w*|farm\w*|green\w*|grow\w*)\b""") to mapOf("glyph" to "🌵", "color" to "grass", "face" to "happy", "pattern" to "bloom"),
        rx("""\b(money|financ\w*|budget\w*|ledger|account\w*|invoice\w*|tax\w*|bank\w*|trad\w*)\b""") to mapOf("glyph" to "💰", "color" to "peach", "visor" to "goggles", "face" to "side"),
        rx("""\b(music|song\w*|playlist\w*|audio|podcast\w*|dj)\b""") to mapOf("glyph" to "🎧", "color" to "lilac", "ears" to "headset", "face" to "content", "pattern" to "wave"),
        rx("""\b(calendar|schedul\w*|meeting\w*|plan\w*|agenda|remind\w*|todo\w*|task\w*)\b""") to mapOf("glyph" to "📅", "color" to "peach", "face" to "pill", "pattern" to "ring"),
        rx("""\b(news|headline\w*|press|brief\w*|digest)\b""") to mapOf("glyph" to "📰", "color" to "paper", "visor" to "goggles", "face" to "side"),
        rx("""\b(travel\w*|trip\w*|flight\w*|map\w*|route\w*|navigat\w*)\b""") to mapOf("glyph" to "🧭", "color" to "sky", "face" to "surprised", "pattern" to "spark"),
        rx("""\b(health|fitness|workout\w*|running|gym|diet)\b""") to mapOf("glyph" to "💪", "color" to "mint", "face" to "happy"),
        rx("""\b(cook\w*|food|recipe\w*|kitchen|meal\w*|chef)\b""") to mapOf("glyph" to "🍳", "color" to "peach", "face" to "happy", "mouth" to "smile"),
        rx("""\b(night\w*|dream\w*|moon|late)\b""") to mapOf("glyph" to "🌙", "color" to "lilac", "face" to "sleepy", "tile" to "dark"),
        rx("""\b(secur\w*|guard\w*|watch\w*|audit\w*|sentinel|firewall)\b""") to mapOf("glyph" to "🛡️", "color" to "ink", "face" to "angry", "shape" to "shield", "visor" to "band"),
        rx("""\b(data|analy\w*|report\w*|metric\w*|chart\w*|stat\w*|sql)\b""") to mapOf("glyph" to "📊", "color" to "teal", "visor" to "screen", "face" to "dots", "pattern" to "grid"),
        rx("""\b(support|help\w*|chat\w*|customer\w*|concierge|assist\w*)\b""") to mapOf("glyph" to "💬", "color" to "mint", "ears" to "headset", "face" to "happy", "mouth" to "smile", "pattern" to "face"),
        rx("""\b(shop\w*|order\w*|store|cart|deliver\w*|grocer\w*)\b""") to mapOf("glyph" to "🛒", "color" to "coral", "face" to "pill"),
        rx("""\b(photo\w*|image\w*|design\w*|art|draw\w*|paint\w*|creativ\w*)\b""") to mapOf("glyph" to "🎨", "color" to "pink", "face" to "sparkle", "pattern" to "bloom", "hair" to "buns"),
        rx("""\b(scien\w*|lab|experiment\w*|chem\w*|physic\w*|math\w*)\b""") to mapOf("glyph" to "🧪", "color" to "lime", "visor" to "goggles", "face" to "surprised"),
        rx("""\b(space|astro\w*|orbit\w*|star\w*|planet\w*|satellite)\b""") to mapOf("glyph" to "🪐", "color" to "lilac", "antenna" to "ring", "face" to "sparkle", "pattern" to "spark", "tile" to "dark"),
        rx("""\b(scout\w*|search\w*|find\w*|explor\w*|hunt\w*|crawl\w*)\b""") to mapOf("glyph" to "🔭", "color" to "teal", "visor" to "goggles", "antenna" to "twin", "face" to "side"),
        rx("""\b(game\w*|play\w*|arcade|retro)\b""") to mapOf("glyph" to "🕹️", "color" to "pink", "face" to "happy", "visor" to "screen"),
        rx("""\b(home|house|family|kid\w*|chore\w*)\b""") to mapOf("glyph" to "🏡", "color" to "peach", "face" to "happy"),
        rx("""\b(weather|rain\w*|storm\w*|forecast\w*)\b""") to mapOf("glyph" to "⛅️", "color" to "sky", "antenna" to "bolt", "face" to "content"),
        rx("""\b(learn\w*|teach\w*|tutor\w*|school|class\w*|language\w*)\b""") to mapOf("glyph" to "🎓", "color" to "butter", "visor" to "goggles", "face" to "pill", "hair" to "pony"),
    )

    private val apostrophes = Regex("[’']")
    private val nonWords = Regex("""[^\p{L}\p{N}\s.-]+""")

    fun plain(text: String): String = nonWords.replace(apostrophes.replace(text.lowercase(), ""), " ")

    fun topic(about: String): Map<String, String>? {
        val text = plain(about)
        return entries.firstOrNull { it.first.containsMatchIn(text) }?.second
    }
}

/** The names the editor shows (`S/ui-heads/labels.ts`). */
object HeadLabels {
    val forms = mapOf("round" to "Round", "blob" to "Blob", "square" to "Square", "pill" to "Pill", "triangle" to "Triangle",
        "hex" to "Hex", "cloud" to "Cloud", "drop" to "Drop", "star" to "Star", "heart" to "Heart")
    val colors = mapOf(
        "ink" to "Ink", "mint" to "Mint", "teal" to "Teal", "sky" to "Sky", "lilac" to "Lilac", "pink" to "Bubblegum", "coral" to "Coral",
        "peach" to "Orange", "butter" to "Orange", "lime" to "Grass", "paper" to "Paper", "red" to "Red", "grass" to "Grass", "forest" to "Forest",
        "cobalt" to "Cobalt", "denim" to "Denim", "grape" to "Grape", "plum" to "Plum", "magenta" to "Magenta", "rose" to "Bubblegum", "wine" to "Wine",
        "caramel" to "Cocoa", "cocoa" to "Cocoa", "slate" to "Slate",
    )
    /** A dot-matrix head's outline names (in `form`). */
    val outlines = mapOf("round" to "Round", "square" to "Square", "tall" to "Tall", "wide" to "Wide", "pebble" to "Pebble",
        "cloud" to "Cloud", "arch" to "Arch", "shield" to "Shield", "drop" to "Drop", "leaf" to "Leaf", "hex" to "Hex",
        "octagon" to "Octagon", "heart" to "Heart")
    val tiles = mapOf("dark" to "Dark", "light" to "Light", "color" to "Color", "none" to "None")
    val themes = mapOf("robot" to "Robot", "persona" to "Character", "dots" to "Dots", "orb" to "Orb", "pixel" to "Pixel",
        "glyph" to "Emoji", "shape" to "Shapes", "matrix" to "Matrix")
    val shapes = mapOf("dome" to "HQ", "blob" to "Round", "puff" to "Block", "pebble" to "Wide", "shield" to "Bucket", "diamond" to "Hex",
        "cat" to "Cat", "ghost" to "Ghost", "cloud" to "Cloud", "heart" to "Heart", "star" to "Star", "drop" to "Drop")
    val visors = mapOf("band" to "Visor", "goggles" to "Goggles", "screen" to "Screen", "none" to "None")
    val shells = mapOf("ink" to "Ink", "color" to "Color", "duo" to "Two-Tone", "chrome" to "Chrome")
    val antennas = mapOf("none" to "None", "bulb" to "Bulb", "twin" to "Twin", "bolt" to "Bolt", "ring" to "Halo")
    val ears = mapOf("none" to "None", "headset" to "Headset", "bolts" to "Bolts", "fins" to "Fins")
    val patterns = mapOf("face" to "Face", "grid" to "Ripple", "bloom" to "Bloom", "ring" to "Ring", "spark" to "Spark", "wave" to "Voice")

    /** A head in a few words for TalkBack ("Robot, Teal, Cat"): its theme, its colour and the theme's main part. */
    fun summary(h: HeadRecord): String {
        val part = when (h.theme) {
            "robot" -> shapes[h.shape]
            "dots" -> patterns[h.pattern]
            "glyph" -> h.glyph
            "shape" -> forms[h.form]
            "matrix" -> outlines[h.form]
            else -> null
        }
        return listOfNotNull(themes[h.theme] ?: h.theme, colors[h.color] ?: h.color, part).joinToString(", ")
    }
}
