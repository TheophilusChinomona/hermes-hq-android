package net.sitekings.hermeshq.ui.notices

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.attachments.ImageDecode
import net.sitekings.hermeshq.links.SharedItems
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.notify.ChatTarget
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.SectionHeader
import net.sitekings.hermeshq.ui.kit.tap

/**
 * Shared to HQ from another app (upstream Share sheet and App/Share): "Send to" a bot. Picking one opens its Bot Chat
 * with the shared words in the composer and the photos in the tray; nothing is sent until the person sends it.
 */
@Composable
fun SharePickerHost(model: AppModel) {
    val share by model.pendingShare.collectAsState()
    val items = share ?: return
    val roster by model.roster.collectAsState()
    val scope = rememberCoroutineScope()
    var opening by remember(items) { mutableStateOf(false) }
    var error by remember(items) { mutableStateOf<String?>(null) }
    BackHandler { model.pendingShare.value = null }
    SharePicker(
        items, ShareOrder.ordered(roster.bots.filter { !it.meta.hidden }), loading = roster.bots.isEmpty() && roster.loading,
        opening = opening, error = error, model = model,
        onCancel = { model.pendingShare.value = null },
        onPick = { bot ->
            if (!opening) {
                opening = true; error = null
                scope.launch {
                    try {
                        val id = model.botChatId(bot)
                        model.attachShare(items, bot.profile, id)
                        model.pendingShare.value = null
                        model.pendingOpen.value = ChatTarget(id, bot.profile, BOT_CHAT_TITLE)
                    } catch (e: Exception) {
                        error = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn't open this chat."
                    } finally { opening = false }
                }
            }
        },
    )
}

/** The sheet's order and second lines (upstream ShareSheetState). */
object ShareOrder {
    /** Most recently active first; ties, and bots without a time, keep the roster's own order. */
    fun ordered(bots: List<Bot>): List<Bot> =
        bots.withIndex().sortedWith(compareByDescending<IndexedValue<Bot>> { it.value.rosterTime }.thenBy { it.index }).map { it.value }

    /** A bot's second line: when its chat was last active, or just what a share goes to. */
    fun subtitle(bot: Bot, now: Long = System.currentTimeMillis()): String {
        val active = bot.rosterTime.takeIf { it > 0 } ?: return SharedItems.BOT_CHAT
        // A chat stamped a little ahead of this phone's clock is "now", never "in 3 sec.".
        val then = minOf((active * 1000).toLong(), now)
        return "Active " + DateUtils.getRelativeTimeSpanString(then, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
    }
}

@Composable
internal fun SharePicker(
    items: SharedItems, bots: List<Bot>, loading: Boolean, opening: Boolean, error: String?, model: AppModel?,
    onCancel: () -> Unit, onPick: (Bot) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).tap {}) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
            item {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp).height(48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Cancel", style = HQType.body, color = HQColors.tintText,
                        modifier = Modifier.clip(RoundedCornerShape(50)).tap(onClick = onCancel).padding(horizontal = 14.dp, vertical = 10.dp))
                    Box(Modifier.weight(1f), Alignment.Center) {
                        Text(SharedItems.TITLE, style = HQType.headline, color = HQColors.label, modifier = Modifier.semantics { heading() })
                    }
                    Spacer(Modifier.size(width = 84.dp, height = 1.dp))
                }
            }
            item { SharedPreview(items) }
            SharedItems.overCap(items.skippedImages)?.let { line ->
                item { Text(line, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            }
            item { SectionHeader(SharedItems.SEND_TO) }
            if (bots.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
                    if (loading) ActivitySpinner() else Text(SharedItems.PREPARING, style = HQType.subheadline, color = HQColors.label2)
                }
            }
            items(bots, key = { it.profile }) { bot ->
                Row(Modifier.fillMaxWidth().tap(enabled = !opening) { onPick(bot) }.padding(horizontal = 20.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeadView(Head.forBot(bot), 40.dp, profile = bot.profile)
                    Column(Modifier.weight(1f)) {
                        Text(bot.name, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ShareOrder.subtitle(bot), style = HQType.subheadline, color = HQColors.label2, maxLines = 1)
                    }
                }
            }
            error?.let { item { Text(it, style = HQType.footnote, color = HQColors.red, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) } }
        }
        if (opening) Box(Modifier.fillMaxSize().navigationBarsPadding(), Alignment.Center) { ActivitySpinner() }
    }
}

/** What was shared: the words (a few lines) and the photos as small tiles. */
@Composable
private fun SharedPreview(items: SharedItems) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(16.dp))
        .background(HQColors.fill3).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.images.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(items.images) { uri -> Thumb(uri) }
            }
        }
        if (items.text.isNotBlank()) {
            Text(items.text, style = HQType.subheadline, color = HQColors.label, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Thumb(uri: android.net.Uri) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { ImageDecode.decode({ context.contentResolver.openInputStream(uri) }, 256)?.asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(HQColors.fill)) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
