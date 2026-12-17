package app.inkcard.protocol

import kotlin.math.abs
import kotlin.math.max

/**
 * Spatial heuristic detector for flat text, icons, and sharp graphic regions (adapted from epdoptimize
 * `text-graphics-mask.ts`). Protected pixels (`mask[i] == 1`) are quantized directly without dithering so
 * text stays crisp and flat backgrounds stay speckle-free, while continuous-tone photo regions keep dithering.
 */
object TextGraphicsMask {
    class Result(
        val width: Int,
        val height: Int,
        /** One byte per pixel: 1 = protected (direct quantize), 0 = dither normally. */
        val mask: ByteArray,
        val protectedPixels: Int,
        val regionCount: Int,
    )

    fun detect(
        argb: IntArray,
        width: Int,
        height: Int,
        colorTolerance: Int = 6,
        edgeContrast: Int = 48,
        minRegionPixels: Int = 12,
    ): Result {
        val count = width * height
        val mask = ByteArray(count)
        if (count == 0) return Result(width, height, mask, 0, 0)

        val tol = colorTolerance.coerceIn(0, 32)
        val contrast = edgeContrast.coerceIn(16, 128)
        val minPx = minRegionPixels.coerceIn(2, count)
        val maxVariance = max(1.0, tol * tol * 0.22)

        val labels = IntArray(count)
        val queue = IntArray(count)
        val regionSizes = mutableListOf(0) // 1-indexed by label
        val acceptedLabels = mutableListOf<Int>()
        var label = 0

        for (seed in 0 until count) {
            if (labels[seed] != 0) continue
            label++
            val sc = argb[seed]
            val sr = sc shr 16 and 0xFF
            val sg = sc shr 8 and 0xFF
            val sb = sc and 0xFF
            var head = 0
            var tail = 1
            queue[0] = seed
            labels[seed] = label
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var sumSq = 0L

            fun visit(p: Int) {
                if (labels[p] != 0) return
                val c = argb[p]
                if (abs((c shr 16 and 0xFF) - sr) > tol ||
                    abs((c shr 8 and 0xFF) - sg) > tol ||
                    abs((c and 0xFF) - sb) > tol
                ) return
                labels[p] = label
                queue[tail++] = p
            }

            while (head < tail) {
                val p = queue[head++]
                val x = p % width
                val y = p / width
                val c = argb[p]
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                sumR += r
                sumG += g
                sumB += b
                sumSq += (r * r + g * g + b * b).toLong()
                if (x > 0) visit(p - 1)
                if (x + 1 < width) visit(p + 1)
                if (y > 0) visit(p - width)
                if (y + 1 < height) visit(p + width)
            }
            regionSizes.add(tail)
            if (tail < minPx) continue

            val mr = sumR.toDouble() / tail
            val mg = sumG.toDouble() / tail
            val mb = sumB.toDouble() / tail
            val variance = max(0.0, (sumSq.toDouble() / tail - mr * mr - mg * mg - mb * mb) / 3.0)
            if (variance > maxVariance) continue

            var boundary = 0
            var sharpBoundary = 0
            for (j in 0 until tail) {
                val p = queue[j]
                val x = p % width
                val y = p / width
                val isBoundary =
                    (x > 0 && labels[p - 1] != label) ||
                        (x + 1 < width && labels[p + 1] != label) ||
                        (y > 0 && labels[p - width] != label) ||
                        (y + 1 < height && labels[p + width] != label)
                if (!isBoundary) continue
                boundary++
                if (hasSharpContrastStep(argb, labels, width, height, x, y, label, mr, mg, mb, contrast)) {
                    sharpBoundary++
                }
            }

            val accepted = if (boundary == 0) tail == count else sharpBoundary.toDouble() / boundary >= 0.70
            if (accepted) {
                acceptedLabels += label
                for (j in 0 until tail) mask[queue[j]] = 1
            }
        }

        // Reject tiny isolated flat patches sitting alone inside a continuous-tone photo.
        val core = mask.copyOf()
        val keptRegions = pruneIsolatedPatches(core, mask, labels, regionSizes, width, height, acceptedLabels.size)

        // Add narrow antialiased fringe pixels (1-2 px) strictly bridging two accepted flat regions.
        val cleanedCore = mask.copyOf()
        val contrastSq = contrast * contrast
        val maxResSq = 3.0 * max(4, tol) * max(4, tol)
        val dirsX = intArrayOf(1, 0, 1, 1)
        val dirsY = intArrayOf(0, 1, 1, -1)
        for (p in 0 until count) {
            if (cleanedCore[p].toInt() != 0) continue
            val x = p % width
            val y = p / width
            val pc = argb[p]
            val pr = pc shr 16 and 0xFF
            val pg = pc shr 8 and 0xFF
            val pb = pc and 0xFF
            for (d in 0..3) {
                val dx = dirsX[d]
                val dy = dirsY[d]
                var a = -1
                var b = -1
                for (step in 1..2) {
                    val ax = x - step * dx
                    val ay = y - step * dy
                    if (a < 0 && ax in 0 until width && ay in 0 until height && cleanedCore[ay * width + ax].toInt() != 0) {
                        a = ay * width + ax
                    }
                    val bx = x + step * dx
                    val by = y + step * dy
                    if (b < 0 && bx in 0 until width && by in 0 until height && cleanedCore[by * width + bx].toInt() != 0) {
                        b = by * width + bx
                    }
                }
                if (a < 0 || b < 0) continue
                val ca = argb[a]
                val cb = argb[b]
                val ar = ca shr 16 and 0xFF
                val ag = ca shr 8 and 0xFF
                val ab = ca and 0xFF
                val dr = (cb shr 16 and 0xFF) - ar
                val dg = (cb shr 8 and 0xFF) - ag
                val db = (cb and 0xFF) - ab
                val lenSq = dr * dr + dg * dg + db * db
                if (lenSq < contrastSq) continue
                val proj = (pr - ar) * dr + (pg - ag) * dg + (pb - ab) * db
                if (proj < 0 || proj > lenSq) continue
                val t = proj.toDouble() / lenSq
                val rr = pr - (ar + t * dr)
                val rg = pg - (ag + t * dg)
                val rb = pb - (ab + t * db)
                if (rr * rr + rg * rg + rb * rb <= maxResSq) {
                    mask[p] = 1
                    break
                }
            }
        }

        var protectedCount = 0
        for (v in mask) if (v.toInt() != 0) protectedCount++
        return Result(width, height, mask, protectedCount, keptRegions)
    }

