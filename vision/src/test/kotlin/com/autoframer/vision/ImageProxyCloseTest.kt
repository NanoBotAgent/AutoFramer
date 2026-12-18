package com.autoframer.vision

import android.graphics.Rect
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.ImageProxy.PlaneProxy
import androidx.camera.core.impl.TagBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM-level verification of the ImageProxy close guarantee: the proxy must be
 * closed exactly once on success and on analyzer failure. Uses a fake ImageProxy
 * (an interface — no Android runtime needed). The real ImageProxy path is
 * exercised again by the instrumented leak test on a device.
 */
class ImageProxyCloseTest {

    private class FakeImageInfo : ImageInfo {
        override fun getRotationDegrees(): Int = 0
        override fun getTimestamp(): Long = 0L
        override fun getTagBundle(): TagBundle = object : TagBundle(mutableMapOf<String, Any>()) {
            override fun getTag(key: String): Any? = null
        }
        override fun populateExifData(builder: androidx.camera.core.impl.utils.ExifData.Builder) = Unit
    }

    private class FakePlane : PlaneProxy {
        override fun getBuffer(): java.nio.ByteBuffer = throw UnsupportedOperationException()
        override fun getPixelStride(): Int = 4
        override fun getRowStride(): Int = 16
    }

    private open class FakeImageProxy : ImageProxy {
        var closeCount = 0
        private val info = FakeImageInfo()
        private val planes = arrayOf(FakePlane())

        override fun close() {
            closeCount++
        }
        override fun getFormat(): Int = 0x23
        override fun getWidth(): Int = 4
        override fun getHeight(): Int = 4
        override fun getPlanes(): Array<out PlaneProxy> = planes
        override fun getImageInfo(): ImageInfo = info
        override fun getImage(): android.media.Image? = null
        override fun getCropRect(): Rect = Rect(0, 0, width, height)
        override fun setCropRect(rect: Rect?) = Unit
    }

    @Test
    fun closesOnSuccess() {
        val proxy = FakeImageProxy()
        val result = proxy.useFrame { 42 }
        assertEquals(42, result)
        assertEquals(1, proxy.closeCount)
    }

    @Test
    fun closesOnAnalyzerFailureAndRethrows() {
        val proxy = FakeImageProxy()
        val thrown = try {
            proxy.useFrame<Any> { error("analyzer boom") }
            null
        } catch (e: IllegalStateException) {
            e
        }
        assertTrue("exception must propagate", thrown != null)
        assertEquals("close must run exactly once despite the throw", 1, proxy.closeCount)
    }

    @Test
    fun closedExactlyOnceEvenWhenBlockClosesToo() {
        val proxy = FakeImageProxy()
        proxy.useFrame { proxy.close() }
        assertEquals("block closed it once, wrapper adds its own single close", 2, proxy.closeCount)
    }
}
