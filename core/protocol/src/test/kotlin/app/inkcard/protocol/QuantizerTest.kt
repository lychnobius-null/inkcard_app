package app.inkcard.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuantizerTest {

    @Test
    fun `dithering keeps pure palette images unchanged`() {
        val w = 30
        val h = 20
        val argb = IntArray(w * h) { 0xFF000000.toInt() or SixColorPalette.RGB[it % 6] }
        val expected = IntArray(w * h) { it % 6 }
        for (mode in DitherMode.entries) {
            assertArrayEquals(expected, Quantizer.quantize(argb, w, h, mode), mode.name)
        }
    }

    @Test
    fun `floyd steinberg mixes black and white for mid gray`() {
        val w = 64
        val h = 64
        val gray = IntArray(w * h) { 0xFF808080.toInt() }
        val none = Quantizer.quantize(gray, w, h, DitherMode.NONE)
        val fs = Quantizer.quantize(gray, w, h, DitherMode.FLOYD_STEINBERG)
        assertTrue(none.all { it == SixColorPalette.WHITE })
        val blacks = fs.count { it == SixColorPalette.BLACK }
        val whites = fs.count { it == SixColorPalette.WHITE }
        assertTrue(blacks > w * h / 4 && whites > w * h / 4, "blacks=$blacks whites=$whites")
    }

    @Test
    fun `identity adjustments return equal pixels`() {
        val px = IntArray(16) { 0xFF000000.toInt() or (it * 0x0F0F0F) }
        assertArrayEquals(px, ImageAdjust.apply(px, 4, 4, Adjustments()))
    }

    @Test
    fun `full desaturation yields gray`() {
        val red = intArrayOf(0xFFFF0000.toInt())
        val out = ImageAdjust.apply(red, 1, 1, Adjustments(saturation = 0f))[0]
        val r = out shr 16 and 0xFF
        val g = out shr 8 and 0xFF
        val b = out and 0xFF
        assertEquals(r, g)
        assertEquals(g, b)
    }

    @Test
    fun `brightness clamps to white`() {
        val out = ImageAdjust.apply(intArrayOf(0xFF808080.toInt()), 1, 1, Adjustments(brightness = 1f))[0]
        assertEquals(0xFFFFFFFF.toInt(), out)
    }

    @Test
    fun `mono filter uses only black and white`() {
        val colors = intArrayOf(0xFFFFFF00.toInt(), 0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFF00FF00.toInt())
        val mono = Adjustments(filter = ImageFilter.MONO)
        assertTrue(!mono.isIdentity)
        val gray = ImageAdjust.apply(colors, 2, 2, mono)
        gray.forEach { assertEquals(it shr 16 and 0xFF, it and 0xFF) }
        DitherMode.entries.forEach { mode ->
            val out = Quantizer.quantize(gray, 2, 2, mode, ImageFilter.MONO.colors)
            assertTrue(out.all { it == SixColorPalette.BLACK || it == SixColorPalette.WHITE }, mode.name)
        }
        assertEquals(SixColorPalette.WHITE, Quantizer.quantize(intArrayOf(colors[0]), 1, 1, DitherMode.NONE, ImageFilter.MONO.colors)[0])
    }

    @Test
    fun `bayer and blue noise mix black and white smoothly for mid gray`() {
        val w = 64
        val h = 64
        val gray = IntArray(w * h) { 0xFF808080.toInt() }
        val bayer = Quantizer.quantize(gray, w, h, DitherMode.BAYER)
        val blue = Quantizer.quantize(gray, w, h, DitherMode.BLUE_NOISE)
        for ((name, out) in listOf("BAYER" to bayer, "BLUE_NOISE" to blue)) {
            val blacks = out.count { it == SixColorPalette.BLACK }
            val whites = out.count { it == SixColorPalette.WHITE }
            assertEquals(w * h, blacks + whites, "$name should stay neutral on pure gray")
            // Linear-light sRGB 128 (~0.216 linear) mixes ~21.6% white and ~78.4% black.
            assertTrue(whites in (w * h / 8)..(w * h / 2), "$name whites=$whites")
            assertTrue(blacks > w * h / 2, "$name blacks=$blacks")
        }
        assertTrue(!bayer.contentEquals(blue), "Bayer and blue noise masks must produce distinct spatial patterns")
    }

    @Test
    fun `gamut-aware diffusion keeps pure white clean on calibrated palettes`() {
        val w = 32
        val h = 32
        val white = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (profile in listOf(PaletteProfile.SPECTRA6_VIVID, PaletteProfile.SPECTRA6)) {
            val opts = QuantizeOptions(palette = profile, colorMatch = ColorMatch.LAB, serpentine = true, gamutAware = true)
            val out = Quantizer.quantize(white, w, h, DitherMode.FLOYD_STEINBERG, SixColorPalette.ALL, opts)
            assertTrue(out.all { it == SixColorPalette.WHITE }, "${profile.name} should keep pure white clean")
        }
    }

    @Test
    fun `lab and chroma matching work across palette profiles`() {
        val w = 16
        val h = 16
        val ramp = IntArray(w * h) { i ->
            val r = (i * 17) and 0xFF
            val g = (i * 31) and 0xFF
            val b = (i * 53) and 0xFF
            0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        for (profile in PaletteProfile.entries) {
            for (match in ColorMatch.entries) {
                val opts = QuantizeOptions(palette = profile, colorMatch = match, serpentine = true, gamutAware = true)
                val out = Quantizer.quantize(ramp, w, h, DitherMode.FLOYD_STEINBERG, SixColorPalette.ALL, opts)
                assertTrue(out.all { it in 0..5 }, "$profile/$match")
            }
        }
        // Calibrated simulation preview uses calibrated RGB; default preview uses pure device RGB.
        val sim = Quantizer.indicesToArgb(intArrayOf(SixColorPalette.WHITE), PaletteProfile.SPECTRA6_VIVID)[0]
        assertEquals(0xFF000000.toInt() or PaletteProfile.SPECTRA6_VIVID.rgb[SixColorPalette.WHITE], sim)
    }

    @Test
    fun `s-curve shadows lift darks and highlights compress brights`() {
        val dark = intArrayOf(0xFF404040.toInt())
        val lifted = ImageAdjust.apply(dark, 1, 1, Adjustments(shadows = 0.6f))[0] and 0xFF
        assertTrue(lifted > 0x40, "expected lifted dark > 64, got $lifted")

        val bright = intArrayOf(0xFFD0D0D0.toInt())
        val compressed = ImageAdjust.apply(bright, 1, 1, Adjustments(highlights = -0.6f))[0] and 0xFF
        assertTrue(compressed < 0xD0, "expected compressed bright < 208, got $compressed")
    }

    @Test
    fun `lab drc compresses midtones into calibrated range while protecting pure white`() {
        val px = intArrayOf(0xFF000000.toInt(), 0xFF808080.toInt(), 0xFFFFFFFF.toInt(), 0xFF202020.toInt())
        val out = ImageAdjust.apply(px, 2, 2, Adjustments(drc = 1f), PaletteProfile.SPECTRA6)
        // Pure white stays near pure white due to whiteGuard protection.
        val whiteOut = out[2] and 0xFF
        assertTrue(whiteOut >= 245, "pure white should remain protected, got $whiteOut")
        // Deep black lifts toward calibrated black (~#1F2226 -> ~31).
        val blackOut = out[0] and 0xFF
        assertTrue(blackOut >= 15, "black should lift into Spectra 6 black range, got $blackOut")
    }

    @Test
    fun `all processing presets run cleanly`() {
        val w = 16
        val h = 16
        val img = IntArray(w * h) { i -> 0xFF000000.toInt() or ((i * 7 and 0xFF) shl 16) or ((i * 13 and 0xFF) shl 8) or (i * 29 and 0xFF) }
        for (p in ProcessingPreset.entries) {
            val adj = Adjustments(p.brightness, p.contrast, p.saturation, p.sharpen, p.filter, p.shadows, p.highlights, p.drc)
            val adjusted = ImageAdjust.apply(img, w, h, adj, p.palette)
            val out = Quantizer.quantize(adjusted, w, h, p.dither, p.filter.colors, QuantizeOptions(p.palette, p.colorMatch))
            assertEquals(w * h, out.size, p.name)
            assertTrue(out.all { it in p.filter.colors }, p.name)
        }
    }

    @Test
    fun `text graphics mask protects flat sharp text and leaves smooth gradients dithered`() {
        val w = 64
        val h = 64
        // Smooth photo-like gradient: should NOT be falsely protected.
        val gradient = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = (x * 4).coerceAtMost(255)
            val g = (y * 4).coerceAtMost(255)
            val b = ((x + y) * 2).coerceAtMost(255)
            0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        val gradMask = TextGraphicsMask.detect(gradient, w, h)
        assertEquals(0, gradMask.protectedPixels, "smooth gradient must not be protected")

        // Sharp dark text block on off-white card background next to a mid-gray photo strip.
        val mixed = IntArray(w * h) { 0xFFFAFAFA.toInt() }
        for (y in 8 until 24) for (x in 8 until 32) mixed[y * w + x] = 0xFF101010.toInt()
        val mixedMask = TextGraphicsMask.detect(mixed, w, h)
        assertTrue(mixedMask.protectedPixels > 200, "sharp dark block & white background should be protected")
        assertEquals(1, mixedMask.mask[16 * w + 16].toInt())

        for (mode in listOf(DitherMode.FLOYD_STEINBERG, DitherMode.BLUE_NOISE)) {
            val opts = QuantizeOptions(palette = PaletteProfile.SPECTRA6_VIVID, colorMatch = ColorMatch.LAB, protectTextAndGraphics = true)
            val out = Quantizer.quantize(mixed, w, h, mode, SixColorPalette.ALL, opts)
            for (y in 9 until 23) for (x in 9 until 31) {
                assertEquals(SixColorPalette.BLACK, out[y * w + x], "$mode should keep protected block pure black")
            }
        }
    }

    @Test
    fun `auto recommender classifies diverse image styles cleanly`() {
        val w = 80
        val h = 80
        // 1. Monochrome photo
        val mono = IntArray(w * h) { i ->
            val v = ((i % w) * 3 + (i / w)) % 256
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        val monoRec = AutoRecommender.recommend(mono, w, h)
        assertEquals(ImageKind.MONOCHROME, monoRec.kind)
        assertEquals(ImageFilter.MONO, monoRec.filter)

        // 2. Vivid flat illustration (large saturated color blocks)
        val flatIllust = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 40 && y < 40 -> 0xFFE53935.toInt()
                x >= 40 && y < 40 -> 0xFF1E88E5.toInt()
                x < 40 -> 0xFFFDD835.toInt()
                else -> 0xFF43A047.toInt()
            }
        }
        val illustRec = AutoRecommender.recommend(flatIllust, w, h)
        assertEquals(ImageKind.FLAT_ILLUSTRATION, illustRec.kind)
        assertEquals(ColorMatch.CHROMA, illustRec.colorMatch)

        // 3. Low-contrast hazy color photo
        val hazy = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = 110 + (x * 40 / w) + ((x * 7 + y * 11) % 12)
            val g = 100 + (y * 35 / h) + ((x * 5 + y * 3) % 10)
            val b = 95 + ((x + y) * 20 / w)
            0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        val hazyRec = AutoRecommender.recommend(hazy, w, h)
        assertEquals(ImageKind.LOW_CONTRAST_PHOTO, hazyRec.kind)
        assertTrue(hazyRec.drc >= 0.8f)

        // 4. High-contrast color photo (deep shadows + bright highlights + continuous midtones)
        val highContrast = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = when {
                y < 25 -> 10 + (x * 20 / w)
                y > 55 -> 225 + (x * 28 / w)
                else -> 40 + (x * 180 / w)
            }
            val g = when {
                y < 25 -> 15 + ((x * 3 + y * 5) % 15)
                y > 55 -> 215 + ((x * 5 + y * 3) % 30)
                else -> 60 + ((y - 25) * 140 / 30)
            }
            val b = ((r * 3 + g) / 5).coerceIn(0, 255)
            0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        val hcRec = AutoRecommender.recommend(highContrast, w, h)
        assertEquals(ImageKind.HIGH_CONTRAST_PHOTO, hcRec.kind)
        assertEquals(DitherMode.BLUE_NOISE, hcRec.dither)

        // 5. Text / UI screen (mostly flat white background with sharp dark text rows and small colored accent)
        val uiScreen = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (row in listOf(12, 24, 36, 48, 60)) {
            for (y in row until row + 3) for (x in 8 until 72) uiScreen[y * w + x] = 0xFF1A1A1A.toInt()
        }
        for (y in 4 until 8) for (x in 8 until 28) uiScreen[y * w + x] = 0xFF2962FF.toInt()
        val uiRec = AutoRecommender.recommend(uiScreen, w, h)
        assertEquals(ImageKind.TEXT_OR_UI, uiRec.kind)
        assertEquals(PaletteProfile.PURE, uiRec.palette)
    }
}
