package app.inkcard.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HtmlShellTest {
    private val head = HtmlShell.headFor(528)

    @Test
    fun `fragment gets a full document`() {
        assertEquals(
            "<!DOCTYPE html><html lang=\"zh-Hans\"><head>$head</head><body><p>hi</p></body></html>",
            HtmlShell.wrap("<p>hi</p>", 528, 792, "zh-Hans"),
        )
    }

    @Test
    fun `document keeps its lang and gets the shell head first`() {
        val out = HtmlShell.wrap("<!DOCTYPE html><HTML lang=\"ja\"><Head><title>t</title></head><body></body></html>", 528, 792, "en")
        assertEquals("<!DOCTYPE html><HTML lang=\"ja\"><Head>$head<title>t</title></head><body></body></html>", out)
    }

    @Test
    fun `document without head or lang`() {
        val out = HtmlShell.wrap("<html class=\"x\"><body>b</body></html>", 300, 400, "zh-Hant")
        assertEquals("<html class=\"x\" lang=\"zh-Hant\"><head>${HtmlShell.headFor(300)}</head><body>b</body></html>", out)
    }

    @Test
    fun `doctype only and lang is sanitized`() {
        val out = HtmlShell.wrap("<!doctype html><body>b</body>", 300, 400, "en\"><script>")
        assertTrue(out.startsWith("<!doctype html><html lang=\"enscript\"><head>"), out)
        assertTrue(out.endsWith("<body>b</body></html>"), out)
    }
}

class CropSpecTest {
    @Test
    fun `center crop of a wide image`() {
        val c = CropSpec.center(4000, 3000, 528, 792)
        assertEquals(0f, c.top)
        assertEquals(1f, c.bottom)
        // 3000 * (528/792) = 2000 px wide out of 4000.
        assertEquals(0.25f, c.left, 1e-4f)
        assertEquals(0.75f, c.right, 1e-4f)
    }

    @Test
    fun `center crop of a tall image and rotation swaps axes`() {
        val tall = CropSpec.center(1000, 3000, 300, 400)
        assertEquals(0f, tall.left)
        // 1000 / 0.75 = 1333.3 px tall out of 3000.
        assertEquals((1 - 1333.333f / 3000) / 2, tall.top, 1e-4f)
        val rotated = CropSpec.center(3000, 1000, 300, 400, rotation = 90)
        assertEquals(tall.copy(rotation = 90), rotated)
        assertEquals(270, CropSpec(rotation = -90).normalizedRotation)
    }

    @Test
    fun `invalid crops are rejected`() {
        assertThrows<IllegalArgumentException> { CropSpec(rotation = 45) }
        assertThrows<IllegalArgumentException> { CropSpec(left = 0.5f, right = 0.5f) }
    }
}
