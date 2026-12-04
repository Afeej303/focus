package com.example.ui.components

import android.graphics.BlurMaskFilter
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperShadowDark
import com.example.ui.theme.VesperShadowDarkDeep
import com.example.ui.theme.VesperShadowLight
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerHighest
import com.example.ui.theme.VesperSurfaceContainerLow

enum class NeuDepth {
    Raised,
    RaisedSmall,
}

fun Modifier.neuRaised(
    cornerRadius: Dp = 20.dp,
    backgroundColor: Color = VesperSurfaceContainer,
    depth: NeuDepth = NeuDepth.Raised,
    isCircle: Boolean = false,
): Modifier = this.drawBehind {
    val lightOffsetPx = (if (depth == NeuDepth.Raised) -6.dp else -3.dp).toPx()
    val lightBlurPx = (if (depth == NeuDepth.Raised) 14.dp else 8.dp).toPx().coerceAtLeast(1f)
    val darkOffsetPx = (if (depth == NeuDepth.Raised) 7.dp else 4.dp).toPx()
    val darkBlurPx = (if (depth == NeuDepth.Raised) 16.dp else 10.dp).toPx().coerceAtLeast(1f)
    val radiusPx = if (isCircle) size.minDimension / 2f else cornerRadius.toPx()

    drawIntoCanvas { canvas ->
        val lightPaint = Paint().apply {
            asFrameworkPaint().apply {
                isAntiAlias = true
                color = VesperShadowLight.toArgb()
                maskFilter = BlurMaskFilter(lightBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }
        val darkPaint = Paint().apply {
            asFrameworkPaint().apply {
                isAntiAlias = true
                color = VesperShadowDark.toArgb()
                maskFilter = BlurMaskFilter(darkBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }

        if (isCircle) {
            val center = Offset(size.width / 2f, size.height / 2f)
            canvas.drawCircle(
                center = center + Offset(lightOffsetPx, lightOffsetPx),
                radius = radiusPx,
                paint = lightPaint,
            )
            canvas.drawCircle(
                center = center + Offset(darkOffsetPx, darkOffsetPx),
                radius = radiusPx,
                paint = darkPaint,
            )
        } else {
            canvas.drawRoundRect(
                left = lightOffsetPx,
                top = lightOffsetPx,
                right = size.width + lightOffsetPx,
                bottom = size.height + lightOffsetPx,
                radiusX = radiusPx,
                radiusY = radiusPx,
                paint = lightPaint,
            )
            canvas.drawRoundRect(
                left = darkOffsetPx,
                top = darkOffsetPx,
                right = size.width + darkOffsetPx,
                bottom = size.height + darkOffsetPx,
                radiusX = radiusPx,
                radiusY = radiusPx,
                paint = darkPaint,
            )
        }
    }

    if (isCircle) {
        drawCircle(color = backgroundColor)
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = 0.06f), Color.Transparent),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
            style = Stroke(width = 1.dp.toPx()),
        )
    } else {
        drawRoundRect(
            color = backgroundColor,
            cornerRadius = CornerRadius(radiusPx, radiusPx),
        )
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

fun Modifier.neuPressed(
    cornerRadius: Dp = 16.dp,
    backgroundColor: Color = VesperSurfaceContainerLow,
    isCircle: Boolean = false,
    strongRing: Boolean = false,
): Modifier = this.drawWithContent {
    val radiusPx = if (isCircle) size.minDimension / 2f else cornerRadius.toPx()
    val clip = Path().apply {
        if (isCircle) {
            addOval(Rect(Offset.Zero, size))
        } else {
            addRoundRect(
                RoundRect(
                    rect = Rect(Offset.Zero, size),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                )
            )
        }
    }

    clipPath(clip) {
        drawRect(color = backgroundColor)

        val darkShadowBlur = (if (strongRing) 12.dp else 9.dp).toPx().coerceAtLeast(1f)
        val lightHighlightBlur = (if (strongRing) 10.dp else 7.dp).toPx().coerceAtLeast(1f)
        val insetStroke = (if (strongRing) 7.dp else 5.dp).toPx()
        val insetShift = (if (strongRing) 4.dp else 3.dp).toPx()

        drawIntoCanvas { canvas ->
            val darkPaint = Paint().apply {
                asFrameworkPaint().apply {
                    isAntiAlias = true
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = insetStroke
                    color = (if (strongRing) VesperShadowDarkDeep else VesperShadowDark).toArgb()
                    maskFilter = BlurMaskFilter(darkShadowBlur, BlurMaskFilter.Blur.NORMAL)
                }
            }
            val lightPaint = Paint().apply {
                asFrameworkPaint().apply {
                    isAntiAlias = true
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = insetStroke
                    color = VesperShadowLight.toArgb()
                    maskFilter = BlurMaskFilter(lightHighlightBlur, BlurMaskFilter.Blur.NORMAL)
                }
            }

            // Top-left inner dark shadow
            canvas.drawRoundRect(
                left = -insetShift * 0.5f,
                top = -insetShift * 0.5f,
                right = size.width + insetShift * 1.4f,
                bottom = size.height + insetShift * 1.4f,
                radiusX = radiusPx,
                radiusY = radiusPx,
                paint = darkPaint,
            )

            // Bottom-right inner subtle highlight
            canvas.drawRoundRect(
                left = -insetShift * 1.4f,
                top = -insetShift * 1.4f,
                right = size.width + insetShift * 0.5f,
                bottom = size.height + insetShift * 0.5f,
                radiusX = radiusPx,
                radiusY = radiusPx,
                paint = lightPaint,
            )
        }
    }

    drawContent()
}

@Composable
fun VesperToggleSwitch(
    checked: Boolean,
    onCheckedChange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) VesperPrimary else VesperSurfaceContainerLow,
        animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing),
        label = "toggle_track_color",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) VesperOnSurface else VesperSurfaceContainerHighest,
        animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing),
        label = "toggle_thumb_color",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing),
        label = "toggle_thumb_offset",
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = onCheckedChange,
            )
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(28.dp)
                .clip(CircleShape)
                .then(
                    if (checked) {
                        Modifier.background(trackColor, CircleShape)
                    } else {
                        Modifier.neuPressed(
                            cornerRadius = 14.dp,
                            backgroundColor = trackColor,
                        )
                    }
                )
                .padding(4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(20.dp)
                    .neuRaised(
                        backgroundColor = thumbColor,
                        depth = NeuDepth.RaisedSmall,
                        isCircle = true,
                    ),
            )
        }
    }
}
