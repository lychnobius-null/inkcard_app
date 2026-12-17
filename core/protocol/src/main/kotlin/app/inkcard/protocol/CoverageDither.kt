package app.inkcard.protocol

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 8x8 Bayer ordered dithering matrix with cell-center variates in (0, 1).
 */
internal object BayerMatrix {
    const val SIZE = 8
    private const val MASK = SIZE - 1

    private val variates: FloatArray = run {
        val ranks = generateRanks(SIZE)
        val n = (SIZE * SIZE).toFloat()
        FloatArray(SIZE * SIZE) { (ranks[it] + 0.5f) / n }
    }

    fun at(x: Int, y: Int): Float = variates[((y and MASK) shl 3) or (x and MASK)]

    private fun generateRanks(size: Int): IntArray {
        if (size == 2) return intArrayOf(0, 2, 3, 1)
        val half = size / 2
        val sub = generateRanks(half)
        val m = IntArray(size * size)
        for (sy in 0 until half) {
            for (sx in 0 until half) {
                val v = sub[sy * half + sx] * 4
                m[sy * size + sx] = v
                m[sy * size + (half + sx)] = v + 2
                m[(half + sy) * size + sx] = v + 3
                m[(half + sy) * size + (half + sx)] = v + 1
            }
        }
        return m
    }
}

/**
 * Linear-light coverage dithering for Bayer and blue-noise threshold masks (ported from epdoptimize `coverage.ts`).
 *
 * Instead of adding a uniform RGB jitter and snapping to the nearest ink (which distorts tone curves and hues on
 * sparse 6-ink palettes), this solves for the linear-light ink proportions whose optical mix equals the target color,
 * then selects one ink via inverse-CDF sampling with the threshold variate.
 */
internal object CoverageDither {
    private class Simplex(val inks: IntArray, val inv: DoubleArray)
    private class Face(
        val i: Int,
        val j: Int,
        val k: Int,
        val u: DoubleArray,
        val v: DoubleArray,
        val uu: Double,
        val uv: Double,
        val vv: Double,
        val invDet: Double,
    )

    private class Solver(
        val size: Int,
        val linear: DoubleArray,
        val lengths: DoubleArray,
        val simplices: List<Simplex>,
        val faces: List<Face>,
    )

