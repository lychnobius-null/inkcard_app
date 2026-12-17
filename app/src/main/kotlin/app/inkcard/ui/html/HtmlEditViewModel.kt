package app.inkcard.ui.html

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.HistoryRepository
import app.inkcard.describe
import app.inkcard.protocol.Adjustments
import app.inkcard.protocol.DitherMode
import app.inkcard.render.ImagePipeline
import app.inkcard.task.TaskManager
import app.inkcard.task.TaskRunner
import app.inkcard.task.TaskSpec
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HtmlEditUi(
    val loading: Boolean = true,
    val html: String = "",
    val width: Int = 0,
    val height: Int = 0,
    /** Six-color render of [html]; null until the first render finishes. */
    val preview: Bitmap? = null,
    val overflowPx: Int = 0,
    val rendering: Boolean = false,
    /** [html] changed since the last render. */
    val stale: Boolean = false,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

/** Edits the HTML of an AI layout and re-renders it locally (design §3.5, no model call). */
@HiltViewModel(assistedFactory = HtmlEditViewModel.Factory::class)
class HtmlEditViewModel @AssistedInject constructor(
    @Assisted private val historyId: Long,
    @ApplicationContext private val context: Context,
    private val history: HistoryRepository,
    private val runner: TaskRunner,
    private val tasks: TaskManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(historyId: Long): HtmlEditViewModel }

    private val _ui = MutableStateFlow(HtmlEditUi())
    val ui: StateFlow<HtmlEditUi> = _ui.asStateFlow()

    private val _saved = Channel<Long>(Channel.BUFFERED)
    val saved = _saved.receiveAsFlow()

    init {
        viewModelScope.launch {
            report {
                val item = history.get(historyId) ?: error("history $historyId not found")
                val html = withContext(Dispatchers.IO) { history.htmlFile(historyId).readText() }
                _ui.update { it.copy(loading = false, html = html, width = item.cardW, height = item.cardH) }
                render()
            }
            _ui.update { it.copy(loading = false) }
        }
    }

    fun setHtml(s: String) = _ui.update { it.copy(html = s, stale = true, dirty = true) }

    fun rerender() {
        if (_ui.value.rendering) return
        viewModelScope.launch { report { render() } }
    }

    private var rawRendered: Bitmap? = null

    private suspend fun render(): Pair<Bitmap, Bitmap> {
        val s = _ui.value
        _ui.update { it.copy(rendering = true, error = null) }
        try {
            val r = runner.render(s.html, s.width, s.height)
            val preview = withContext(Dispatchers.Default) {
                ImagePipeline.process(r.bitmap, Adjustments(), DitherMode.NONE).preview
            }
            rawRendered = r.bitmap
            _ui.update { it.copy(preview = preview, overflowPx = r.overflowPx, stale = it.html != s.html) }
            return preview to r.bitmap
        } finally {
            _ui.update { it.copy(rendering = false) }
        }
    }

    fun save(upload: Boolean) {
        if (_ui.value.saving) return
        _ui.update { it.copy(saving = true) }
        viewModelScope.launch {
            report {
                val s = _ui.value
                val (preview, raw) = if (s.stale || s.preview == null || rawRendered == null) {
                    render()
                } else {
                    s.preview to rawRendered!!
                }
                val (png, thumb) = withContext(Dispatchers.Default) {
                    ImagePipeline.png(preview) to ImagePipeline.webp(
                        raw,
                        quality = app.inkcard.history.HistoryThumbnails.THUMB_QUALITY,
                    )
                }
                history.replaceResult(historyId, png, html = s.html, thumbnailWebp = thumb)
                if (upload) tasks.enqueue(TaskSpec.Upload(historyId)).await()
                _ui.update { it.copy(dirty = false) }
                _saved.send(historyId)
            }
            _ui.update { it.copy(saving = false) }
        }
    }

    private suspend fun report(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(error = context.describe(e)) }
        }
    }
}
