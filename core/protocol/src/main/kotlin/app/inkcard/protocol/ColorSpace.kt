package app.inkcard.protocol

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * sRGB <-> CIE L*a*b* (D65) conversions and palette color matching helpers
 * adapted from epdoptimize for six-color e-ink displays.
 */
internal object ColorSpace {
    val SRGB_TO_LINEAR: DoubleArray = DoubleArray(256) { v ->
        val n = v / 255.0
        if (n <= 0.04045) n / 12.92 else ((n + 0.055) / 1.055).pow(2.4)
    }

    private const val D65_X = 0.95047
    private const val D65_Y = 1.00000
    private const val D65_Z = 1.08883
    private const val LAB_EPS = 0.008856
    private const val LAB_KAPPA = 7.787
    private const val LAB_OFFSET = 16.0 / 116.0

    private fun srgbToLinear(c: Double): Double {
        val n = (c / 255.0).coerceIn(0.0, 1.0)
        return if (n <= 0.04045) n / 12.92 else ((n + 0.055) / 1.055).pow(2.4)
    }

    private fun linearToSrgbByte(v: Double): Int {
        val clamped = v.coerceIn(0.0, 1.0)
        val s = if (clamped <= 0.0031308) 12.92 * clamped else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
        return (s * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    private fun labF(t: Double): Double = if (t > LAB_EPS) cbrt(t) else LAB_KAPPA * t + LAB_OFFSET

    private fun labFInv(t: Double): Double {
        val t3 = t * t * t
        return if (t3 > LAB_EPS) t3 else (t - LAB_OFFSET) / LAB_KAPPA
    }

    fun rgbToLab(r: Int, g: Int, b: Int, out: DoubleArray) {
        val rl = SRGB_TO_LINEAR[r.coerceIn(0, 255)]
        val gl = SRGB_TO_LINEAR[g.coerceIn(0, 255)]
        val bl = SRGB_TO_LINEAR[b.coerceIn(0, 255)]
        linearToLab(rl, gl, bl, out)
    }

    fun rgbToLab(r: Double, g: Double, b: Double, out: DoubleArray) {
        linearToLab(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b), out)
    }

    private fun linearToLab(rl: Double, gl: Double, bl: Double, out: DoubleArray) {
        val x = (rl * 0.4124564 + gl * 0.3575761 + bl * 0.1804375) / D65_X
        val y = (rl * 0.2126729 + gl * 0.7151522 + bl * 0.0721750) / D65_Y
        val z = (rl * 0.0193339 + gl * 0.1191920 + bl * 0.9503041) / D65_Z
        val fx = labF(x)
        val fy = labF(y)
        val fz = labF(z)
        out[0] = 116.0 * fy - 16.0
        out[1] = 500.0 * (fx - fy)
        out[2] = 200.0 * (fy - fz)
    }

    fun rgbToLabLightness(r: Int, g: Int, b: Int): Double {
        val y = (
            SRGB_TO_LINEAR[r.coerceIn(0, 255)] * 0.2126729 +
                SRGB_TO_LINEAR[g.coerceIn(0, 255)] * 0.7151522 +
                SRGB_TO_LINEAR[b.coerceIn(0, 255)] * 0.0721750
            ) / D65_Y
        return 116.0 * labF(y) - 16.0
    }

    fun labToRgb(l: Double, a: Double, b: Double, out: IntArray): Boolean {
        val fy = (l + 16.0) / 116.0
        val fx = a / 500.0 + fy
        val fz = fy - b / 200.0
        val x = D65_X * labFInv(fx)
        val y = D65_Y * labFInv(fy)
        val z = D65_Z * labFInv(fz)
        val rl = x * 3.2404542 + y * -1.5371385 + z * -0.4985314
        val gl = x * -0.9692660 + y * 1.8760108 + z * 0.0415560
        val bl = x * 0.0556434 + y * -0.2040259 + z * 1.0572252
        val inGamut = rl in -1e-4..1.0001 && gl in -1e-4..1.0001 && bl in -1e-4..1.0001
        out[0] = linearToSrgbByte(rl)
        out[1] = linearToSrgbByte(gl)
        out[2] = linearToSrgbByte(bl)
        return inGamut
    }

    /**
     * Converts `(targetL, a, b)` back to RGB while preserving chroma: if full compression would clip out of sRGB,
     * scales the lightness shift back toward [sourceL] via binary search so saturated colors do not shift hue.
     */
    fun labToRgbWithChromaGuard(
        sourceL: Double,
        a: Double,
        b: Double,
        targetL: Double,
        strength: Double,
        out: IntArray,
    ) {
        val desiredL = sourceL + (targetL - sourceL) * strength
        if (labToRgb(desiredL, a, b, out)) return
        var lo = 0.0
        var hi = 1.0
        repeat(8) {
            val mid = (lo + hi) * 0.5
            if (labToRgb(sourceL + (desiredL - sourceL) * mid, a, b, out)) {
                lo = mid
            } else {
                hi = mid
            }
        }
        labToRgb(sourceL + (desiredL - sourceL) * lo, a, b, out)
    }

    fun saturation(r: Double, g: Double, b: Double): Double {
        val mx = max(r, max(g, b))
        if (mx <= 0.0) return 0.0
        val mn = min(r, min(g, b))
        return (mx - mn) / mx
    }

    fun hue(r: Double, g: Double, b: Double): Double {
        val rn = r / 255.0
        val gn = g / 255.0
        val bn = b / 255.0
        val mx = max(rn, max(gn, bn))
        val mn = min(rn, min(gn, bn))
        val d = mx - mn
        if (d <= 0.0) return 0.0
        var h = when (mx) {
            rn -> 60.0 * (((gn - bn) / d) % 6.0)
            gn -> 60.0 * ((bn - rn) / d + 2.0)
            else -> 60.0 * ((rn - gn) / d + 4.0)
        }
        if (h < 0.0) h += 360.0
        return h
    }

    fun hueDistance(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return min(d, 360.0 - d)
    }
}

/** Precomputed palette matcher for [ColorMatch.RGB], [ColorMatch.LAB], and [ColorMatch.CHROMA]. */
internal class ColorMatcher(
    paletteRgb: IntArray,
    private val colors: IntArray,
    private val match: ColorMatch,
) {
    private val n = colors.size
    private val pr = IntArray(n)
    private val pg = IntArray(n)
    private val pb = IntArray(n)
    private val pl = DoubleArray(n)
    private val pa = DoubleArray(n)
    private val pbb = DoubleArray(n)
    private val pSat = DoubleArray(n)
    private val pHue = DoubleArray(n)
    private val tmpLab = DoubleArray(3)

    init {
        for (k in 0 until n) {
            val c = paletteRgb[colors[k]]
            val r = c shr 16 and 0xFF
            val g = c shr 8 and 0xFF
            val b = c and 0xFF
            pr[k] = r
            pg[k] = g
            pb[k] = b
            if (match == ColorMatch.LAB) {
                ColorSpace.rgbToLab(r, g, b, tmpLab)
                pl[k] = tmpLab[0]
                pa[k] = tmpLab[1]
                pbb[k] = tmpLab[2]
            } else if (match == ColorMatch.CHROMA) {
                pSat[k] = ColorSpace.saturation(r.toDouble(), g.toDouble(), b.toDouble())
                pHue[k] = ColorSpace.hue(r.toDouble(), g.toDouble(), b.toDouble())
            }
        }
    }

    /**
     * Returns the palette index (from [colors]) closest to `(r, g, b)`.
     * In [ColorMatch.CHROMA], `(srcR, srcG, srcB)` is the un-diffused source color used for chroma/hue penalties.
     */
    fun nearest(r: Double, g: Double, b: Double, srcR: Double = r, srcG: Double = g, srcB: Double = b): Int = when (match) {
        ColorMatch.RGB -> nearestRgb(r, g, b)
        ColorMatch.LAB -> nearestLab(r, g, b)
        ColorMatch.CHROMA -> nearestChroma(r, g, b, srcR, srcG, srcB)
    }

    private fun nearestRgb(r: Double, g: Double, b: Double): Int {
        var best = 0
        var bestDist = Double.POSITIVE_INFINITY
        for (k in 0 until n) {
            val dr = r - pr[k]
            val dg = g - pg[k]
            val db = b - pb[k]
            val d = dr * dr + dg * dg + db * db
            if (d < bestDist) {
                bestDist = d
                best = k
            }
        }
        return colors[best]
    }

    private fun nearestLab(r: Double, g: Double, b: Double): Int {
        ColorSpace.rgbToLab(r, g, b, tmpLab)
        val l = tmpLab[0]
        val a = tmpLab[1]
        val bb = tmpLab[2]
        var best = 0
        var bestDist = Double.POSITIVE_INFINITY
        for (k in 0 until n) {
            val dl = l - pl[k]
            val da = a - pa[k]
            val db = bb - pbb[k]
            val d = dl * dl + da * da + db * db
            if (d < bestDist) {
                bestDist = d
                best = k
            }
        }
        return colors[best]
    }

    private fun nearestChroma(r: Double, g: Double, b: Double, srcR: Double, srcG: Double, srcB: Double): Int {
        val srcSat = ColorSpace.saturation(srcR, srcG, srcB)
        val hasHue = srcSat >= CHROMA_THRESHOLD
        val srcHue = if (hasHue) ColorSpace.hue(srcR, srcG, srcB) else 0.0
        var best = 0
        var bestDist = Double.POSITIVE_INFINITY
        for (k in 0 until n) {
            val dr = pr[k] - r
            val dg = pg[k] - g
            val db = pb[k] - b
            var d = sqrt(dr * dr + dg * dg + db * db)
            val ps = pSat[k]
            if (hasHue && ps <= CHROMA_THRESHOLD) {
                d += min(330.0, srcSat * 1300.0)
            }
            if (hasHue && ps > CHROMA_THRESHOLD) {
                d += ColorSpace.hueDistance(srcHue, pHue[k]) * 3.0
            }
            if (d < bestDist) {
                bestDist = d
                best = k
            }
        }
        return colors[best]
    }

    private companion object {
        const val CHROMA_THRESHOLD = 0.12
    }
}
