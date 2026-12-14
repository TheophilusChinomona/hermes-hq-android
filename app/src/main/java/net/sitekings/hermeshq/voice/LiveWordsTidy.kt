package net.sitekings.hermeshq.voice

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson

/**
 * Live Words' tidy pass (upstream `LiveWordsTidy`, docs/spec/3x-live-words.md §2.1): what the recognizer heard, made
 * ready to show and send.
 *
 * - "uh" and "um" go.
 * - The person's own fixes are written ("Kua" → "CUA"). They are learned when a memo's words are corrected in review
 *   ([WordFixes.learn]), and listed in Settings › Voice › Word Fixes.
 * - A name from the person's vocabulary (bots, the app's own words) is written where the heard words sound the same,
 *   word for word ("clawed code" → "Claude Code"), or spell it with spaces ("test flight" → "TestFlight").
 *
 * Pure: a listener takes a snapshot when it starts and tidies on any thread.
 */
data class WordFix(val heard: String, val meant: String)

data class LiveWordsTidy(
    /** Learned fixes, applied before anything else matches names. */
    val fixes: List<WordFix> = emptyList(),
    /** Names to write as spelled when the heard words sound the same (bots, the app's own words). */
    val names: List<String> = emptyList(),
) {
    fun apply(words: LiveWordsText): LiveWordsText = LiveWordsText(apply(words.settled), apply(words.pending))

    fun apply(text: String): String {
        var tokens = tokens(text)
        if (tokens.isEmpty()) return text
        tokens = droppingFillers(tokens)
        for (fix in fixes.sortedByDescending { tokens(it.heard).size }) {
            tokens = replacing(tokens(fix.heard).map { it.core }, fix.meant, tokens) { a, b -> a.equals(b, ignoreCase = true) }
        }
        for (name in names) {
            if (name.isEmpty()) continue
            val parts = tokens(name).map { it.core }
            if (parts.isEmpty()) continue
            // Spelled with spaces, or its casing lost: "test flight", "cua" (only a name with its own casing: "home"
            // stays "home" even with a bot called Home).
            tokens = joined(name, parts, tokens)
            // Sounds the same word for word, in another spelling: "clawed code". Names of two words or more only: one
            // word alone sounds like too much ("Ivy" and "some").
            if (parts.size >= 2) {
                tokens = replacing(parts, name, tokens) { heard, wanted ->
                    val a = Phonetic.key(heard)
                    a.isNotEmpty() && a == Phonetic.key(wanted)
                }
            }
        }
        return tokens.joinToString(" ") { it.text }
    }

    /** One word as heard, with what stands around it ("a," → "", "a", ","). */
    data class Token(val lead: String, val core: String, val trail: String) {
        val text: String get() = lead + core + trail
        /** It ends a sentence. */
        val endsSentence: Boolean get() = trail.any { it in SENTENCE_ENDS }
    }

    companion object {
        /** The app's own words, always known. */
        val builtInNames = listOf(
            "Hermes", "HQ", "Claude Code", "Codex", "Composio", "TestFlight", "Nous Research", "Home Assistant",
            "GitHub", "OpenAI", "ChatGPT", "Tailscale", "Telegram", "iPhone", "iPad", "macOS", "Kanban",
        )

        /** The fillers dropped. Not "hmm" or "uh-huh" (they answer something), not "er" (ER). */
        val fillers: Set<String> = setOf("uh", "uhh", "uhhh", "um", "umm", "ummm", "uhm", "erm")

        private const val SENTENCE_ENDS = ".?!…"

        fun tokens(text: String): List<Token> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { piece ->
            val first = piece.indexOfFirst { it.isLetterOrDigit() }
            val last = piece.indexOfLast { it.isLetterOrDigit() }
            if (first < 0 || last < 0) return@map Token(piece, "", "")
            fun inWord(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-'
            var end = last
            while (end + 1 < piece.length && inWord(piece[end + 1]) && piece[end + 1] != '-') end++
            Token(piece.substring(0, first), piece.substring(first, end + 1), piece.substring(end + 1))
        }

        private fun capitalized(word: String): String =
            if (word.isEmpty()) word else word.substring(0, 1).uppercase() + word.substring(1)

        /** "create a, uh, clawed" → "create a clawed"; "Uh, toy that" → "Toy that"; "I think, um." → "I think." */
        fun droppingFillers(input: List<Token>): List<Token> {
            val out = mutableListOf<Token>()
            var capitalizeNext = false
            input.forEachIndexed { index, token ->
                if (token.core.lowercase() !in fillers || token.lead.isNotEmpty()) {
                    out += if (capitalizeNext && token.core.isNotEmpty()) token.copy(core = capitalized(token.core)) else token
                    capitalizeNext = false
                    return@forEachIndexed
                }
                val startsSentence = out.lastOrNull()?.endsSentence ?: true
                val ending = token.trail.filter { it in SENTENCE_ENDS }
                val previous = out.lastOrNull()
                if (ending.isNotEmpty() && previous != null) {
                    // "I think, um." → "I think."
                    if (!previous.endsSentence) out[out.size - 1] = previous.copy(trail = previous.trail.trimEnd(',') + ending)
                } else if (ending.isEmpty() && previous != null && previous.trail == "," && index + 1 < input.size &&
                    previous.core.lowercase() in gluedToNext
                ) {
                    // "of, um, a rainbow": the commas were only the filler's.
                    out[out.size - 1] = previous.copy(trail = "")
                }
                if (startsSentence && ending.isEmpty()) capitalizeNext = true
            }
            return out
        }

        /** Words a sentence doesn't pause after: a comma right after one was put there for the filler that followed. */
        private val gluedToNext: Set<String> = setOf(
            "a", "an", "the", "of", "to", "for", "with", "and", "or", "but", "in", "on", "at", "my", "your", "our", "their",
            "his", "her", "its", "is", "are", "was", "were", "be", "by", "from", "into", "about", "some", "this", "these",
            "those", "can", "could", "would", "should", "will", "just", "like",
        )

        /**
         * Every run of tokens whose words match [parts] (by [match]), written as [replacement]: the first token's lead
         * and the last one's trail kept. A run never crosses a comma or a sentence's end.
         */
        fun replacing(parts: List<String>, replacement: String, tokens: List<Token>, match: (String, String) -> Boolean): List<Token> {
            if (parts.isEmpty() || tokens.size < parts.size) return tokens
            val wanted = tokens(replacement)
            if (wanted.isEmpty()) return tokens
            val out = mutableListOf<Token>()
            var i = 0
            while (i < tokens.size) {
                val end = i + parts.size
                val run = if (end <= tokens.size) tokens.subList(i, end) else null
                if (run != null &&
                    run.withIndex().all { (k, t) -> match(t.core, parts[k]) && (k == parts.size - 1 || t.trail.isEmpty()) && (k == 0 || t.lead.isEmpty()) } &&
                    run.map { it.core } != wanted.map { it.core }
                ) {
                    val words = wanted.toMutableList()
                    words[0] = words[0].copy(lead = tokens[i].lead + words[0].lead)
                    words[words.size - 1] = words.last().copy(trail = words.last().trail + tokens[end - 1].trail)
                    val first = words[0].core.firstOrNull()
                    if (startsSentence(i, tokens) && first != null && first.isLowerCase() && tokens[i].core.firstOrNull()?.isUpperCase() == true) {
                        words[0] = words[0].copy(core = capitalized(words[0].core))
                    }
                    out += words
                    i = end
                } else {
                    out += tokens[i]
                    i++
                }
            }
            return out
        }

        private fun startsSentence(index: Int, tokens: List<Token>): Boolean = index == 0 || tokens[index - 1].endsSentence

        /**
         * [name] spelled with spaces ("test flight", "Test Flight") or, for a name with its own casing ("TestFlight",
         * "CUA", "iPhone"), its casing lost ("testflight", "cua").
         */
        private fun joined(name: String, parts: List<String>, tokens: List<Token>): List<Token> {
            val squashed = parts.joinToString("").lowercase()
            // Its own casing: a capital after the first letter (TestFlight, iPhone, CUA). "Hermes" heard as "hermes" is
            // left alone: a one-word name without one may be an everyday word too.
            val ownCasing = parts.any { p -> p.drop(1).any { it.isUpperCase() } }
            var result = tokens
            for (count in 3 downTo 1) {
                if (count > 1 || ownCasing) result = replacingRuns(count, squashed, name, result)
            }
            return result
        }

        private fun replacingRuns(count: Int, squashed: String, name: String, tokens: List<Token>): List<Token> {
            if (tokens.size < count) return tokens
            val wanted = tokens(name)
            val out = mutableListOf<Token>()
            var i = 0
            while (i < tokens.size) {
                val end = i + count
                val run = if (end <= tokens.size) tokens.subList(i, end) else null
                if (run != null &&
                    run.withIndex().all { (k, t) -> (k == count - 1 || t.trail.isEmpty()) && (k == 0 || t.lead.isEmpty()) && t.core.isNotEmpty() } &&
                    run.joinToString("") { it.core }.replace("-", "").lowercase() == squashed &&
                    run.map { it.core } != wanted.map { it.core }
                ) {
                    val words = wanted.toMutableList()
                    words[0] = words[0].copy(lead = tokens[i].lead + words[0].lead)
                    words[words.size - 1] = words.last().copy(trail = words.last().trail + tokens[end - 1].trail)
                    out += words
                    i = end
                } else {
                    out += tokens[i]
                    i++
                }
            }
            return out
        }
    }
}

/**
 * A word's sound, roughly (Lawrence Philips' Metaphone, with a vowel-following W or Y silent: "clawed" and "Claude"
 * both KLT). Only used to compare a heard word with a name's.
 */
object Phonetic {
    private val vowels = setOf('A', 'E', 'I', 'O', 'U')

    fun key(word: String): String {
        var w = word.uppercase().filter { it in 'A'..'Z' }.toMutableList()
        if (w.isEmpty()) return ""
        // Starts that drop a letter.
        val start = w.take(2).joinToString("")
        if (start in setOf("AE", "GN", "KN", "PN", "WR")) w.removeAt(0)
        if (w.firstOrNull() == 'X') w[0] = 'S'
        if (start == "WH") w.removeAt(1)
        // Doubles, except C.
        val deduped = mutableListOf<Char>()
        for (c in w) if (c != deduped.lastOrNull() || c == 'C') deduped += c
        w = deduped
        fun at(i: Int): Char? = if (i >= 0 && i < w.size) w[i] else null
        fun isVowel(i: Int): Boolean = at(i)?.let { it in vowels } ?: false
        val out = StringBuilder()
        var i = 0
        while (i < w.size) {
            val c = w[i]
            val next = at(i + 1)
            val prev = at(i - 1)
            when (c) {
                'A', 'E', 'I', 'O', 'U' -> if (i == 0) out.append(c)
                'B' -> if (!(prev == 'M' && i == w.size - 1)) out.append('B')
                'C' -> when {
                    next == 'I' && at(i + 2) == 'A' -> out.append('X')
                    next == 'H' -> { out.append(if (prev == 'S') 'K' else 'X'); i++ }
                    next != null && next in "IEY" -> if (prev != 'S') out.append('S')
                    else -> out.append('K')
                }
                'D' -> {
                    val n2 = at(i + 2)
                    if (next == 'G' && n2 != null && n2 in "EIY") { out.append('J'); i++ } else out.append('T')
                }
                'G' -> when {
                    next == 'H' && !(i + 2 >= w.size || isVowel(i + 2)) -> Unit
                    next == 'N' && (i + 2 == w.size || (at(i + 2) == 'E' && at(i + 3) == 'D' && i + 4 == w.size)) -> Unit
                    next != null && next in "IEY" && prev != 'G' -> out.append('J')
                    else -> out.append('K')
                }
                'H' -> when {
                    prev != null && prev in "CSPTG" -> Unit
                    isVowel(i - 1) && !isVowel(i + 1) -> Unit
                    else -> out.append('H')
                }
                'K' -> if (prev != 'C') out.append('K')
                'P' -> if (next == 'H') { out.append('F'); i++ } else out.append('P')
                'Q' -> out.append('K')
                'S' -> {
                    val n2 = at(i + 2)
                    when {
                        next == 'H' -> { out.append('X'); i++ }
                        next == 'I' && n2 != null && n2 in "OA" -> out.append('X')
                        else -> out.append('S')
                    }
                }
                'T' -> {
                    val n2 = at(i + 2)
                    when {
                        next == 'I' && n2 != null && n2 in "OA" -> out.append('X')
                        next == 'H' -> { out.append('0'); i++ }
                        !(next == 'C' && n2 == 'H') -> out.append('T')
                    }
                }
                'V' -> out.append('F')
                'W', 'Y' -> if (isVowel(i + 1) && (i == 0 || !isVowel(i - 1))) out.append(c)
                'X' -> out.append("KS")
                'Z' -> out.append('S')
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }
}

/**
 * The person's fixes (Settings › Voice › Word Fixes): taught by correcting a memo's words in review, or added there,
 * newest first, kept on this phone (`hq.voice.wordFixes`, iOS's key and JSON shape: `[{"heard","meant"}]`). Every
 * listening starts with them ([LiveWords.listen]), so a word fixed once is written right in later memos and Dictate.
 * They belong to the person, not a gateway: one list for every gateway, as on iOS.
 */
object WordFixes {
    const val KEY = "hq.voice.wordFixes"
    /** The most kept; the oldest go first. */
    const val LIMIT = 200

    private var prefs: SharedPreferences? = null
    private val _all = MutableStateFlow<List<WordFix>>(emptyList())
    /** Newest first. */
    val all: StateFlow<List<WordFix>> = _all

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("hq_voice_prefs", Context.MODE_PRIVATE)
        prefs = p
        _all.value = decode(p.getString(KEY, null))
    }

    /** Tests: nothing kept, nothing read. */
    fun resetForTests() { prefs = null; _all.value = emptyList() }

    /** [sync] Another device's list was written underneath: read it again. */
    fun reload() { prefs?.let { _all.value = decode(it.getString(KEY, null)) } }

    fun decode(text: String?): List<WordFix> {
        val array = text?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? JsonArray ?: return emptyList()
        return array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val heard = (o["heard"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            val meant = (o["meant"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            WordFix(heard, meant)
        }
    }

    fun encode(fixes: List<WordFix>): String = buildJsonArray {
        fixes.forEach { f -> add(buildJsonObject { put("heard", f.heard); put("meant", f.meant) }) }
    }.toString()

    private fun save(fixes: List<WordFix>) {
        val kept = fixes.take(LIMIT)
        _all.value = kept
        prefs?.edit()?.apply { if (kept.isEmpty()) remove(KEY) else putString(KEY, encode(kept)) }?.apply()
    }

    /** Adds [fix] first; one already kept for the same heard words is replaced. */
    fun add(fix: WordFix) {
        val heard = fix.heard.trim()
        val meant = fix.meant.trim()
        if (heard.isEmpty() || meant.isEmpty() || heard == meant) return
        save(listOf(WordFix(heard, meant)) + _all.value.filterNot { it.heard.equals(heard, ignoreCase = true) })
    }

    fun remove(heard: String) = save(_all.value.filter { it.heard != heard })

    fun removeAll() = save(emptyList())

    /** Learns what a correction teaches ([lessons]), and says how many fixes it kept. */
    fun learn(heard: String, meant: String): Int {
        val lessons = lessons(heard, meant)
        lessons.asReversed().forEach { add(it) }
        return lessons.size
    }

    /**
     * What correcting [heard] into [meant] teaches: each run of one to three heard words replaced by one to four
     * others, when at least one heard word isn't an everyday word ("Kua" → "CUA", "from mountain" → "for Robin").
     * Everyday swaps ("you" → "we") are edits of one memo, not fixes for every memo. Words only: no punctuation.
     */
    fun lessons(heard: String, meant: String): List<WordFix> {
        val a = LiveWordsTidy.tokens(heard).map { it.core }.filter { it.isNotEmpty() }
        val b = LiveWordsTidy.tokens(meant).map { it.core }.filter { it.isNotEmpty() }
        if (a.isEmpty() || b.isEmpty() || a.size > 400 || b.size > 400) return emptyList()
        // Longest common run of words (case-insensitive), then the stretches between the shared words.
        val la = a.map { it.lowercase() }
        val lb = b.map { it.lowercase() }
        val table = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.size - 1 downTo 0) for (j in b.size - 1 downTo 0) {
            table[i][j] = if (la[i] == lb[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
        }
        val lessons = mutableListOf<WordFix>()
        val runA = mutableListOf<String>()
        val runB = mutableListOf<String>()
        fun close() {
            if (runA.size in 1..3 && runB.size in 1..4 && runA.any { it.lowercase() !in everyday } &&
                runA.joinToString(" ") != runB.joinToString(" ")
            ) lessons += WordFix(runA.joinToString(" "), runB.joinToString(" "))
            runA.clear(); runB.clear()
        }
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            if (i < a.size && j < b.size && la[i] == lb[j]) {
                // A casing fix ("kua" → "CUA") is a change too; a word made lowercase is a sentence rejoined, not a fix.
                if (a[i] != b[j] && b[j] != lb[j]) { runA += a[i]; runB += b[j]; close() } else close()
                i++; j++
            } else if (j < b.size && (i == a.size || table[i][j + 1] >= table[i + 1][j])) {
                runB += b[j]; j++
            } else {
                runA += a[i]; i++
            }
        }
        close()
        return lessons
    }

    /** Words too common to fix in every memo. */
    val everyday: Set<String> = setOf(
        "a", "about", "after", "again", "all", "also", "am", "an", "and", "any", "are", "as", "at", "back", "be", "because",
        "been", "before", "but", "by", "can", "can't", "come", "could", "did", "do", "does", "don't", "down", "even",
        "for", "from", "get", "give", "go", "going", "good", "got", "had", "has", "have", "he", "her", "here", "him",
        "his", "how", "i", "i'm", "if", "in", "into", "is", "it", "it's", "its", "just", "know", "let", "like", "look",
        "make", "me", "more", "my", "need", "new", "no", "not", "now", "of", "off", "ok", "okay", "on", "one", "only",
        "or", "other", "our", "out", "over", "please", "right", "said", "say", "see", "send", "she", "should", "so",
        "some", "take", "tell", "than", "that", "that's", "the", "their", "them", "then", "there", "there's", "these",
        "they", "thing", "think", "this", "those", "time", "to", "two", "up", "us", "use", "want", "was", "way", "we",
        "well", "were", "what", "when", "where", "which", "who", "why", "will", "with", "would", "yeah", "yes", "you",
        "your", "you're",
    )
}

/** The words every listening knows: the app's own, the bots' names, the person's fixes. */
object LiveWordsVocabulary {
    /** The signed-in gateway's bot names (the app host sets it). */
    @Volatile var botNames: () -> List<String> = { emptyList() }

    fun tidy(): LiveWordsTidy {
        val names = LiveWordsTidy.builtInNames.toMutableList()
        for (name in botNames()) if (name !in names) names += name
        return LiveWordsTidy(WordFixes.all.value, names)
    }
}

/** A listening whose words are tidied ([LiveWordsTidy]) when they settle (what it shows is tidied by its caller). */
class TidiedLiveWords(val inner: LiveWordsListener, val tidy: LiveWordsTidy) : LiveWordsListener {
    override fun feed(samples: ShortArray, count: Int) = inner.feed(samples, count)
    override suspend fun finish(): String = tidy.apply(inner.finish())
    override fun cancel() = inner.cancel()
}
