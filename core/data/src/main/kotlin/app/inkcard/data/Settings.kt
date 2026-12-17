package app.inkcard.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.inkcard.llm.AuthMode
import app.inkcard.llm.ChatConfig
import app.inkcard.llm.ImageConfig
import app.inkcard.llm.ImageSizes
import app.inkcard.protocol.ColorMatch
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.PaletteProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Stable profile ID assigned when migrating a legacy single-endpoint configuration. */
const val DEFAULT_PROFILE_ID = "default"

/** Text-to-image endpoint (design §3.10, b3). Blank [url] means not configured. */
@Serializable
data class ImageGenSettings(
    val url: String = "",
    val model: String = "",
    /** Provider size such as `1024x1536`; null picks the size closest to the card's aspect ratio. */
    val size: String? = null,
    val timeoutSec: Int = 120,
) {
    val isConfigured: Boolean get() = url.isNotBlank() && model.isNotBlank()

    fun toConfig(apiKey: String?, cardWidth: Int, cardHeight: Int) = ImageConfig(
        url = url,
        apiKey = apiKey,
        model = model,
        size = size ?: ImageSizes.closest(cardWidth, cardHeight) ?: ImageSizes.COMMON.first(),
        readTimeoutMs = timeoutSec * 1000L,
    )
}

/** Text-to-HTML endpoint (b4): OpenAI or Anthropic compatible, chosen by URL suffix. */
@Serializable
data class ChatSettings(
    val url: String = "",
    val model: String = "",
    val enableThinking: Boolean = false,
    val reasoningEffort: String? = null,
    val supportsImageInput: Boolean = false,
    val maxTokens: Int? = null,
    /** Maximum silence between streamed chunks. */
    val timeoutSec: Int = 60,
    val authMode: AuthMode = AuthMode.AUTO,
) {
    val isConfigured: Boolean get() = url.isNotBlank() && model.isNotBlank()

    fun toConfig(apiKey: String?) = ChatConfig(
        url = url,
        apiKey = apiKey,
        model = model,
        enableThinking = enableThinking,
        reasoningEffort = reasoningEffort,
        maxTokens = maxTokens,
        authMode = authMode,
        idleTimeoutMs = timeoutSec * 1000L,
    )
}

@Serializable
data class ImageEndpointProfile(
    val id: String,
    val name: String,
    val settings: ImageGenSettings = ImageGenSettings(),
)

