package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusDao {
    @Query("SELECT * FROM focus_schedules ORDER BY hour24 ASC, minute ASC, id ASC")
    fun getAllSchedules(): Flow<List<FocusScheduleEntity>>

    @Query("SELECT COUNT(*) FROM focus_schedules")
    suspend fun getScheduleCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedule(schedule: FocusScheduleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedules(schedules: List<FocusScheduleEntity>)

    @Update
    suspend fun updateSchedule(schedule: FocusScheduleEntity)

    @Query("DELETE FROM focus_schedules WHERE id = :id")
    suspend fun deleteScheduleById(id: Long)

    @Query("SELECT * FROM allowed_app_rules ORDER BY sortOrder ASC, id ASC")
    fun getAllAppRules(): Flow<List<AllowedAppRuleEntity>>

    @Query("SELECT * FROM allowed_app_rules WHERE isPermitted = 1 ORDER BY sortOrder ASC, id ASC")
    fun getPermittedAppRules(): Flow<List<AllowedAppRuleEntity>>

    @Query("SELECT COUNT(*) FROM allowed_app_rules")
    suspend fun getAppRuleCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAppRules(rules: List<AllowedAppRuleEntity>)

    @Update
    suspend fun updateAppRule(rule: AllowedAppRuleEntity)
}
