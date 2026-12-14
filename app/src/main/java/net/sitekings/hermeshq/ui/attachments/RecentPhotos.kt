package net.sitekings.hermeshq.ui.attachments

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.attachments.ImageDecode
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** Only temporary picker grants from this chat, never a MediaStore scan or persistent URI grant. */
@Composable
internal fun RecentPhotos(
    photos: List<Uri>, selection: List<Uri>, onBrowse: () -> Unit, onToggle: (Uri) -> Unit,
) {
    val frame = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(24.dp)).background(HQColors.fill3)
    if (photos.isEmpty()) {
        Column(frame.clickable(onClick = onBrowse).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.PhotoLibrary, null, tint = HQColors.tintText, modifier = Modifier.size(28.dp))
            Text("Choose photos", style = HQType.headline, color = HQColors.tintText)
            Text("Only photos you pick appear here.", style = HQType.footnote, color = HQColors.label2)
        }
        return
    }
    val resolver = LocalContext.current.contentResolver
    val scroll = rememberLazyListState()
    LaunchedEffect(photos) { scroll.scrollToItem(0) }
    LazyRow(frame.height(136.dp), state = scroll, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        itemsIndexed(photos, key = { _, uri -> uri }) { index, uri ->
            val number = selection.indexOf(uri) + 1

            val preview by produceState<Result<ImageBitmap>?>(null, uri) {
                value = withContext(Dispatchers.IO) {
                    runCatching { checkNotNull(ImageDecode.decode({ resolver.openInputStream(uri) }, 320)).asImageBitmap() }
                }
            }
            Box(Modifier.size(136.dp).clickable { onToggle(uri) }.semantics {
                selected = number > 0
                contentDescription = "Photo ${index + 1}" + if (number > 0) ", selected $number" else ""
            }, contentAlignment = Alignment.Center) {
                val bitmap = preview?.getOrNull()
                if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else if (preview?.isFailure == true) Text("No preview", style = HQType.footnote, color = HQColors.label2)
                else Icon(Icons.Outlined.PhotoLibrary, null, tint = HQColors.label2)
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape)
                    .background(if (number > 0) HQColors.tint else Color.Black.copy(alpha = 0.3f))
                    .border(1.5.dp, Color.White, CircleShape), Alignment.Center) {
                    if (number > 0) Text(number.toString(), style = HQType.footnote, color = Color.White)
                }
            }
        }
        item {
            Column(Modifier.size(136.dp).clickable(onClick = onBrowse), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.PhotoLibrary, null, tint = HQColors.tintText)
                Text("Choose more", style = HQType.footnote, color = HQColors.tintText)
            }
        }
    }
}
