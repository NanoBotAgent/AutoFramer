package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Grid/property sweep over the normalized crop-rect algebra. CropRectTest pins
 * curated known answers; this suite proves the invariants hold across the whole
 * input space (hundreds of rect × transform combinations).
 */
class CropRectPropertyTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    private val aspects = floatArrayOf(9f / 16f, 4f / 3f, 1f, 16f / 9f)

    /** Input rects stay within 0.55 span so aspect growth never hits the frame clip. */
    private fun gridRects(): List<CropRect> {
        val out = ArrayList<CropRect>(200)
        for (cx in floatArrayOf(0.15f, 0.35f, 0.5f, 0.65f, 0.85f)) {
            for (cy in floatArrayOf(0.15f, 0.35f, 0.5f, 0.65f, 0.85f)) {
                for (w in floatArrayOf(0.1f, 0.3f, 0.55f)) {
                    for (h in floatArrayOf(0.1f, 0.3f, 0.55f)) {
                        out += CropRect.centerSpan(cx, cy, w, h).clamped()
                    }
                }
            }
        }
        return out
    }

    private fun insideUnit(r: CropRect) =
        r.left >= -1e-4f && r.top >= -1e-4f && r.right <= 1f + 1e-4f && r.bottom <= 1f + 1e-4f

    @Test
    fun centerSpanKnownAnswers() {
        val r = CropRect.centerSpan(0.5f, 0.5f, 0.4f, 0.2f)
        assertNear(r.left, 0.3f); assertNear(r.top, 0.4f)
        assertNear(r.right, 0.7f); assertNear(r.bottom, 0.6f)
        assertNear(r.centerX, 0.5f, msg = "cx")
        assertNear(r.centerY, 0.5f, msg = "cy")
    }

    @Test
    fun centerSpanSizePreservedAcrossGrid() {
        for (r in gridRects()) {
            // The grid constructor clamps, so re-derive from the clamped rect.
            assertEquals(r.width, r.right - r.left, 1e-5f)
            assertEquals(r.height, r.bottom - r.top, 1e-5f)
            assertNear((r.left + r.right) / 2f, r.centerX, 1e-5f)
        }
    }

    @Test
    fun aspectAndMinSpanInvariantsAcrossGrid() {
        for (rect in gridRects()) {
            for (aspect in aspects) {
                val out = rect.withAspectAndMinSpan(aspect, 0.35f)
                assertTrue(out.width >= 0.35f - 1e-3f, "w=${out.width} for $rect a=$aspect")
                assertTrue(out.height >= 0.35f - 1e-3f, "h=${out.height} for $rect a=$aspect")
                assertTrue(insideUnit(out), "outside unit: $out from $rect a=$aspect")
                assertNear(out.width / out.height, aspect, 1e-2f, "aspect for $rect a=$aspect")
                // Growth-only: subjects are never cut by the transform.
                assertTrue(out.area >= rect.area - 1e-6f, "shrunk $rect -> $out a=$aspect")
            }
        }
    }

    @Test
    fun minSpanInvariantAcrossGrid() {
        for (rect in gridRects()) {
            val out = rect.withMinSpan(0.35f)
            assertTrue(out.width >= 0.35f - 1e-3f, "w=${out.width}")
            assertTrue(out.height >= 0.35f - 1e-3f, "h=${out.height}")
            assertTrue(insideUnit(out), "outside unit: $out")
            // Min-span never shrinks a dimension that was already large enough.
            assertTrue(out.width >= rect.width - 1e-4f && out.height >= rect.height - 1e-4f)
        }
    }

    @Test
    fun minSpanOfOneFillsTheFrame() {
        val tiny = CropRect(0.45f, 0.45f, 0.5f, 0.5f)
        val out = tiny.withMinSpan(1f)
        assertNear(out.width, 1f, msg = "w")
        assertNear(out.height, 1f, msg = "h")
        assertEquals(CropRect.FULL, out)
    }

    @Test
    fun minSpanAndAspectRejectOutOfRangeArguments() {
        val r = CropRect.FULL
        assertFailsWith<IllegalArgumentException> { r.withMinSpan(-0.1f) }
        assertFailsWith<IllegalArgumentException> { r.withMinSpan(1.5f) }
        assertFailsWith<IllegalArgumentException> { r.withAspect(0f) }
        assertFailsWith<IllegalArgumentException> { r.withAspect(-2f) }
        assertFailsWith<IllegalArgumentException> { r.withAspectAndMinSpan(0f, 0.35f) }
        assertFailsWith<IllegalArgumentException> { r.withAspectAndMinSpan(1f, -0.2f) }
    }

    @Test
    fun unionContainsBothInputsAndGrowsArea() {
        val rects = gridRects()
        // Deterministic pair sweep (stride keeps the cost bounded).
        var i = 0
        while (i < rects.size) {
            val a = rects[i]
            val b = rects[(i * 7 + 13) % rects.size]
            val u = a.union(b)
            assertTrue(u.contains(a) && u.contains(b), "union $u must contain $a and $b")
            assertTrue(u.area >= maxOf(a.area, b.area) - 1e-6f)
            i += 17
        }
    }

    @Test
    fun intersectKnownAnswersTouchingIsDisjoint() {
        val a = CropRect(0f, 0f, 0.5f, 0.5f)
        val b = CropRect(0.25f, 0.25f, 0.75f, 0.75f)
        val inter = a.intersect(b)!!
        assertNear(inter.left, 0.25f); assertNear(inter.top, 0.25f)
        assertNear(inter.right, 0.5f); assertNear(inter.bottom, 0.5f)
        assertNull(a.intersect(CropRect(0.6f, 0.6f, 1f, 1f)), "disjoint")
        assertNull(a.intersect(CropRect(0.5f, 0f, 1f, 0.5f)), "edge-touching counts as disjoint")
    }

    @Test
    fun iouPropertiesAcrossPairs() {
        val rects = gridRects()
        var i = 0
        while (i < rects.size) {
            val a = rects[i]
            val b = rects[(i * 31 + 5) % rects.size]
            assertEquals(1f, a.iou(a), 1e-5f)
            assertEquals(a.iou(b), b.iou(a), 1e-5f, "symmetry")
            val v = a.iou(b)
            assertTrue(v in 0f..1f, "IoU $v out of range")
            i += 23
        }
        // Containment: IoU equals area ratio.
        val outer = CropRect(0f, 0f, 1f, 1f)
        val inner = CropRect(0.25f, 0.25f, 0.75f, 0.75f)
        assertNear(outer.iou(inner), inner.area, 1e-5f)
    }

    @Test
    fun expandedByZeroIsIdentityAndGrowthOnlyOtherwise() {
        for (r in gridRects()) {
            assertEquals(r, r.expandedBy(0f))
            val e = r.expandedBy(0.1f)
            assertTrue(e.area >= r.area - 1e-6f, "expanded $r -> $e shrunk")
            assertTrue(insideUnit(e))
        }
    }

    @Test
    fun shiftedPreservesSizeAndStaysInsideUnit() {
        for (r in gridRects()) {
            for (d in listOf(0.5f to 0f, -0.5f to 0f, 0f to 0.5f, 0f to -0.5f, 0.5f to 0.5f)) {
                val s = r.shifted(d.first, d.second)
                assertNear(s.width, r.width, 1e-4f, "w")
                assertNear(s.height, r.height, 1e-4f, "h")
                assertTrue(insideUnit(s), "shifted $r by $d -> $s")
            }
            assertEquals(r.clamped(), r.shifted(0f, 0f))
        }
    }

    @Test
    fun containsToleratesEpsOverhangOnly() {
        val parent = CropRect(0f, 0f, 1f, 1f)
        assertTrue(parent.contains(CropRect(-1e-5f, -1e-5f, 0.5f, 0.5f)), "within EPS")
        assertTrue(!parent.contains(CropRect(-1e-3f, 0f, 0.5f, 0.5f)), "beyond EPS")
        assertTrue(parent.contains(parent))
    }

    @Test
    fun rejectsInvertedConstructionEveryAxis() {
        assertFailsWith<IllegalArgumentException> { CropRect(0.6f, 0f, 0.2f, 1f) }
        assertFailsWith<IllegalArgumentException> { CropRect(0f, 0.9f, 1f, 0.1f) }
        assertFailsWith<IllegalArgumentException> { CropRect(0.6f, 0.9f, 0.2f, 0.1f) }
        // Degenerate (zero-area) rects are legal — used by filters upstream.
        CropRect(0.5f, 0.5f, 0.5f, 0.5f)
    }

    @Test
    fun fullFrameIsIdentityForEveryTransform() {
        fun assertFull(r: CropRect, what: String) {
            assertNear(r.left, 0f, msg = "$what left")
            assertNear(r.top, 0f, msg = "$what top")
            assertNear(r.right, 1f, msg = "$what right")
            assertNear(r.bottom, 1f, msg = "$what bottom")
        }
        for (aspect in aspects) {
            assertEquals(CropRect.FULL, CropRect.FULL.withAspectAndMinSpan(aspect, 0.35f))
            assertEquals(CropRect.FULL, CropRect.FULL.withMinSpan(0.35f))
            assertEquals(CropRect.FULL, CropRect.FULL.expandedBy(0.5f))
            // shifted hits 1f - (1.3f - 0.3f) style float artifacts; use tolerance.
            assertFull(CropRect.FULL.shifted(0.3f, -0.3f), "shifted a=$aspect")
        }
    }
}
