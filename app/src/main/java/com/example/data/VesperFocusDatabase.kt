package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FocusScheduleEntity::class,
        AllowedAppRuleEntity::class,
        AppRule::class,
        CustomAllowedAppEntity::class,
        BlockedDomainEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
@TypeConverters(AppRuleConverters::class)
abstract class VesperFocusDatabase : RoomDatabase() {
    abstract fun focusDao(): FocusDao

    companion object {
        @Volatile
        private var INSTANCE: VesperFocusDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_rules` (
                        `packageName` TEXT NOT NULL,
                        `mode` TEXT NOT NULL,
                        `limitMinutes` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_app_rule_changes` (
                        `packageName` TEXT NOT NULL,
                        `isRemoval` INTEGER NOT NULL,
                        `targetMode` TEXT,
                        `targetLimitMinutes` INTEGER,
                        `requestedAtMillis` INTEGER NOT NULL,
                        `effectiveAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `pending_app_rule_changes`")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_allowed_apps` (
                        `packageName` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `addedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `focus_schedules` ADD COLUMN `oneTimeStartMillis` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `app_rules` ADD COLUMN `blockWebsite` INTEGER NOT NULL DEFAULT 1",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `blocked_domains` (
                        `domain` TEXT NOT NULL,
                        PRIMARY KEY(`domain`)
                    )
                    """.trimIndent(),
                )
            }
        }

        fun getInstance(context: Context): VesperFocusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VesperFocusDatabase::class.java,
                    "vesper_focus.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