@Serializable
data class ChatEndpointProfile(
    val id: String,
    val name: String,
    val settings: ChatSettings = ChatSettings(),
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val imageProfiles: List<ImageEndpointProfile> = emptyList(),
    val activeImageProfileId: String? = null,
    val chatProfiles: List<ChatEndpointProfile> = emptyList(),
    val activeChatProfileId: String? = null,
    /** Upload right after generation, skipping the preview (default off, design §3.12). */
    val autoUpload: Boolean = false,
    /** Silently rotate images by 180° during BLE upload without affecting editor or previews (default on). */
    val rotateOnUpload: Boolean = true,
    /** Automatically classify and recommend processing params for new/shared/AI images. */
    val autoOptimize: Boolean = true,
    val defaultDither: DitherMode = DitherMode.FLOYD_STEINBERG,
    val defaultPalette: PaletteProfile = PaletteProfile.SPECTRA6_VIVID,
    val defaultColorMatch: ColorMatch = ColorMatch.LAB,
    val historyMaxItems: Int = 200,
    val historyMaxMb: Int = 500,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val currentCardId: Long? = null,
    /** When true, Companion Device Manager shows all nearby BLE devices without name filtering. */
    val bleDisableFilter: Boolean = false,
    /** Custom regex for BLE device name filtering; blank uses the built-in default pattern. */
    val bleFilterPattern: String = "",
    /** Custom BLE advertising service UUID (16-bit/32-bit/128-bit); blank uses default service + name filter. */
    val bleFilterUuid: String = "",
) {
    val activeImageProfile: ImageEndpointProfile?
        get() = imageProfiles.firstOrNull { it.id == activeImageProfileId } ?: imageProfiles.firstOrNull()

    val activeChatProfile: ChatEndpointProfile?
        get() = chatProfiles.firstOrNull { it.id == activeChatProfileId } ?: chatProfiles.firstOrNull()

    val image: ImageGenSettings get() = activeImageProfile?.settings ?: ImageGenSettings()
    val chat: ChatSettings get() = activeChatProfile?.settings ?: ChatSettings()

    fun imageProfile(id: String?): ImageEndpointProfile? =
        id?.let { target -> imageProfiles.firstOrNull { it.id == target } } ?: activeImageProfile

    fun chatProfile(id: String?): ChatEndpointProfile? =
        id?.let { target -> chatProfiles.firstOrNull { it.id == target } } ?: activeChatProfile

    fun upsertImageProfile(profile: ImageEndpointProfile): AppSettings {
        val idx = imageProfiles.indexOfFirst { it.id == profile.id }
        val updated = if (idx >= 0) imageProfiles.toMutableList().apply { this[idx] = profile } else imageProfiles + profile
        val active = activeImageProfileId?.takeIf { id -> updated.any { it.id == id } } ?: profile.id
        return copy(imageProfiles = updated, activeImageProfileId = active)
    }

    fun upsertChatProfile(profile: ChatEndpointProfile): AppSettings {
        val idx = chatProfiles.indexOfFirst { it.id == profile.id }
        val updated = if (idx >= 0) chatProfiles.toMutableList().apply { this[idx] = profile } else chatProfiles + profile
        val active = activeChatProfileId?.takeIf { id -> updated.any { it.id == id } } ?: profile.id
        return copy(chatProfiles = updated, activeChatProfileId = active)
    }

    fun renameImageProfile(id: String, name: String): AppSettings =
        copy(imageProfiles = imageProfiles.map { if (it.id == id) it.copy(name = name.trim()) else it })

    fun renameChatProfile(id: String, name: String): AppSettings =
        copy(chatProfiles = chatProfiles.map { if (it.id == id) it.copy(name = name.trim()) else it })

    fun deleteImageProfile(id: String): AppSettings {
        val remaining = imageProfiles.filterNot { it.id == id }
        val active = if (activeImageProfileId == id) remaining.firstOrNull()?.id else activeImageProfileId
        return copy(imageProfiles = remaining, activeImageProfileId = active)
    }

    fun deleteChatProfile(id: String): AppSettings {
        val remaining = chatProfiles.filterNot { it.id == id }
        val active = if (activeChatProfileId == id) remaining.firstOrNull()?.id else activeChatProfileId
        return copy(chatProfiles = remaining, activeChatProfileId = active)
    }
}

class SettingsRepository(private val store: DataStore<Preferences>) {

