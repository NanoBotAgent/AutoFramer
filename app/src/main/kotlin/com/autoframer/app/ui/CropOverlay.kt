package com.autoframer.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import com.autoframer.app.ui.theme.CropYellow
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.FillCenterMapper
import kotlin.math.abs

/**
 * The draggable / resizable yellow crop overlay.
 *
 * All interaction happens in view pixels; conversions to/from normalized
 * upright-frame space go through the tested [FillCenterMapper] (FILL_CENTER
 * geometry + front-camera mirror). The pan/resize deltas are divided by the
 * live scale so a finger drag moves the box exactly under the finger.
 */
@Composable
fun CropOverlay(
    rect: CropRect?,
    locked: Boolean,
    frameSize: Pair<Int, Int>?,
    mirrored: Boolean,
    onAdjusted: (CropRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var dragMode by remember { mutableStateOf(-1) } // -1 none, 0 pan, 1..4 corners
    val density = LocalDensity.current

    // Spring-follow the auto candidate while not dragging.
    val l by animateFloatAsState(
        rect?.left ?: 0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "l",
    )
    val t by animateFloatAsState(
        rect?.top ?: 0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "t",
    )
    val r by animateFloatAsState(
        rect?.right ?: 1f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "r",
    )
    val b by animateFloatAsState(
        rect?.bottom ?: 1f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "b",
    )

    val handleRadiusPx = with(density) { 12.dp.toPx() }
    val animated = CropRect(l, t, r, b)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewSize = it }
            .semantics { contentDescription = "Crop frame; drag to move, drag a corner to resize" }
            .pointerInput(rect, viewSize, frameSize, mirrored) {
                if (rect == null || frameSize == null || viewSize == IntSize.Zero) return@pointerInput
                val (fw, fh) = frameSize
                val scale = maxOf(viewSize.width / fw.toFloat(), viewSize.height / fh.toFloat())
                detectDragGestures(
                    onDragStart = { pos ->
                        val vr = FillCenterMapper.uprightRectToView(
                            rect, fw.toFloat(), fh.toFloat(),
                            viewSize.width.toFloat(), viewSize.height.toFloat(), mirrored,
                        )
                        dragMode = hitCorner(vr, pos, handleRadiusPx * 1.8f)
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        if (dragMode == -1) return@detectDragGestures
                        val dxNorm = (if (mirrored) -drag.x else drag.x) / (fw * scale)
                        val dyNorm = drag.y / (fh * scale)
                        val next = when (dragMode) {
                            0 -> rect.shifted(dxNorm, dyNorm)
                            1 -> CropRect(rect.left + dxNorm, rect.top + dyNorm, rect.right, rect.bottom)
                            2 -> CropRect(rect.left, rect.top + dyNorm, rect.right + dxNorm, rect.bottom)
                            3 -> CropRect(rect.left + dxNorm, rect.top, rect.right, rect.bottom + dyNorm)
                            else -> CropRect(rect.left, rect.top, rect.right + dxNorm, rect.bottom + dyNorm)
                        }
                        // User drags may go tighter than the auto 0.35 rule, but
                        // never collapse to a sliver (anti-collapse floor 0.15).
                        onAdjusted(next.clamped().withMinSpan(0.15f))
                    },
                    onDragEnd = { dragMode = -1 },
                    onDragCancel = { dragMode = -1 },
                )
            },
    ) {
        val show = rect ?: return@Canvas
        val shown = if (dragMode >= 0) show else animated
        if (frameSize == null || viewSize == IntSize.Zero) return@Canvas
        val vr = FillCenterMapper.uprightRectToView(
            shown, frameSize.first.toFloat(), frameSize.second.toFloat(),
            viewSize.width.toFloat(), viewSize.height.toFloat(), mirrored,
        )
        val box = Rect(vr.left, vr.top, vr.right, vr.bottom)

        // Dim everything outside the crop box.
        val dim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, viewSize.width.toFloat(), viewSize.height.toFloat()))
            addRect(box)
        }
        drawPath(dim, Color.Black.copy(alpha = 0.45f))

        drawRect(CropYellow, topLeft = box.topLeft, size = box.size, style = Stroke(width = 3f))
        for (corner in listOf(box.topLeft, Offset(box.right, box.top), box.bottomLeft, Offset(box.right, box.bottom))) {
            drawCircle(CropYellow, radius = handleRadiusPx, center = corner)
            drawCircle(Color.Black.copy(alpha = 0.5f), radius = handleRadiusPx, center = corner, style = Stroke(2f))
        }
    }
}

/** -1 none / 0 inside / 1 TL / 2 TR / 3 BL / 4 BR. */
internal fun hitCorner(vr: FillCenterMapper.ViewRect, pos: Offset, radiusPx: Float): Int {
    val corners = listOf(
        Offset(vr.left, vr.top), Offset(vr.right, vr.top),
        Offset(vr.left, vr.bottom), Offset(vr.right, vr.bottom),
    )
    for (i in corners.indices) {
        if (abs(pos.x - corners[i].x) <= radiusPx && abs(pos.y - corners[i].y) <= radiusPx) return i + 1
    }
    val inside = pos.x >= vr.left && pos.x <= vr.right && pos.y >= vr.top && pos.y <= vr.bottom
    return if (inside) 0 else -1
}
