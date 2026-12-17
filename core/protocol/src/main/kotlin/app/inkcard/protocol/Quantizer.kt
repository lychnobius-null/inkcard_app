package app.inkcard.protocol

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

enum class DitherMode { NONE, FLOYD_STEINBERG, ATKINSON, BAYER, BLUE_NOISE }

/**
 * Quantization strategy options: calibrated display palette, perceptual color matching,
 * serpentine error diffusion, and gamut-aware source projection.
 */
data class QuantizeOptions(
    val palette: PaletteProfile = PaletteProfile.PURE,
    val colorMatch: ColorMatch = ColorMatch.RGB,
    val serpentine: Boolean = true,
    val gamutAware: Boolean = true,
    /** Advanced option (off by default): directly quantize detected flat text/graphics without dithering. */
    val protectTextAndGraphics: Boolean = false,
)

/** Maps ARGB pixels to six-color palette indices using nearest color, error diffusion, Bayer, or blue noise. */
object Quantizer {

    /** Quantizes to the palette indices [colors] (all six by default) using [options]. */
    fun quantize(
        argb: IntArray,
        width: Int,
        height: Int,
        mode: DitherMode,
        colors: IntArray = SixColorPalette.ALL,
        options: QuantizeOptions = QuantizeOptions(),
    ): IntArray {
        require(argb.size >= width * height) { "need ${width * height} pixels, got ${argb.size}" }
        val pal = options.palette.rgb
        val mask = if (options.protectTextAndGraphics && mode != DitherMode.NONE) {
            TextGraphicsMask.detect(argb, width, height).mask
        } else {
            null
        }
        return when (mode) {
            DitherMode.NONE -> {
                val matcher = ColorMatcher(pal, colors, options.colorMatch)
                IntArray(width * height) {
                    val c = argb[it]
                    matcher.nearest(
                        (c shr 16 and 0xFF).toDouble(),
                        (c shr 8 and 0xFF).toDouble(),
                        (c and 0xFF).toDouble(),
                    )
                }
            }
            DitherMode.FLOYD_STEINBERG -> diffuse(argb, width, height, FLOYD_STEINBERG, colors, options, mask)
            DitherMode.ATKINSON -> diffuse(argb, width, height, ATKINSON, colors, options, mask)
            DitherMode.BAYER -> CoverageDither.quantize(
                argb, width, height, pal, colors, BayerMatrix::at,
                protectionMask = mask,
                matcher = if (mask != null) ColorMatcher(pal, colors, options.colorMatch) else null,
            )
            DitherMode.BLUE_NOISE -> CoverageDither.quantize(
                argb, width, height, pal, colors, BlueNoiseMask::at,
                protectionMask = mask,
                matcher = if (mask != null) ColorMatcher(pal, colors, options.colorMatch) else null,
            )
        }
    }

    /** Palette indices -> opaque ARGB using [palette] colors (`PURE` for device export, calibrated for simulation). */
    fun indicesToArgb(indices: IntArray, palette: PaletteProfile = PaletteProfile.PURE): IntArray {
        val rgb = palette.rgb
        return IntArray(indices.size) { 0xFF000000.toInt() or rgb[indices[it]] }
    }

    private class Kernel(val dx: IntArray, val dy: IntArray, val weight: FloatArray)

    private val FLOYD_STEINBERG = Kernel(
        dx = intArrayOf(1, -1, 0, 1),
        dy = intArrayOf(0, 1, 1, 1),
        weight = floatArrayOf(7f / 16, 3f / 16, 5f / 16, 1f / 16),
    )

    // Atkinson diffuses 6/8 of the error, which keeps highlights and shadows clean.
    private val ATKINSON = Kernel(
        dx = intArrayOf(1, 2, -1, 0, 1, 0),
        dy = intArrayOf(0, 0, 1, 1, 1, 2),
        weight = FloatArray(6) { 1f / 8 },
    )

