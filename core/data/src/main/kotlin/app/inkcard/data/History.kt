package app.inkcard.data

import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.AutoRecommendation
import app.inkcard.protocol.ColorMatch
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.ImageFilter
import app.inkcard.protocol.PaletteProfile
import app.inkcard.protocol.ProcessingPreset
import app.inkcard.protocol.QuantizeOptions
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Editor state saved with a history record so the original can be re-edited (design §3.7).
 * The crop rectangle is normalized (0..1) in the coordinates of the image after [rotation] and [flipH].
 */
@Serializable
data class EditParams(
    val rotation: Int = 0,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 1f,
    val sharpen: Float = 0f,
    val dither: DitherMode = DitherMode.FLOYD_STEINBERG,
    val flipH: Boolean = false,
    val filter: ImageFilter = ImageFilter.NONE,
    val shadows: Float = 0f,
    val highlights: Float = 0f,
    val drc: Float = 0f,
    val palette: PaletteProfile = PaletteProfile.PURE,
    val colorMatch: ColorMatch = ColorMatch.RGB,
    val serpentine: Boolean = true,
    /** Advanced option (off by default): protect flat text/graphics regions from dithering. */
    val protectTextAndGraphics: Boolean = false,
) {
    val adjustments: Adjustments
        get() = Adjustments(brightness, contrast, saturation, sharpen, filter, shadows, highlights, drc)

    val quantizeOptions: QuantizeOptions
        get() = QuantizeOptions(palette, colorMatch, serpentine, gamutAware = true, protectTextAndGraphics = protectTextAndGraphics)

    fun withPreset(p: ProcessingPreset): EditParams = copy(
        brightness = p.brightness,
        contrast = p.contrast,
        saturation = p.saturation,
        sharpen = p.sharpen,
        dither = p.dither,
        filter = p.filter,
        shadows = p.shadows,
        highlights = p.highlights,
        drc = p.drc,
        palette = p.palette,
        colorMatch = p.colorMatch,
        serpentine = true,
    )

    fun withRecommendation(r: AutoRecommendation): EditParams = copy(
        brightness = r.brightness,
        contrast = r.contrast,
        saturation = r.saturation,
        sharpen = r.sharpen,
        dither = r.dither,
        filter = r.filter,
        shadows = r.shadows,
        highlights = r.highlights,
        drc = r.drc,
        palette = r.palette,
        colorMatch = r.colorMatch,
        serpentine = r.serpentine,
    )

    fun matchingPreset(): ProcessingPreset? = ProcessingPreset.entries.firstOrNull { p ->
        palette == p.palette &&
            colorMatch == p.colorMatch &&
            dither == p.dither &&
            filter == p.filter &&
            brightness == p.brightness &&
            contrast == p.contrast &&
            saturation == p.saturation &&
            shadows == p.shadows &&
            highlights == p.highlights &&
            drc == p.drc &&
            sharpen == p.sharpen
    }

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun fromJson(s: String?): EditParams? =
            s?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** `filesDir/history/<id>/` layout (design §3.9). Encoded card bytes are not stored. */
class HistoryFiles(private val root: File) {

    fun dir(id: Long) = File(root, id.toString())
    fun original(id: Long) = File(dir(id), "original.webp")
    fun thumbnail(id: Long) = File(dir(id), "thumb.webp")
    fun processed(id: Long) = File(dir(id), "processed.png")
    fun html(id: Long) = File(dir(id), "source.html")

    /** Writes through a temp file and renames, so a crash never leaves a half-written image. */
    fun write(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("rename failed: $target")
        }
    }

    fun sizeOf(id: Long): Long = dir(id).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(id: Long) {
        dir(id).deleteRecursively()
    }

    /**
     * Directories whose id is not in [known], e.g. left behind by a crash between insert and delete.
     * Directories touched after [olderThan] are skipped: they may belong to a record being created right now.
     */
    fun orphans(known: Set<Long>, olderThan: Long): List<Long> =
        root.listFiles()
            ?.filter { it.lastModified() < olderThan }
            ?.mapNotNull { it.name.toLongOrNull() }
            ?.filter { it !in known }
            ?: emptyList()
}

