package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val FreeVidDarkColorScheme = darkColorScheme(
    primary = IndigoPrimary,
    onPrimary = Color.White,
    primaryContainer = IndigoPressed.copy(alpha = 0.35f),
    onPrimaryContainer = TextPrimary,
    secondary = VioletSecondary,
    onSecondary = Color.White,
    secondaryContainer = VioletSecondary.copy(alpha = 0.20f),
    onSecondaryContainer = TextPrimary,
    tertiary = CyanHighlight,
    onTertiary = DeepSlateBg,
    background = DeepSlateBg,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = DeepSlateBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceHigh,
    surfaceContainerHigh = SlateSurfaceHighest,
    surfaceContainerHighest = SlateSurfaceHighest,
    outline = SlateBorder,
    outlineVariant = SlateBorder.copy(alpha = 0.6f),
    error = CoralError,
    onError = Color.White,
    errorContainer = CoralContainer,
    onErrorContainer = TextPrimary
)

val FreeVidShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FreeVidTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = FreeVidDarkColorScheme,
        typography = Typography,
        shapes = FreeVidShapes,
        content = content
    )
}
