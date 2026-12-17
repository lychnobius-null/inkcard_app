package app.inkcard.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.data.SecretStore
import app.inkcard.data.SettingsRepository
import app.inkcard.ui.EndpointsKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class EndpointListItem(
    val id: String,
    val name: String,
    val model: String,
    val url: String,
    val active: Boolean,
)

@HiltViewModel(assistedFactory = EndpointsViewModel.Factory::class)
class EndpointsViewModel @AssistedInject constructor(
    @Assisted key: EndpointsKey,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(key: EndpointsKey): EndpointsViewModel }

    val chat = key.chat

    val items: StateFlow<List<EndpointListItem>?> = settings.settings.map<_, List<EndpointListItem>?> { s ->
        if (chat) {
            val activeId = s.activeChatProfile?.id
            s.chatProfiles.map { p ->
                EndpointListItem(p.id, p.name, p.settings.model, p.settings.url, p.id == activeId)
            }
        } else {
            val activeId = s.activeImageProfile?.id
            s.imageProfiles.map { p ->
                EndpointListItem(p.id, p.name, p.settings.model, p.settings.url, p.id == activeId)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun select(id: String) {
        viewModelScope.launch {
            settings.update { s ->
                if (chat) s.copy(activeChatProfileId = id) else s.copy(activeImageProfileId = id)
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            settings.update { s ->
                if (chat) s.deleteChatProfile(id) else s.deleteImageProfile(id)
            }
            secrets.set(SecretStore.profileKey(chat, id), null)
        }
    }
}