/** Chooses which history records to delete to get under the limits (design §3.9). */
object PrunePolicy {
    /** Oldest unpinned first, until both the count and the byte total are within limits. Pinned items are kept. */
    fun select(items: List<HistorySizeRow>, maxItems: Int, maxBytes: Long): List<Long> {
        var count = items.size
        var bytes = items.sumOf { it.sizeBytes }
        if (count <= maxItems && bytes <= maxBytes) return emptyList()
        val out = mutableListOf<Long>()
        for (item in items.filterNot { it.pinned }.sortedWith(compareBy({ it.createdAt }, { it.id }))) {
            if (count <= maxItems && bytes <= maxBytes) break
            out += item.id
            count--
            bytes -= item.sizeBytes
        }
        return out
    }
}

/** History rows plus their files. File I/O runs on [Dispatchers.IO]. */
class HistoryRepository(
    private val dao: HistoryDao,
    private val files: HistoryFiles,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observe(source: HistorySource? = null): Flow<List<HistoryEntity>> = dao.observe(source)
    fun observeOne(id: Long): Flow<HistoryEntity?> = dao.observeOne(id)
    suspend fun get(id: Long) = dao.get(id)

    fun processedFile(id: Long) = files.processed(id)
    fun originalFile(id: Long) = files.original(id)
    fun thumbnailFile(id: Long) = files.thumbnail(id)
    fun htmlFile(id: Long) = files.html(id)

    /**
     * Inserts a record and writes its files. [processedPng] is required; [originalWebp] is absent for HTML renders,
     * [thumbnailWebp] stores the cropped original preview for Home/History tiles, and [html] is only for HTML renders.
     * On a file error the row is removed again.
     */
    suspend fun create(
        item: HistoryEntity,
        processedPng: ByteArray,
        originalWebp: ByteArray? = null,
        html: String? = null,
        thumbnailWebp: ByteArray? = null,
    ): Long = withContext(Dispatchers.IO) {
        val id = dao.insert(item.copy(id = 0, createdAt = item.createdAt.takeIf { it > 0 } ?: clock()))
        try {
            files.write(files.processed(id), processedPng)
            originalWebp?.let { files.write(files.original(id), it) }
            thumbnailWebp?.let { files.write(files.thumbnail(id), it) }
            html?.let { files.write(files.html(id), it.encodeToByteArray()) }
            dao.setSize(id, files.sizeOf(id))
        } catch (e: IOException) {
            files.delete(id)
            dao.delete(listOf(id))
            throw e
        }
        id
    }

    /** Replaces the processed image (and optionally HTML/params/thumbnail) after a re-edit or re-render. */
    suspend fun replaceResult(
        id: Long,
        processedPng: ByteArray,
        html: String? = null,
        editParams: EditParams? = null,
        thumbnailWebp: ByteArray? = null,
    ) =
        withContext(Dispatchers.IO) {
            files.write(files.processed(id), processedPng)
            thumbnailWebp?.let { files.write(files.thumbnail(id), it) }
            html?.let { files.write(files.html(id), it.encodeToByteArray()) }
            dao.get(id)?.let { old ->
                dao.update(
                    old.copy(
                        editParams = editParams?.toJson() ?: old.editParams,
                        uploadState = UploadState.NONE,
                        sizeBytes = files.sizeOf(id),
                    ),
                )
            }
        }

    /** Writes a lazily generated thumbnail for an existing record and updates its tracked disk size. */
    suspend fun saveThumbnail(id: Long, thumbnailWebp: ByteArray) = withContext(Dispatchers.IO) {
        if (!files.dir(id).exists()) return@withContext
        files.write(files.thumbnail(id), thumbnailWebp)
        dao.setSize(id, files.sizeOf(id))
    }

    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun markUploading(id: Long) = dao.setUploadState(id, UploadState.UPLOADING)
    suspend fun markFailed(id: Long) = dao.setUploadState(id, UploadState.FAILED)
    suspend fun markUploaded(id: Long, cardId: Long) = dao.setUploaded(id, UploadState.UPLOADED, clock(), cardId)

    suspend fun delete(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        dao.delete(ids)
        ids.forEach(files::delete)
    }

    suspend fun clear() = delete(dao.allIds())

    /** Applies the storage limit and removes orphan directories. Returns the number of records deleted. */
    suspend fun prune(maxItems: Int, maxBytes: Long): Int = withContext(Dispatchers.IO) {
        val rows = dao.sizes()
        files.orphans(rows.mapTo(HashSet()) { it.id }, olderThan = clock() - 10 * 60_000).forEach(files::delete)
        val victims = PrunePolicy.select(rows, maxItems, maxBytes)
        delete(victims)
        victims.size
    }
}
