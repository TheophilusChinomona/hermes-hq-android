package net.sitekings.hermeshq.attachments

import android.graphics.Bitmap
import net.sitekings.hermeshq.chat.attachments.ImageDecode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageDecodeTest {
    private fun checkImage(format: Bitmap.CompressFormat) {
        val image = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use {
            check(image.compress(format, 90, it))
            it.toByteArray()
        }
        image.recycle()
        val bounds = ImageDecode.bounds { bytes.inputStream() }
        assertNotNull(bounds)
        assertEquals(480, bounds!!.width)
        assertEquals(320, bounds.height)
        val preview = ImageDecode.decode({ bytes.inputStream() }, 240)
        assertNotNull(preview)
        assertEquals(240, preview!!.width)
        assertEquals(160, preview.height)
        preview.recycle()
    }

    @Test fun png() = checkImage(Bitmap.CompressFormat.PNG)
    @Test fun jpeg() = checkImage(Bitmap.CompressFormat.JPEG)
    @Test fun missingOrCorruptStreamsAreRejected() {
        assertNull(ImageDecode.bounds { null })
        assertNull(ImageDecode.decode({ "not an image".byteInputStream() }, 240))
    }
}
