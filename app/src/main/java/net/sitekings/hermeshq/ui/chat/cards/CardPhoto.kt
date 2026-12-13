package net.sitekings.hermeshq.ui.chat.cards

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.ui.kit.HQColors
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * [shopping] A product's or a hotel's photo: public web pictures, not a gateway's files (the iPhone's ShoppingPhotoView
 * through its remote image path). Public https hosts only, no cookies or credentials, no redirects, at most 8 MB,
 * decoded downsampled; one shared in-memory cache. A photo that doesn't load is the quiet placeholder.
 */
object CardPhotos {
    private const val MAX_BYTES = 8L shl 20
    private const val MAX_SIDE = 1024
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    }
    private val memory = object : LruCache<String, ImageBitmap>(24 shl 10) {
        override fun sizeOf(key: String, value: ImageBitmap) = maxOf(1, value.width * value.height * 4 / 1024)
    }
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    suspend fun load(url: String): ImageBitmap? {
        memory.get(url)?.let { return it }
        if (url in failed || CardText.https(url) == null) return null
        return withContext(Dispatchers.IO) {
            val bytes = runCatching {
                client.newCall(Request.Builder().url(url).header("Accept", "image/*").build()).execute().use { r ->
                    val body = r.body
                    if (!r.isSuccessful || body == null || body.contentLength() > MAX_BYTES) null
                    else body.source().let { src -> if (!src.request(MAX_BYTES + 1)) src.readByteArray() else null }
                }
            }.getOrNull()
            val image = bytes?.let { decode(it) }
            if (image == null) failed += url else memory.put(url, image)
            image
        }
    }

    private fun decode(bytes: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
}

/** The first of [urls] that loads, cropped to fill; the placeholder while none has (or with no loader on the board). */
@Composable
internal fun CardPhoto(urls: List<String>, modifier: Modifier = Modifier, fit: Boolean = false) {
    val loader = LocalCards.current?.photo
    var image by remember(urls) { mutableStateOf<ImageBitmap?>(null) }
    if (loader != null) LaunchedEffect(urls) {
        for (u in urls) { val got = loader(u); if (got != null) { image = got; break } }
    }
    Box(modifier.background(HQColors.fill3), Alignment.Center) {
        val shown = image
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
        else Icon(Icons.Outlined.Image, null, tint = HQColors.label3, modifier = Modifier.size(26.dp))
    }
}
