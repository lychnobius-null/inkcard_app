package app.inkcard.data

import app.inkcard.protocol.CardSnapshot
import kotlinx.coroutines.flow.Flow

class CardRepository(
    private val dao: CardDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observeAll(): Flow<List<CardEntity>> = dao.observeAll()
    fun observe(id: Long): Flow<CardEntity?> = dao.observe(id)
    suspend fun get(id: Long) = dao.get(id)

    /** Adds a card after CDM association, or refreshes the association id of a known one. Returns the card id. */
    suspend fun addOrUpdateAssociation(address: String, associationId: Int?, name: String?): Long {
        val mac = address.uppercase()
        val existing = dao.byAddress(mac)
        if (existing != null) {
            dao.update(existing.copy(associationId = associationId, name = name?.ifBlank { null } ?: existing.name))
            return existing.id
        }
        return dao.insert(
            CardEntity(address = mac, associationId = associationId, name = name?.ifBlank { null } ?: mac, addedAt = clock()),
        )
    }

    /** Caches the latest query result (design §3.1). */
    suspend fun saveSnapshot(id: Long, snapshot: CardSnapshot) {
        val card = dao.get(id) ?: return
        val cap = snapshot.capability
        dao.update(
            card.copy(
                screenType = cap.screenType,
                colorTypeCode = cap.colorTypeCode,
                width = cap.width,
                height = cap.height,
                packetContentBytes = cap.packetContentBytes,
                battery = cap.battery,
                firmwareName = snapshot.info?.name ?: card.firmwareName,
                chipType = snapshot.info?.chipType ?: card.chipType,
                softwareVersion = snapshot.info?.softwareVersion ?: card.softwareVersion,
                hardwareVersion = snapshot.info?.hardwareVersion ?: card.hardwareVersion,
                productModel = snapshot.info?.productModel ?: card.productModel,
                fastSendMode = cap.fastSendMode,
                infoUpdatedAt = clock(),
            ),
        )
    }

    suspend fun rename(id: Long, name: String) {
        val card = dao.get(id) ?: return
        dao.update(card.copy(name = name.trim().ifEmpty { card.address }))
    }

    suspend fun delete(id: Long) = dao.delete(id)
}
