package app.inkcard.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A card associated through CompanionDeviceManager, with the last capability reply cached (design §3.1). */
@Entity(tableName = "card", indices = [Index(value = ["address"], unique = true)])
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Bluetooth MAC, upper case with colons. */
    val address: String,
    /** CDM association id; null if the association was removed by the system. */
    val associationId: Int?,
    val name: String,
    val addedAt: Long,
    val screenType: Int? = null,
    val colorTypeCode: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val packetContentBytes: Int? = null,
    val battery: Int? = null,
    val firmwareName: String? = null,
    val chipType: Int? = null,
    val softwareVersion: String? = null,
    val hardwareVersion: String? = null,
    val productModel: String? = null,
    val fastSendMode: Boolean? = null,
    val infoUpdatedAt: Long? = null,
)

enum class HistorySource { PICK, SHARE, T2I, HTML }

enum class UploadState { NONE, UPLOADING, UPLOADED, FAILED }

/** One generated or picked image (design §3.9). Files live in `filesDir/history/<id>/`. */
@Entity(tableName = "history", indices = [Index("createdAt")])
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: HistorySource,
    val createdAt: Long,
    val cardW: Int,
    val cardH: Int,
    val colorTypeCode: Int,
    val prompt: String? = null,
    val templateId: Long? = null,
    /** [EditParams] as JSON; null for HTML renders, which are not edited. */
    val editParams: String? = null,
    val uploadState: UploadState = UploadState.NONE,
    val lastUploadedAt: Long? = null,
    val lastCardId: Long? = null,
    val pinned: Boolean = false,
    /** Total size of the record's files, maintained by [HistoryRepository] for the storage limit. */
    val sizeBytes: Long = 0,
)

enum class TaskKind { UPLOAD, GENERATE_IMAGE, GENERATE_HTML }

enum class TaskStatus {
    QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED,

    /** The process died while the task was queued or running (design §2.2). */
    INTERRUPTED;

    val isFinal: Boolean get() = this != QUEUED && this != RUNNING
}

@Entity(tableName = "task", indices = [Index("status")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: TaskKind,
    val status: TaskStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val cardId: Long? = null,
    val historyId: Long? = null,
    /** Kind-specific input as JSON, enough to retry the task. */
    val payload: String? = null,
    val error: String? = null,
)

enum class TemplateKind { IMAGE, HTML }

/**
 * A prompt template (design §3.8). Built-in templates come from string resources in four languages and are not
 * stored; editing one stores a row with [builtInKey] set, and "restore default" deletes that row.
 */
@Entity(tableName = "template", indices = [Index(value = ["kind", "builtInKey"], unique = true)])
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: TemplateKind,
    val name: String,
    val body: String,
    val builtInKey: String? = null,
    val updatedAt: Long,
)
