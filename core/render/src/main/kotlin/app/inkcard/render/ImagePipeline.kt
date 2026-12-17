package app.inkcard.render

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.AutoRecommendation
import app.inkcard.protocol.AutoRecommender
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.ImageAdjust
import app.inkcard.protocol.PaletteProfile
import app.inkcard.protocol.QuantizeOptions
import app.inkcard.protocol.Quantizer
import app.inkcard.protocol.SixColorEncoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A card-sized image after quantization:
 * - [preview]: pure device sRGB palette colors, stored in `processed.png` so [ImagePipeline.fromProcessedPng]
 *   recovers exact hardware color codes on re-upload.
 * - [simulatedPreview]: calibrated display appearance for on-screen e-ink preview (same instance as [preview]
 *   when [PaletteProfile.PURE] is used).
 */
class Processed(
    val width: Int,
    val height: Int,
    val indices: IntArray,
    val preview: Bitmap,
    val simulatedPreview: Bitmap = preview,
) {
    fun encode(rotate180: Boolean = false): ByteArray = SixColorEncoder.encodeIndices(indices, width, height, rotate180)
}

/** The image pipeline of design §2.3: decode → crop/rotate → scale → adjust → quantize → encode. */
object ImagePipeline {
    const val MAX_SOURCE_EDGE = 2048

    /** Decodes with EXIF orientation applied, downsampled so the long edge is at most [maxEdge]. */
    fun decode(resolver: ContentResolver, uri: Uri, maxEdge: Int = MAX_SOURCE_EDGE): Bitmap =
        decode(ImageDecoder.createSource(resolver, uri), maxEdge)

    fun decode(file: File, maxEdge: Int = MAX_SOURCE_EDGE): Bitmap = decode(ImageDecoder.createSource(file), maxEdge)

    fun decode(bytes: ByteArray, maxEdge: Int = MAX_SOURCE_EDGE): Bitmap =
        decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), maxEdge)

    private fun decode(source: ImageDecoder.Source, maxEdge: Int): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val w = info.size.width
            val h = info.size.height
            val long = max(w, h)
            if (long > maxEdge) {
                val s = maxEdge.toDouble() / long
                decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
            }
        }

    /**
     * Rotates, crops by [crop] and scales to [width]×[height], composited on white (transparent areas become white,
     * as the encoder ignores alpha). Large reductions go through repeated halving to avoid aliasing.
     */
    fun cropAndScale(src: Bitmap, crop: CropSpec, width: Int, height: Int): Bitmap {
        val rot = crop.normalizedRotation
        val rw = if (rot % 180 == 0) src.width else src.height
        val rh = if (rot % 180 == 0) src.height else src.width
        val cw = (crop.right - crop.left) * rw
        val ch = (crop.bottom - crop.top) * rh

        var image = src
        var scaleDown = minOf(cw / width, ch / height)
        while (scaleDown > 2f) {
            val half = Bitmap.createScaledBitmap(image, max(1, image.width / 2), max(1, image.height / 2), true)
            if (image !== src) image.recycle()
            image = half
            scaleDown /= 2f
        }
        val k = image.width.toFloat() / src.width // source → current image scale

        val m = Matrix()
        // Rotate around the origin, then shift so the rotated image starts at (0, 0).
        m.postRotate(rot.toFloat())
        when (rot) {
            90 -> m.postTranslate(image.height.toFloat(), 0f)
            180 -> m.postTranslate(image.width.toFloat(), image.height.toFloat())
            270 -> m.postTranslate(0f, image.width.toFloat())
        }
        if (crop.flipH) {
            m.postScale(-1f, 1f)
            m.postTranslate((if (rot % 180 == 0) image.width else image.height).toFloat(), 0f)
        }
        m.postTranslate(-crop.left * rw * k, -crop.top * rh * k)
        m.postScale(width / (cw * k), height / (ch * k))

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(image, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (image !== src) image.recycle()
        return out
    }

    fun pixels(bitmap: Bitmap): IntArray {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return px
    }

    fun bitmapOf(argb: IntArray, width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)

    /** Classifies [cardSized] and suggests e-ink processing parameters. */
    fun recommend(cardSized: Bitmap): AutoRecommendation =
        AutoRecommender.recommend(pixels(cardSized), cardSized.width, cardSized.height)

    /** Post-processing and quantization (design §3.7). HTML renders use no adjustments and [DitherMode.NONE]. */
    fun process(
        cardSized: Bitmap,
        adjustments: Adjustments,
        dither: DitherMode,
        options: QuantizeOptions = QuantizeOptions(),
    ): Processed {
        val w = cardSized.width
        val h = cardSized.height
        val adjusted = ImageAdjust.apply(pixels(cardSized), w, h, adjustments, options.palette)
        val indices = Quantizer.quantize(adjusted, w, h, dither, adjustments.filter.colors, options)
        val devicePreview = bitmapOf(Quantizer.indicesToArgb(indices, PaletteProfile.PURE), w, h)
        val simPreview = if (options.palette.isCalibrated) {
            bitmapOf(Quantizer.indicesToArgb(indices, options.palette), w, h)
        } else {
            devicePreview
        }
        return Processed(w, h, indices, devicePreview, simPreview)
    }

    /** Re-encodes a stored `processed.png` (already in palette colors) for re-upload. */
    fun fromProcessedPng(bytes: ByteArray): Processed {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }) ?: throw IllegalArgumentException("not a decodable image")
        return process(bmp, Adjustments(), DitherMode.NONE)
    }

    fun png(bitmap: Bitmap): ByteArray = compress(bitmap, Bitmap.CompressFormat.PNG, 100)

    fun webp(bitmap: Bitmap, quality: Int = 90): ByteArray = compress(bitmap, Bitmap.CompressFormat.WEBP_LOSSY, quality)

    /** Encodes [bitmap] as JPEG, compositing transparent pixels onto white so alpha never turns black. */
    fun jpeg(bitmap: Bitmap, quality: Int = 85): ByteArray {
        if (!bitmap.hasAlpha()) return compress(bitmap, Bitmap.CompressFormat.JPEG, quality)
        val opaque = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(opaque)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, 0f, 0f, null)
            return compress(opaque, Bitmap.CompressFormat.JPEG, quality)
        } finally {
            opaque.recycle()
        }
    }

    private fun compress(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(format, quality, it) }.toByteArray()
}