    fun quantize(
        argb: IntArray,
        width: Int,
        height: Int,
        paletteRgb: IntArray,
        colors: IntArray,
        variateAt: (x: Int, y: Int) -> Float,
        protectionMask: ByteArray? = null,
        matcher: ColorMatcher? = null,
    ): IntArray {
        if (colors.size == 1) return IntArray(width * height) { colors[0] }
        if (colors.size == 2) return quantizeTwoColor(argb, width, height, paletteRgb, colors, variateAt, protectionMask, matcher)
        val solver = buildSolver(paletteRgb, colors)
            ?: return quantizeFallback(argb, width, height, paletteRgb, colors, variateAt, protectionMask, matcher)

        val size = solver.size
        val pixelCount = width * height
        val cacheBits = (32 - Integer.numberOfLeadingZeros(maxOf(1, pixelCount - 1))).coerceIn(8, 14)
        val shift = 32 - cacheBits
        val keys = IntArray(1 shl cacheBits) { -1 }
        val cache = FloatArray((1 shl cacheBits) * size)
        val weights = FloatArray(size)
        val out = IntArray(pixelCount)

        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val p = rowOff + x
                val c = argb[p]
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                if (protectionMask != null && protectionMask[p].toInt() != 0) {
                    out[p] = matcher?.nearest(r.toDouble(), g.toDouble(), b.toDouble())
                        ?: SixColorPalette.nearestIndex(r, g, b, colors, paletteRgb)
                    continue
                }
                val key = (r shl 16) or (g shl 8) or b
                val slot = (key * 0x9E3779B1.toInt()) ushr shift
                val offset = slot * size
                if (keys[slot] != key) {
                    solveWeights(solver, r, g, b, weights)
                    keys[slot] = key
                    weights.copyInto(cache, offset)
                }
                val variate = variateAt(x, y)
                var cumulative = 0f
                var chosen = 0
                for (ink in 0 until size) {
                    val w = cache[offset + ink]
                    if (w > 0f) chosen = ink
                    cumulative += w
                    if (variate < cumulative) {
                        chosen = ink
                        break
                    }
                }
                out[p] = colors[chosen]
            }
        }
        return out
    }

    /** Exact linear-light luminance coverage for two-ink (e.g. black & white) palettes. */
    private fun quantizeTwoColor(
        argb: IntArray,
        width: Int,
        height: Int,
        paletteRgb: IntArray,
        colors: IntArray,
        variateAt: (x: Int, y: Int) -> Float,
        protectionMask: ByteArray?,
        matcher: ColorMatcher?,
    ): IntArray {
        val c0 = paletteRgb[colors[0]]
        val c1 = paletteRgb[colors[1]]
        val y0 = linearLuma(c0 shr 16 and 0xFF, c0 shr 8 and 0xFF, c0 and 0xFF)
        val y1 = linearLuma(c1 shr 16 and 0xFF, c1 shr 8 and 0xFF, c1 and 0xFF)
        val darkIdx = if (y0 <= y1) colors[0] else colors[1]
        val lightIdx = if (y0 <= y1) colors[1] else colors[0]
        val lo = minOf(y0, y1)
        val span = maxOf(1e-9, abs(y1 - y0))
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val p = rowOff + x
                val c = argb[p]
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                if (protectionMask != null && protectionMask[p].toInt() != 0) {
                    out[p] = matcher?.nearest(r.toDouble(), g.toDouble(), b.toDouble())
                        ?: SixColorPalette.nearestIndex(r, g, b, colors, paletteRgb)
                    continue
                }
                val lum = linearLuma(r, g, b)
                val lightWeight = ((lum - lo) / span).coerceIn(0.0, 1.0).toFloat()
                out[p] = if (variateAt(x, y) < lightWeight) lightIdx else darkIdx
            }
        }
        return out
    }

    private fun linearLuma(r: Int, g: Int, b: Int): Double =
        0.2126729 * ColorSpace.SRGB_TO_LINEAR[r] +
            0.7151522 * ColorSpace.SRGB_TO_LINEAR[g] +
            0.0721750 * ColorSpace.SRGB_TO_LINEAR[b]

    private fun quantizeFallback(
        argb: IntArray,
        width: Int,
        height: Int,
        paletteRgb: IntArray,
        colors: IntArray,
        variateAt: (x: Int, y: Int) -> Float,
        protectionMask: ByteArray?,
        matcher: ColorMatcher?,
    ): IntArray {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val p = rowOff + x
                val c = argb[p]
                val sr = c shr 16 and 0xFF
                val sg = c shr 8 and 0xFF
                val sb = c and 0xFF
                if (protectionMask != null && protectionMask[p].toInt() != 0) {
                    out[p] = matcher?.nearest(sr.toDouble(), sg.toDouble(), sb.toDouble())
                        ?: SixColorPalette.nearestIndex(sr, sg, sb, colors, paletteRgb)
                    continue
                }
                val delta = ((variateAt(x, y) - 0.5f) * 128f).toInt()
                val r = (sr + delta).coerceIn(0, 255)
                val g = (sg + delta).coerceIn(0, 255)
                val b = (sb + delta).coerceIn(0, 255)
                out[p] = SixColorPalette.nearestIndex(r, g, b, colors, paletteRgb)
            }
        }
        return out
    }

    private fun buildSolver(paletteRgb: IntArray, colors: IntArray): Solver? {
        val size = colors.size
        if (size < 4 || size > 8) return null

        val linear = DoubleArray(size * 3)
        val lengths = DoubleArray(size)
        for (ink in 0 until size) {
            val c = paletteRgb[colors[ink]]
            val lr = ColorSpace.SRGB_TO_LINEAR[c shr 16 and 0xFF]
            val lg = ColorSpace.SRGB_TO_LINEAR[c shr 8 and 0xFF]
            val lb = ColorSpace.SRGB_TO_LINEAR[c and 0xFF]
            linear[ink * 3] = lr
            linear[ink * 3 + 1] = lg
            linear[ink * 3 + 2] = lb
            lengths[ink] = lr * lr + lg * lg + lb * lb
        }

        val simplices = mutableListOf<Simplex>()
        val sys = DoubleArray(16)
        for (i in 0 until size - 3) {
            for (j in i + 1 until size - 2) {
                for (k in j + 1 until size - 1) {
                    for (l in k + 1 until size) {
                        val inks = intArrayOf(i, j, k, l)
                        for (col in 0..3) {
                            val ink = inks[col]
                            sys[col] = linear[ink * 3]
                            sys[4 + col] = linear[ink * 3 + 1]
                            sys[8 + col] = linear[ink * 3 + 2]
                            sys[12 + col] = 1.0
                        }
                        invert4(sys)?.let { simplices += Simplex(inks, it) }
                    }
                }
            }
        }
        if (simplices.isEmpty()) return null

        val faces = mutableListOf<Face>()
        for (i in 0 until size - 2) {
            for (j in i + 1 until size - 1) {
                for (k in j + 1 until size) {
                    val u = doubleArrayOf(
                        linear[j * 3] - linear[i * 3],
                        linear[j * 3 + 1] - linear[i * 3 + 1],
                        linear[j * 3 + 2] - linear[i * 3 + 2],
                    )
                    val v = doubleArrayOf(
                        linear[k * 3] - linear[i * 3],
                        linear[k * 3 + 1] - linear[i * 3 + 1],
                        linear[k * 3 + 2] - linear[i * 3 + 2],
                    )
                    val nx = u[1] * v[2] - u[2] * v[1]
                    val ny = u[2] * v[0] - u[0] * v[2]
                    val nz = u[0] * v[1] - u[1] * v[0]
                    val uu = u[0] * u[0] + u[1] * u[1] + u[2] * u[2]
                    val uv = u[0] * v[0] + u[1] * v[1] + u[2] * v[2]
                    val vv = v[0] * v[0] + v[1] * v[1] + v[2] * v[2]
                    val det = uu * vv - uv * uv
                    if (det <= 1e-18) continue
                    var pos = false
                    var neg = false
                    val eps = 1e-10 * sqrt(det)
                    for (ink in 0 until size) {
                        val side = nx * (linear[ink * 3] - linear[i * 3]) +
                            ny * (linear[ink * 3 + 1] - linear[i * 3 + 1]) +
                            nz * (linear[ink * 3 + 2] - linear[i * 3 + 2])
                        if (side > eps) pos = true
                        if (side < -eps) neg = true
                    }
                    if (pos && neg) continue
                    faces += Face(i, j, k, u, v, uu, uv, vv, 1.0 / det)
                }
            }
        }
        return Solver(size, linear, lengths, simplices, faces)
    }

    private fun invert4(m: DoubleArray): DoubleArray? {
        val a = DoubleArray(32)
        for (row in 0..3) {
            for (col in 0..3) a[row * 8 + col] = m[row * 4 + col]
            a[row * 8 + 4 + row] = 1.0
        }
        for (col in 0..3) {
            var pivot = col
            for (row in col + 1..3) {
                if (abs(a[row * 8 + col]) > abs(a[pivot * 8 + col])) pivot = row
            }
            if (abs(a[pivot * 8 + col]) < 1e-9) return null
            if (pivot != col) {
                for (c in 0..7) {
                    val tmp = a[col * 8 + c]
                    a[col * 8 + c] = a[pivot * 8 + c]
                    a[pivot * 8 + c] = tmp
                }
            }
            val scale = 1.0 / a[col * 8 + col]
            for (c in 0..7) a[col * 8 + c] *= scale
            for (row in 0..3) {
                if (row == col) continue
                val factor = a[row * 8 + col]
                if (factor == 0.0) continue
                for (c in 0..7) a[row * 8 + c] -= factor * a[col * 8 + c]
            }
        }
        val inv = DoubleArray(16)
        for (row in 0..3) {
            for (col in 0..3) inv[row * 4 + col] = a[row * 8 + 4 + col]
        }
        return inv
    }

    private fun solveWeights(solver: Solver, r: Int, g: Int, b: Int, out: FloatArray) {
        val size = solver.size
        val linear = solver.linear
        val lengths = solver.lengths
        val tr = ColorSpace.SRGB_TO_LINEAR[r]
        val tg = ColorSpace.SRGB_TO_LINEAR[g]
        val tb = ColorSpace.SRGB_TO_LINEAR[b]

        out.fill(0f)
        var tightest = Double.POSITIVE_INFINITY
        val cand = DoubleArray(4)

        for (s in solver.simplices) {
            val inv = s.inv
            var total = 0.0
            for (row in 0..3) {
                val w = inv[row * 4] * tr + inv[row * 4 + 1] * tg + inv[row * 4 + 2] * tb + inv[row * 4 + 3]
                if (w < -1e-9) {
                    total = -1.0
                    break
                }
                cand[row] = maxOf(0.0, w)
                total += cand[row]
            }
            if (total < 1e-9) continue
            var spread = 0.0
            for (row in 0..3) {
                val w = cand[row] / total
                cand[row] = w
                spread += w * lengths[s.inks[row]]
            }
            if (spread >= tightest) continue
            tightest = spread
            out.fill(0f)
            for (row in 0..3) out[s.inks[row]] = cand[row].toFloat()
        }
        if (tightest < Double.POSITIVE_INFINITY) return

        // Outside the hull: project to nearest face, edge, or vertex in linear light.
        var closest = Double.POSITIVE_INFINITY
        fun consider(i: Int, j: Int, k: Int, a: Double, bw: Double, cw: Double) {
            val dr = a * linear[i * 3] + bw * linear[j * 3] + cw * linear[k * 3] - tr
            val dg = a * linear[i * 3 + 1] + bw * linear[j * 3 + 1] + cw * linear[k * 3 + 1] - tg
            val db = a * linear[i * 3 + 2] + bw * linear[j * 3 + 2] + cw * linear[k * 3 + 2] - tb
            val miss = dr * dr + dg * dg + db * db
            val spread = a * lengths[i] + bw * lengths[j] + cw * lengths[k]
            if (miss > closest + 1e-12 || (abs(miss - closest) <= 1e-12 && spread >= tightest)) return
            closest = miss
            tightest = spread
            out.fill(0f)
            out[i] += a.toFloat()
            out[j] += bw.toFloat()
            out[k] += cw.toFloat()
        }

        for (i in 0 until size) {
            consider(i, i, i, 1.0, 0.0, 0.0)
            for (j in i + 1 until size) {
                val dr = linear[j * 3] - linear[i * 3]
                val dg = linear[j * 3 + 1] - linear[i * 3 + 1]
                val db = linear[j * 3 + 2] - linear[i * 3 + 2]
                val len = dr * dr + dg * dg + db * db
                if (len <= 1e-18) continue
                val t = (((tr - linear[i * 3]) * dr + (tg - linear[i * 3 + 1]) * dg + (tb - linear[i * 3 + 2]) * db) / len)
                    .coerceIn(0.0, 1.0)
                consider(i, j, j, 1.0 - t, t, 0.0)
            }
        }
        for (f in solver.faces) {
            val dr = tr - linear[f.i * 3]
            val dg = tg - linear[f.i * 3 + 1]
            val db = tb - linear[f.i * 3 + 2]
            val du = dr * f.u[0] + dg * f.u[1] + db * f.u[2]
            val dv = dr * f.v[0] + dg * f.v[1] + db * f.v[2]
            var beta = (du * f.vv - dv * f.uv) * f.invDet
            var gamma = (dv * f.uu - du * f.uv) * f.invDet
            val alpha = 1.0 - beta - gamma
            if (alpha < -1e-9 || beta < -1e-9 || gamma < -1e-9) continue
            val ca = maxOf(0.0, alpha)
            beta = maxOf(0.0, beta)
            gamma = maxOf(0.0, gamma)
            val sum = ca + beta + gamma
            if (sum <= 1e-12) continue
            consider(f.i, f.j, f.k, ca / sum, beta / sum, gamma / sum)
        }
    }
}
