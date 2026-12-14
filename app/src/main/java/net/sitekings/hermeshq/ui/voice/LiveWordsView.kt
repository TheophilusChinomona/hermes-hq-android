package net.sitekings.hermeshq.ui.voice

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.voice.LiveWords
import net.sitekings.hermeshq.voice.LiveWordsText

/**
 * [live words] The words as you speak, where typed words go (upstream `LiveWordsView`, 3x-live-words §4): heard, not
 * typed, so in italics of the composer's own type; read-only. The newest two words are lighter (the engine may still
 * change them); before the first word, *Listening…* holds their place. At most four lines: the oldest give way
 * behind "… " so the newest words stay in sight.
 */
@Composable
fun LiveWordsView(words: LiveWordsText, modifier: Modifier = Modifier) {
    val (steady, newest) = LiveWords.split(words)
    val all = words.all
    val text = buildAnnotatedString {
        if (all.isEmpty()) withStyle(SpanStyle(color = HQColors.label3)) { append("Listening…") }
        else {
            val head = LiveWordsShown.tail(steady, newest)
            withStyle(SpanStyle(color = HQColors.label)) { append(head) }
            if (head.isNotEmpty() && newest.isNotEmpty()) append(" ")
            withStyle(SpanStyle(color = HQColors.label2)) { append(newest) }
        }
    }
    Text(
        text, style = HQType.body.copy(fontStyle = FontStyle.Italic), maxLines = 4,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp).animateContentSize()
            .testTag("voice.words")
            .semantics {
                contentDescription = "What You Said"
                stateDescription = all.ifEmpty { "Listening" }
                liveRegion = LiveRegionMode.Polite
            },
    )
}

object LiveWordsShown {
    /** About four lines of the composer's type: past it, the oldest words give way behind "… ". */
    const val LIMIT = 200

    fun tail(steady: String, newest: String, limit: Int = LIMIT): String {
        val room = limit - newest.length
        if (steady.length <= room) return steady
        val cut = steady.takeLast(maxOf(0, room))
        val start = cut.indexOf(' ').let { if (it < 0) 0 else it + 1 }
        return "… " + cut.substring(start)
    }
}
