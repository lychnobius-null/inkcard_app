package app.inkcard.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.SixColorPalette
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs without any Activity, so the WebView is never attached to a window: this is the background case of risk R2.
 */
@RunWith(AndroidJUnit4::class)
class RenderInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val renderer = HtmlRenderer(context)

    private fun rgb(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y) and 0xFFFFFF

    companion object {
        @JvmStatic @BeforeClass fun slowDraw() = android.webkit.WebView.enableSlowWholeDocumentDraw()
    }

    @Test fun rendersOneCssPixelPerCardPixelWithoutWindow() = runBlocking {
        val body = """
            <div style="position:absolute;left:0;top:0;width:10px;height:792px;background:#000"></div>
            <div style="position:absolute;left:0;top:400px;width:528px;height:392px;background:#f00"></div>
            <div style="position:absolute;left:518px;top:0;width:10px;height:10px;background:#00f"></div>
        """.trimIndent()
        val result = renderer.render(HtmlShell.wrap(body, 528, 792, "en"), 528, 792)
        val b = result.bitmap
        assertEquals(528, b.width)
        assertEquals(792, b.height)
        assertEquals(0x000000, rgb(b, 5, 100))
        assertEquals(0xFFFFFF, rgb(b, 14, 100))
        assertEquals(0xFF0000, rgb(b, 100, 500))
        assertEquals(0xFFFFFF, rgb(b, 100, 396))
        assertEquals(0x0000FF, rgb(b, 522, 5))
        assertEquals(0, result.overflowPx)
    }

    @Test fun reportsOverflow() = runBlocking {
        val result = renderer.render(HtmlShell.wrap("<div style=\"height:1000px\">tall</div>", 300, 400, "en"), 300, 400)
        assertEquals(400, result.bitmap.height)
        assertTrue("contentHeight=${result.contentHeight}", result.overflowPx >= 590)
    }

    @Test fun cjkTextRendersSomething() = runBlocking {
        val html = "<p style=\"font-size:48px;color:#000;margin:20px\">日程 今日 予定</p>"
        val b = renderer.render(HtmlShell.wrap(html, 300, 400, "ja"), 300, 400).bitmap
        val dark = ImagePipeline.pixels(b).count { (it and 0xFF) < 128 }
        assertTrue("dark pixels: $dark", dark > 500)
    }

    @Test fun networkAndScriptsAreBlocked() = runBlocking {
        // If either the image or the script ran, the page would not stay white.
        val html = """
            <img src="https://example.com/x.png" style="width:300px;height:400px;background:#0f0" onerror="">
            <script>document.body.style.background='#f00'</script>
        """.trimIndent()
        val b = renderer.render(HtmlShell.wrap(html, 300, 400, "en"), 300, 400).bitmap
        assertTrue(ImagePipeline.pixels(b).none { (it and 0xFFFFFF) == 0xFF0000 })
    }

    @Test fun rotateCropAndScale() {
        // 200x100 source: left half red, right half blue. Rotated 90° clockwise, red ends up on top.
        val src = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        Canvas(src).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 100f, 100f, Paint().apply { color = Color.RED })
        }
        val out = ImagePipeline.cropAndScale(src, CropSpec(rotation = 90), 30, 40)
        assertEquals(0xFF0000, rgb(out, 15, 5))
        assertEquals(0x0000FF, rgb(out, 15, 35))

        val cropped = ImagePipeline.cropAndScale(src, CropSpec(left = 0.5f), 50, 50)
        assertEquals(0x0000FF, rgb(cropped, 25, 25))
    }

    @Test fun largeDownscaleAndTransparencyOnWhite() {
        val src = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888) // fully transparent
        val out = ImagePipeline.cropAndScale(src, CropSpec.center(4000, 3000, 300, 400), 300, 400)
        assertEquals(0xFFFFFF, rgb(out, 150, 200))
    }

    @Test fun processedPngRoundTripEncodesIdentically() {
        val w = 300
        val h = 400
        val argb = IntArray(w * h) { 0xFF000000.toInt() or SixColorPalette.RGB[(it / w + it % w) % 6] }
        val first = ImagePipeline.process(ImagePipeline.bitmapOf(argb, w, h), Adjustments(), DitherMode.FLOYD_STEINBERG)
        val again = ImagePipeline.fromProcessedPng(ImagePipeline.png(first.preview))
        assertArrayEquals(first.encode(), again.encode())
    }
}
