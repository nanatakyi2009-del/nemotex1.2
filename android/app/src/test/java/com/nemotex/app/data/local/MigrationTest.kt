package com.nemotex.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Runs the real Room migrations on a real SQLite file through Robolectric.
 * Room also validates the migrated schema when it opens the file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    private lateinit var context: Context
    private var database: NemotexDatabase? = null
    private val dbName = "migration-test.db"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(dbName)
    }

    /** Builds the exact schema Room created at version 1 and adds old rows. */
    private fun createVersion1Database() {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `conversations` (" +
                "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `lastMessagePreview` TEXT, " +
                "`lastMessageAt` INTEGER, `unreadCount` INTEGER NOT NULL, " +
                "`isGroup` INTEGER NOT NULL, `isNearby` INTEGER NOT NULL, " +
                "`isSms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `messages` (" +
                "`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, " +
                "`clientMessageId` TEXT NOT NULL, `senderId` TEXT NOT NULL, " +
                "`body` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "`serverId` TEXT, `errorCode` TEXT, PRIMARY KEY(`id`))",
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_messages_conversationId` ON `messages` (`conversationId`)",
        )
        sqlite.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_messages_clientMessageId` ON `messages` (`clientMessageId`)",
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_messages_status` ON `messages` (`status`)",
        )
        sqlite.execSQL(
            "INSERT INTO conversations (id, title, lastMessagePreview, lastMessageAt, " +
                "unreadCount, isGroup, isNearby, isSms) " +
                "VALUES ('conv-1', 'Bob', 'Hi', 1000, 2, 0, 0, 0)",
        )
        sqlite.execSQL(
            "INSERT INTO messages (id, conversationId, clientMessageId, senderId, body, " +
                "status, createdAt, serverId, errorCode) " +
                "VALUES ('m1', 'conv-1', 'c-1', 'peer', 'Hi', 'DELIVERED', 1000, 'srv-1', NULL)",
        )
        sqlite.version = 1
        sqlite.close()
    }

    /** Builds the exact schema Room created at version 2 and adds rows. */
    private fun createVersion2Database() {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `conversations` (" +
                "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `lastMessagePreview` TEXT, " +
                "`lastMessageAt` INTEGER, `unreadCount` INTEGER NOT NULL, " +
                "`isGroup` INTEGER NOT NULL, `isNearby` INTEGER NOT NULL, " +
                "`isSms` INTEGER NOT NULL, `peerLastReadSeq` INTEGER, PRIMARY KEY(`id`))",
        )
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `messages` (" +
                "`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, " +
                "`clientMessageId` TEXT NOT NULL, `senderId` TEXT NOT NULL, " +
                "`body` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "`serverId` TEXT, `errorCode` TEXT, `seq` INTEGER, PRIMARY KEY(`id`))",
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_messages_conversationId` ON `messages` (`conversationId`)",
        )
        sqlite.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_messages_clientMessageId` ON `messages` (`clientMessageId`)",
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_messages_status` ON `messages` (`status`)",
        )
        sqlite.execSQL(
            "INSERT INTO conversations (id, title, lastMessagePreview, lastMessageAt, " +
                "unreadCount, isGroup, isNearby, isSms, peerLastReadSeq) " +
                "VALUES ('conv-2', 'Team', NULL, 2000, 1, 1, 0, 0, 5)",
        )
        sqlite.execSQL(
            "INSERT INTO messages (id, conversationId, clientMessageId, senderId, body, " +
                "status, createdAt, serverId, errorCode, seq) " +
                "VALUES ('m2', 'conv-2', 'c-2', 'peer', 'Hello', 'DELIVERED', 2000, 'srv-2', NULL, 5)",
        )
        sqlite.version = 2
        sqlite.close()
    }

    /** Opening the database runs the migrations and Room checks the schema. */
    private fun openMigrated(): NemotexDatabase =
        Room.databaseBuilder(context.applicationContext, NemotexDatabase::class.java, dbName)
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
            )
            .allowMainThreadQueries()
            .build()
            .also { database = it }

    @Test
    fun migration1To3KeepsOldRowsAndAddsNewColumns() = runBlocking {
        createVersion1Database()
        val db = openMigrated()

        val conversation = db.conversationDao().findById("conv-1")
        assertNotNull(conversation)
        assertEquals("Bob", conversation!!.title)
        assertEquals("Hi", conversation.lastMessagePreview)
        assertEquals(2, conversation.unreadCount)
        assertNull(conversation.peerLastReadSeq)
        assertNull(conversation.description)
        assertNull(conversation.disappearingSeconds)
        assertNull(conversation.myRole)
        assertNull(conversation.memberCount)
        assertNull(conversation.peerAvatar)

        val message = db.messageDao().findByClientMessageId("c-1")
        assertNotNull(message)
        assertEquals("Hi", message!!.body)
        assertEquals(MessageStatus.DELIVERED, message.status)
        assertEquals("srv-1", message.serverId)
        assertNull(message.seq)
        assertNull(message.kind)
        assertNull(message.expiresAt)
        assertNull(message.attachmentId)
        assertNull(message.editedAt)
        assertNull(message.deletedAt)

        assertEquals(6, db.openHelper.readableDatabase.version)
    }

    @Test
    fun migration2To3KeepsRowsAndAddsGroupAndAttachmentColumns() = runBlocking {
        createVersion2Database()
        val db = openMigrated()

        val conversation = db.conversationDao().findById("conv-2")
        assertNotNull(conversation)
        assertEquals("Team", conversation!!.title)
        assertEquals(5, conversation.peerLastReadSeq)
        assertNull(conversation.myRole)

        val message = db.messageDao().findByClientMessageId("c-2")
        assertNotNull(message)
        assertEquals(5, message!!.seq)
        assertNull(message.attachmentFileName)
        assertNull(message.editedAt)
        assertNull(conversation.peerAvatar)

        assertEquals(6, db.openHelper.readableDatabase.version)
    }

    @Test
    fun migratedDatabaseAcceptsNewColumns() = runBlocking {
        createVersion1Database()
        val db = openMigrated()

        val conversation = db.conversationDao().findById("conv-1")!!
        db.conversationDao().upsert(
            conversation.copy(
                peerLastReadSeq = 5,
                disappearingSeconds = 3600,
                myRole = "OWNER",
                memberCount = 4,
                peerAvatar = "{\"background\":\"navy\"}",
            ),
        )
        val message = db.messageDao().findByClientMessageId("c-1")!!
        db.messageDao().upsert(
            message.copy(
                seq = 5,
                kind = "AUDIO",
                expiresAt = 9999L,
                attachmentId = "att-1",
                attachmentKind = "AUDIO",
                attachmentFileName = "voice.m4a",
                attachmentContentType = "audio/mp4",
                attachmentSizeBytes = 2048L,
                attachmentDurationMs = 4200L,
                editedAt = 8000L,
                deletedAt = null,
            ),
        )

        val stored = db.conversationDao().findById("conv-1")!!
        assertEquals(5, stored.peerLastReadSeq)
        assertEquals(3600, stored.disappearingSeconds)
        assertEquals("OWNER", stored.myRole)
        assertEquals(4, stored.memberCount)
        assertEquals("{\"background\":\"navy\"}", stored.peerAvatar)

        val storedMessage = db.messageDao().findByClientMessageId("c-1")!!
        assertEquals(5, storedMessage.seq)
        assertEquals("AUDIO", storedMessage.kind)
        assertEquals(9999L, storedMessage.expiresAt)
        assertEquals("att-1", storedMessage.attachmentId)
        assertEquals(4200L, storedMessage.attachmentDurationMs)
        assertEquals(8000L, storedMessage.editedAt)
        assertNull(storedMessage.deletedAt)
    }
}
