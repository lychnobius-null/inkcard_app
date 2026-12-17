package app.inkcard.history

import app.inkcard.data.EditParams
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistoryRepository
import app.inkcard.render.CropSpec
import app.inkcard.render.ImagePipeline
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Resolves the cropped-original thumbnail (`thumb.webp`) for Home and History tiles.
 * Existing records created before `thumb.webp` existed are backfilled once from `original.webp` + [EditParams].
 */
@Singleton
class HistoryThumbnails @Inject constructor(
    private val history: HistoryRepository,
) {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** Returns `thumb.webp` immediately if it already exists, or `processed.png` if no original exists to crop. */
    fun immediate(id: Long): File? {
        val thumb = history.thumbnailFile(id)
        if (thumb.exists()) return thumb
        return if (history.originalFile(id).exists()) null else history.processedFile(id)
    }

    /** Returns `thumb.webp` (generating it once for legacy records) or falls back to `processed.png`. */
    suspend fun resolve(item: HistoryEntity): File {
        val thumb = history.thumbnailFile(item.id)
        if (thumb.exists()) return thumb
        val original = history.originalFile(item.id)
        if (!original.exists()) return history.processedFile(item.id)

        val mutex = locks.computeIfAbsent(item.id) { Mutex() }
        return try {
            mutex.withLock {
                if (thumb.exists()) return@withLock thumb
                if (!original.exists()) return@withLock history.processedFile(item.id)
                val bytes = withContext(Dispatchers.Default) {
                    val src = ImagePipeline.decode(original)
                    val cropped = try {
                        val params = EditParams.fromJson(item.editParams)
                        val spec = if (params != null) {
                            CropSpec(
                                rotation = params.rotation,
                                left = params.cropLeft,
                                top = params.cropTop,
                                right = params.cropRight,
                                bottom = params.cropBottom,
                                flipH = params.flipH,
                            )
                        } else {
                            CropSpec.center(src.width, src.height, item.cardW, item.cardH)
                        }
                        ImagePipeline.cropAndScale(src, spec, item.cardW, item.cardH)
                    } finally {
                        src.recycle()
                    }
                    try {
                        ImagePipeline.webp(cropped, quality = THUMB_QUALITY)
                    } finally {
                        cropped.recycle()
                    }
                }
                history.saveThumbnail(item.id, bytes)
                if (thumb.exists()) thumb else history.processedFile(item.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            history.processedFile(item.id)
        } finally {
            locks.remove(item.id, mutex)
        }
    }

    companion object {
        const val THUMB_QUALITY = 85
    }
}
