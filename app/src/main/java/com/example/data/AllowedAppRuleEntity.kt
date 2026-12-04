package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "allowed_app_rules")
data class AllowedAppRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val appName: String,
    val permissionMode: String,
    val iconKey: String,
    val isPermitted: Boolean,
    val isHighlighted: Boolean,
    val sortOrder: Int,
)

@Entity(tableName = "custom_allowed_apps")
data class CustomAllowedAppEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val addedAtMillis: Long,
)

