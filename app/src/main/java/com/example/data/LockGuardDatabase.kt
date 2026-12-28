package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [IntruderEventEntity::class], version = 3, exportSchema = false)
abstract class LockGuardDatabase : RoomDatabase() {
    abstract fun intruderEventDao(): IntruderEventDao

    companion object {
        @Volatile
        private var INSTANCE: LockGuardDatabase? = null

        private const val CREATE_V3_TABLE_SQL = """
            CREATE TABLE IF NOT EXISTS `%TABLE%` (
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
                `driveWebLink` TEXT,
                `locationName` TEXT,
                `latitude` REAL,
                `longitude` REAL
            )
        """

        private val EXPECTED_V3_COLUMNS = setOf(
            "id",
            "timestamp",
            "failedAttemptsCount",
            "photoPath",
            "source",
            "cameraFacing",
            "emailStatus",
            "recipientEmail",
            "errorDetail",
            "deviceModel",
            "driveStatus",
            "driveFileId",
            "driveWebLink",
            "locationName",
            "latitude",
            "longitude"
        )

        private fun existingColumns(db: SupportSQLiteDatabase, table: String): Map<String, ColumnInfo> {
            val cols = mutableMapOf<String, ColumnInfo>()
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                val typeIdx = cursor.getColumnIndex("type")
                val notNullIdx = cursor.getColumnIndex("notnull")
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name != null) {
                        val type = if (typeIdx >= 0) cursor.getString(typeIdx).orEmpty().uppercase() else ""
                        val notNull = if (notNullIdx >= 0) cursor.getInt(notNullIdx) == 1 else false
                        cols[name] = ColumnInfo(name, type, notNull)
                    }
                }
            }
            return cols
        }

        private data class ColumnInfo(val name: String, val type: String, val notNull: Boolean)

        /**
         * Ensures `intruder_events` matches the exact v3 Room entity schema.
         * Preserves existing rows whenever compatible columns are present, and
         * cleanly recreates the table if an older APK left drifted/extra columns.
         */
        private fun rebuildToExactV3Schema(db: SupportSQLiteDatabase) {
            val existing = existingColumns(db, "intruder_events")
            if (existing.isEmpty()) {
                db.execSQL(CREATE_V3_TABLE_SQL.replace("%TABLE%", "intruder_events"))
                return
            }

            // Fast path: already matches all expected columns & types cleanly
            val matchesExpected = existing.keys == EXPECTED_V3_COLUMNS &&
                existing["id"]?.type == "INTEGER" &&
                existing["timestamp"]?.type == "INTEGER" &&
                existing["failedAttemptsCount"]?.type == "INTEGER" &&
                existing["latitude"]?.type == "REAL" &&
                existing["longitude"]?.type == "REAL"
            if (matchesExpected) return

            db.execSQL("DROP TABLE IF EXISTS `intruder_events_new`")
            db.execSQL(CREATE_V3_TABLE_SQL.replace("%TABLE%", "intruder_events_new"))

            fun expr(col: String, fallbackSql: String): String =
                if (col in existing) "COALESCE(`$col`, $fallbackSql)" else fallbackSql

            fun nullableExpr(col: String): String =
                if (col in existing) "`$col`" else "NULL"

            if ("id" in existing) {
                runCatching {
                    db.execSQL(
                        """
                        INSERT INTO `intruder_events_new` (
                            `id`, `timestamp`, `failedAttemptsCount`, `photoPath`, `source`,
                            `cameraFacing`, `emailStatus`, `recipientEmail`, `errorDetail`,
                            `deviceModel`, `driveStatus`, `driveFileId`, `driveWebLink`,
                            `locationName`, `latitude`, `longitude`
                        )
                        SELECT
                            `id`,
                            ${expr("timestamp", "0")},
                            ${expr("failedAttemptsCount", "1")},
                            ${nullableExpr("photoPath")},
                            ${expr("source", "'WRONG_UNLOCK'")},
                            ${expr("cameraFacing", "'FRONT'")},
                            ${expr("emailStatus", "'PENDING'")},
                            ${nullableExpr("recipientEmail")},
                            ${nullableExpr("errorDetail")},
                            ${expr("deviceModel", "''")},
                            ${expr("driveStatus", "'NONE'")},
                            ${nullableExpr("driveFileId")},
                            ${nullableExpr("driveWebLink")},
                            ${nullableExpr("locationName")},
                            ${nullableExpr("latitude")},
                            ${nullableExpr("longitude")}
                        FROM `intruder_events`
                        """.trimIndent()
                    )
                }
            }

            db.execSQL("DROP TABLE IF EXISTS `intruder_events`")
            db.execSQL("ALTER TABLE `intruder_events_new` RENAME TO `intruder_events`")
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                rebuildToExactV3Schema(db)
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                rebuildToExactV3Schema(db)
            }
        }

        private val MIGRATION_1_3 = object : Migration(1, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                rebuildToExactV3Schema(db)
            }
        }

        fun getInstance(context: Context): LockGuardDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LockGuardDatabase::class.java,
                    "lockguard_database.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_1_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