    private fun diffuse(
        argb: IntArray,
        w: Int,
        h: Int,
        k: Kernel,
        colors: IntArray,
        options: QuantizeOptions,
        protectionMask: ByteArray?,
    ): IntArray {
        val n = w * h
        val pal = options.palette.rgb
        val matcher = ColorMatcher(pal, colors, options.colorMatch)
        val projector = if (options.gamutAware) GamutProjector.create(pal, colors, n) else null
        val errR = DoubleArray(n)
        val errG = DoubleArray(n)
        val errB = DoubleArray(n)
        val projected = DoubleArray(3)
        val out = IntArray(n)

        for (y in 0 until h) {
            val forward = !options.serpentine || (y and 1) == 0
            val dir = if (forward) 1 else -1
            val xStart = if (forward) 0 else w - 1
            val xEnd = if (forward) w else -1
            var x = xStart
            while (x != xEnd) {
                val i = y * w + x
                val c = argb[i]
                val origR = c shr 16 and 0xFF
                val origG = c shr 8 and 0xFF
                val origB = c and 0xFF
                if (protectionMask != null && protectionMask[i].toInt() != 0) {
                    out[i] = matcher.nearest(origR.toDouble(), origG.toDouble(), origB.toDouble())
                    x += dir
                    continue
                }
                val baseR: Double
                val baseG: Double
                val baseB: Double
                if (projector != null) {
                    projector.project(origR, origG, origB, projected)
                    baseR = projected[0]
                    baseG = projected[1]
                    baseB = projected[2]
                } else {
                    baseR = origR.toDouble()
                    baseG = origG.toDouble()
                    baseB = origB.toDouble()
                }
                val cr = baseR + errR[i]
                val cg = baseG + errG[i]
                val cb = baseB + errB[i]
                val idx = matcher.nearest(
                    cr.coerceIn(0.0, 255.0),
                    cg.coerceIn(0.0, 255.0),
                    cb.coerceIn(0.0, 255.0),
                    origR.toDouble(),
                    origG.toDouble(),
                    origB.toDouble(),
                )
                out[i] = idx
                val p = pal[idx]
                val dr = cr - (p shr 16 and 0xFF)
                val dg = cg - (p shr 8 and 0xFF)
                val db = cb - (p and 0xFF)
                for (t in k.dx.indices) {
                    val nx = x + k.dx[t] * dir
                    val ny = y + k.dy[t]
                    if (nx < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (protectionMask != null && protectionMask[j].toInt() != 0) continue
                    val wt = k.weight[t]
                    errR[j] += dr * wt
                    errG[j] += dg * wt
                    errB[j] += db * wt
                }
                x += dir
            }
        }
        return out
    }
}

/**
 * A look applied before the tone adjustments. [colors] are the palette indices the result is quantized to:
 * a black-and-white look must not dither its grays into yellow or blue.
 */
enum class ImageFilter(val colors: IntArray) {
    NONE(SixColorPalette.ALL),
    MONO(intArrayOf(SixColorPalette.BLACK, SixColorPalette.WHITE)),
}

/**
 * Post-processing parameters applied before quantization.
 * - [brightness], [contrast], [shadows], [highlights] in -1..1 (0 = unchanged)
 * - [saturation] in 0..2 (1 = unchanged)
 * - [sharpen], [drc] (LAB dynamic range compression) in 0..1 (0 = off)
 */
data class Adjustments(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 1f,
    val sharpen: Float = 0f,
    val filter: ImageFilter = ImageFilter.NONE,
    val shadows: Float = 0f,
    val highlights: Float = 0f,
    val drc: Float = 0f,
) {
    val isIdentity: Boolean
        get() = brightness == 0f && contrast == 0f && saturation == 1f && sharpen == 0f &&
            filter == ImageFilter.NONE && shadows == 0f && highlights == 0f && drc == 0f

    /** Contrast factor: -1 -> 0 (flat gray), 0 -> 1, 1 -> 4. */
    val contrastFactor: Float get() = if (contrast >= 0) 1f + contrast * 3f else 1f + contrast

    /** Saturation after the filter: a black-and-white look has none left. */
    val effectiveSaturation: Float get() = if (filter == ImageFilter.MONO) 0f else saturation
}

object ImageAdjust {
    /** Luma weights of the saturation adjustment (and of the black-and-white filter, which is saturation 0). */
    const val LUMA_R = 0.299f
    const val LUMA_G = 0.587f
    const val LUMA_B = 0.114f

    fun apply(
        argb: IntArray,
        width: Int,
        height: Int,
        adj: Adjustments,
        palette: PaletteProfile = PaletteProfile.PURE,
    ): IntArray {
        if (adj.isIdentity) return argb.copyOf()
        val src = if (adj.sharpen > 0f) sharpen(argb, width, height, adj.sharpen) else argb
        val bright = adj.brightness * 255f
        val cf = adj.contrastFactor
        val sat = adj.effectiveSaturation
        val scurve = if (adj.shadows != 0f || adj.highlights != 0f) {
            buildScurveLut(adj.shadows, adj.highlights)
        } else {
            null
        }
        val toned = IntArray(width * height) { i ->
            val c = src[i]
            var r = (c shr 16 and 0xFF).toFloat()
            var g = (c shr 8 and 0xFF).toFloat()
            var b = (c and 0xFF).toFloat()
            if (sat != 1f) {
                val l = LUMA_R * r + LUMA_G * g + LUMA_B * b
                r = l + (r - l) * sat
                g = l + (g - l) * sat
                b = l + (b - l) * sat
            }
            r = (r - 128f) * cf + 128f + bright
            g = (g - 128f) * cf + 128f + bright
            b = (b - 128f) * cf + 128f + bright
            var ri = clamp(r)
            var gi = clamp(g)
            var bi = clamp(b)
            if (scurve != null) {
                ri = scurve[ri]
                gi = scurve[gi]
                bi = scurve[bi]
            }
            (c and 0xFF000000.toInt()) or (ri shl 16) or (gi shl 8) or bi
        }
        return if (adj.drc > 0f) {
            applyLabDrc(toned, adj.drc.coerceIn(0f, 1f).toDouble(), palette, adj.filter.colors)
        } else {
            toned
        }
    }

