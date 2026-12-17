package app.inkcard.protocol

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** High-level visual category inferred heuristically by [AutoRecommender]. */
enum class ImageKind {
    PHOTO,
    LOW_CONTRAST_PHOTO,
    HIGH_CONTRAST_PHOTO,
    FLAT_ILLUSTRATION,
    TEXT_OR_UI,
    MONOCHROME,
}

/** Recommended processing parameters produced by [AutoRecommender.recommend]. */
data class AutoRecommendation(
    val kind: ImageKind,
    val palette: PaletteProfile,
    val colorMatch: ColorMatch,
    val dither: DitherMode,
    val filter: ImageFilter = ImageFilter.NONE,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 1f,
    val shadows: Float = 0f,
    val highlights: Float = 0f,
    val drc: Float = 0f,
    val sharpen: Float = 0f,
    val serpentine: Boolean = true,
)

/**
 * Fast, ML-free image classifier and parameter recommender for six-color e-ink cards
 * (inspired by epdoptimize `image-style.ts` and `auto-processing.ts`).
 */
object AutoRecommender {
    private const val MAX_SAMPLE_DIM = 160

    fun recommend(argb: IntArray, width: Int, height: Int): AutoRecommendation {
        if (width <= 0 || height <= 0 || argb.isEmpty()) {
            return fromPreset(ImageKind.PHOTO, ProcessingPreset.BALANCED)
        }
        val m = analyze(argb, width, height)
        val kind = classify(m)
        return buildRecommendation(kind, m)
    }

    private data class Metrics(
        val uniqueColorRatio: Double,
        val topColorCoverage: Double,
        val entropy: Double,
        val flatRatio: Double,
        val softChangeRatio: Double,
        val strongEdgeRatio: Double,
        val lumaMean: Double,
        val lumaStdDev: Double,
        val lumaRange: Double,
        val darkRatio: Double,
        val lightRatio: Double,
        val grayRatio: Double,
        val satMean: Double,
        val highSatRatio: Double,
    )

