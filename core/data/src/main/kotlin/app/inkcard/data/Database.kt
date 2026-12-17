package app.inkcard.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface CardDao {
    @Query("SELECT * FROM card ORDER BY addedAt")
    fun observeAll(): Flow<List<CardEntity>>

    @Query("SELECT * FROM card WHERE id = :id")
    fun observe(id: Long): Flow<CardEntity?>

    @Query("SELECT * FROM card WHERE id = :id")
    suspend fun get(id: Long): CardEntity?

    @Query("SELECT * FROM card WHERE address = :address")
    suspend fun byAddress(address: String): CardEntity?

    @Insert
    suspend fun insert(card: CardEntity): Long

    @Update
    suspend fun update(card: CardEntity)

    @Query("DELETE FROM card WHERE id = :id")
    suspend fun delete(id: Long)
}

/** Row used by the storage limit; see [PrunePolicy]. */
data class HistorySizeRow(val id: Long, val createdAt: Long, val pinned: Boolean, val sizeBytes: Long)

@Dao
interface HistoryDao {
    /** Pinned first, then newest first. [source] null means all sources. */
    @Query(
        "SELECT * FROM history WHERE (:source IS NULL OR source = :source) " +
            "ORDER BY pinned DESC, createdAt DESC",
    )
    fun observe(source: HistorySource?): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE id = :id")
    fun observeOne(id: Long): Flow<HistoryEntity?>

    @Query("SELECT * FROM history WHERE id = :id")
    suspend fun get(id: Long): HistoryEntity?

    @Insert
    suspend fun insert(item: HistoryEntity): Long

    @Update
    suspend fun update(item: HistoryEntity)

    @Query("UPDATE history SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE history SET uploadState = :state, lastUploadedAt = :at, lastCardId = :cardId WHERE id = :id")
    suspend fun setUploaded(id: Long, state: UploadState, at: Long?, cardId: Long?)

    @Query("UPDATE history SET uploadState = :state WHERE id = :id")
    suspend fun setUploadState(id: Long, state: UploadState)

    @Query("UPDATE history SET sizeBytes = :bytes WHERE id = :id")
    suspend fun setSize(id: Long, bytes: Long)

    @Query("SELECT id, createdAt, pinned, sizeBytes FROM history")
    suspend fun sizes(): List<HistorySizeRow>

    @Query("SELECT id FROM history")
    suspend fun allIds(): List<Long>

    @Query("DELETE FROM history WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM task WHERE id = :id")
    fun observe(id: Long): Flow<TaskEntity?>

    @Query("SELECT * FROM task WHERE id = :id")
    suspend fun get(id: Long): TaskEntity?

    @Query("SELECT * FROM task ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TaskEntity>>

    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Query("UPDATE task SET status = :status, error = :error, updatedAt = :at WHERE id = :id")
    suspend fun setStatus(id: Long, status: TaskStatus, error: String?, at: Long)

    @Query("UPDATE task SET historyId = :historyId, updatedAt = :at WHERE id = :id")
    suspend fun setHistory(id: Long, historyId: Long, at: Long)

    /** Called once at process start: nothing can still be running. Returns the number of rows changed. */
    @Query("UPDATE task SET status = 'INTERRUPTED', updatedAt = :at WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun markInterrupted(at: Long): Int

    @Query("DELETE FROM task WHERE updatedAt < :before AND status NOT IN ('QUEUED', 'RUNNING')")
    suspend fun deleteFinishedBefore(before: Long): Int
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM template WHERE kind = :kind ORDER BY builtInKey IS NULL, updatedAt")
    fun observe(kind: TemplateKind): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM template WHERE id = :id")
    suspend fun get(id: Long): TemplateEntity?

    @Query("SELECT * FROM template WHERE kind = :kind AND builtInKey = :key")
    suspend fun builtInOverride(kind: TemplateKind, key: String): TemplateEntity?

    @Upsert
    suspend fun upsert(template: TemplateEntity): Long

    @Delete
    suspend fun delete(template: TemplateEntity)
}

@Database(
    entities = [CardEntity::class, HistoryEntity::class, TaskEntity::class, TemplateEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class InkDatabase : RoomDatabase() {
    abstract fun cards(): CardDao
    abstract fun history(): HistoryDao
    abstract fun tasks(): TaskDao
    abstract fun templates(): TemplateDao

    companion object {
        const val NAME = "inkcard.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE card ADD COLUMN chipType INTEGER")
                db.execSQL("ALTER TABLE card ADD COLUMN softwareVersion TEXT")
                db.execSQL("ALTER TABLE card ADD COLUMN hardwareVersion TEXT")
                db.execSQL("ALTER TABLE card ADD COLUMN productModel TEXT")
                db.execSQL("ALTER TABLE card ADD COLUMN fastSendMode INTEGER")
            }
        }

        fun create(context: Context): InkDatabase =
            Room.databaseBuilder(context.applicationContext, InkDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .build()

        fun inMemory(context: Context): InkDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, InkDatabase::class.java).build()
    }
}