    val settings: Flow<AppSettings> = store.data.map(::read)

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs -> write(prefs, transform(read(prefs))) }
    }

    private fun read(p: Preferences): AppSettings {
        val imageProfiles = readImageProfiles(p)
        val chatProfiles = readChatProfiles(p)
        val activeImage = p[K.ACTIVE_IMAGE_PROFILE]?.takeIf { id -> imageProfiles.any { it.id == id } }
            ?: imageProfiles.firstOrNull()?.id
        val activeChat = p[K.ACTIVE_CHAT_PROFILE]?.takeIf { id -> chatProfiles.any { it.id == id } }
            ?: chatProfiles.firstOrNull()?.id
        return AppSettings(
            imageProfiles = imageProfiles,
            activeImageProfileId = activeImage,
            chatProfiles = chatProfiles,
            activeChatProfileId = activeChat,
            autoUpload = p[K.AUTO_UPLOAD] ?: false,
            rotateOnUpload = p[K.ROTATE_ON_UPLOAD] ?: true,
            autoOptimize = p[K.AUTO_OPTIMIZE] ?: true,
            defaultDither = enumOr(p[K.DITHER], DitherMode.FLOYD_STEINBERG),
            defaultPalette = enumOr(p[K.PALETTE], PaletteProfile.SPECTRA6_VIVID),
            defaultColorMatch = enumOr(p[K.COLOR_MATCH], ColorMatch.LAB),
            historyMaxItems = p[K.HISTORY_MAX_ITEMS] ?: 200,
            historyMaxMb = p[K.HISTORY_MAX_MB] ?: 500,
            theme = enumOr(p[K.THEME], ThemeMode.SYSTEM),
            dynamicColor = p[K.DYNAMIC_COLOR] ?: true,
            currentCardId = p[K.CURRENT_CARD],
            bleDisableFilter = p[K.BLE_DISABLE_FILTER] ?: false,
            bleFilterPattern = p[K.BLE_FILTER_PATTERN] ?: "",
            bleFilterUuid = p[K.BLE_FILTER_UUID] ?: "",
        )
    }

    private fun readImageProfiles(p: Preferences): List<ImageEndpointProfile> {
        val raw = p[K.IMAGE_PROFILES]
        if (raw != null) {
            return runCatching { JSON.decodeFromString(ListSerializer(ImageEndpointProfile.serializer()), raw) }
                .getOrDefault(emptyList())
        }
        val legacyUrl = p[K.IMAGE_URL].orEmpty()
        val legacyModel = p[K.IMAGE_MODEL].orEmpty()
        if (legacyUrl.isBlank() && legacyModel.isBlank()) return emptyList()
        return listOf(
            ImageEndpointProfile(
                id = DEFAULT_PROFILE_ID,
                name = "",
                settings = ImageGenSettings(
                    url = legacyUrl,
                    model = legacyModel,
                    size = p[K.IMAGE_SIZE],
                    timeoutSec = p[K.IMAGE_TIMEOUT] ?: 120,
                ),
            ),
        )
    }

    private fun readChatProfiles(p: Preferences): List<ChatEndpointProfile> {
        val raw = p[K.CHAT_PROFILES]
        if (raw != null) {
            return runCatching { JSON.decodeFromString(ListSerializer(ChatEndpointProfile.serializer()), raw) }
                .getOrDefault(emptyList())
        }
        val legacyUrl = p[K.CHAT_URL].orEmpty()
        val legacyModel = p[K.CHAT_MODEL].orEmpty()
        if (legacyUrl.isBlank() && legacyModel.isBlank()) return emptyList()
        return listOf(
            ChatEndpointProfile(
                id = DEFAULT_PROFILE_ID,
                name = "",
                settings = ChatSettings(
                    url = legacyUrl,
                    model = legacyModel,
                    maxTokens = p[K.CHAT_MAX_TOKENS],
                    timeoutSec = p[K.CHAT_TIMEOUT] ?: 60,
                    authMode = enumOr(p[K.CHAT_AUTH], AuthMode.AUTO),
                ),
            ),
        )
    }

    private fun write(p: MutablePreferences, s: AppSettings) {
        val normalizedImages = s.imageProfiles.map { profile ->
            profile.copy(
                name = profile.name.trim(),
                settings = profile.settings.copy(
                    url = profile.settings.url.trim(),
                    model = profile.settings.model.trim(),
                    size = profile.settings.size?.trim()?.ifBlank { null },
                ),
            )
        }
        val normalizedChats = s.chatProfiles.map { profile ->
            profile.copy(
                name = profile.name.trim(),
                settings = profile.settings.copy(
                    url = profile.settings.url.trim(),
                    model = profile.settings.model.trim(),
                    reasoningEffort = profile.settings.reasoningEffort?.trim()?.ifBlank { null },
                ),
            )
        }
        p[K.IMAGE_PROFILES] = JSON.encodeToString(ListSerializer(ImageEndpointProfile.serializer()), normalizedImages)
        p[K.CHAT_PROFILES] = JSON.encodeToString(ListSerializer(ChatEndpointProfile.serializer()), normalizedChats)
        p.setOrRemove(
            K.ACTIVE_IMAGE_PROFILE,
            s.activeImageProfileId?.takeIf { id -> normalizedImages.any { it.id == id } } ?: normalizedImages.firstOrNull()?.id,
        )
        p.setOrRemove(
            K.ACTIVE_CHAT_PROFILE,
            s.activeChatProfileId?.takeIf { id -> normalizedChats.any { it.id == id } } ?: normalizedChats.firstOrNull()?.id,
        )
        p[K.AUTO_UPLOAD] = s.autoUpload
        p[K.ROTATE_ON_UPLOAD] = s.rotateOnUpload
        p[K.AUTO_OPTIMIZE] = s.autoOptimize
        p[K.DITHER] = s.defaultDither.name
        p[K.PALETTE] = s.defaultPalette.name
        p[K.COLOR_MATCH] = s.defaultColorMatch.name
        p[K.HISTORY_MAX_ITEMS] = s.historyMaxItems
        p[K.HISTORY_MAX_MB] = s.historyMaxMb
        p[K.THEME] = s.theme.name
        p[K.DYNAMIC_COLOR] = s.dynamicColor
        p.setOrRemove(K.CURRENT_CARD, s.currentCardId)
        p[K.BLE_DISABLE_FILTER] = s.bleDisableFilter
        p[K.BLE_FILTER_PATTERN] = s.bleFilterPattern.trim()
        p[K.BLE_FILTER_UUID] = s.bleFilterUuid.trim()
    }

    private fun <T> MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    private object K {
        val IMAGE_PROFILES = stringPreferencesKey("image_profiles_json")
        val ACTIVE_IMAGE_PROFILE = stringPreferencesKey("active_image_profile_id")
        val CHAT_PROFILES = stringPreferencesKey("chat_profiles_json")
        val ACTIVE_CHAT_PROFILE = stringPreferencesKey("active_chat_profile_id")
        // Legacy keys kept for one-time automatic migration on upgrade.
        val IMAGE_URL = stringPreferencesKey("image_url")
        val IMAGE_MODEL = stringPreferencesKey("image_model")
        val IMAGE_SIZE = stringPreferencesKey("image_size")
        val IMAGE_TIMEOUT = intPreferencesKey("image_timeout_sec")
        val CHAT_URL = stringPreferencesKey("chat_url")
        val CHAT_MODEL = stringPreferencesKey("chat_model")
        val CHAT_MAX_TOKENS = intPreferencesKey("chat_max_tokens")
        val CHAT_TIMEOUT = intPreferencesKey("chat_timeout_sec")
        val CHAT_AUTH = stringPreferencesKey("chat_auth_mode")
        val AUTO_UPLOAD = booleanPreferencesKey("auto_upload")
        val ROTATE_ON_UPLOAD = booleanPreferencesKey("rotate_on_upload")
        val AUTO_OPTIMIZE = booleanPreferencesKey("auto_optimize")
        val DITHER = stringPreferencesKey("default_dither")
        val PALETTE = stringPreferencesKey("default_palette")
        val COLOR_MATCH = stringPreferencesKey("default_color_match")
        val HISTORY_MAX_ITEMS = intPreferencesKey("history_max_items")
        val HISTORY_MAX_MB = intPreferencesKey("history_max_mb")
        val THEME = stringPreferencesKey("theme")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CURRENT_CARD = longPreferencesKey("current_card_id")
        val BLE_DISABLE_FILTER = booleanPreferencesKey("ble_disable_filter")
        val BLE_FILTER_PATTERN = stringPreferencesKey("ble_filter_pattern")
        val BLE_FILTER_UUID = stringPreferencesKey("ble_filter_uuid")
    }

    companion object {
        const val FILE = "settings"
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
