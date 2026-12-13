package net.sitekings.hermeshq.links

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A share's text and photos, and the photos a share may never hand HQ. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedItemsTest {
    private val own = setOf("net.sitekings.hermeshq.debug.files")

    @Test fun textAlone() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "  https://example.com/post  ")
        assertEquals(SharedItems("https://example.com/post", emptyList(), 0), SharedItems.from(i, own))
        assertNull(SharedItems.from(Intent(Intent.ACTION_SEND).setType("text/plain"), own))
        assertNull(SharedItems.from(Intent(Intent.ACTION_VIEW).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "x"), own))
    }

    @Test fun photosFromOtherAppsOnly() {
        val photo = Uri.parse("content://com.example.photos/media/1")
        val single = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, photo).putExtra(Intent.EXTRA_TEXT, "Look")
        assertEquals(SharedItems("Look", listOf(photo), 0), SharedItems.from(single, own))
        val many = ArrayList((1..12).map { Uri.parse("content://com.example.photos/media/$it") } + listOf(
            Uri.parse("file:///data/data/net.sitekings.hermeshq/shared_prefs/accounts.xml"),
            Uri.parse("content://net.sitekings.hermeshq.debug.files/staging/x.jpg"),
            Uri.parse("content:///no-authority"),
        ))
        val multi = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, many)
        val got = SharedItems.from(multi, own)!!
        assertEquals(SharedItems.MAX_IMAGES, got.images.size)
        assertEquals(2, got.skippedImages)
        assertTrue(got.images.all { it.authority == "com.example.photos" })
        assertEquals("Only the first 10 photos are sent.", SharedItems.overCap(got.skippedImages))
        assertNull(SharedItems.overCap(0))
        // Only HQ's own file: nothing is left to share.
        val mine = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://NET.SITEKINGS.HERMESHQ.DEBUG.FILES/x.png"))
        assertNull(SharedItems.from(mine, own))
    }

    @Test fun aTextShareCarriesNoStreams() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "hi")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://com.example.docs/1"))
        assertEquals(emptyList<Uri>(), SharedItems.from(i, own)!!.images)
    }

    @Test fun longTextIsCut() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "a".repeat(SharedItems.MAX_TEXT + 10))
        assertEquals(SharedItems.MAX_TEXT, SharedItems.from(i, own)!!.text.length)
    }
}
