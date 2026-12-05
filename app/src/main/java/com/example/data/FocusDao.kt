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

    @Query("SELECT * FROM app_rules ORDER BY packageName ASC")
    fun getAllPackageRules(): Flow<List<AppRule>>

    @Query("SELECT * FROM app_rules ORDER BY packageName ASC")
    suspend fun getAllPackageRulesOnce(): List<AppRule>

    @Query("SELECT * FROM app_rules WHERE packageName = :packageName LIMIT 1")
    suspend fun getPackageRule(packageName: String): AppRule?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackageRule(rule: AppRule)

    @Query("DELETE FROM app_rules WHERE packageName = :packageName")
    suspend fun deletePackageRule(packageName: String)

    @Query("SELECT * FROM custom_allowed_apps ORDER BY appName COLLATE NOCASE ASC, packageName ASC")
    fun getAllCustomAllowedApps(): Flow<List<CustomAllowedAppEntity>>

    @Query("SELECT * FROM custom_allowed_apps ORDER BY appName COLLATE NOCASE ASC, packageName ASC")
    suspend fun getAllCustomAllowedAppsOnce(): List<CustomAllowedAppEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomAllowedApp(app: CustomAllowedAppEntity)

    @Query("DELETE FROM custom_allowed_apps WHERE packageName = :packageName")
    suspend fun deleteCustomAllowedApp(packageName: String)

    @Query("SELECT * FROM blocked_domains ORDER BY domain COLLATE NOCASE ASC")
    fun getAllBlockedDomains(): Flow<List<BlockedDomainEntity>>

    @Query("SELECT * FROM blocked_domains ORDER BY domain COLLATE NOCASE ASC")
    suspend fun getAllBlockedDomainsOnce(): List<BlockedDomainEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBlockedDomain(domain: BlockedDomainEntity)

    @Query("DELETE FROM blocked_domains WHERE domain = :domain")
    suspend fun deleteBlockedDomain(domain: String)
}

