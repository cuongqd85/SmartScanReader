package com.smartscan.reader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.ThemeMode

private val LightColors = lightColorScheme(
    primary = TealPrimaryLight,
    onPrimary = OnTealPrimaryLight,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = OnTealContainerLight,
    secondary = SlateSecondaryLight,
    onSecondary = OnSlateSecondaryLight,
    secondaryContainer = SlateContainerLight,
    onSecondaryContainer = OnSlateContainerLight,
    tertiary = AmberTertiaryLight,
    onTertiary = OnAmberTertiaryLight,
    tertiaryContainer = AmberContainerLight,
    onTertiaryContainer = OnAmberContainerLight,
    background = PaperBackgroundLight,
    onBackground = InkOnBackgroundLight,
    surface = SurfaceLight,
    onSurface = InkOnBackgroundLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceContainerLowest = SurfaceContainerLowestLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight
)

private val DarkColors = darkColorScheme(
    primary = TealPrimaryDark,
    onPrimary = OnTealPrimaryDark,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = OnTealContainerDark,
    secondary = SlateSecondaryDark,
    onSecondary = OnSlateSecondaryDark,
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = OnSlateContainerDark,
    tertiary = AmberTertiaryDark,
    onTertiary = OnAmberTertiaryDark,
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = OnAmberContainerDark,
    background = PaperBackgroundDark,
    onBackground = InkOnBackgroundDark,
    surface = SurfaceDark,
    onSurface = InkOnBackgroundDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceContainerLowest = SurfaceContainerLowestDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark
)

val SepiaReaderColors = lightColorScheme(
    primary = SepiaAccent,
    onPrimary = SepiaOnAccent,
    primaryContainer = SepiaHighlightContainer,
    onPrimaryContainer = SepiaOnHighlightContainer,
    secondary = SepiaInkSecondary,
    onSecondary = SepiaOnAccent,
    secondaryContainer = SepiaTranslationSurface,
    onSecondaryContainer = SepiaOnTranslationSurface,
    tertiary = SepiaAccent,
    onTertiary = SepiaOnAccent,
    tertiaryContainer = SepiaSpeakingContainer,
    onTertiaryContainer = SepiaOnSpeakingContainer,
    background = SepiaPaperBackground,
    onBackground = SepiaInkPrimary,
    surface = SepiaCardSurface,
    onSurface = SepiaInkPrimary,
    surfaceVariant = SepiaToolbarSurface,
    onSurfaceVariant = SepiaInkSecondary,
    surfaceContainerLowest = SepiaCardSurface,
    surfaceContainerLow = SepiaPaperBackground,
    surfaceContainer = SepiaToolbarSurface,
    surfaceContainerHigh = SepiaHighlightContainer,
    outline = SepiaOutline,
    outlineVariant = SepiaOutlineVariant
)

private val SmartScanShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

fun resolveDarkTheme(themeMode: ThemeMode, systemInDarkTheme: Boolean): Boolean {
    return when (themeMode) {
        ThemeMode.SYSTEM -> systemInDarkTheme
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
}

@Composable
fun SmartScanReaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = SmartScanTypography,
        shapes = SmartScanShapes,
        content = content
    )
}

@Composable
fun SepiaReaderTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = SepiaReaderColors,
        typography = SmartScanTypography,
        shapes = SmartScanShapes,
        content = content
    )
}
