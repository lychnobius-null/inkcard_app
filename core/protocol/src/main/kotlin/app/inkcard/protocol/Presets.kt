package app.inkcard.protocol

/**
 * One-tap processing presets combining calibrated palette, color matching, dithering, and e-ink tone curves
 * (adapted from epdoptimize presets for six-color cards).
 */
enum class ProcessingPreset(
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
) {
    /** Balanced everyday photos: calibrated Spectra 6 + Lab matching + LAB dynamic range compression. */
    BALANCED(
        palette = PaletteProfile.SPECTRA6_VIVID,
        colorMatch = ColorMatch.LAB,
        dither = DitherMode.FLOYD_STEINBERG,
        drc = 0.85f,
    ),

    /** Punchy illustrations and posters: boosted saturation, S-curve highlights, and chroma-aware matching. */
    VIVID(
        palette = PaletteProfile.SPECTRA6_VIVID,
        colorMatch = ColorMatch.CHROMA,
        dither = DitherMode.FLOYD_STEINBERG,
        saturation = 1.35f,
        shadows = 0.15f,
        highlights = -0.35f,
        drc = 0.30f,
    ),

    /** Smooth portraits & gradients: blue-noise coverage dithering with gentle contrast and full DRC. */
    SOFT(
        palette = PaletteProfile.SPECTRA6_VIVID,
        colorMatch = ColorMatch.LAB,
        dither = DitherMode.BLUE_NOISE,
        contrast = -0.08f,
        saturation = 1.05f,
        drc = 0.90f,
    ),

    /** Crisp graphics, screenshots & comics: Atkinson dithering with light contrast and sharpening. */
    CRISP(
        palette = PaletteProfile.PURE,
        colorMatch = ColorMatch.RGB,
        dither = DitherMode.ATKINSON,
        contrast = 0.15f,
        sharpen = 0.35f,
    ),

    /** Retro print / halftone feel: 8x8 Bayer coverage dithering with measured Spectra 6 tones. */
    RETRO(
        palette = PaletteProfile.SPECTRA6,
        colorMatch = ColorMatch.LAB,
        dither = DitherMode.BAYER,
        contrast = 0.10f,
        shadows = 0.10f,
        highlights = -0.20f,
        drc = 0.70f,
    ),

    /** High-clarity monochrome: Lab-matched black & white with S-curve and DRC. */
    MONO(
        palette = PaletteProfile.PURE,
        colorMatch = ColorMatch.LAB,
        dither = DitherMode.FLOYD_STEINBERG,
        filter = ImageFilter.MONO,
        shadows = 0.10f,
        highlights = -0.35f,
        drc = 0.85f,
    ),
}
