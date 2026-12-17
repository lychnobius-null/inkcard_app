package app.inkcard.protocol

/** Device color type as reported in the capability reply byte [5]. */
enum class ColorType(val code: Int, val colorCount: Int) {
    TWO(0, 2),
    THREE(1, 3),
    FOUR(2, 4),
    SIX(4, 6),
    SEVEN(8, 7);

    companion object {
        fun fromCode(code: Int): ColorType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Six-color palette (MemoInk table `Ba`). Index order matters: quantization picks the first index
 * with the strictly smallest distance, and the device color code is looked up by index.
 */
object SixColorPalette {
    const val BLACK = 0
    const val WHITE = 1
    const val YELLOW = 2
    const val RED = 3
    const val BLUE = 4
    const val GREEN = 5

    /** Pure device sRGB of each palette index, as 0xRRGGBB. */
    val RGB: IntArray = intArrayOf(0x000000, 0xFFFFFF, 0xFFFF00, 0xFF0000, 0x0000FF, 0x00FF00)

    /** Palette index -> device color code for 528x792 (table `Ea`, default). */
    val MAP_EA: IntArray = intArrayOf(0, 1, 2, 3, 5, 4)

    /** Palette index -> device color code for 300x400 (table `Da`). */
    val MAP_DA: IntArray = intArrayOf(0, 1, 2, 3, 5, 6)

    fun colorMapFor(width: Int, height: Int): IntArray =
        if (width == 300 && height == 400) MAP_DA else MAP_EA

    /** `#000000,#FFFFFF,...` for prompt templates. */
    fun hexList(): String = RGB.joinToString(",") { "#%06X".format(it) }

    /** Every palette index. */
    val ALL: IntArray = intArrayOf(BLACK, WHITE, YELLOW, RED, BLUE, GREEN)

    /** Nearest of the palette indices [colors] by squared Euclidean distance; ties keep the earlier one. */
    fun nearestIndex(r: Int, g: Int, b: Int, colors: IntArray = ALL, paletteRgb: IntArray = RGB): Int {
        var best = colors[0]
        var bestDist = Int.MAX_VALUE
        for (i in colors) {
            val c = paletteRgb[i]
            val dr = r - (c shr 16 and 0xFF)
            val dg = g - (c shr 8 and 0xFF)
            val db = b - (c and 0xFF)
            val d = dr * dr + dg * dg + db * db
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }
}

/**
 * Calibrated display palettes aligned to [SixColorPalette] index order (black, white, yellow, red, blue, green).
 * Quantization and on-screen simulation use [rgb], while encoding always maps indices to device color codes.
 */
enum class PaletteProfile(val rgb: IntArray) {
    /** Ideal full-saturation sRGB primaries (device native colors). */
    PURE(SixColorPalette.RGB),

    /** Spectra 6 calibrated palette (aitjcize reference: wider dynamic range and richer chromatic response). */
    SPECTRA6_VIVID(intArrayOf(0x020202, 0xBEC8C8, 0xCDCA00, 0x871300, 0x05409E, 0x27663C)),

    /** Spectra 6 camera-measured pigment palette (DKE panel appearance). */
    SPECTRA6(intArrayOf(0x1F2226, 0xB9C7C9, 0xC1BB1E, 0x62201E, 0x233F8E, 0x35563A));

    val isCalibrated: Boolean get() = this != PURE
}

/** Distance metric used when picking the nearest palette ink. */
enum class ColorMatch {
    /** sRGB Euclidean distance: fastest and predictable for flat graphics. */
    RGB,

    /** CIE L*a*b* perceptual distance: preserves luminance and skin/photo tones better. */
    LAB,

    /** RGB distance with saturation and hue penalties to keep grays clean and hues accurate. */
    CHROMA,
}

/** A card model the v1 encoder can handle. */
data class CardFormat(val width: Int, val height: Int, val colorType: ColorType) {
    val isSupported: Boolean
        get() = colorType == ColorType.SIX && (width to height) in SixColorEncoder.SUPPORTED_SIZES
}
