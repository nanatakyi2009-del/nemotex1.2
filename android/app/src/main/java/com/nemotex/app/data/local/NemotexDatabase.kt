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

    /** Marks a queued row FAILED only while no server confirmation exists. */
    @Query(
        "UPDATE messages SET status = 'FAILED', errorCode = :errorCode " +
            "WHERE id = :id AND serverId IS NULL AND status IN ('PENDING', 'SENDING')",
    )
    suspend fun markFailedIfUnconfirmed(id: String, errorCode: String?): Int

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

@Dao
interface FallbackDao {
    @Query("SELECT * FROM fallback_attempts WHERE messageId = :messageId ORDER BY createdAt ASC")
    suspend fun attemptsForMessage(messageId: String): List<FallbackAttemptEntity>

    @Query("SELECT * FROM fallback_attempts WHERE conversationId = :conversationId ORDER BY createdAt DESC")
    suspend fun attemptsForConversation(conversationId: String): List<FallbackAttemptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAttempt(attempt: FallbackAttemptEntity)

    @Query("SELECT * FROM fallback_policies WHERE conversationId = :conversationId")
    suspend fun policy(conversationId: String): FallbackPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPolicy(policy: FallbackPolicyEntity)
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

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `fallback_attempts` (" +
                "`id` TEXT NOT NULL, `messageId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, " +
                "`route` TEXT NOT NULL, `state` TEXT NOT NULL, `providerMessageId` TEXT, " +
                "`idempotencyKey` TEXT NOT NULL, `consentRecorded` INTEGER NOT NULL DEFAULT 0, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fallback_attempts_messageId` ON `fallback_attempts` (`messageId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fallback_attempts_conversationId` ON `fallback_attempts` (`conversationId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fallback_attempts_createdAt` ON `fallback_attempts` (`createdAt`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `fallback_policies` (" +
                "`conversationId` TEXT NOT NULL, `internetEnabled` INTEGER NOT NULL DEFAULT 1, " +
                "`nearbyEnabled` INTEGER NOT NULL DEFAULT 0, `smsEnabled` INTEGER NOT NULL DEFAULT 0, " +
                "`requireSmsApproval` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`conversationId`))",
        )
    }
}

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        FallbackAttemptEntity::class,
        FallbackPolicyEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class NemotexDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun fallbackDao(): FallbackDao

    companion object {
        @Volatile
        private var instance: NemotexDatabase? = null

        fun getInstance(context: Context): NemotexDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NemotexDatabase::class.java,
                    "nemotex.db",
                ).addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                ).build().also { instance = it }
            }
    }
}
