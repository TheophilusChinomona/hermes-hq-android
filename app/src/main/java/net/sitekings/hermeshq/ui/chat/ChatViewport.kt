package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp

/** Measure the input first, then bound the scrollable docks so they can't push out the transcript. */
@Composable
internal fun ChatViewport(
    modifier: Modifier,
    transcript: @Composable ColumnScope.() -> Unit,
    docks: @Composable () -> Unit,
    composer: @Composable () -> Unit,
) {
    Layout(modifier = modifier, content = {
        Column(Modifier.fillMaxWidth()) { transcript() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { docks() }
        Box(Modifier.fillMaxWidth()) { composer() }
    }) { children, available ->
        val loose = available.copy(minHeight = 0)
        val input = children[2].measure(loose)
        val remainder = available.maxHeight - input.height
        val transcriptReserve = minOf(remainder / 2, 112.dp.roundToPx())
        val dock = children[1].measure(loose.copy(maxHeight = remainder - transcriptReserve))
        val transcriptHeight = remainder - dock.height
        val messages = children[0].measure(loose.copy(minHeight = transcriptHeight, maxHeight = transcriptHeight))
        layout(available.maxWidth, available.maxHeight) {
            messages.placeRelative(0, 0)
            dock.placeRelative(0, transcriptHeight)
            input.placeRelative(0, transcriptHeight + dock.height)
        }
    }
}
