package app.inkcard.ui.editor

import app.inkcard.render.CropSpec
import kotlin.math.min

/**
 * Crop as the user manipulates it: the image stays put and a card-shaped window moves over it.
 *
 * The image is first rotated clockwise by [rotation], then mirrored left to right if [flip]; all coordinates are
 * normalized (0..1) in that oriented image. [zoom] is the window size relative to the largest centered window
 * inside the image ("cover", zoom 1). Below 1 the window is larger than the image on one axis, centered on it,
 * and the card gets white borders, down to the window that just contains the whole image
 * ([CropGeometry.minZoom]). ([cx], [cy]) is the window center.
 */
data class CropState(
    val rotation: Int = 0,
    val flip: Boolean = false,
    val zoom: Float = 1f,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
) {

    fun spec(g: CropGeometry): CropSpec {
        val (fw, fh) = size(g)
        val x = clampCenter(cx, fw)
        val y = clampCenter(cy, fh)
        return CropSpec(rotation, x - fw / 2, y - fh / 2, x + fw / 2, y + fh / 2, flip)
    }

    /** Window size, normalized. */
    fun size(g: CropGeometry): Pair<Float, Float> {
        val (w, h) = g.cover(rotation)
        return w / zoom to h / zoom
    }

    /** The window moved by ([dx], [dy]). */
    fun moved(dx: Float, dy: Float, g: CropGeometry): CropState = copy(cx = cx + dx, cy = cy + dy).clamped(g)

    /** The window with its size multiplied by [factor] around its center. */
    fun scaled(factor: Float, g: CropGeometry): CropState = copy(zoom = zoom / factor).clamped(g)

    /** The window [width] wide (normalized) centered at ([x], [y]). */
    fun window(x: Float, y: Float, width: Float, g: CropGeometry): CropState =
        copy(zoom = g.cover(rotation).first / width, cx = x, cy = y).clamped(g)

    /** Turns the image a quarter turn as seen on screen; the window keeps its size and follows its content. */
    fun rotated(clockwise: Boolean, g: CropGeometry): CropState {
        // Seen on screen the image is mirrored after it is rotated, so a mirrored image turns the other way.
        val step = if (clockwise != flip) 90 else 270
        val x = if (clockwise) 1 - cy else cy
        val y = if (clockwise) cx else 1 - cx
        return CropState((rotation + step) % 360, flip, zoom, x, y).clamped(g)
    }

    /** Mirrors the image as seen on screen. A vertical flip is a horizontal one plus a half turn. */
    fun flipped(horizontal: Boolean, g: CropGeometry): CropState =
        if (horizontal) copy(flip = !flip, cx = 1 - cx).clamped(g)
        else copy(flip = !flip, rotation = (rotation + 180) % 360, cy = 1 - cy).clamped(g)

    /** The default window for the current orientation. */
    fun reset(): CropState = CropState(rotation, flip)

    private fun clamped(g: CropGeometry): CropState {
        val z = zoom.coerceIn(g.minZoom(rotation), MAX_ZOOM)
        val next = copy(zoom = z)
        val (fw, fh) = next.size(g)
        return next.copy(cx = clampCenter(cx, fw), cy = clampCenter(cy, fh))
    }

    companion object {
        const val MAX_ZOOM = 8f

        /** Inverse of [spec] for crops saved in the history. */
        fun from(spec: CropSpec, g: CropGeometry): CropState {
            val rotation = spec.normalizedRotation
            val zoom = g.cover(rotation).first / (spec.right - spec.left)
            return CropState(rotation, spec.flipH, zoom, (spec.left + spec.right) / 2, (spec.top + spec.bottom) / 2)
                .clamped(g)
        }

        /** Keeps the window inside the image on an axis where it is smaller than the image; centers it otherwise. */
        private fun clampCenter(c: Float, f: Float): Float = if (f >= 1f) 0.5f else c.coerceIn(f / 2, 1 - f / 2)
    }
}

/** Source and target sizes the crop is computed for. */
data class CropGeometry(val srcW: Int, val srcH: Int, val targetW: Int, val targetH: Int) {

    /** Size of the largest centered window inside the image turned by [rotation]: one side 1, the other at most 1. */
    fun cover(rotation: Int): Pair<Float, Float> {
        val c = CropSpec.center(srcW, srcH, targetW, targetH, rotation)
        return (c.right - c.left) to (c.bottom - c.top)
    }

    /** Zoom of the window that just contains the whole image. */
    fun minZoom(rotation: Int): Float = cover(rotation).let { (w, h) -> min(w, h) }
}
