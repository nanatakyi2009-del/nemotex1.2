package com.nemotex.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter
    fun toStatus(value: String): MessageStatus = MessageStatus.valueOf(value)

    @TypeConverter
    fun fromStatus(status: MessageStatus): String = status.name
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY lastMessageAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeById(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun findById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    /** Removes server chats that are gone, but keeps local nearby chats. */
    @Query("DELETE FROM conversations WHERE isNearby = 0 AND id NOT IN (:ids)")
    suspend fun deleteServerNotIn(ids: List<String>)

    @Query("DELETE FROM conversations WHERE isNearby = 0")
    suspend fun deleteAllServer()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC LIMIT :limit OFFSET :offset")
    suspend fun page(conversationId: String, limit: Int, offset: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE status IN ('PENDING', 'SENDING', 'FAILED') ORDER BY createdAt ASC")
    suspend fun queuedForSync(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE clientMessageId = :clientMessageId LIMIT 1")
    suspend fun findByClientMessageId(clientMessageId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): MessageEntity?

    @Query("SELECT MIN(seq) FROM messages WHERE conversationId = :conversationId AND seq IS NOT NULL")
    suspend fun minSeq(conversationId: String): Int?

    @Query("SELECT MAX(seq) FROM messages WHERE conversationId = :conversationId AND seq IS NOT NULL")
    suspend fun maxSeq(conversationId: String): Int?

    /** Newest confirmed sequence per conversation, used to pull missed messages. */
    @Query("SELECT conversationId, MAX(seq) AS maxSeq FROM messages WHERE seq IS NOT NULL GROUP BY conversationId")
    suspend fun maxSeqByConversation(): List<ConversationCheckpoint>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status, serverId = COALESCE(:serverId, serverId), errorCode = :errorCode WHERE id = :id")
    suspend fun updateStatus(id: String, status: MessageStatus, serverId: String?, errorCode: String?)

    @Query("UPDATE messages SET status = 'READ' WHERE conversationId = :conversationId AND senderId = :senderId AND seq IS NOT NULL AND seq <= :upToSeq AND status IN ('SENT', 'DELIVERED')")
    suspend fun markOwnRead(conversationId: String, senderId: String, upToSeq: Int)

    /** Removes server-confirmed rows so a fresh history page can replace them. */
    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND status IN ('SENT', 'DELIVERED', 'READ')")
    suspend fun deleteSynced(conversationId: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteByConversation(conversationId: String)

    /** Removes server chat messages on sign-out and keeps local nearby chat history. */
    @Query("DELETE FROM messages WHERE conversationId NOT IN (SELECT id FROM conversations WHERE isNearby = 1)")
    suspend fun clearServerMessages()
}

data class ConversationCheckpoint(val conversationId: String, val maxSeq: Int)

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE conversations ADD COLUMN peerLastReadSeq INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN seq INTEGER")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE conversations ADD COLUMN description TEXT")
        db.execSQL("ALTER TABLE conversations ADD COLUMN disappearingSeconds INTEGER")
        db.execSQL("ALTER TABLE conversations ADD COLUMN myRole TEXT")
        db.execSQL("ALTER TABLE conversations ADD COLUMN memberCount INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN kind TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN expiresAt INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentId TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentKind TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentFileName TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentContentType TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentSizeBytes INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachmentDurationMs INTEGER")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN editedAt INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN deletedAt INTEGER")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE conversations ADD COLUMN peerAvatar TEXT")
    }
}

@Database(
    entities = [ConversationEntity::class, MessageEntity::class],
    version = 5,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class NemotexDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    companion object {
        @Volatile
        private var instance: NemotexDatabase? = null

        fun getInstance(context: Context): NemotexDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NemotexDatabase::class.java,
                    "nemotex.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { instance = it }
            }
    }
}
