package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VesperDarkColorScheme = darkColorScheme(
    primary = VesperPrimary,
    onPrimary = VesperOnPrimary,
    primaryContainer = VesperPrimaryContainer,
    onPrimaryContainer = VesperOnPrimaryContainer,
    secondary = VesperSecondary,
    onSecondary = VesperOnSecondary,
    background = VesperSurface,
    onBackground = VesperOnSurface,
    surface = VesperSurface,
    onSurface = VesperOnSurface,
    surfaceDim = VesperSurfaceDim,
    surfaceBright = VesperSurfaceBright,
    surfaceContainerLowest = VesperSurfaceContainerLowest,
    surfaceContainerLow = VesperSurfaceContainerLow,
    surfaceContainer = VesperSurfaceContainer,
    surfaceContainerHigh = VesperSurfaceContainerHigh,
    surfaceContainerHighest = VesperSurfaceContainerHighest,
    onSurfaceVariant = VesperOnSurfaceVariant,
    outline = VesperOutline,
    outlineVariant = VesperOutlineVariant,
    error = VesperError,
    onError = VesperOnError,
)

val VesperShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun VesperFocusTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = VesperDarkColorScheme,
        typography = VesperTypography,
        shapes = VesperShapes,
        content = content,
    )
}
