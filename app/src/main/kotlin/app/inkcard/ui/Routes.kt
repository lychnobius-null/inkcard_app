package app.inkcard.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The three tabs (cards, history, settings) in one pager; always the bottom of the back stack. */
@Serializable data object HomeKey : NavKey

/** Lists the image sources a new card picture can come from. */
@Serializable data object CreateKey : NavKey

@Serializable data class HistoryDetailKey(val id: Long) : NavKey

/** Editor for a picked or shared image ([uri]), or for an existing history item's original ([historyId]). */
@Serializable data class EditorKey(val uri: String? = null, val historyId: Long? = null, val shared: Boolean = false) : NavKey

/** AI image (b3) when [html] is false, AI layout (b4) when true. */
@Serializable data class GenerateKey(val html: Boolean, val input: String? = null) : NavKey

@Serializable data class HtmlEditKey(val historyId: Long) : NavKey
@Serializable data class EndpointsKey(val chat: Boolean) : NavKey
@Serializable data class EndpointKey(val chat: Boolean, val profileId: String? = null) : NavKey
@Serializable data class TemplatesKey(val html: Boolean) : NavKey
@Serializable data class TemplateEditKey(val html: Boolean, val ref: String? = null) : NavKey
@Serializable data object AdvancedSettingsKey : NavKey
