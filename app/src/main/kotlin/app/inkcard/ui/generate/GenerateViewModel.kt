package app.inkcard.ui.generate

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.SettingsRepository
import app.inkcard.data.TaskStatus
import app.inkcard.data.TemplateKind
import app.inkcard.describe
import app.inkcard.render.ImagePipeline
import app.inkcard.task.TaskManager
import app.inkcard.task.TaskSpec
import app.inkcard.template.Template
import app.inkcard.template.TemplateRepository
import app.inkcard.ui.GenerateKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EndpointOption(
    val id: String,
    val name: String,
    val model: String,
    val supportsImageInput: Boolean = false,
)

data class GenerateForm(
    val input: String = "",
    val templateRef: String? = null,
    val profileId: String? = null,
    val upload: Boolean = false,
    /** Cached JPEG path of the optional reference image (max 1) for AI layout. */
    val imagePath: String? = null,
    val attachingImage: Boolean = false,
    /** Id of the task started from this screen while it is queued or running. */
    val taskId: Long? = null,
    val error: String? = null,
)

sealed interface GenerateEvent {
    data class Done(val historyId: Long) : GenerateEvent
}

/** AI image (b3) and AI layout (b4) input (design §3.4/§3.5). Generation itself runs in [TaskManager]. */
@HiltViewModel(assistedFactory = GenerateViewModel.Factory::class)
class GenerateViewModel @AssistedInject constructor(
    @Assisted private val key: GenerateKey,
    @ApplicationContext private val context: Context,
    templates: TemplateRepository,
    private val settings: SettingsRepository,
    private val tasks: TaskManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(key: GenerateKey): GenerateViewModel }

    val kind = if (key.html) TemplateKind.HTML else TemplateKind.IMAGE

    val templates: StateFlow<List<Template>> =
        templates.observe(kind).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val profiles: StateFlow<List<EndpointOption>> = settings.settings.map { s ->
        if (key.html) {
            s.chatProfiles.filter { it.settings.isConfigured }.map {
                EndpointOption(it.id, it.name, it.settings.model, it.settings.supportsImageInput)
            }
        } else {
            s.imageProfiles.filter { it.settings.isConfigured }.map {
                EndpointOption(it.id, it.name, it.settings.model)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _form = MutableStateFlow(GenerateForm(input = key.input.orEmpty()))
    val form: StateFlow<GenerateForm> = _form.asStateFlow()

    private val _events = Channel<GenerateEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** Auto-selects the image-summary HTML template at most once per screen visit when a reference image is attached. */
    private var autoSelectedImageSummary = false

    init {
        viewModelScope.launch {
            val s = settings.current()
            val defaultProfileId = if (key.html) s.activeChatProfile?.id else s.activeImageProfile?.id
            _form.update { it.copy(upload = s.autoUpload, profileId = defaultProfileId) }
        }
    }

    fun setInput(s: String) = _form.update { it.copy(input = s, error = null) }
    fun setTemplate(ref: String) = _form.update { it.copy(templateRef = ref) }
    fun setProfile(id: String) = _form.update { it.copy(profileId = id, error = null) }
    fun setUpload(b: Boolean) = _form.update { it.copy(upload = b) }

    /** Decodes and caches a single JPEG reference image in app cache so background tasks can read it safely. */
    fun attachImage(uri: Uri) {
        if (!key.html || _form.value.taskId != null) return
        val previous = _form.value.imagePath
        _form.update { it.copy(attachingImage = true, error = null) }
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
                    val cutoff = System.currentTimeMillis() - STALE_MS
                    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
                    val bmp = ImagePipeline.decode(context.contentResolver, uri, maxEdge = MAX_CHAT_IMAGE_EDGE)
                    val bytes = try {
                        ImagePipeline.jpeg(bmp, quality = CHAT_IMAGE_QUALITY)
                    } finally {
                        bmp.recycle()
                    }
                    val out = File(dir, "img-${UUID.randomUUID()}.jpg")
                    out.writeBytes(bytes)
                    previous?.let { runCatching { File(it).delete() } }
                    out.absolutePath
                }
                val shouldAutoSelect = !autoSelectedImageSummary
                if (shouldAutoSelect) autoSelectedImageSummary = true
                _form.update {
                    it.copy(
                        imagePath = path,
                        templateRef = if (shouldAutoSelect) TemplateRepository.REF_HTML_IMAGE_SUMMARY else it.templateRef,
                        attachingImage = false,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _form.update { it.copy(attachingImage = false, error = context.describe(e)) }
            }
        }
    }

    fun clearImage() {
        val old = _form.value.imagePath
        _form.update { it.copy(imagePath = null, error = null) }
        if (old != null && _form.value.taskId == null) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { File(old).delete() } }
        }
    }

    fun generate() {
        val f = _form.value
        if (f.taskId != null || f.attachingImage) return
        val selectedProfile = f.profileId?.let { id -> profiles.value.firstOrNull { it.id == id } }
            ?: profiles.value.firstOrNull()
            ?: return
        val effectiveImage = f.imagePath?.takeIf { key.html && selectedProfile.supportsImageInput }
        if (f.input.isBlank() && effectiveImage == null) return
        val ref = f.templateRef ?: templates.value.firstOrNull()?.ref
        val spec = if (key.html) {
            TaskSpec.GenerateHtml(f.input.trim(), ref, f.upload, selectedProfile.id, effectiveImage)
        } else {
            TaskSpec.GenerateImage(f.input.trim(), ref, f.upload, selectedProfile.id)
        }
        _form.update { it.copy(taskId = SUBMITTING, error = null) }
        viewModelScope.launch {
            val id = tasks.enqueue(spec).await()
            _form.update { it.copy(taskId = id, error = null) }
            val done = tasks.observe(id).filterNotNull().first { it.status.isFinal }
            _form.update { it.copy(taskId = null, error = done.error.takeIf { done.status == TaskStatus.FAILED }) }
            val historyId = done.historyId
            if (done.status == TaskStatus.SUCCEEDED && historyId != null) _events.send(GenerateEvent.Done(historyId))
        }
    }

    fun cancel() {
        _form.value.taskId?.takeIf { it != SUBMITTING }?.let(tasks::cancel)
    }

    private companion object {
        const val SUBMITTING = -1L
        const val CACHE_DIR = "chat_images"
        const val MAX_CHAT_IMAGE_EDGE = 1536
        const val CHAT_IMAGE_QUALITY = 85
        const val STALE_MS = 24L * 60 * 60 * 1000
    }
}
