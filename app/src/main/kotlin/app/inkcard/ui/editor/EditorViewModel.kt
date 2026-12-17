package app.inkcard.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.card.CardManager
import app.inkcard.data.EditParams
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistoryRepository
import app.inkcard.data.HistorySource
import app.inkcard.data.SettingsRepository
import app.inkcard.describe
import app.inkcard.protocol.ColorMatch
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.ImageFilter
import app.inkcard.protocol.ImageKind
import app.inkcard.protocol.PaletteProfile
import app.inkcard.protocol.ProcessingPreset
import app.inkcard.render.CropSpec
import app.inkcard.render.ImagePipeline
import app.inkcard.render.Processed
import app.inkcard.task.TaskManager
import app.inkcard.task.TaskSpec
import app.inkcard.ui.EditorKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorUi(
    val loading: Boolean = true,
    val error: String? = null,
    val source: Bitmap? = null,
    val geometry: CropGeometry? = null,
    val colorTypeCode: Int = 0,
    val crop: CropState = CropState(),
    val params: EditParams = EditParams(),
    /** Calibrated display simulation for the current crop and params. */
    val preview: Bitmap? = null,
    /** Pure device sRGB six-color bitmap matching what gets encoded and stored. */
    val devicePreview: Bitmap? = null,
    /** Detected image category when auto-recommendation was applied. */
    val autoKind: ImageKind? = null,
    /** True while the current processing parameters come directly from auto-recommendation. */
    val autoApplied: Boolean = false,
    val processing: Boolean = false,
    val dirty: Boolean = false,
    val saving: Boolean = false,
)

sealed interface EditorEvent {
    data class Saved(val historyId: Long, val uploading: Boolean) : EditorEvent
    data class Error(val message: String) : EditorEvent
}

