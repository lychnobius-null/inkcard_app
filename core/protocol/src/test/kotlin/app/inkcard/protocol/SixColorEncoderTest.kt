package app.inkcard.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.File
import java.util.zip.GZIPInputStream

/** Byte-for-byte cross-check against inkcard_sixcolor.py (vectors from tools/gen_test_vectors.py). */
class SixColorEncoderTest {

    private val dir = File(System.getProperty("vectors.dir"))

    private fun gz(name: String): ByteArray = GZIPInputStream(File(dir, name).inputStream()).use { it.readBytes() }

    private fun rgbToArgb(rgb: ByteArray): IntArray = IntArray(rgb.size / 3) {
        val o = it * 3
        0xFF000000.toInt() or ((rgb[o].toInt() and 0xFF) shl 16) or
            ((rgb[o + 1].toInt() and 0xFF) shl 8) or (rgb[o + 2].toInt() and 0xFF)
    }

    @ParameterizedTest
    @CsvSource("528,792", "300,400")
    fun `encoder matches python reference`(w: Int, h: Int) {
        val argb = rgbToArgb(gz("${w}x$h.rgb.gz"))
        val expected = gz("${w}x$h.bin.gz")
        val actual = SixColorEncoder.encode(argb, w, h)
        assertEquals(SixColorEncoder.encodedSize(w, h), actual.size)
        assertArrayEquals(expected, actual)
    }

    @ParameterizedTest
    @CsvSource("528,792", "300,400")
    fun `packets match python reference`(w: Int, h: Int) {
        val data = gz("${w}x$h.bin.gz")
        File(dir, "${w}x$h.packets.txt").readLines().filter { it.isNotBlank() }.forEach { line ->
            val (size, count, first, last) = line.split(" ")
            val packets = Packetizer.build(data, size.toInt())
            assertEquals(count.toInt(), packets.size)
            assertEquals(first, packets.first().toHex())
            assertEquals(last, packets.last().toHex())
            assertArrayEquals(data, packets.flatMap { it.drop(4) }.toByteArray())
        }
    }

    @Test
    fun `decode is inverse of encode`() {
        val argb = rgbToArgb(gz("300x400.rgb.gz"))
        val data = SixColorEncoder.encode(argb, 300, 400)
        val again = SixColorEncoder.encode(SixColorEncoder.decodeToArgb(data, 300, 400), 300, 400)
        assertArrayEquals(data, again)
    }

    @Test
    fun `rotate180 flips pixel order and is its own inverse`() {
        val w = 300
        val h = 400
        val indices = IntArray(w * h) { SixColorPalette.WHITE }
        indices[0] = SixColorPalette.RED // top-left
        indices[w - 1] = SixColorPalette.BLUE // top-right
        val rotated = SixColorEncoder.encodeIndices(indices, w, h, rotate180 = true)
        val decoded = SixColorEncoder.decodeToArgb(rotated, w, h)
        assertEquals(0xFF000000.toInt() or SixColorPalette.RGB[SixColorPalette.RED], decoded[(h - 1) * w + (w - 1)])
        assertEquals(0xFF000000.toInt() or SixColorPalette.RGB[SixColorPalette.BLUE], decoded[(h - 1) * w])
        val back = SixColorEncoder.encode(decoded, w, h, rotate180 = true)
        assertArrayEquals(SixColorEncoder.encodeIndices(indices, w, h, rotate180 = false), back)
    }

    @Test
    fun `blue and green device codes differ per resolution`() {
        val blue = IntArray(528 * 792) { 0xFF0000FF.toInt() }
        val green = IntArray(300 * 400) { 0xFF00FF00.toInt() }
        assertTrue(SixColorEncoder.encode(blue, 528, 792).all { it == 0x55.toByte() })
        assertTrue(SixColorEncoder.encode(green, 300, 400).all { it == 0x66.toByte() })
        val green528 = IntArray(528 * 792) { 0xFF00FF00.toInt() }
        assertTrue(SixColorEncoder.encode(green528, 528, 792).all { it == 0x44.toByte() })
    }

    @Test
    fun `tie keeps lower palette index`() {
        assertEquals(SixColorPalette.RED, SixColorPalette.nearestIndex(128, 0, 128))
    }

    @Test
    fun `unsupported size is rejected`() {
        assertThrows<IllegalArgumentException> { SixColorEncoder.encode(IntArray(240 * 240), 240, 240) }
    }

    @Test
    fun `packet header carries big endian sequence`() {
        val packets = Packetizer.build(ByteArray(300 * 2), 2)
        assertEquals(300, packets.size)
        assertEquals("ac02012b", packets[299].copyOfRange(0, 4).toHex())
    }
}
