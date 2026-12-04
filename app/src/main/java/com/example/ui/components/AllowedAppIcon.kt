package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.ui.graphics.vector.ImageVector

fun iconForAppKey(iconKey: String): ImageVector = when (iconKey) {
    "notes" -> Icons.Outlined.EditNote
    "audio" -> Icons.Outlined.Headphones
    "calendar" -> Icons.Outlined.CalendarToday
    "phone" -> Icons.Outlined.Call
    "messages" -> Icons.Outlined.ChatBubbleOutline
    "maps" -> Icons.Outlined.Map
    "camera" -> Icons.Outlined.PhotoCamera
    else -> Icons.Outlined.Schedule
}