    private fun analyze(argb: IntArray, width: Int, height: Int): Metrics {
        val scale = min(1.0, MAX_SAMPLE_DIM.toDouble() / max(width, height))
        val sw = max(1, (width * scale).roundToInt())
        val sh = max(1, (height * scale).roundToInt())
        val total = sw * sh

        val rArr = IntArray(total)
        val gArr = IntArray(total)
        val bArr = IntArray(total)
        val lumaHist = IntArray(256)
        val colorBuckets = HashMap<Int, Int>(min(total, 2048))

        var lumaSum = 0.0
        var lumaSqSum = 0.0
        var satSum = 0.0
        var darkCount = 0
        var lightCount = 0
        var grayCount = 0
        var highSatCount = 0

        for (sy in 0 until sh) {
            val srcY = min(height - 1, (sy * height) / sh)
            val srcRow = srcY * width
            val dstRow = sy * sw
            for (sx in 0 until sw) {
                val srcX = min(width - 1, (sx * width) / sw)
                val c = argb[srcRow + srcX]
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                val idx = dstRow + sx
                rArr[idx] = r
                gArr[idx] = g
                bArr[idx] = b

                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                val lBin = luma.roundToInt().coerceIn(0, 255)
                lumaHist[lBin]++
                lumaSum += luma
                lumaSqSum += luma * luma
                if (luma <= 36.0) darkCount++
                if (luma >= 220.0) lightCount++

                val sat = ColorSpace.saturation(r.toDouble(), g.toDouble(), b.toDouble())
                satSum += sat
                if (sat <= 0.08) grayCount++
                if (sat >= 0.65) highSatCount++

                // 5-bit per channel quantization for robust color diversity & top-color coverage.
                val bucket = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
                colorBuckets[bucket] = (colorBuckets[bucket] ?: 0) + 1
            }
        }

        // Spatial neighbor gradient metrics (right + down pairs).
        var pairs = 0
        var flatPairs = 0
        var softPairs = 0
        var strongPairs = 0
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                val i = row + x
                val r = rArr[i]
                val g = gArr[i]
                val b = bArr[i]
                if (x + 1 < sw) {
                    val j = i + 1
                    val diff = max(abs(r - rArr[j]), max(abs(g - gArr[j]), abs(b - bArr[j])))
                    pairs++
                    when {
                        diff <= 6 -> flatPairs++
                        diff <= 28 -> softPairs++
                        diff >= 48 -> strongPairs++
                    }
                }
                if (y + 1 < sh) {
                    val j = i + sw
                    val diff = max(abs(r - rArr[j]), max(abs(g - gArr[j]), abs(b - bArr[j])))
                    pairs++
                    when {
                        diff <= 6 -> flatPairs++
                        diff <= 28 -> softPairs++
                        diff >= 48 -> strongPairs++
                    }
                }
            }
        }

        val counts = colorBuckets.values.sortedDescending()
        val top5 = counts.take(5).sum().toDouble() / total
        var entropy = 0.0
        for (cnt in counts) {
            val p = cnt.toDouble() / total
            entropy -= p * (ln(p) / ln(2.0))
        }

        val lumaMean = lumaSum / total
        val lumaVar = max(0.0, lumaSqSum / total - lumaMean * lumaMean)
        val p05 = histPercentile(lumaHist, total, 0.05)
        val p95 = histPercentile(lumaHist, total, 0.95)
        val safePairs = max(1, pairs).toDouble()

        return Metrics(
            uniqueColorRatio = colorBuckets.size.toDouble() / total,
            topColorCoverage = top5,
            entropy = entropy,
            flatRatio = flatPairs / safePairs,
            softChangeRatio = softPairs / safePairs,
            strongEdgeRatio = strongPairs / safePairs,
            lumaMean = lumaMean,
            lumaStdDev = sqrt(lumaVar),
            lumaRange = (p95 - p05).toDouble(),
            darkRatio = darkCount.toDouble() / total,
            lightRatio = lightCount.toDouble() / total,
            grayRatio = grayCount.toDouble() / total,
            satMean = satSum / total,
            highSatRatio = highSatCount.toDouble() / total,
        )
    }

    private fun classify(m: Metrics): ImageKind {
        // 1. Monochrome (B&W photos, manga, ink drawings — require almost zero colored accents so color UI stays color)
        if ((m.grayRatio >= 0.97 && m.highSatRatio < 0.005) || (m.grayRatio >= 0.92 && m.satMean <= 0.025 && m.highSatRatio < 0.005)) {
            return ImageKind.MONOCHROME
        }
        // 2. Text, screenshots, charts, or UI graphics (flat backgrounds + concentrated palette + sharp contours)
        val concentratedPalette = m.topColorCoverage >= 0.38 || m.entropy <= 4.8
        val isGraphic = m.flatRatio >= 0.55 && m.topColorCoverage >= 0.42 && m.softChangeRatio <= 0.24 && m.entropy <= 4.5
        if (isGraphic && (m.strongEdgeRatio >= 0.03 || m.entropy <= 3.5)) {
            return if (m.satMean >= 0.30 || m.highSatRatio >= 0.18) {
                ImageKind.FLAT_ILLUSTRATION
            } else {
                ImageKind.TEXT_OR_UI
            }
        }
        // 3. Flat or vector illustrations / posters / anime art (flat regions + concentrated colors, not smooth photos)
        if ((m.flatRatio >= 0.44 && m.softChangeRatio <= 0.30 && concentratedPalette && (m.satMean >= 0.25 || m.highSatRatio >= 0.15)) ||
            (m.topColorCoverage >= 0.55 && m.entropy <= 4.2)
        ) {
            return ImageKind.FLAT_ILLUSTRATION
        }
        // 4. Low-contrast / hazy / washed-out photos
        if (m.lumaRange < 145.0 || m.lumaStdDev < 40.0) {
            return ImageKind.LOW_CONTRAST_PHOTO
        }
        // 5. High-contrast / dramatic lighting photos
        if ((m.darkRatio >= 0.20 && m.lightRatio >= 0.18) || m.lumaStdDev >= 72.0) {
            return ImageKind.HIGH_CONTRAST_PHOTO
        }
        // 6. Standard continuous-tone photo
        return ImageKind.PHOTO
    }

    private fun buildRecommendation(kind: ImageKind, m: Metrics): AutoRecommendation = when (kind) {
        ImageKind.MONOCHROME -> {
            val isLineOrText = m.flatRatio >= 0.58 && m.softChangeRatio <= 0.20
            if (isLineOrText) {
                AutoRecommendation(
                    kind = ImageKind.MONOCHROME,
                    palette = PaletteProfile.PURE,
                    colorMatch = ColorMatch.LAB,
                    dither = DitherMode.ATKINSON,
                    filter = ImageFilter.MONO,
                    contrast = 0.15f,
                    sharpen = 0.30f,
                    drc = 0.40f,
                )
            } else {
                AutoRecommendation(
                    kind = ImageKind.MONOCHROME,
                    palette = PaletteProfile.PURE,
                    colorMatch = ColorMatch.LAB,
                    dither = DitherMode.FLOYD_STEINBERG,
                    filter = ImageFilter.MONO,
                    shadows = 0.10f,
                    highlights = -0.30f,
                    drc = 0.85f,
                )
            }
        }
        ImageKind.TEXT_OR_UI -> {
            val almostPureFlat = m.flatRatio >= 0.85 && m.uniqueColorRatio <= 0.025
            AutoRecommendation(
                kind = ImageKind.TEXT_OR_UI,
                palette = PaletteProfile.PURE,
                colorMatch = ColorMatch.RGB,
                dither = if (almostPureFlat) DitherMode.NONE else DitherMode.ATKINSON,
                contrast = 0.12f,
                sharpen = 0.30f,
                drc = 0f,
            )
        }
        ImageKind.FLAT_ILLUSTRATION -> AutoRecommendation(
            kind = ImageKind.FLAT_ILLUSTRATION,
            palette = PaletteProfile.SPECTRA6_VIVID,
            colorMatch = ColorMatch.CHROMA,
            dither = DitherMode.FLOYD_STEINBERG,
            saturation = if (m.satMean < 0.45) 1.30f else 1.15f,
            shadows = 0.10f,
            highlights = -0.25f,
            drc = 0.35f,
            sharpen = 0.15f,
        )
        ImageKind.LOW_CONTRAST_PHOTO -> AutoRecommendation(
            kind = ImageKind.LOW_CONTRAST_PHOTO,
            palette = PaletteProfile.SPECTRA6_VIVID,
            colorMatch = ColorMatch.LAB,
            dither = DitherMode.FLOYD_STEINBERG,
            contrast = 0.12f,
            saturation = 1.18f,
            shadows = if (m.lumaMean < 105.0) 0.25f else 0.12f,
            highlights = if (m.lumaMean > 165.0) -0.30f else -0.15f,
            drc = 0.90f,
        )
        ImageKind.HIGH_CONTRAST_PHOTO -> AutoRecommendation(
            kind = ImageKind.HIGH_CONTRAST_PHOTO,
            palette = PaletteProfile.SPECTRA6_VIVID,
            colorMatch = ColorMatch.LAB,
            dither = DitherMode.BLUE_NOISE,
            saturation = 1.10f,
            shadows = 0.20f,
            highlights = -0.35f,
            drc = 0.95f,
        )
        ImageKind.PHOTO -> AutoRecommendation(
            kind = ImageKind.PHOTO,
            palette = PaletteProfile.SPECTRA6_VIVID,
            colorMatch = ColorMatch.LAB,
            dither = DitherMode.FLOYD_STEINBERG,
            saturation = if (m.satMean < 0.25) 1.20f else 1.10f,
            shadows = when {
                m.lumaMean < 90.0 -> 0.25f
                m.lumaMean < 120.0 -> 0.12f
                else -> 0.05f
            },
            highlights = if (m.lumaMean > 180.0) -0.35f else -0.18f,
            drc = 0.85f,
        )
    }

    private fun fromPreset(kind: ImageKind, p: ProcessingPreset) = AutoRecommendation(
        kind = kind,
        palette = p.palette,
        colorMatch = p.colorMatch,
        dither = p.dither,
        filter = p.filter,
        brightness = p.brightness,
        contrast = p.contrast,
        saturation = p.saturation,
        shadows = p.shadows,
        highlights = p.highlights,
        drc = p.drc,
        sharpen = p.sharpen,
    )

    private fun histPercentile(hist: IntArray, total: Int, p: Double): Int {
        val target = ((total - 1) * p).roundToInt().coerceIn(0, total - 1)
        var seen = 0
        for (i in hist.indices) {
            seen += hist[i]
            if (seen > target) return i
        }
        return 255
    }
}
