package com.autoframer.core.testing

import com.autoframer.core.lut.CubeLutParser
import com.autoframer.core.lut.LutSampler
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Strict-parser and sampler edge coverage: row ordering semantics, whitespace
 * tolerance, malformed/non-finite rejection, hull property of trilinear
 * interpolation, and domain remapping with a non-zero DOMAIN_MIN.
 */
class CubeLutEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-5f, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b got $a $msg")

    /** Size-2 LUT whose row values uniquely encode (r, g, b) to pin file order. */
    private fun orderEncodingLut(): String = buildString {
        appendLine("LUT_3D_SIZE 2")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) {
            appendLine("${r * 0.25f} ${g * 0.5f} ${b * 1.0f}")
        }
    }

    @Test
    fun rowOrderIsBlueOuterGreenMiddleRedInner() {
        val lut = CubeLutParser.parse(orderEncodingLut())
        // File rows go b-outer, g-middle, r-inner; grid index ((b*s+g)*s+r)*3.
        assertNear(lut.value(1, 0, 0, 0), 0.25f, msg = "red channel of cell r=1")
        assertNear(lut.value(0, 1, 0, 1), 0.5f, msg = "green channel of cell g=1")
        assertNear(lut.value(0, 0, 1, 2), 1.0f, msg = "blue channel of cell b=1")
        assertNear(lut.value(1, 1, 1, 0), 0.25f)
        assertNear(lut.value(1, 1, 1, 1), 0.5f)
        assertNear(lut.value(1, 1, 1, 2), 1.0f)
    }

    @Test
    fun crlfTabsAndExtraWhitespaceAreTolerated() {
        val text = "TITLE \"crlf\"\r\nLUT_3D_SIZE\t2\r\n0.0\t0.0\t0.0\r\n0.25  0.0   0.0\r\n" +
            "0.0\t0.5\t0.0\r\n0.25 0.5 0.0\r\n0.0 0.0 1.0\r\n0.25 0.0 1.0\r\n" +
            "0.0 0.5 1.0\r\n0.25 0.5 1.0\r\n"
        val lut = CubeLutParser.parse(text)
        assertEquals(2, lut.size)
        assertNear(lut.value(1, 1, 1, 2), 1f)
    }

    @Test
    fun sizeBoundariesAreEnforced() {
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 1\n0 0 0\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 0\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE -2\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 257\n")
        }
    }

    @Test
    fun nonFiniteValuesAreRejected() {
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 2\nNaN 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 2\nInfinity 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 2\n1e400 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n0 0 0\n")
        }
    }

    @Test
    fun wrongRowCountIsRejected() {
        // Size 2 needs exactly 8 rows / 24 floats; give 9.
        val tooMany = buildString {
            appendLine("LUT_3D_SIZE 2")
            repeat(9) { appendLine("0 0 0") }
        }
        assertFailsWith<CubeLutParser.ParseException> { CubeLutParser.parse(tooMany) }
    }

    @Test
    fun lowercaseKeywordHeaderIsRejectedByTheStrictParser() {
        // The parser matches keywords case-insensitively but reads the value
        // from the original line — a lowercase header therefore fails the
        // strict value parse. Pin the current strict behavior.
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("lut_3d_size 2\n" + repeat8("0 0 0"))
        }
    }

    private fun repeat8(row: String) = (1..8).joinToString("\n") { row }

    @Test
    fun gridPointSamplingIsExact() {
        val lut = CubeLutParser.parse(orderEncodingLut())
        val out = FloatArray(3)
        for (r in 0..1) for (g in 0..1) for (b in 0..1) {
            LutSampler.sample(lut, r.toFloat(), g.toFloat(), b.toFloat(), out)
            assertNear(out[0], lut.value(r, g, b, 0), msg = "r=$r g=$g b=$b ch0")
            assertNear(out[1], lut.value(r, g, b, 1), msg = "r=$r g=$g b=$b ch1")
            assertNear(out[2], lut.value(r, g, b, 2), msg = "r=$r g=$g b=$b ch2")
        }
    }

    @Test
    fun samplerStaysWithinTheCornerHull() {
        // Non-monotone corners: interpolated output must lie in the convex
        // hull of the surrounding 8 grid values per channel.
        val text = buildString {
            appendLine("LUT_3D_SIZE 2")
            val vals = arrayOf(
                0.1f, 0.9f, 0.5f, 0.2f, 0.8f, 0.3f, 0.7f, 0.4f,
            )
            var i = 0
            for (b in 0..1) for (g in 0..1) for (r in 0..1) {
                val v = vals[i++]
                appendLine("$v ${1 - v} ${(v * v)}")
            }
        }
        val lut = CubeLutParser.parse(text)
        val out = FloatArray(3)
        for (p in listOf(
            floatArrayOf(0.25f, 0.75f, 0.5f), floatArrayOf(0.1f, 0.9f, 0.05f),
            floatArrayOf(0.99f, 0.01f, 0.44f),
        )) {
            LutSampler.sample(lut, p[0], p[1], p[2], out)
            for (ch in 0..2) {
                var lo = Float.MAX_VALUE
                var hi = -Float.MAX_VALUE
                for (r in 0..1) for (g in 0..1) for (b in 0..1) {
                    val v = lut.value(r, g, b, ch)
                    lo = min(lo, v); hi = max(hi, v)
                }
                assertTrue(out[ch] in lo - 1e-4f..hi + 1e-4f, "ch$ch = ${out[ch]} outside [$lo,$hi]")
            }
        }
    }

    @Test
    fun isIdentityIsFalseForSwappedChannels() {
        // Swap R and B: for size 2 the row value (b, g, r).
        val text = buildString {
            appendLine("LUT_3D_SIZE 2")
            for (b in 0..1) for (g in 0..1) for (r in 0..1) {
                appendLine("$b.0 $g.0 $r.0")
            }
        }
        val lut = CubeLutParser.parse(text)
        assertFalse(LutSampler.isIdentity(lut, 1e-4f))
    }

    @Test
    fun domainMinNonZeroRemapsInput() {
        // Identity grid (r/(s-1)) over domain [0.1, 1.1]: input 0.6 normalizes
        // to 0.5, i.e. the exact grid midpoint value for size-3 identity (0.5).
        val rows = buildString {
            for (b in 0..2) for (g in 0..2) for (r in 0..2)
                appendLine("${r * 0.5f} ${g * 0.5f} ${b * 0.5f}")
        }
        val text = "LUT_3D_SIZE 3\nDOMAIN_MIN 0.1 0.1 0.1\nDOMAIN_MAX 1.1 1.1 1.1\n$rows\n"
        val lut = CubeLutParser.parse(text)
        val out = FloatArray(3)
        LutSampler.sample(lut, 0.6f, 0.6f, 0.6f, out)
        assertNear(out[0], 0.5f, msg = "0.6 in [0.1,1.1] must hit the 0.5 grid point")
    }

    @Test
    fun degenerateDomainCollapsesToZero() {
        val rows = repeat8("0 0 0")
        val text = "LUT_3D_SIZE 2\nDOMAIN_MIN 0.5 0.5 0.5\nDOMAIN_MAX 0.5 0.5 0.5\n$rows\n"
        val lut = CubeLutParser.parse(text)
        val out = FloatArray(3)
        LutSampler.sample(lut, 0.7f, 0.7f, 0.7f, out)
        assertNear(out[0], 0f, msg = "zero-span domain normalizes to 0")
    }

    @Test
    fun sampleOutputIsAlwaysClampedToUnit() {
        // Grid values above 1.0 must never leak out of the sampler.
        val rows = repeat8("1.5 -0.5 2.0")
        val lut = CubeLutParser.parse("LUT_3D_SIZE 2\n$rows\n")
        val out = FloatArray(3)
        LutSampler.sample(lut, 0.3f, 0.6f, 0.9f, out)
        assertTrue(out[0] in 0f..1f && out[1] in 0f..1f && out[2] in 0f..1f, "out=$out")
    }
}
