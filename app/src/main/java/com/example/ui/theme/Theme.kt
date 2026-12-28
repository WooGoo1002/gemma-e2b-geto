package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val FallbackDarkScheme = darkColorScheme(
    primary = FallbackPrimaryDark,
    onPrimary = FallbackOnPrimaryDark,
    primaryContainer = FallbackPrimaryContainerDark,
    onPrimaryContainer = FallbackOnPrimaryContainerDark,
    secondary = FallbackSecondaryDark,
    onSecondary = FallbackOnSecondaryDark,
    secondaryContainer = FallbackSecondaryContainerDark,
    onSecondaryContainer = FallbackOnSecondaryContainerDark,
    tertiary = FallbackTertiaryDark,
    onTertiary = FallbackOnTertiaryDark,
    tertiaryContainer = FallbackTertiaryContainerDark,
    onTertiaryContainer = FallbackOnTertiaryContainerDark,
    background = FallbackBackgroundDark,
    surface = FallbackSurfaceDark,
    surfaceVariant = FallbackSurfaceVariantDark,
    onSurface = FallbackOnSurfaceDark,
    onSurfaceVariant = FallbackOnSurfaceVariantDark
)

private val FallbackLightScheme = lightColorScheme(
    primary = FallbackPrimaryLight,
    onPrimary = FallbackOnPrimaryLight,
    primaryContainer = FallbackPrimaryContainerLight,
    onPrimaryContainer = FallbackOnPrimaryContainerLight,
    secondary = FallbackSecondaryLight,
    onSecondary = FallbackOnSecondaryLight,
    secondaryContainer = FallbackSecondaryContainerLight,
    onSecondaryContainer = FallbackOnSecondaryContainerLight,
    tertiary = FallbackTertiaryLight,
    onTertiary = FallbackOnTertiaryLight,
    tertiaryContainer = FallbackTertiaryContainerLight,
    onTertiaryContainer = FallbackOnTertiaryContainerLight,
    background = FallbackBackgroundLight,
    surface = FallbackSurfaceLight,
    surfaceVariant = FallbackSurfaceVariantLight,
    onSurface = FallbackOnSurfaceLight,
    onSurfaceVariant = FallbackOnSurfaceVariantLight
)

val EdgeTuneShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun EdgeTuneTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FallbackDarkScheme
        else -> FallbackLightScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = EdgeTuneShapes,
        content = content
    )
}
