package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [FocusScheduleEntity::class, AllowedAppRuleEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class VesperFocusDatabase : RoomDatabase() {
    abstract fun focusDao(): FocusDao

    companion object {
        @Volatile
        private var INSTANCE: VesperFocusDatabase? = null

        fun getInstance(context: Context): VesperFocusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VesperFocusDatabase::class.java,
                    "vesper_focus.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
