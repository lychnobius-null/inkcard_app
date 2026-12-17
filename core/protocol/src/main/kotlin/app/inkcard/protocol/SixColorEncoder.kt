package app.inkcard.protocol

/**
 * Xiao six-color column-scan encoder (MemoInk `bitmapToBytesForXiaoSixColorColumnScan`).
 *
 * Input pixels are ARGB ints in row-major order (the layout of `Bitmap.getPixels`). Alpha is ignored;
 * callers composite transparency onto white before encoding.
 */
object SixColorEncoder {
    val SUPPORTED_SIZES: Set<Pair<Int, Int>> = setOf(528 to 792, 300 to 400)

    fun encodedSize(width: Int, height: Int): Int = width * ((height + 1) / 2)

    /** Nearest-color quantization without dithering, then [encodeIndices]. */
    fun encode(argb: IntArray, width: Int, height: Int, rotate180: Boolean = false): ByteArray =
        encodeIndices(Quantizer.quantize(argb, width, height, DitherMode.NONE), width, height, rotate180)

    /** Encodes palette indices (0..5, row-major) into the device byte stream. */
    fun encodeIndices(indices: IntArray, width: Int, height: Int, rotate180: Boolean = false): ByteArray {
        require((width to height) in SUPPORTED_SIZES) {
            "column-scan encoder supports $SUPPORTED_SIZES, got ${width}x$height"
        }
        require(indices.size >= width * height) { "need ${width * height} pixels, got ${indices.size}" }
        val map = SixColorPalette.colorMapFor(width, height)
        val out = ByteArray(encodedSize(width, height))
        var d = 0
        for (x in 0 until width) {
            val sx = if (rotate180) width - 1 - x else x
            var y = 0
            while (y < height) {
                val syTop = if (rotate180) height - 1 - y else y
                val top = map[indices[syTop * width + sx]]
                val bottom = if (y + 1 < height) {
                    val syBottom = if (rotate180) height - 1 - (y + 1) else y + 1
                    map[indices[syBottom * width + sx]]
                } else 0
                out[d++] = ((top and 0x0F) shl 4 or (bottom and 0x0F)).toByte()
                y += 2
            }
        }
        return out
    }

    /** Inverse of [encodeIndices]; returns device color codes in row-major order. */
    fun decodeCodes(data: ByteArray, width: Int, height: Int): IntArray {
        val codes = IntArray(width * height)
        var d = 0
        for (x in 0 until width) {
            var y = 0
            while (y < height) {
                val b = data[d++].toInt() and 0xFF
                codes[y * width + x] = b shr 4
                if (y + 1 < height) codes[(y + 1) * width + x] = b and 0x0F
                y += 2
            }
        }
        return codes
    }

    /** Decodes device bytes back into the colors the screen should show (ARGB, opaque). */
    fun decodeToArgb(data: ByteArray, width: Int, height: Int): IntArray {
        val map = SixColorPalette.colorMapFor(width, height)
        val codeToRgb = IntArray(16) { 0xFF00FF }
        for (i in map.indices) codeToRgb[map[i]] = SixColorPalette.RGB[i]
        val codes = decodeCodes(data, width, height)
        return IntArray(codes.size) { 0xFF000000.toInt() or codeToRgb[codes[it]] }
    }
}

/** Splits encoded image data into `AC 02 seqHi seqLo <payload>` packets. */
object Packetizer {
    const val DEFAULT_PACKET_CONTENT_BYTES = 192
    const val HEADER_BYTES = 4

    fun packetCount(dataSize: Int, contentBytes: Int): Int = (dataSize + contentBytes - 1) / contentBytes

    fun build(data: ByteArray, contentBytes: Int = DEFAULT_PACKET_CONTENT_BYTES): List<ByteArray> {
        require(contentBytes > 0) { "contentBytes must be positive" }
        val count = packetCount(data.size, contentBytes)
        require(count <= 0x10000) { "packet count $count exceeds 16-bit sequence" }
        return List(count) { seq ->
            val start = seq * contentBytes
            val end = minOf(start + contentBytes, data.size)
            ByteArray(HEADER_BYTES + end - start).also {
                it[0] = 0xAC.toByte()
                it[1] = 0x02
                it[2] = (seq shr 8).toByte()
                it[3] = seq.toByte()
                data.copyInto(it, HEADER_BYTES, start, end)
            }
        }
    }
}
