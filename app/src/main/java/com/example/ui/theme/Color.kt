package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.model.AppColorTheme

// Fallback / Ocean Teal palette (signature default)
val FallbackPrimaryLight = Color(0xFF006970)
val FallbackOnPrimaryLight = Color(0xFFFFFFFF)
val FallbackPrimaryContainerLight = Color(0xFF8FF2FB)
val FallbackOnPrimaryContainerLight = Color(0xFF002022)

val FallbackSecondaryLight = Color(0xFF39656B)
val FallbackOnSecondaryLight = Color(0xFFFFFFFF)
val FallbackSecondaryContainerLight = Color(0xFFBCEBF2)
val FallbackOnSecondaryContainerLight = Color(0xFF001F24)

val FallbackTertiaryLight = Color(0xFF875200)
val FallbackOnTertiaryLight = Color(0xFFFFFFFF)
val FallbackTertiaryContainerLight = Color(0xFFFFDDB7)
val FallbackOnTertiaryContainerLight = Color(0xFF2B1700)

val FallbackBackgroundLight = Color(0xFFF4FAFB)
val FallbackSurfaceLight = Color(0xFFF4FAFB)
val FallbackSurfaceVariantLight = Color(0xFFDAE4E6)
val FallbackOnSurfaceLight = Color(0xFF161D1E)
val FallbackOnSurfaceVariantLight = Color(0xFF3F484A)

val FallbackPrimaryDark = Color(0xFF6DD5DF)
val FallbackOnPrimaryDark = Color(0xFF00363B)
val FallbackPrimaryContainerDark = Color(0xFF004F55)
val FallbackOnPrimaryContainerDark = Color(0xFF8FF2FB)

val FallbackSecondaryDark = Color(0xFFA0CFD6)
val FallbackOnSecondaryDark = Color(0xFF00363D)
val FallbackSecondaryContainerDark = Color(0xFF1F4D53)
val FallbackOnSecondaryContainerDark = Color(0xFFBCEBF2)

val FallbackTertiaryDark = Color(0xFFFFB964)
val FallbackOnTertiaryDark = Color(0xFF482900)
val FallbackTertiaryContainerDark = Color(0xFF673D00)
val FallbackOnTertiaryContainerDark = Color(0xFFFFDDB7)

val FallbackBackgroundDark = Color(0xFF0E1516)
val FallbackSurfaceDark = Color(0xFF0E1516)
val FallbackSurfaceVariantDark = Color(0xFF3F484A)
val FallbackOnSurfaceDark = Color(0xFFDEE3E5)
val FallbackOnSurfaceVariantDark = Color(0xFFBEC8CA)

private fun oceanTealLight() = lightColorScheme(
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

private fun oceanTealDark() = darkColorScheme(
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

private fun cobaltLight() = lightColorScheme(
    primary = Color(0xFF2850A7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF535E78),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E2FF),
    onSecondaryContainer = Color(0xFF101B32),
    tertiary = Color(0xFF006878),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFABEDFF),
    onTertiaryContainer = Color(0xFF001F26),
    background = Color(0xFFF6F8FE),
    surface = Color(0xFFF6F8FE),
    surfaceVariant = Color(0xFFE0E4F0),
    onSurface = Color(0xFF171B24),
    onSurfaceVariant = Color(0xFF434857)
)

private fun cobaltDark() = darkColorScheme(
    primary = Color(0xFFAEC6FF),
    onPrimary = Color(0xFF002D6F),
    primaryContainer = Color(0xFF0D3A8C),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFFBBC6E4),
    onSecondary = Color(0xFF253048),
    secondaryContainer = Color(0xFF3B4760),
    onSecondaryContainer = Color(0xFFD8E2FF),
    tertiary = Color(0xFF5FD4EC),
    onTertiary = Color(0xFF003640),
    tertiaryContainer = Color(0xFF004E5C),
    onTertiaryContainer = Color(0xFFABEDFF),
    background = Color(0xFF0E121B),
    surface = Color(0xFF0E121B),
    surfaceVariant = Color(0xFF434857),
    onSurface = Color(0xFFE1E4EF),
    onSurfaceVariant = Color(0xFFC2C7D6)
)

private fun amethystLight() = lightColorScheme(
    primary = Color(0xFF6A3FA0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFECDCFF),
    onPrimaryContainer = Color(0xFF24005A),
    secondary = Color(0xFF635972),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9DCF9),
    onSecondaryContainer = Color(0xFF1F172C),
    tertiary = Color(0xFF8C4962),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD9E4),
    onTertiaryContainer = Color(0xFF3A071E),
    background = Color(0xFFFAF7FD),
    surface = Color(0xFFFAF7FD),
    surfaceVariant = Color(0xFFE7E0EE),
    onSurface = Color(0xFF1C1921),
    onSurfaceVariant = Color(0xFF494452)
)

private fun amethystDark() = darkColorScheme(
    primary = Color(0xFFD4BBFF),
    onPrimary = Color(0xFF3B0E70),
    primaryContainer = Color(0xFF512786),
    onPrimaryContainer = Color(0xFFECDCFF),
    secondary = Color(0xFFCCC0DD),
    onSecondary = Color(0xFF342C42),
    secondaryContainer = Color(0xFF4B425A),
    onSecondaryContainer = Color(0xFFE9DCF9),
    tertiary = Color(0xFFFFB0CB),
    onTertiary = Color(0xFF551C34),
    tertiaryContainer = Color(0xFF70324A),
    onTertiaryContainer = Color(0xFFFFD9E4),
    background = Color(0xFF130F1A),
    surface = Color(0xFF130F1A),
    surfaceVariant = Color(0xFF494452),
    onSurface = Color(0xFFE6E1ED),
    onSurfaceVariant = Color(0xFFCAC3D3)
)

