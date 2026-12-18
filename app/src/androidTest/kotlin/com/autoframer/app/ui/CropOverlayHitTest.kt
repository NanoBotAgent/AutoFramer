package com.autoframer.app.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.geometry.FillCenterMapper
import androidx.compose.ui.geometry.Offset
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Corner-hit classification for the crop overlay's drag gestures. The function
 * is pure (view-space rect + touch point + radius -> gesture mode), so the
 * instrumented battery pins its full contract: corners win, inside pans,
 * outside does nothing, and the radius is inclusive.
 */
@RunWith(AndroidJUnit4::class)
class CropOverlayHitTest {

    /** 100x100 view rect for a full-frame crop. */
    private val vr = FillCenterMapper.ViewRect(0f, 0f, 100f, 100f)

    @Test
    fun insideCenterIsAPan() {
        assertEquals(0, hitCorner(vr, Offset(50f, 50f), 10f))
        assertEquals(0, hitCorner(vr, Offset(20f, 80f), 10f))
    }

    @Test
    fun fourCornersMapToTheFourResizeModes() {
        assertEquals(1, hitCorner(vr, Offset(3f, 3f), 10f), "top-left")
        assertEquals(2, hitCorner(vr, Offset(97f, 3f), 10f), "top-right")
        assertEquals(3, hitCorner(vr, Offset(3f, 97f), 10f), "bottom-left")
        assertEquals(4, hitCorner(vr, Offset(97f, 97f), 10f), "bottom-right")
    }

    @Test
    fun outsideIsNoGesture() {
        assertEquals(-1, hitCorner(vr, Offset(-15f, 50f), 10f))
        assertEquals(-1, hitCorner(vr, Offset(115f, 50f), 10f))
        assertEquals(-1, hitCorner(vr, Offset(50f, -15f), 10f))
        assertEquals(-1, hitCorner(vr, Offset(50f, 115f), 10f))
    }

    @Test
    fun radiusIsInclusiveOnBothAxes() {
        // Exactly `radius` away from the top-left corner still hits it.
        assertEquals(1, hitCorner(vr, Offset(10f, 10f), 10f))
        assertEquals(1, hitCorner(vr, Offset(0f, 10f), 10f))
        assertEquals(1, hitCorner(vr, Offset(10f, 0f), 10f))
        // One pixel beyond on either axis falls through to pan (inside).
        assertEquals(0, hitCorner(vr, Offset(11f, 15f), 10f))
        assertEquals(0, hitCorner(vr, Offset(15f, 11f), 10f))
    }

    @Test
    fun cornersWinOverInside() {
        // A point inside the rect but within the corner radius resolves to the
        // first matching corner (top-left priority in the implementation).
        assertEquals(1, hitCorner(vr, Offset(5f, 5f), 12f))
    }

    @Test
    fun rectOffsetFromOriginIsHandled() {
        // Crop band not touching the view origin: corners follow the rect.
        val band = FillCenterMapper.ViewRect(250f, 0f, 750f, 1080f)
        assertEquals(2, hitCorner(band, Offset(745f, 8f), 12f), "top-right of the band")
        assertEquals(3, hitCorner(band, Offset(258f, 1070f), 12f), "bottom-left of the band")
        assertEquals(0, hitCorner(band, Offset(500f, 540f), 12f))
    }

    @Test
    fun mirroredRectCornersAreInScreenSpace() {
        // hitCorner operates on the ALREADY-MAPPED view rect, so mirroring is
        // invisible to it — the caller maps first. Pin that assumption.
        val mirroredBand = FillCenterMapper.ViewRect(0f, 0f, 300f, 100f)
        assertEquals(2, hitCorner(mirroredBand, Offset(298f, 2f), 8f))
    }
}
