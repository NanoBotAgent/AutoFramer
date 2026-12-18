package com.autoframer.core.testing

import com.autoframer.core.look.ColorMatrixMath
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.look.PresetParams
import com.autoframer.core.lut.LutSampler
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LookPresetTest {

    @Test
    fun serializationRoundTrip() {
        for (preset in LookPreset.entries) {
            val text = preset.encode()
            val decoded = LookPreset.decode(text)
            assertEquals(preset, decoded)
            // Re-encode must be byte-identical (deterministic serialization).
            assertEquals(text, decoded.encode())
        }
    }

    @Test
    fun decodeRejectsUnknownIdAndTamperedParams() {
        assertFailsWith<IllegalArgumentException> { LookPreset.byId("vintage") }
        assertFailsWith<IllegalArgumentException> { LookPreset.decode("nope;exposure=0.0000") }
        val tampered = LookPreset.PRESS.encode().replace("contrast=0.2200", "contrast=0.1000")
        assertFailsWith<IllegalArgumentException> { LookPreset.decode(tampered) }
    }

    @Test
    fun presetParamsEncodeDecode() {
        val p = PresetParams(
            exposure = -0.03f, contrast = 0.1f, saturation = -0.06f, temperature = -0.12f,
            tint = -0.03f, shadowLift = 0.04f, highlightRolloff = 0.2f, blackPoint = 0.01f,
            grainStrength = 0.05f, sharpening = 0.25f,
        )
        val round = PresetParams.decode(p.encode())
        assertEquals(p, round)
        assertFailsWith<IllegalArgumentException> { PresetParams.decode("foo=1.0;exposure=0.5") }
        assertFailsWith<IllegalArgumentException> { PresetParams.decode("exposure=abc") }
    }

    private fun assertNear(a: Float, b: Float, eps: Float, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b±$eps got $a $msg")

    private fun sampleGrid(lut: com.autoframer.core.lut.Lut3D): List<Triple<Float, Float, Float>> {
        val out = FloatArray(3)
        val s = lut.size
        val res = ArrayList<Triple<Float, Float, Float>>(64)
        val inv = 1f / (s - 1)
        for (i in 0 until s step 4) for (j in 0 until s step 4) for (k in 0 until s step 4) {
            LutSampler.sample(lut, i * inv, j * inv, k * inv, out)
            res.add(Triple(out[0], out[1], out[2]))
        }
        return res
    }

    @Test
    fun cleanIsNearIdentity() {
        val lut = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        val inputs = sampleInputs()
        val out = FloatArray(3)
        for ((r, g, b) in inputs) {
            LutSampler.sample(lut, r, g, b, out)
            // contrast 0.06 + rolloff 0.15: midtones stay close to input
            assertNear(out[0], r, 0.09f, "r@$r")
            assertNear(out[1], g, 0.09f, "g@$g")
            assertNear(out[2], b, 0.09f, "b@$b")
        }
    }

    @Test
    fun pressDarkensShadowsAndDuskLiftsThem() {
        val press = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val dusk = PresetLutFactory.buildLut(LookPreset.DUSK.params)
        val out = FloatArray(3)
        val dark = 0.08f
        LutSampler.sample(press, dark, dark, dark, out)
        assertTrue(out[0] < dark - 0.01f, "PRESS must crush shadows: got ${out[0]}")
        LutSampler.sample(dusk, dark, dark, dark, out)
        assertTrue(out[0] > dark + 0.01f, "DUSK must lift shadows: got ${out[0]}")
    }

    @Test
    fun harborIsCoolerThanClean() {
        val clean = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        val harbor = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val outC = FloatArray(3); val outH = FloatArray(3)
        val r = 0.3f; val g = 0.35f; val b = 0.4f
        LutSampler.sample(clean, r, g, b, outC)
        LutSampler.sample(harbor, r, g, b, outH)
        assertTrue(outH[2] - outH[0] > outC[2] - outC[0], "HARBOR blue-red gap must exceed CLEAN's")
    }

    @Test
    fun lutIsMonotonicPerChannel() {
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val out = FloatArray(3)
        var prev = -1f
        for (i in 0 until lut.size) {
            LutSampler.sample(lut, i / (lut.size - 1f), 0.5f, 0.5f, out)
            assertTrue(out[0] >= prev - 1e-3f, "non-monotonic red at $i: ${out[0]} < $prev")
            prev = out[0]
        }
    }

    @Test
    fun buildIsDeterministic() {
        val a = PresetLutFactory.buildGrid(LookPreset.HARBOR.params)
        val b = PresetLutFactory.buildGrid(LookPreset.HARBOR.params)
        assertTrue(a.contentEquals(b))
    }

    private fun sampleInputs(): List<Triple<Float, Float, Float>> = listOf(
        Triple(0f, 0f, 0f), Triple(0.1f, 0.1f, 0.1f), Triple(0.3f, 0.35f, 0.4f),
        Triple(0.5f, 0.5f, 0.5f), Triple(0.8f, 0.6f, 0.2f), Triple(1f, 1f, 1f),
    )
}