    /**
     * S-curve tone lookup table over 0..255 (adapted from epdoptimize `buildScurveLookup`).
     * Positive [shadows] lifts dark tones; negative [highlights] compresses bright tones to preserve highlight detail.
     */
    private fun buildScurveLut(shadows: Float, highlights: Float): IntArray {
        val mid = 0.5
        // shadowExp < 1 lifts shadows (v^exp > v for v in 0..1); highlightExp > 1 compresses highlights.
        val shadowExp = (1.0 - shadows * 0.65).coerceIn(0.25, 2.5)
        val highlightExp = (1.0 - highlights * 1.4).coerceIn(0.25, 3.0)
        return IntArray(256) { v ->
            val n = v / 255.0
            val out = if (n <= mid) {
                (n / mid).pow(shadowExp) * mid
            } else {
                mid + ((n - mid) / (1.0 - mid)).pow(highlightExp) * (1.0 - mid)
            }
            (out * 255.0 + 0.5).toInt().coerceIn(0, 255)
        }
    }

    /**
     * Compresses CIE L*a*b* lightness into the active display palette's `[blackL, whiteL]` range
     * while protecting near-white paper backgrounds and preventing chroma clipping.
     */
    private fun applyLabDrc(argb: IntArray, strength: Double, palette: PaletteProfile, colors: IntArray): IntArray {
        val n = argb.size
        if (n == 0) return argb
        var blackL = 100.0
        var whiteL = 0.0
        for (idx in colors) {
            val c = palette.rgb[idx]
            val l = ColorSpace.rgbToLabLightness(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
            if (l < blackL) blackL = l
            if (l > whiteL) whiteL = l
        }
        // When using the pure 0..100 palette, still map the image's 1%..99% dynamic range cleanly.
        val targetRange = whiteL - blackL
        if (targetRange <= 1e-3) return argb

        val bins = IntArray(1001)
        for (i in 0 until n) {
            val c = argb[i]
            val l = ColorSpace.rgbToLabLightness(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
            bins[(l * 10.0 + 0.5).toInt().coerceIn(0, 1000)]++
        }
        val srcLow = percentile(bins, n, 0.01)
        val srcHigh = percentile(bins, n, 0.99)
        val srcRange = srcHigh - srcLow
        if (srcRange <= 1.0) return argb

        val lab = DoubleArray(3)
        val rgb = IntArray(3)
        val out = IntArray(n)
        for (i in 0 until n) {
            val c = argb[i]
            val r = c shr 16 and 0xFF
            val g = c shr 8 and 0xFF
            val b = c and 0xFF
            ColorSpace.rgbToLab(r, g, b, lab)
            val l = lab[0]
            val a = lab[1]
            val bb = lab[2]

            // Preserve near-white low-saturation backgrounds so paper/text pages stay clean white.
            val sat = ColorSpace.saturation(r.toDouble(), g.toDouble(), b.toDouble())
            val whiteGuard = if (l >= 93.0 && sat <= 0.10) ((l - 93.0) / 7.0).coerceIn(0.0, 1.0) else 0.0
            // Protect very high chroma pixels from over-desaturating during L compression.
            val chromaGuard = if (sat > 0.75) ((sat - 0.75) / 0.25 * 0.45).coerceIn(0.0, 0.45) else 0.0
            val effStrength = strength * (1.0 - max(whiteGuard, chromaGuard))
            if (effStrength <= 1e-4) {
                out[i] = c
                continue
            }
            val normL = ((l - srcLow) / srcRange).coerceIn(0.0, 1.0)
            val targetL = blackL + normL * targetRange
            ColorSpace.labToRgbWithChromaGuard(l, a, bb, targetL, effStrength, rgb)
            out[i] = (c and 0xFF000000.toInt()) or (rgb[0] shl 16) or (rgb[1] shl 8) or rgb[2]
        }
        return out
    }

    private fun percentile(bins: IntArray, total: Int, p: Double): Double {
        val target = ((total - 1) * p).roundToInt().coerceIn(0, total - 1)
        var seen = 0
        for (i in bins.indices) {
            seen += bins[i]
            if (seen > target) return i / 10.0
        }
        return 100.0
    }

    /** 3x3 unsharp mask: out = src + amount * (src - blur). Edges are copied unchanged. */
    private fun sharpen(argb: IntArray, w: Int, h: Int, amount: Float): IntArray {
        val out = argb.copyOf()
        val a = amount * 2f
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                var sr = 0; var sg = 0; var sb = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val c = argb[i + dy * w + dx]
                    sr += c shr 16 and 0xFF; sg += c shr 8 and 0xFF; sb += c and 0xFF
                }
                val c = argb[i]
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                out[i] = (c and 0xFF000000.toInt()) or
                    (clamp(r + a * (r - sr / 9f)) shl 16) or
                    (clamp(g + a * (g - sg / 9f)) shl 8) or
                    clamp(b + a * (b - sb / 9f))
            }
        }
        return out
    }

    private fun clamp(v: Float): Int = when {
        v <= 0f -> 0
        v >= 255f -> 255
        else -> (v + 0.5f).toInt()
    }
}
