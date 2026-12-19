package com.autoframer.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves the graded bitmap as a NEW image in Pictures/AutoFramer via scoped
 * MediaStore (no storage permission needed on API 29+). Non-destructive: the
 * source file/capture is never modified.
 */
object MediaStoreSaver {

    /**
     * High-quality JPEG encode for the graded export. Pinned by a unit test;
     * the difference vs 92 is real detail retention after tone mapping.
     */
    const val JPEG_QUALITY = 97

    suspend fun save(context: Context, bitmap: Bitmap, lookId: String): Uri =
        withContext(Dispatchers.IO) {
            val name = "AF_${System.currentTimeMillis()}_$lookId.jpg"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AutoFramer")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert rejected")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                        throw IllegalStateException("JPEG encode failed")
                    }
                } ?: throw IllegalStateException("output stream unavailable")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }

    fun tempCaptureFile(context: Context): File =
        File.createTempFile("af_capture_", ".jpg", context.cacheDir)
}
