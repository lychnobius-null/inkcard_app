package app.inkcard.ui.cards

import android.content.Context
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.inkcard.AppLog
import app.inkcard.ble.CardAssociation
import app.inkcard.ble.CompanionPairing
import app.inkcard.ble.LinkState
import app.inkcard.card.CardManager
import app.inkcard.data.CardEntity
import app.inkcard.data.HistoryEntity
import app.inkcard.data.HistoryRepository
import app.inkcard.data.SettingsRepository
import app.inkcard.data.UploadState
import app.inkcard.describe
import app.inkcard.history.HistoryThumbnails
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CardsUiState(
    val loaded: Boolean = false,
    val cards: List<CardEntity> = emptyList(),
    val current: CardEntity? = null,
    /** Last image shown on [current], if any. */
    val lastShown: HistoryEntity? = null,
)

@HiltViewModel
class CardsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cards: CardManager,
    private val history: HistoryRepository,
    private val thumbnails: HistoryThumbnails,
    private val settings: SettingsRepository,
) : ViewModel() {

    val state: StateFlow<CardsUiState> = combine(cards.all, cards.current, history.observe()) { all, current, items ->
        CardsUiState(
            loaded = true,
            cards = all,
            current = current,
            lastShown = current?.let { c ->
                items.filter { it.lastCardId == c.id && it.uploadState == UploadState.UPLOADED }
                    .maxByOrNull { it.lastUploadedAt ?: 0 }
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardsUiState())

    val link: StateFlow<LinkState> = cards.link

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun immediateThumbnail(id: Long): File? = thumbnails.immediate(id)
    suspend fun resolveThumbnail(item: HistoryEntity): File = thumbnails.resolve(item)

    suspend fun beginPairing(): IntentSender? = try {
        val s = settings.current()
        AppLog.i(
            "BLE",
            "Starting pairing (disableFilter=${s.bleDisableFilter}, pattern=${s.bleFilterPattern.ifBlank { "<default>" }}, uuid=${s.bleFilterUuid.ifBlank { "<default>" }})",
        )
        CompanionPairing.begin(
            context,
            disableFilter = s.bleDisableFilter,
            namePattern = s.bleFilterPattern,
            serviceUuid = s.bleFilterUuid,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("BLE", "Pairing failed", e)
        _messages.send(context.describe(e))
        null
    }

    fun onPaired(a: CardAssociation?) {
        a ?: return
        viewModelScope.launch {
            val id = cards.add(a)
            cards.get(id)?.let { refresh(it) }
        }
    }

    fun select(card: CardEntity) = viewModelScope.launch {
        if (card.id == state.value.current?.id) return@launch
        cards.disconnect()
        cards.select(card.id)
    }

    fun refresh(card: CardEntity) = launchReporting { cards.refresh(card) }

    fun disconnect() = launchReporting { cards.disconnect() }

    fun rename(card: CardEntity, name: String) = launchReporting { if (name.isNotBlank()) cards.rename(card.id, name.trim()) }

    fun remove(card: CardEntity) = launchReporting { cards.remove(card) }

    private fun launchReporting(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.send(context.describe(e))
        }
    }
}
