package app.inkcard.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.ImageAdjust
import app.inkcard.render.CropSpec
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val Scrim = Color.Black.copy(alpha = 0.55f)
private val GridLine = Color.White.copy(alpha = 0.6f)

/**
 * The crop editor, after Android-Image-Cropper: the whole image, drawn live with its orientation, filter and tone,
 * under a card-shaped window. Drag the window to move it, its corners or edges to resize it (the aspect ratio stays
 * the card's), or pinch to scale it. Outside the window the image is dimmed. The view shows the window at its
 * largest, so it has the card's aspect ratio; any space around the image is the white the card shows there.
 */
@Composable
internal fun CropView(
    source: Bitmap,
    g: CropGeometry,
    crop: CropState,
    adjustments: Adjustments,
    onCrop: (CropState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val image = remember(source) { source.asImageBitmap() }
    val filter = remember(adjustments) { toneFilter(adjustments) }
    val current by rememberUpdatedState(crop)
    val emit by rememberUpdatedState(onCrop)
    var touching by remember { mutableStateOf(false) }

    Canvas(
        modifier.pointerInput(g) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val vp = Viewport(g, current.rotation, size.toSize())
                if (vp.sx <= 0f || vp.sy <= 0f) return@awaitEachGesture
                var state = current
                val start = vp.window(state.spec(g))
                var grip = grip(start, down.position, 24.dp.toPx())
                // The point the finger holds, so that a grab beside a corner does not make the window jump.
                val hold = grip.point(start) - down.position
                val minWidth = g.cover(state.rotation).first / CropState.MAX_ZOOM * vp.sx
                touching = true
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.filter { it.pressed }
                    val next = when {
                        fingers.size >= 2 -> {
                            grip = Grip.Move // Back to one finger, the window keeps following, not a handle.
                            val pan = event.calculatePan()
                            state.scaled(event.calculateZoom(), g).moved(pan.x / vp.sx, pan.y / vp.sy, g)
                        }
                        fingers.isEmpty() -> state
                        grip == Grip.Move -> {
                            val pan = event.calculatePan()
                            state.moved(pan.x / vp.sx, pan.y / vp.sy, g)
                        }
                        else -> {
                            val r = resized(start, grip, fingers[0].position + hold, vp.size, minWidth)
                            state.window(vp.imageX(r.center.x), vp.imageY(r.center.y), r.width / vp.sx, g)
                        }
                    }
                    if (next != state) {
                        state = next
                        emit(next)
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                touching = false
            }
        },
    ) {
        val vp = Viewport(g, crop.rotation, size)
        if (vp.sx <= 0f || vp.sy <= 0f) return@Canvas
        drawRect(Color.White, colorFilter = filter) // The card's white borders take the tone like the image.
        drawSource(image, vp.image, crop, filter)
        val w = vp.window(crop.spec(g))
        clipRect(w.left, w.top, w.right, w.bottom, ClipOp.Difference) { drawRect(Scrim) }
        if (touching) {
            for (i in 1..2) {
                val x = w.left + w.width * i / 3
                val y = w.top + w.height * i / 3
                drawLine(GridLine, Offset(x, w.top), Offset(x, w.bottom), 1.dp.toPx())
                drawLine(GridLine, Offset(w.left, y), Offset(w.right, y), 1.dp.toPx())
            }
        }
        drawRect(Color.White, w.topLeft, w.size, style = Stroke(1.dp.toPx()))
        drawCorners(w)
    }
}

