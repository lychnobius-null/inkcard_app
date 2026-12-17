package app.inkcard.ui.templates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.TemplateKind
import app.inkcard.template.Template
import app.inkcard.template.TemplateRepository
import app.inkcard.ui.TemplateEditKey
import app.inkcard.ui.TemplatesKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private fun kindOf(html: Boolean) = if (html) TemplateKind.HTML else TemplateKind.IMAGE

@HiltViewModel(assistedFactory = TemplatesViewModel.Factory::class)
class TemplatesViewModel @AssistedInject constructor(
    @Assisted key: TemplatesKey,
    repo: TemplateRepository,
) : ViewModel() {
    @AssistedFactory
    interface Factory { fun create(key: TemplatesKey): TemplatesViewModel }

    val templates: StateFlow<List<Template>?> = repo.observe(kindOf(key.html))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

data class TemplateForm(
    val loaded: Boolean = false,
    val original: Template? = null,
    val name: String = "",
    val body: String = "",
) {
    val dirty: Boolean get() = loaded && (name != original?.name.orEmpty() || body != original?.body.orEmpty())
}

@HiltViewModel(assistedFactory = TemplateEditViewModel.Factory::class)
class TemplateEditViewModel @AssistedInject constructor(
    @Assisted private val key: TemplateEditKey,
    private val repo: TemplateRepository,
) : ViewModel() {
    @AssistedFactory
    interface Factory { fun create(key: TemplateEditKey): TemplateEditViewModel }

    private val kind = kindOf(key.html)

    private val _form = MutableStateFlow(TemplateForm())
    val form: StateFlow<TemplateForm> = _form.asStateFlow()

    private val _done = Channel<Unit>(Channel.BUFFERED)
    val done = _done.receiveAsFlow()

    init {
        viewModelScope.launch {
            val t = key.ref?.let { ref -> repo.observe(kind).first().firstOrNull { it.ref == ref } }
            _form.value = TemplateForm(true, t, t?.name.orEmpty(), t?.body ?: DEFAULT_BODY)
        }
    }

    fun setName(s: String) = _form.update { it.copy(name = s) }
    fun setBody(s: String) = _form.update { it.copy(body = s) }

    fun save() {
        val f = _form.value
        if (f.name.isBlank() || f.body.isBlank()) return
        viewModelScope.launch {
            repo.save(kind, f.original, f.name, f.body)
            _done.send(Unit)
        }
    }

    /** Deletes a user template or restores a built-in one to its default text. */
    fun delete() {
        val t = _form.value.original ?: return
        viewModelScope.launch {
            repo.delete(t)
            _done.send(Unit)
        }
    }

    private companion object {
        const val DEFAULT_BODY = "{{input}}"
    }
}
