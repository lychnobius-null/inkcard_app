package app.inkcard.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.Permissions
import app.inkcard.R
import app.inkcard.card.CardManager
import app.inkcard.data.ChatEndpointProfile
import app.inkcard.data.ChatSettings
import app.inkcard.data.ImageEndpointProfile
import app.inkcard.data.ImageGenSettings
import app.inkcard.data.SecretStore
import app.inkcard.data.SettingsRepository
import app.inkcard.describe
import app.inkcard.llm.ApiKind
import app.inkcard.llm.AuthMode
import app.inkcard.llm.ConnectionResult
import app.inkcard.llm.ConnectionTester
import app.inkcard.llm.Endpoints
import app.inkcard.ui.EndpointKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Editable endpoint form. Numbers are kept as text so partial input is not rejected while typing. */
data class EndpointForm(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    val name: String = "",
    val url: String = "",
    val model: String = "",
    /** New key typed by the user; blank keeps the stored one. */
    val apiKey: String = "",
    val keyStored: Boolean = false,
    val clearKey: Boolean = false,
    val size: String = "",
    val timeoutSec: String = "",
    val enableThinking: Boolean = false,
    val reasoningEffort: String = "",
    val supportsImageInput: Boolean = false,
    val maxTokens: String = "",
    val bearer: Boolean = false,
    val testing: Boolean = false,
    /** Result of the last connection test: true = success, with [testMessage]. */
    val testOk: Boolean? = null,
    val testMessage: String? = null,
) {
    val kind: ApiKind? get() = Endpoints.detect(url)
}

sealed interface EndpointEvent {
    data object Saved : EndpointEvent
}

@HiltViewModel(assistedFactory = EndpointViewModel.Factory::class)
class EndpointViewModel @AssistedInject constructor(
    @Assisted private val key: EndpointKey,
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val cards: CardManager,
    http: OkHttpClient,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(key: EndpointKey): EndpointViewModel }

    val chat = key.chat
    private val existingId: String? = key.profileId
    private val tester = ConnectionTester(http)

    private val _form = MutableStateFlow(EndpointForm())
    val form: StateFlow<EndpointForm> = _form.asStateFlow()

    private val _events = Channel<EndpointEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            val s = settings.current()
            if (existingId == null) {
                _form.value = EndpointForm(
                    loaded = true,
                    isNew = true,
                    timeoutSec = if (chat) "60" else "120",
                )
            } else {
                val stored = secrets.get(SecretStore.profileKey(chat, existingId)) != null
                _form.value = if (chat) {
                    val p = s.chatProfiles.firstOrNull { it.id == existingId }
                    val c = p?.settings ?: ChatSettings()
                    EndpointForm(
                        loaded = true,
                        isNew = p == null,
                        name = p?.name.orEmpty(),
                        url = c.url,
                        model = c.model,
                        keyStored = stored,
                        timeoutSec = c.timeoutSec.toString(),
                        enableThinking = c.enableThinking,
                        reasoningEffort = c.reasoningEffort.orEmpty(),
                        supportsImageInput = c.supportsImageInput,
                        maxTokens = c.maxTokens?.toString().orEmpty(),
                        bearer = c.authMode == AuthMode.BEARER,
                    )
                } else {
                    val p = s.imageProfiles.firstOrNull { it.id == existingId }
                    val img = p?.settings ?: ImageGenSettings()
                    EndpointForm(
                        loaded = true,
                        isNew = p == null,
                        name = p?.name.orEmpty(),
                        url = img.url,
                        model = img.model,
                        keyStored = stored,
                        size = img.size.orEmpty(),
                        timeoutSec = img.timeoutSec.toString(),
                    )
                }
            }
        }
    }

    fun edit(transform: (EndpointForm) -> EndpointForm) = _form.update { transform(it).copy(testOk = null, testMessage = null) }

    /** The URL is usable when its suffix names a protocol of the right family. */
    fun urlValid(f: EndpointForm): Boolean = f.kind?.let { it.isChat == chat } == true

    private fun chatSettings(f: EndpointForm) = ChatSettings(
        url = f.url.trim(),
        model = f.model.trim(),
        enableThinking = f.enableThinking,
        reasoningEffort = f.reasoningEffort.trim().ifBlank { null },
        supportsImageInput = f.supportsImageInput,
        maxTokens = f.maxTokens.toIntOrNull()?.takeIf { it > 0 },
        timeoutSec = f.timeoutSec.toIntOrNull()?.coerceIn(5, 600) ?: 60,
        authMode = if (f.bearer) AuthMode.BEARER else AuthMode.AUTO,
    )

    private fun imageSettings(f: EndpointForm) = ImageGenSettings(
        url = f.url.trim(),
        model = f.model.trim(),
        size = f.size.trim().ifBlank { null },
        timeoutSec = f.timeoutSec.toIntOrNull()?.coerceIn(10, 600) ?: 120,
    )

    private suspend fun effectiveKey(f: EndpointForm): String? = when {
        f.apiKey.isNotBlank() -> f.apiKey.trim()
        f.clearKey -> null
        existingId != null -> secrets.get(SecretStore.profileKey(chat, existingId))
        else -> null
    }

    fun test() {
        val f = _form.value
        if (!urlValid(f) || f.testing) return
        _form.update { it.copy(testing = true, testOk = null, testMessage = null) }
        viewModelScope.launch {
            val (ok, message) = try {
                Permissions.requireLocalNetwork(context, f.url)
                val keyValue = effectiveKey(f)
                val r = if (chat) tester.testChat(chatSettings(f).toConfig(keyValue))
                else {
                    val t = cards.target()
                    tester.testImages(imageSettings(f).toConfig(keyValue, t.width, t.height))
                }
                true to when (r) {
                    is ConnectionResult.ChatOk -> context.getString(R.string.endpoint_test_chat_ok, r.sample.take(80))
                    ConnectionResult.ImageKeyOk -> context.getString(R.string.endpoint_test_image_ok)
                    ConnectionResult.ImageReachable -> context.getString(R.string.endpoint_test_image_reachable)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false to context.describe(e)
            }
            _form.update { it.copy(testing = false, testOk = ok, testMessage = message) }
        }
    }

    fun save() {
        val f = _form.value
        if (!urlValid(f) || f.model.isBlank()) return
        viewModelScope.launch {
            val id = existingId ?: UUID.randomUUID().toString()
            val resolvedName = f.name.trim().ifBlank { f.model.trim() }
            if (chat) {
                settings.update { it.upsertChatProfile(ChatEndpointProfile(id, resolvedName, chatSettings(f))) }
            } else {
                settings.update { it.upsertImageProfile(ImageEndpointProfile(id, resolvedName, imageSettings(f))) }
            }
            val secretKey = SecretStore.profileKey(chat, id)
            when {
                f.apiKey.isNotBlank() -> secrets.set(secretKey, f.apiKey)
                f.clearKey -> secrets.set(secretKey, null)
            }
            _events.send(EndpointEvent.Saved)
        }
    }
}