private fun forestSageLight() = lightColorScheme(
    primary = Color(0xFF216944),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA7F3C2),
    onPrimaryContainer = Color(0xFF002111),
    secondary = Color(0xFF4D6354),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD0E8D5),
    onSecondaryContainer = Color(0xFF0B1F14),
    tertiary = Color(0xFF6B5B1E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF5DF92),
    onTertiaryContainer = Color(0xFF221B00),
    background = Color(0xFFF4FAF5),
    surface = Color(0xFFF4FAF5),
    surfaceVariant = Color(0xFFDAE5DC),
    onSurface = Color(0xFF161D18),
    onSurfaceVariant = Color(0xFF404942)
)

private fun forestSageDark() = darkColorScheme(
    primary = Color(0xFF8CD7A7),
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF00522F),
    onPrimaryContainer = Color(0xFFA7F3C2),
    secondary = Color(0xFFB4CCB9),
    onSecondary = Color(0xFF203528),
    secondaryContainer = Color(0xFF364C3D),
    onSecondaryContainer = Color(0xFFD0E8D5),
    tertiary = Color(0xFFD8C378),
    onTertiary = Color(0xFF392F00),
    tertiaryContainer = Color(0xFF524405),
    onTertiaryContainer = Color(0xFFF5DF92),
    background = Color(0xFF0E1510),
    surface = Color(0xFF0E1510),
    surfaceVariant = Color(0xFF404942),
    onSurface = Color(0xFFDEE4DF),
    onSurfaceVariant = Color(0xFFBEC9C0)
)

private fun sunsetAmberLight() = lightColorScheme(
    primary = Color(0xFF8F4E00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDCBC),
    onPrimaryContainer = Color(0xFF2E1500),
    secondary = Color(0xFF725A44),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFDDCC1),
    onSecondaryContainer = Color(0xFF281808),
    tertiary = Color(0xFF4D662A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFEED2),
    onTertiaryContainer = Color(0xFF121F02),
    background = Color(0xFFFFF8F2),
    surface = Color(0xFFFFF8F2),
    surfaceVariant = Color(0xFFEEDFD0),
    onSurface = Color(0xFF211A13),
    onSurfaceVariant = Color(0xFF514437)
)

private fun sunsetAmberDark() = darkColorScheme(
    primary = Color(0xFFFFB96E),
    onPrimary = Color(0xFF4C2700),
    primaryContainer = Color(0xFF6D3A00),
    onPrimaryContainer = Color(0xFFFFDCBC),
    secondary = Color(0xFFE0C0A6),
    onSecondary = Color(0xFF402C19),
    secondaryContainer = Color(0xFF58422E),
    onSecondaryContainer = Color(0xFFFDDCC1),
    tertiary = Color(0xFFB3D188),
    onTertiary = Color(0xFF223604),
    tertiaryContainer = Color(0xFF364E15),
    onTertiaryContainer = Color(0xFFCFEED2),
    background = Color(0xFF18120C),
    surface = Color(0xFF18120C),
    surfaceVariant = Color(0xFF514437),
    onSurface = Color(0xFFECE0D5),
    onSurfaceVariant = Color(0xFFD5C3B3)
)

private fun crimsonRoseLight() = lightColorScheme(
    primary = Color(0xFFA02749),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFD9DF),
    onPrimaryContainer = Color(0xFF3F0015),
    secondary = Color(0xFF75565B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFD9DF),
    onSecondaryContainer = Color(0xFF2C1519),
    tertiary = Color(0xFF7A592A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDAE),
    onTertiaryContainer = Color(0xFF2B1800),
    background = Color(0xFFFFF8F8),
    surface = Color(0xFFFFF8F8),
    surfaceVariant = Color(0xFFF0DDE0),
    onSurface = Color(0xFF22191A),
    onSurfaceVariant = Color(0xFF524345)
)

private fun crimsonRoseDark() = darkColorScheme(
    primary = Color(0xFFFFB1C1),
    onPrimary = Color(0xFF630A27),
    primaryContainer = Color(0xFF820C33),
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = Color(0xFFE4BDC2),
    onSecondary = Color(0xFF43292E),
    secondaryContainer = Color(0xFF5B3F44),
    onSecondaryContainer = Color(0xFFFFD9DF),
    tertiary = Color(0xFFECC087),
    onTertiary = Color(0xFF462C02),
    tertiaryContainer = Color(0xFF604215),
    onTertiaryContainer = Color(0xFFFFDDAE),
    background = Color(0xFF191113),
    surface = Color(0xFF191113),
    surfaceVariant = Color(0xFF524345),
    onSurface = Color(0xFFEFDFE1),
    onSurfaceVariant = Color(0xFFD6C2C4)
)

fun paletteFor(theme: AppColorTheme, darkTheme: Boolean): ColorScheme = when (theme) {
    AppColorTheme.DYNAMIC, AppColorTheme.OCEAN_TEAL -> if (darkTheme) oceanTealDark() else oceanTealLight()
    AppColorTheme.COBALT_INDIGO -> if (darkTheme) cobaltDark() else cobaltLight()
    AppColorTheme.AMETHYST -> if (darkTheme) amethystDark() else amethystLight()
    AppColorTheme.FOREST_SAGE -> if (darkTheme) forestSageDark() else forestSageLight()
    AppColorTheme.SUNSET_AMBER -> if (darkTheme) sunsetAmberDark() else sunsetAmberLight()
    AppColorTheme.CRIMSON_ROSE -> if (darkTheme) crimsonRoseDark() else crimsonRoseLight()
}
