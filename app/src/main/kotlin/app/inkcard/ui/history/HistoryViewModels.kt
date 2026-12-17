package app.inkcard.ui.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistoryRepository
import app.inkcard.data.HistorySource
import app.inkcard.describe
import app.inkcard.history.HistoryThumbnails
import app.inkcard.task.TaskManager
import app.inkcard.task.TaskSpec
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** History grid with a source filter and multi-select delete (design §3.9). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val history: HistoryRepository,
    private val thumbnails: HistoryThumbnails,
) : ViewModel() {

    private val _filter = MutableStateFlow<HistorySource?>(null)
    val filter: StateFlow<HistorySource?> = _filter.asStateFlow()

    /** Null until the first database emission, so the empty state does not flash. */
    val items: StateFlow<List<HistoryEntity>?> = _filter.flatMapLatest { history.observe(it) }
        .map<List<HistoryEntity>, List<HistoryEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _selected = MutableStateFlow<Set<Long>>(emptySet())
    val selected: StateFlow<Set<Long>> = _selected.asStateFlow()

    /** Session-only toggle: false = cropped original thumbnail (default on every launch), true = card processed image. */
    private val _showProcessed = MutableStateFlow(false)
    val showProcessed: StateFlow<Boolean> = _showProcessed.asStateFlow()

    fun setFilter(s: HistorySource?) = _filter.update { s }
    fun setShowProcessed(processed: Boolean) = _showProcessed.update { processed }
    fun toggle(id: Long) = _selected.update { if (id in it) it - id else it + id }
    fun clearSelection() = _selected.update { emptySet() }
    fun processedFile(id: Long): File = history.processedFile(id)
    fun immediateThumbnail(id: Long): File? = thumbnails.immediate(id)
    suspend fun resolveThumbnail(item: HistoryEntity): File = thumbnails.resolve(item)

    fun deleteSelected() {
        val ids = _selected.value.toList()
        _selected.value = emptySet()
        viewModelScope.launch { history.delete(ids) }
    }
}

sealed interface DetailEvent {
    data object Deleted : DetailEvent
    data class Message(val text: String) : DetailEvent
}

@HiltViewModel(assistedFactory = HistoryDetailViewModel.Factory::class)
class HistoryDetailViewModel @AssistedInject constructor(
    @Assisted val id: Long,
    @ApplicationContext private val context: Context,
    private val history: HistoryRepository,
    private val tasks: TaskManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(id: Long): HistoryDetailViewModel }

    val item: StateFlow<HistoryEntity?> =
        history.observeOne(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val processed: File get() = history.processedFile(id)

    fun upload() = launchReporting { tasks.enqueue(TaskSpec.Upload(id)).await() }

    fun setPinned(pinned: Boolean) = launchReporting { history.setPinned(id, pinned) }

    fun delete() = launchReporting {
        history.delete(listOf(id))
        _events.send(DetailEvent.Deleted)
    }

    /** Copies the processed PNG to the FileProvider export directory and returns it, named for the share sheet. */
    suspend fun exportFile(): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        history.processedFile(id).copyTo(File(dir, "inkcard-$id.png"), overwrite = true)
    }

    private fun launchReporting(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _events.send(DetailEvent.Message(context.describe(e)))
        }
    }
}