/** Crop, adjust and preview (design §3.7). The six-color preview is recomputed with collectLatest. */
@HiltViewModel(assistedFactory = EditorViewModel.Factory::class)
class EditorViewModel @AssistedInject constructor(
    @Assisted private val key: EditorKey,
    @ApplicationContext private val context: Context,
    private val history: HistoryRepository,
    private val cards: CardManager,
    private val settings: SettingsRepository,
    private val tasks: TaskManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(key: EditorKey): EditorViewModel }

    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            _ui.filter { it.source != null }
                .map { Triple(it.crop, it.params, it.geometry) }
                .distinctUntilChanged()
                .collectLatest { (crop, params, g) ->
                    delay(PREVIEW_DEBOUNCE_MS)
                    val src = _ui.value.source ?: return@collectLatest
                    _ui.update { it.copy(processing = true) }
                    val rendered = withContext(Dispatchers.Default) { render(src, crop.spec(g!!), params, g) }
                    _ui.update {
                        it.copy(
                            preview = rendered.simulatedPreview,
                            devicePreview = rendered.preview,
                            processing = false,
                        )
                    }
                }
        }
    }

    private suspend fun load() {
        try {
            val existing = key.historyId?.let { history.get(it) }
            val target = cards.target()
            val w = existing?.cardW ?: target.width
            val h = existing?.cardH ?: target.height
            val src = withContext(Dispatchers.IO) {
                when {
                    existing != null -> ImagePipeline.decode(history.originalFile(existing.id))
                    key.uri != null -> ImagePipeline.decode(context.contentResolver, Uri.parse(key.uri))
                    else -> error("nothing to edit")
                }
            }
            val g = CropGeometry(src.width, src.height, w, h)
            val saved = EditParams.fromJson(existing?.editParams)
            val defaults = settings.current()
            val crop = saved?.let {
                CropState.from(CropSpec(it.rotation, it.cropLeft, it.cropTop, it.cropRight, it.cropBottom, it.flipH), g)
            } ?: CropState()
            var detectedKind: ImageKind? = null
            val params = if (saved != null) {
                saved
            } else if (defaults.autoOptimize) {
                val rec = withContext(Dispatchers.Default) {
                    val scaled = ImagePipeline.cropAndScale(src, crop.spec(g), g.targetW, g.targetH)
                    ImagePipeline.recommend(scaled)
                }
                detectedKind = rec.kind
                EditParams().withRecommendation(rec)
            } else {
                EditParams(
                    dither = defaults.defaultDither,
                    palette = defaults.defaultPalette,
                    colorMatch = defaults.defaultColorMatch,
                )
            }
            _ui.update {
                it.copy(
                    loading = false, source = src, geometry = g, crop = crop, params = params,
                    autoKind = detectedKind,
                    autoApplied = detectedKind != null,
                    colorTypeCode = existing?.colorTypeCode ?: target.colorTypeCode,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = context.describe(e)) }
        }
    }

    private fun render(src: Bitmap, spec: CropSpec, params: EditParams, g: CropGeometry): Processed {
        val scaled = ImagePipeline.cropAndScale(src, spec, g.targetW, g.targetH)
        return ImagePipeline.process(scaled, params.adjustments, params.dither, params.quantizeOptions)
    }

    fun setCrop(crop: CropState) = _ui.update { if (it.crop == crop) it else it.copy(crop = crop, dirty = true) }

    private fun editCrop(transform: CropState.(CropGeometry) -> CropState) = _ui.update { s ->
        val g = s.geometry ?: return@update s
        s.copy(crop = s.crop.transform(g), dirty = true)
    }

    fun rotate(clockwise: Boolean) = editCrop { rotated(clockwise, it) }

    fun flip(horizontal: Boolean) = editCrop { flipped(horizontal, it) }

    fun resetCrop() = editCrop { reset() }

    fun setParams(transform: (EditParams) -> EditParams) = _ui.update { s ->
        val next = transform(s.params)
        if (next == s.params) s else s.copy(params = next, autoApplied = false, dirty = true)
    }

    fun applyPreset(preset: ProcessingPreset) = setParams { it.withPreset(preset) }

    fun setDither(mode: DitherMode) = setParams { it.copy(dither = mode) }

    fun setFilter(filter: ImageFilter) = setParams { it.copy(filter = filter) }

    fun setPalette(palette: PaletteProfile) = setParams { it.copy(palette = palette) }

    fun setColorMatch(match: ColorMatch) = setParams { it.copy(colorMatch = match) }

    fun setSerpentine(enabled: Boolean) = setParams { it.copy(serpentine = enabled) }

    fun setProtectTextAndGraphics(enabled: Boolean) = setParams { it.copy(protectTextAndGraphics = enabled) }

    /** Re-runs heuristic analysis on the currently cropped region and applies recommended parameters. */
    fun autoOptimize() {
        val s = _ui.value
        val src = s.source ?: return
        val g = s.geometry ?: return
        viewModelScope.launch {
            val rec = withContext(Dispatchers.Default) {
                val scaled = ImagePipeline.cropAndScale(src, s.crop.spec(g), g.targetW, g.targetH)
                ImagePipeline.recommend(scaled)
            }
            _ui.update {
                it.copy(params = it.params.withRecommendation(rec), autoKind = rec.kind, autoApplied = true, dirty = true)
            }
        }
    }

    fun resetAdjustments() = setParams {
        it.copy(
            brightness = 0f,
            contrast = 0f,
            saturation = 1f,
            shadows = 0f,
            highlights = 0f,
            drc = 0f,
            sharpen = 0f,
        )
    }

    /** Saves to history (new item or replacing the result of [EditorKey.historyId]); optionally uploads. */
    fun save(upload: Boolean) {
        val s = _ui.value
        val src = s.source ?: return
        val g = s.geometry ?: return
        if (s.saving) return
        _ui.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val spec = s.crop.spec(g)
                val params = s.params.copy(
                    rotation = spec.rotation, flipH = spec.flipH, cropLeft = spec.left, cropTop = spec.top,
                    cropRight = spec.right, cropBottom = spec.bottom,
                )
                val id = withContext(Dispatchers.Default) {
                    val scaled = ImagePipeline.cropAndScale(src, spec, g.targetW, g.targetH)
                    val thumb = ImagePipeline.webp(scaled, quality = app.inkcard.history.HistoryThumbnails.THUMB_QUALITY)
                    // Always store pure device sRGB in processed.png so re-upload encodes exact hardware colors.
                    val processed = ImagePipeline.process(scaled, params.adjustments, params.dither, params.quantizeOptions)
                    scaled.recycle()
                    val png = ImagePipeline.png(processed.preview)
                    val existing = key.historyId
                    if (existing != null) {
                        history.replaceResult(existing, png, editParams = params, thumbnailWebp = thumb)
                        existing
                    } else {
                        history.create(
                            HistoryEntity(
                                source = if (key.shared) HistorySource.SHARE else HistorySource.PICK,
                                createdAt = 0,
                                cardW = g.targetW,
                                cardH = g.targetH,
                                colorTypeCode = s.colorTypeCode,
                                editParams = params.toJson(),
                            ),
                            processedPng = png,
                            originalWebp = ImagePipeline.webp(src),
                            thumbnailWebp = thumb,
                        )
                    }
                }
                if (upload) tasks.enqueue(TaskSpec.Upload(id)).await()
                _ui.update { it.copy(saving = false, dirty = false) }
                _events.send(EditorEvent.Saved(id, upload))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(saving = false) }
                _events.send(EditorEvent.Error(context.describe(e)))
            }
        }
    }

    private companion object {
        const val PREVIEW_DEBOUNCE_MS = 120L
    }
}
