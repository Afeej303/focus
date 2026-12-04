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
