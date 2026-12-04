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
        PendingAppRuleChange::class,
    ],
    version = 2,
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

        fun getInstance(context: Context): VesperFocusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VesperFocusDatabase::class.java,
                    "vesper_focus.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
