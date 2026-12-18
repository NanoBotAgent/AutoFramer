package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Row-buffered Bitmap.getPixels/setPixels regression battery. The full-res
 * exporter reads and writes exactly one row at a time — the row-count argument
 * must be 1, and CI's first-ever instrumented run caught the original bug
 * (passing the total row count caused an ArrayIndexOutOfBoundsException on
 * every row). These tests pin the contract across many sizes and strides so
 * this class of bug can never return silently.
 */
@RunWith(AndroidJUnit4::class)
class BitmapRoundTripTest {

    private fun patternBitmap(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val r = (x * 37 + y * 11) % 256
            val g = (x * 5 + y * 91) % 256
            val b = (x * 131 + y * 7) % 256
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun bulk(src: Bitmap, w: Int, h: Int): IntArray {
        val all = IntArray(w * h)
        src.getPixels(all, 0, w, 0, 0, w, h)
        return all
    }

    @Test
    fun rowByRowReadMatchesBulkForManySizes() {
        val sizes = listOf(
            1 to 1, 2 to 3, 3 to 2, 7 to 5, 16 to 16, 33 to 17, 64 to 48, 129 to 3,
        )
        for ((w, h) in sizes) {
            val src = patternBitmap(w, h)
            val expected = bulk(src, w, h)
            val row = IntArray(w)
            for (y in 0 until h) {
                src.getPixels(row, 0, w, 0, y, w, 1) // row count MUST be 1
                for (x in 0 until w) {
                    assertEquals(expected[y * w + x], row[x], "size ${w}x$h at ($x,$y)")
                }
            }
            src.recycle()
        }
    }

    @Test
    fun rowByRowWriteReconstructsTheExactImage() {
        val sizes = listOf(1 to 1, 5 to 9, 32 to 24, 61 to 17)
        for ((w, h) in sizes) {
            val src = patternBitmap(w, h)
            val expected = bulk(src, w, h)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val row = IntArray(w)
            for (y in 0 until h) {
                src.getPixels(row, 0, w, 0, y, w, 1)
                out.setPixels(row, 0, w, 0, y, w, 1) // row count MUST be 1
            }
            val actual = bulk(out, w, h)
            assertTrue(expected.contentEquals(actual), "row-written image must be identical for ${w}x$h")
            src.recycle(); out.recycle()
        }
    }

    @Test
    fun lastRowOfEveryHeightIsReadable() {
        // The original CI failure fired while reading the last rows; pin the
        // boundary explicitly for a range of heights.
        for (h in 1..8) {
            val w = 9
            val src = patternBitmap(w, h)
            val row = IntArray(w)
            val expected = bulk(src, w, h)
            src.getPixels(row, 0, w, 0, h - 1, w, 1) // final row, height=1
            for (x in 0 until w) {
                assertEquals(expected[(h - 1) * w + x], row[x], "last row at h=$h")
            }
            src.recycle()
        }
    }

    @Test
    fun paddedStrideReadsOnlyTheLiveColumns() {
        val w = 10; val h = 6
        val src = patternBitmap(w, h)
        val expected = bulk(src, w, h)
        val stride = w + 8
        val row = IntArray(stride)
        for (y in 0 until h) {
            java.util.Arrays.fill(row, 0x12345678)
            src.getPixels(row, 0, stride, 0, y, w, 1)
            for (x in 0 until w) {
                assertEquals(expected[y * w + x], row[x], "live column ($x,$y)")
            }
            for (pad in w until stride) {
                assertEquals(0x12345678, row[pad], "padding must not be touched at y=$y")
            }
        }
        src.recycle()
    }

    @Test
    fun offsetParameterShiftsTheDestinationIndex() {
        val w = 8; val h = 4
        val src = patternBitmap(w, h)
        val expected = bulk(src, w, h)
        val row = IntArray(w + 4)
        java.util.Arrays.fill(row, 0)
        src.getPixels(row, 2, w, 0, 1, w, 1) // y=1, offset 2
        assertEquals(0, row[0]); assertEquals(0, row[1])
        for (x in 0 until w) {
            assertEquals(expected[w + x], row[2 + x], "offset row at ($x,1)")
        }
        assertEquals(0, row[2 + w]); assertEquals(0, row[2 + w + 1])
        src.recycle()
    }

    @Test
    fun singlePixelProbeMatchesBulkEverywhere() {
        val w = 13; val h = 7
        val src = patternBitmap(w, h)
        val expected = bulk(src, w, h)
        val one = IntArray(1)
        for (y in 0 until h) for (x in 0 until w) {
            src.getPixels(one, 0, 1, x, y, 1, 1)
            assertEquals(expected[y * w + x], one[0], "single pixel ($x,$y)")
        }
        src.recycle()
    }
}
