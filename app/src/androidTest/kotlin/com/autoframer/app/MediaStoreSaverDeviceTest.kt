package com.autoframer.app

import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real MediaStore round trip on-device: save a graded JPEG via scoped storage
 * (no permissions needed on API 29+), read it back, verify the pixels decode,
 * then clean the entry up. tempCaptureFile is verified as well.
 */
@RunWith(AndroidJUnit4::class)
class MediaStoreSaverDeviceTest {

    private fun context() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun testBitmap(): Bitmap {
        val w = 48; val h = 36
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            px[y * w + x] = (0xFF shl 24) or ((x * 5) shl 16) or ((y * 7) shl 8) or 200
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    @Test
    fun tempCaptureFileLivesInCacheWithTheRightShape() {
        val ctx = context()
        val file = MediaStoreSaver.tempCaptureFile(ctx)
        assertTrue(file.exists(), "createTempFile must create the file")
        assertTrue(file.name.startsWith("af_capture_"), "name: ${file.name}")
        assertTrue(file.name.endsWith(".jpg"), "name: ${file.name}")
        assertEquals(ctx.cacheDir, file.parentFile)
        file.delete()
    }

    @Test
    fun saveWritesDecodableJpegIntoPicturesAutoFramer() = runBlocking {
        val ctx = context()
        val bmp = testBitmap()
        var uri: android.net.Uri? = null
        try {
            uri = MediaStoreSaver.save(ctx, bmp, "harbor")
            assertNotNull(uri, "MediaStore insert must return a Uri")

            // The pending flag must be cleared: the entry is now readable.
            val projection = arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
            ctx.contentResolver.query(uri, projection, null, null, null)!!.use { c ->
                assertTrue(c.moveToFirst(), "saved entry must be queryable")
                val name = c.getString(0)
                assertTrue(name.contains("harbor"), "look id must appear in the name: $name")
                assertTrue(name.endsWith(".jpg"), "name: $name")
                assertTrue(c.getString(1).contains("Pictures/AutoFramer"), "path: ${c.getString(1)}")
            }

            // Decode it back: dimensions must match what we wrote.
            val decoded = ctx.contentResolver.openInputStream(uri)!!.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream)
            }
            assertNotNull(decoded, "saved JPEG must decode")
            assertEquals(bmp.width, decoded!!.width)
            assertEquals(bmp.height, decoded.height)
        } finally {
            uri?.let { ctx.contentResolver.delete(it, null, null) }
            bmp.recycle()
        }
    }
}
