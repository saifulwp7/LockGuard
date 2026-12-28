package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.LockGuardDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StartupCrashTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun coldStart_rendersDashboardWithoutCrash() {
        composeRule.waitForIdle()
        assertNotNull(composeRule.activity)
    }

    @Test
    fun roomMigration_fromV1ToV3_usingProductionDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("lockguard_database.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `intruder_events` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                `failedAttemptsCount` INTEGER NOT NULL,
                `photoPath` TEXT,
                `source` TEXT NOT NULL,
                `cameraFacing` TEXT NOT NULL,
                `emailStatus` TEXT NOT NULL,
                `recipientEmail` TEXT,
                `errorDetail` TEXT,
                `deviceModel` TEXT NOT NULL
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            INSERT INTO `intruder_events`
            (`timestamp`, `failedAttemptsCount`, `photoPath`, `source`, `cameraFacing`, `emailStatus`, `recipientEmail`, `errorDetail`, `deviceModel`)
            VALUES (1700000000000, 1, NULL, 'TEST_CAPTURE', 'FRONT', 'SENT', 'a@b.com', NULL, 'Test')
            """.trimIndent()
        )
        raw.version = 1
        raw.close()

        // Reset INSTANCE via reflection to force reopening migrated DB
        val field = LockGuardDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        (field.get(null) as? LockGuardDatabase)?.close()
        field.set(null, null)

        val db = LockGuardDatabase.getInstance(context)
        val events = db.intruderEventDao().observeAll().first()
        assertEquals(1, events.size)
        assertEquals("NONE", events[0].driveStatus)
    }

    @Test
    fun roomMigration_fromV2ToV3_usingProductionDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("lockguard_database.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `intruder_events` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                `failedAttemptsCount` INTEGER NOT NULL,
                `photoPath` TEXT,
                `source` TEXT NOT NULL,
                `cameraFacing` TEXT NOT NULL,
                `emailStatus` TEXT NOT NULL,
                `recipientEmail` TEXT,
                `errorDetail` TEXT,
                `deviceModel` TEXT NOT NULL,
                `driveStatus` TEXT NOT NULL,
                `driveFileId` TEXT,
                `driveWebLink` TEXT
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            INSERT INTO `intruder_events`
            (`timestamp`, `failedAttemptsCount`, `photoPath`, `source`, `cameraFacing`, `emailStatus`, `recipientEmail`, `errorDetail`, `deviceModel`, `driveStatus`, `driveFileId`, `driveWebLink`)
            VALUES (1700000000000, 1, NULL, 'TEST_CAPTURE', 'FRONT', 'SENT', 'a@b.com', NULL, 'Test', 'NONE', NULL, NULL)
            """.trimIndent()
        )
        raw.version = 2
        raw.close()

        val field = LockGuardDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        (field.get(null) as? LockGuardDatabase)?.close()
        field.set(null, null)

        val db = LockGuardDatabase.getInstance(context)
        val events = db.intruderEventDao().observeAll().first()
        assertEquals(1, events.size)
        assertEquals(null, events[0].locationName)
    }

    @Test
    fun roomDatabase_recoversFromMismatchedSchema() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("lockguard_database.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL("CREATE TABLE `intruder_events` (`id` INTEGER PRIMARY KEY NOT NULL, `bad_col` TEXT)")
        raw.version = 2
        raw.close()

        val field = LockGuardDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        (field.get(null) as? LockGuardDatabase)?.close()
        field.set(null, null)

        val db = LockGuardDatabase.getInstance(context)
        val events = db.intruderEventDao().observeAll().first()
        assertEquals(0, events.size)
    }
}