    private fun hasSharpContrastStep(
        argb: IntArray,
        labels: IntArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        label: Int,
        mr: Double,
        mg: Double,
        mb: Double,
        contrast: Int,
    ): Boolean {
        val dirsX = intArrayOf(-1, 1, 0, 0)
        val dirsY = intArrayOf(0, 0, -1, 1)
        for (d in 0..3) {
            val dx = dirsX[d]
            val dy = dirsY[d]
            for (step in 1..3) {
                val nx = x + dx * step
                val ny = y + dy * step
                if (nx !in 0 until width || ny !in 0 until height) break
                val q = ny * width + nx
                if (labels[q] == label) continue
                val c = argb[q]
                val diff = max(
                    abs((c shr 16 and 0xFF) - mr),
                    max(abs((c shr 8 and 0xFF) - mg), abs((c and 0xFF) - mb)),
                )
                if (diff >= contrast) return true
            }
        }
        return false
    }

    /** Removes small isolated accepted regions (< 64 px) that have no other accepted region within 8 px. */
    private fun pruneIsolatedPatches(
        core: ByteArray,
        mask: ByteArray,
        labels: IntArray,
        regionSizes: List<Int>,
        width: Int,
        height: Int,
        initialRegions: Int,
    ): Int {
        if (initialRegions <= 1) return initialRegions
        val hasNeighbor = BooleanArray(regionSizes.size)
        val smallLabel = BooleanArray(regionSizes.size)
        var anySmall = false
        for (lbl in 1 until regionSizes.size) {
            if (regionSizes[lbl] in 1 until 64) {
                smallLabel[lbl] = true
                anySmall = true
            }
        }
        if (!anySmall) return initialRegions

        val radius = 8
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val p = rowOff + x
                if (core[p].toInt() == 0) continue
                val lbl = labels[p]
                if (!smallLabel[lbl] || hasNeighbor[lbl]) continue
                var found = false
                val y0 = max(0, y - radius)
                val y1 = minOf(height - 1, y + radius)
                val x0 = max(0, x - radius)
                val x1 = minOf(width - 1, x + radius)
                var ny = y0
                while (ny <= y1 && !found) {
                    val nOff = ny * width
                    var nx = x0
                    while (nx <= x1) {
                        val q = nOff + nx
                        if (core[q].toInt() != 0 && labels[q] != lbl) {
                            found = true
                            break
                        }
                        nx += 2
                    }
                    ny += 2
                }
                if (found) hasNeighbor[lbl] = true
            }
        }

        var removed = 0
        val drop = BooleanArray(regionSizes.size)
        for (lbl in 1 until regionSizes.size) {
            if (smallLabel[lbl] && !hasNeighbor[lbl]) {
                drop[lbl] = true
                removed++
            }
        }
        if (removed > 0) {
            for (i in mask.indices) {
                if (mask[i].toInt() != 0 && drop[labels[i]]) mask[i] = 0
            }
        }
        return max(0, initialRegions - removed)
    }
}