/** The source drawn into [r], its place in the view, turned and mirrored as the crop says. */
private fun DrawScope.drawSource(image: ImageBitmap, r: Rect, crop: CropState, filter: ColorFilter?) {
    val turned = crop.rotation % 180 != 0
    val w = if (turned) r.height else r.width
    val h = if (turned) r.width else r.height
    withTransform({
        translate(r.center.x, r.center.y)
        if (crop.flip) scale(-1f, 1f, Offset.Zero)
        rotate(crop.rotation.toFloat(), Offset.Zero)
    }) {
        drawImage(
            image,
            dstOffset = IntOffset((-w / 2).roundToInt(), (-h / 2).roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            colorFilter = filter,
            filterQuality = FilterQuality.Medium,
        )
    }
}

/** L-shaped handles just inside the corners of [w]. */
private fun DrawScope.drawCorners(w: Rect) {
    val t = 3.dp.toPx()
    val len = min(20.dp.toPx(), min(w.width, w.height) / 2)
    for (right in listOf(false, true)) for (bottom in listOf(false, true)) {
        val x = if (right) w.right - t else w.left
        val y = if (bottom) w.bottom - t else w.top
        val hx = if (right) w.right - len else w.left
        val vy = if (bottom) w.bottom - len else w.top
        drawRect(Color.White, Offset(hx, y), Size(len, t))
        drawRect(Color.White, Offset(x, vy), Size(t, len))
    }
}

/** What a touch holds: a side of the window on each axis (-1 left or top, 1 right or bottom, 0 neither). */
private data class Grip(val hx: Int, val hy: Int) {
    /** The point of [w] this grip holds: a corner, the middle of an edge, or the center. */
    fun point(w: Rect) = Offset(pick(hx, w.left, w.center.x, w.right), pick(hy, w.top, w.center.y, w.bottom))

    companion object {
        val Move = Grip(0, 0)
    }
}

private fun pick(side: Int, lo: Float, mid: Float, hi: Float) = when (side) {
    -1 -> lo
    1 -> hi
    else -> mid
}

/** The grip of a touch at [p] on window [w], within [r] of a corner or edge; anywhere else moves the window. */
private fun grip(w: Rect, p: Offset, r: Float): Grip {
    val hx = if (p.y in w.top - r..w.bottom + r) side(p.x, w.left, w.right, r) else 0
    val hy = if (p.x in w.left - r..w.right + r) side(p.y, w.top, w.bottom, r) else 0
    return Grip(hx, hy)
}

/** The side of [lo]..[hi] near [v]. Inside, the reach shrinks with the span, so a small window can still be moved. */
private fun side(v: Float, lo: Float, hi: Float, r: Float): Int {
    val inner = min(r, (hi - lo) / 3)
    val dLo = abs(v - lo)
    val dHi = abs(v - hi)
    val reachLo = if (v > lo) inner else r
    val reachHi = if (v < hi) inner else r
    return when {
        dLo < reachLo && dLo <= dHi -> -1
        dHi < reachHi -> 1
        else -> 0
    }
}

/**
 * Window [start] resized by dragging its [grip] to [p]: the opposite side stays (or, for an edge, the middle of
 * the edges beside it), the aspect ratio is kept, and the window stays inside [bounds] and at least [minWidth] wide.
 * A corner follows the finger's projection onto its diagonal.
 */
private fun resized(start: Rect, grip: Grip, p: Offset, bounds: Size, minWidth: Float): Rect {
    val a = start.width / start.height
    val ax = pick(-grip.hx, start.left, start.center.x, start.right)
    val ay = pick(-grip.hy, start.top, start.center.y, start.bottom)
    fun room(anchor: Float, side: Int, extent: Float) = when (side) {
        1 -> extent - anchor
        -1 -> anchor
        else -> 2 * min(anchor, extent - anchor)
    }
    val maxW = min(room(ax, grip.hx, bounds.width), room(ay, grip.hy, bounds.height) * a)
    val dx = (p.x - ax) * grip.hx
    val dy = (p.y - ay) * grip.hy
    val want = when {
        grip.hx != 0 && grip.hy != 0 -> (dx * a + dy) * a / (a * a + 1)
        grip.hx != 0 -> dx
        else -> dy * a
    }
    val w = want.coerceIn(min(minWidth, maxW), maxW)
    val h = w / a
    val left = when (grip.hx) {
        1 -> ax
        -1 -> ax - w
        else -> ax - w / 2
    }
    val top = when (grip.hy) {
        1 -> ay
        -1 -> ay - h
        else -> ay - h / 2
    }
    return Rect(left, top, left + w, top + h)
}

/**
 * Maps the oriented image's normalized coordinates to the pixels of a view of [size] that shows the window at its
 * largest (the one that just contains the image).
 */
private class Viewport(g: CropGeometry, rotation: Int, val size: Size) {
    private val left: Float
    private val top: Float

    /** View pixels per normalized unit. */
    val sx: Float
    val sy: Float

    init {
        val (w, h) = g.cover(rotation)
        val z = g.minZoom(rotation)
        left = 0.5f - w / z / 2
        top = 0.5f - h / z / 2
        sx = size.width * z / w
        sy = size.height * z / h
    }

    val image: Rect get() = rect(0f, 0f, 1f, 1f)

    fun window(s: CropSpec) = rect(s.left, s.top, s.right, s.bottom)

    fun imageX(px: Float) = px / sx + left

    fun imageY(py: Float) = py / sy + top

    private fun rect(l: Float, t: Float, r: Float, b: Float) =
        Rect((l - left) * sx, (t - top) * sy, (r - left) * sx, (b - top) * sy)
}

/**
 * The filter and the tone adjustments ([ImageAdjust]) as a color matrix, for the live view; sharpening is left to
 * the preview. Null when they change nothing.
 */
internal fun toneFilter(adj: Adjustments): ColorFilter? {
    val s = adj.effectiveSaturation
    val cf = adj.contrastFactor
    val bright = adj.brightness * 255f
    if (s == 1f && cf == 1f && bright == 0f) return null
    val lr = ImageAdjust.LUMA_R * (1 - s)
    val lg = ImageAdjust.LUMA_G * (1 - s)
    val lb = ImageAdjust.LUMA_B * (1 - s)
    val off = 128f * (1 - cf) + bright
    return ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                cf * (lr + s), cf * lg, cf * lb, 0f, off,
                cf * lr, cf * (lg + s), cf * lb, 0f, off,
                cf * lr, cf * lg, cf * (lb + s), 0f, off,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}
