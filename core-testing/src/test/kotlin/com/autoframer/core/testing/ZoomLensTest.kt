package com.autoframer.core.testing

import com.autoframer.core.camera.LensInfo
import com.autoframer.core.camera.LensSelector
import com.autoframer.core.camera.ZoomMath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZoomLensTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-4f) =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a")

    @Test
    fun prefersWidestLogicalLens() {
        val physicalUw = LensInfo("uw", 1.0f, 1.0f, isLogical = false)
        val logicalWide = LensInfo("main", 0.5f, 12.6f, isLogical = true)
        val physicalTele = LensInfo("tele", 1.0f, 5.0f, isLogical = false)
        assertEquals(logicalWide, LensSelector.select(listOf(physicalUw, physicalTele, logicalWide)))
    }

    @Test
    fun fallsBackToWidestPhysicalWhenNoLogical() {
        val physicalUw = LensInfo("uw", 1.0f, 1.0f, isLogical = false)
        val physicalTele = LensInfo("tele", 1.0f, 5.0f, isLogical = false)
        assertEquals(physicalTele, LensSelector.select(listOf(physicalUw, physicalTele)))
    }

    @Test
    fun nullWhenNoLenses() = assertNull(LensSelector.select(emptyList()))

    @Test
    fun clampsToProbedRangeNeverHardcoded() {
        val lens = LensInfo("main", 0.6f, 2.6f, isLogical = true)
        assertEquals(2.6f, LensSelector.clampRatio(10f, lens), 1e-5f)
        assertEquals(0.6f, LensSelector.clampRatio(0.1f, lens), 1e-5f)
        assertEquals(1.8f, LensSelector.clampRatio(1.8f, lens), 1e-5f)
    }

    @Test
    fun zoomForCrop() {
        assertNear(ZoomMath.zoomForCrop(0.5f, 1f, 12f), 2f)
        assertNear(ZoomMath.zoomForCrop(0.1f, 1f, 8f), 8f, 1e-3f) // clamped to probed max
        assertNear(ZoomMath.zoomForCrop(1f, 1f, 8f), 1f)
    }

    @Test
    fun windowCenterClampedInsideFrame() {
        val (cx, cy) = ZoomMath.windowCenter(0.05f, 0.9f, 2f)
        assertNear(cx, 0.25f)
        assertNear(cy, 0.75f)
        val (cx2, cy2) = ZoomMath.windowCenter(0.5f, 0.5f, 1f)
        assertNear(cx2, 0.5f); assertNear(cy2, 0.5f)
    }
}
