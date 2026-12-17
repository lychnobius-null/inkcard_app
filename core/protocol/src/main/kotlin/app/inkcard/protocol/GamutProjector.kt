package app.inkcard.protocol

/**
 * Projects unmodified source RGB pixels onto the convex hull of the active palette in RGB code-value space
 * (ported from epdoptimize `palette-gamut.ts`).
 *
 * When dithering against a calibrated display palette whose white is dimmer than `#FFFFFF` (e.g. `#BEC8C8`),
 * projecting source colors onto the reachable mixture gamut prevents impossible residual errors from
 * accumulating across highlights and flat regions while preserving reachable intermediate mixtures.
 */
internal class GamutProjector private constructor(
    private val vertices: Array<DoubleArray>,
    private val edges: List<Edge>,
    private val faces: List<Face>,
    private val fullDimensional: Boolean,
    cacheBits: Int,
) {
    private class Edge(val a: DoubleArray, val u: DoubleArray, val lenSq: Double)

    private class Face(
        val a: DoubleArray,
        val u: DoubleArray,
        val v: DoubleArray,
        val normal: DoubleArray,
        val uu: Double,
        val uv: Double,
        val vv: Double,
        val invDet: Double,
    )

    private val shift = 32 - cacheBits
    private val keys = IntArray(1 shl cacheBits) { -1 }
    private val cache = DoubleArray((1 shl cacheBits) * 3)

    /** Writes the projected RGB (0..255) into [out] indices 0..2. */
    fun project(r: Int, g: Int, b: Int, out: DoubleArray) {
        val key = (r shl 16) or (g shl 8) or b
        val slot = (key * 0x9E3779B1.toInt()) ushr shift
        val at = slot * 3
        if (keys[slot] != key) {
            val rd = r.toDouble()
            val gd = g.toDouble()
            val bd = b.toDouble()
            var inside = fullDimensional
            if (inside) {
                for (f in faces) {
                    val side = f.normal[0] * (rd - f.a[0]) +
                        f.normal[1] * (gd - f.a[1]) +
                        f.normal[2] * (bd - f.a[2])
                    if (side > 1e-6) {
                        inside = false
                        break
                    }
                }
            }
            var bestR = rd
            var bestG = gd
            var bestB = bd
            if (!inside) {
                var bestDist = Double.POSITIVE_INFINITY
                fun consider(cr: Double, cg: Double, cb: Double) {
                    val dr = rd - cr
                    val dg = gd - cg
                    val db = bd - cb
                    val d = dr * dr + dg * dg + db * db
                    if (d < bestDist) {
                        bestDist = d
                        bestR = cr
                        bestG = cg
                        bestB = cb
                    }
                }
                for (c in vertices) consider(c[0], c[1], c[2])
                for (e in edges) {
                    val t = (((rd - e.a[0]) * e.u[0] + (gd - e.a[1]) * e.u[1] + (bd - e.a[2]) * e.u[2]) / e.lenSq)
                        .coerceIn(0.0, 1.0)
                    consider(e.a[0] + t * e.u[0], e.a[1] + t * e.u[1], e.a[2] + t * e.u[2])
                }
                for (f in faces) {
                    val dr = rd - f.a[0]
                    val dg = gd - f.a[1]
                    val db = bd - f.a[2]
                    val du = dr * f.u[0] + dg * f.u[1] + db * f.u[2]
                    val dv = dr * f.v[0] + dg * f.v[1] + db * f.v[2]
                    val beta = (du * f.vv - dv * f.uv) * f.invDet
                    val gamma = (dv * f.uu - du * f.uv) * f.invDet
                    if (beta < 0.0 || gamma < 0.0 || beta + gamma > 1.0) continue
                    consider(
                        f.a[0] + beta * f.u[0] + gamma * f.v[0],
                        f.a[1] + beta * f.u[1] + gamma * f.v[1],
                        f.a[2] + beta * f.u[2] + gamma * f.v[2],
                    )
                }
            }
            keys[slot] = key
            cache[at] = bestR
            cache[at + 1] = bestG
            cache[at + 2] = bestB
        }
        out[0] = cache[at]
        out[1] = cache[at + 1]
        out[2] = cache[at + 2]
    }

    companion object {
        private fun sub(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
        private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
            a[1] * b[2] - a[2] * b[1],
            a[2] * b[0] - a[0] * b[2],
            a[0] * b[1] - a[1] * b[0],
        )

        private fun lineEndpoints(colors: List<DoubleArray>): List<DoubleArray>? {
            val a = colors[0]
            val u = sub(colors[1], a)
            val len = dot(u, u)
            if (len <= 1e-12) return null
            var low = 0.0
            var high = 1.0
            var first = a
            var last = colors[1]
            for (c in colors) {
                val delta = sub(c, a)
                val perp = cross(delta, u)
                if (dot(perp, perp) > 1e-12 * len) return null
                val t = dot(delta, u) / len
                if (t < low) {
                    low = t
                    first = c
                }
                if (t > high) {
                    high = t
                    last = c
                }
            }
            return listOf(first, last)
        }

        fun create(paletteRgb: IntArray, colors: IntArray, pixelCount: Int = 65536): GamutProjector? {
            var unique = colors
                .map { paletteRgb[it] and 0xFFFFFF }
                .distinct()
                .map { doubleArrayOf((it shr 16 and 0xFF).toDouble(), (it shr 8 and 0xFF).toDouble(), (it and 0xFF).toDouble()) }
            if (unique.isEmpty()) return null
            if (unique.size > 1) {
                lineEndpoints(unique)?.let { unique = it }
            }
            if (unique.size > 8) return null

            val edges = mutableListOf<Edge>()
            val faces = mutableListOf<Face>()
            var fullDim = false
            for (i in unique.indices) {
                for (j in i + 1 until unique.size) {
                    val a = unique[i]
                    val u = sub(unique[j], a)
                    val uu = dot(u, u)
                    if (uu > 1e-12) edges += Edge(a, u, uu)
                    for (k in j + 1 until unique.size) {
                        val v = sub(unique[k], a)
                        val normal = cross(u, v)
                        if (dot(normal, normal) < 1e-12) continue
                        var positive = false
                        var negative = false
                        for (p in unique) {
                            val side = dot(normal, sub(p, a))
                            if (side > 1e-6) positive = true
                            if (side < -1e-6) negative = true
                        }
                        if (positive && negative) continue
                        if (positive || negative) fullDim = true
                        val vv = dot(v, v)
                        val uv = dot(u, v)
                        val det = uu * vv - uv * uv
                        if (det <= 1e-12) continue
                        val outward = if (positive) doubleArrayOf(-normal[0], -normal[1], -normal[2]) else normal
                        faces += Face(a, u, v, outward, uu, uv, vv, 1.0 / det)
                    }
                }
            }
            val bits = (32 - Integer.numberOfLeadingZeros(maxOf(1, pixelCount - 1))).coerceIn(8, 14)
            return GamutProjector(unique.toTypedArray(), edges, faces, fullDim, bits)
        }
    }
}
