package app.inkcard.card

import android.content.Context
import app.inkcard.AppLog
import app.inkcard.Permissions
import app.inkcard.ble.CardAssociation
import app.inkcard.ble.CardConnection
import app.inkcard.ble.CompanionPairing
import app.inkcard.ble.LinkState
import app.inkcard.data.CardEntity
import app.inkcard.data.CardRepository
import app.inkcard.data.SettingsRepository
import app.inkcard.protocol.CardSnapshot
import app.inkcard.protocol.ColorType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Size and color type that new images are made for: the current card's cached capability, else the 3.68" card. */
data class TargetCard(val card: CardEntity?, val width: Int, val height: Int, val colorTypeCode: Int)

/** Saved cards, the current card selection and the single BLE connection (design §3.1). */
@Singleton
class CardManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cards: CardRepository,
    private val settings: SettingsRepository,
    private val connection: CardConnection,
) {
    val all: Flow<List<CardEntity>> = cards.observeAll()

    /** The selected card, or the first saved one when nothing (or a deleted card) is selected. */
    val current: Flow<CardEntity?> =
        combine(settings.settings.map { it.currentCardId }.distinctUntilChanged(), all) { id, list ->
            list.firstOrNull { it.id == id } ?: list.firstOrNull()
        }.distinctUntilChanged()

    val link: StateFlow<LinkState> get() = connection.state

    suspend fun target(): TargetCard = targetOf(current.first())

    suspend fun get(id: Long): CardEntity? = cards.get(id)

    suspend fun select(id: Long) = settings.update { it.copy(currentCardId = id) }

    suspend fun add(a: CardAssociation): Long {
        AppLog.i("Card", "Paired card ${a.name ?: "(unnamed)"} [${a.address}]")
        val id = cards.addOrUpdateAssociation(a.address, a.associationId, a.name)
        select(id)
        return id
    }

    /** Connects (reusing the link if possible), queries the card and caches the reply. */
    suspend fun refresh(card: CardEntity): CardSnapshot {
        Permissions.requireBluetooth(context)
        AppLog.i("Card", "Refreshing ${card.name} [${card.address}]")
        val snapshot = connection.connect(card.address)
        cards.saveSnapshot(card.id, snapshot)
        AppLog.i(
            "Card",
            "Refreshed ${card.name}: ${snapshot.capability.width}x${snapshot.capability.height}, battery=${snapshot.capability.battery}%",
        )
        return snapshot
    }

    suspend fun upload(card: CardEntity, width: Int, height: Int, data: ByteArray, onProgress: (Int, Int) -> Unit) {
        Permissions.requireBluetooth(context)
        AppLog.i("Card", "Uploading ${data.size}B (${width}x${height}) to ${card.name} [${card.address}]")
        val snapshot = connection.upload(card.address, width, height, data, onProgress)
        cards.saveSnapshot(card.id, snapshot)
        AppLog.i("Card", "Upload finished for ${card.name}")
    }

    suspend fun disconnect() {
        AppLog.i("Card", "Disconnecting BLE link")
        connection.disconnect()
    }

    suspend fun rename(id: Long, name: String) = cards.rename(id, name)

    suspend fun remove(card: CardEntity) {
        val state = connection.state.value
        if (state is LinkState.Connected && state.address.equals(card.address, ignoreCase = true)) connection.disconnect()
        card.associationId?.let { runCatching { CompanionPairing.disassociate(context, it) } }
        cards.delete(card.id)
        settings.update { if (it.currentCardId == card.id) it.copy(currentCardId = null) else it }
    }

    /** Clears association ids the user removed in system settings; the card itself stays in the list. */
    suspend fun syncAssociations() {
        val held = runCatching { CompanionPairing.current(context) }.getOrNull() ?: return
        val ids = held.mapTo(HashSet()) { it.associationId }
        all.first().filter { it.associationId != null && it.associationId !in ids }.forEach {
            cards.addOrUpdateAssociation(it.address, null, null)
        }
    }

    companion object {
        const val DEFAULT_WIDTH = 528
        const val DEFAULT_HEIGHT = 792

        fun targetOf(card: CardEntity?) = TargetCard(
            card = card,
            width = card?.width ?: DEFAULT_WIDTH,
            height = card?.height ?: DEFAULT_HEIGHT,
            colorTypeCode = card?.colorTypeCode ?: ColorType.SIX.code,
        )
    }
}
