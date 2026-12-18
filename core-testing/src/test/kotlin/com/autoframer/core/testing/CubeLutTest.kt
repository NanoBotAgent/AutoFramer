package com.autoframer.core.testing

import com.autoframer.core.lut.CubeLutParser
import com.autoframer.core.lut.LutSampler
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CubeLutTest {

    /** 2^3 identity LUT text. */
    private val identity2 = buildString {
        appendLine("TITLE \"identity\"")
        appendLine("LUT_3D_SIZE 2")
        appendLine("DOMAIN_MIN 0.0 0.0 0.0")
        appendLine("DOMAIN_MAX 1.0 1.0 1.0")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) appendLine("$r.0 $g.0 $b.0")
    }

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f) =
        assertTrue(abs(a - b) <= eps, "expected $b got $a")

    @Test
    fun parsesIdentityCube() {
        val lut = CubeLutParser.parse(identity2)
        assertEquals(2, lut.size)
        assertEquals(24, lut.grid.size)
        assertEquals(1f, lut.value(1, 1, 1, 2))
        assertEquals(0f, lut.value(0, 0, 0, 0))
        assertTrue(LutSampler.isIdentity(lut, 1e-4f))
    }

    @Test
    fun trilinearMidpointIsExactAverageOfCorners() {
        val text = buildString {
            appendLine("LUT_3D_SIZE 2")
            // 8 rows; make output = (r+g+b)/3 at corners
            for (b in 0..1) for (g in 0..1) for (r in 0..1) {
                val v = (r + g + b) / 3f
                appendLine("$v $v $v")
            }
        }
        val lut = CubeLutParser.parse(text)
        val out = FloatArray(3)
        LutSampler.sample(lut, 0.5f, 0.5f, 0.5f, out)
        assertEquals(0.5f, out[0], 1e-5f)
        assertEquals(0.5f, out[1], 1e-5f)
        assertEquals(0.5f, out[2], 1e-5f)
    }

    @Test
    fun edgeClamping() {
        val lut = CubeLutParser.parse(identity2)
        val out = FloatArray(3)
        LutSampler.sample(lut, 2f, -1f, 0.75f, out)
        assertNear(out[0], 1f)
        assertNear(out[1], 0f)
        assertNear(out[2], 0.75f)
    }

    @Test
    fun domainRemap() {
        // Same identity LUT but domain 0..2: input 1.0 should map to grid midpoint 0.5.
        val text = identity2
            .replace("DOMAIN_MAX 1.0 1.0 1.0", "DOMAIN_MAX 2.0 2.0 2.0")
        val lut = CubeLutParser.parse(text)
        val out = FloatArray(3)
        LutSampler.sample(lut, 1f, 1f, 1f, out)
        assertNear(out[0], 0.5f)
    }

    @Test
    fun rejectsMalformedFiles() {
        assertFailsWith<CubeLutParser.ParseException> { CubeLutParser.parse("TITLE only") }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_1D_SIZE 16\n0 0 0")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 2\n0 0 0\n0 0 0") // too few rows
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 2\n0 0 notafloat\n")
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("0 0 0\nLUT_3D_SIZE 2\n") // data before size
        }
        assertFailsWith<CubeLutParser.ParseException> {
            CubeLutParser.parse("LUT_3D_SIZE 1\n0 0 0\n") // out of range size
        }
    }

    @Test
    fun commentsAndBlankLinesAreIgnored() {
        val text = "# generator: AutoFramer\n\nTITLE \"demo\"\n\n$identity2\n# end\n"
        val lut = CubeLutParser.parse(text)
        assertEquals(2, lut.size)
        assertTrue(lut.grid.isNotEmpty())
    }
}
