package net.sitekings.hermeshq.ui.render

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.render.LinkPreviewParsing
import net.sitekings.hermeshq.chat.render.LinkPreviews
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.tap

/**
 * A bare web address alone in its paragraph (upstream LinkChipView): the site's icon (a globe until one arrives), the
 * page's title (its address in words until then) and the host. The size is fixed from the start, so a late title never
 * moves the transcript. The title and icon come from the phone's own bounded, cookieless read ([LinkPreviews]).
 */
@Composable
fun LinkChip(url: String) {
    val uri = LocalUriHandler.current
    val host = remember(url) { LinkPreviewParsing.displayHost(url) }
    var title by remember(url) { mutableStateOf(LinkPreviews.known(url)?.title?.trim()?.ifEmpty { null } ?: LinkPreviewParsing.bareLinkLabel(null, url)) }
    var icon by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        val preview = LinkPreviews.preview(url) ?: return@LaunchedEffect
        preview.title.trim().takeIf { it.isNotEmpty() }?.let { title = it }
        icon = preview.icon?.let { bytes ->
            withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
        }
    }
    // A title that already starts with the host shows alone.
    val showHost = host.isNotEmpty() && !title.lowercase().startsWith(host.lowercase())
    Row(
        Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).tap { runCatching { uri.openUri(url) } }
            .height(60.dp).padding(horizontal = 12.dp)
            .semantics { role = Role.Button; contentDescription = if (showHost) "Link, $title, $host" else "Link, $title" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val image = icon
        if (image != null) Image(image, null, Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)))
        else Icon(Icons.Rounded.Language, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontSize = 17.sp, lineHeight = 22.sp, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (showHost) Text(host, fontSize = 12.sp, lineHeight = 16.sp, color = HQColors.label2, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
