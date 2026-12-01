package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.settings.ThemeMode

private val C = DesignTokens.Colors

private val ZipSlideDarkScheme = darkColorScheme(
    primary = C.Champagne,
    onPrimary = C.ChampagneOn,
    primaryContainer = C.ChampagneContainerDark,
    onPrimaryContainer = C.ChampagneContainerLight,
    secondary = C.RoseGold,
    onSecondary = C.ChampagneOn,
    secondaryContainer = C.DarkSurfaceElevated,
    onSecondaryContainer = C.DarkOnSurface,
    tertiary = C.Mint,
    onTertiary = C.ChampagneOn,
    background = C.DarkBackground,
    onBackground = C.DarkOnSurface,
    surface = C.DarkSurface,
    onSurface = C.DarkOnSurface,
    surfaceVariant = C.DarkSurfaceVariant,
    onSurfaceVariant = C.DarkOnSurfaceMuted,
    surfaceContainerLowest = C.DarkBackground,
    surfaceContainerLow = C.DarkSurface,
    surfaceContainer = C.DarkSurfaceVariant,
    surfaceContainerHigh = C.DarkSurfaceElevated,
    surfaceContainerHighest = C.DarkSurfaceHighest,
    surfaceBright = C.DarkSurfaceHighest,
    inverseSurface = C.DarkOnSurface,
    inverseOnSurface = C.DarkBackground,
    outline = C.DarkOutline,
    outlineVariant = C.DarkOutlineVariant,
    error = C.ErrorRed,
    onError = C.ChampagneOn,
    scrim = C.DarkBackground
)

private val ZipSlideLightScheme = lightColorScheme(
    primary = C.ChampagneDeep,
    onPrimary = C.LightSurface,
    primaryContainer = C.ChampagneContainerLight,
    onPrimaryContainer = C.ChampagneContainerDark,
    secondary = C.RoseGold,
    onSecondary = C.LightSurface,
    secondaryContainer = C.LightSurfaceVariant,
    onSecondaryContainer = C.LightOnSurface,
    tertiary = Color(0xFF2E9E78),
    background = C.LightBackground,
    onBackground = C.LightOnSurface,
    surface = C.LightSurface,
    onSurface = C.LightOnSurface,
    surfaceVariant = C.LightSurfaceVariant,
    onSurfaceVariant = C.LightOnSurfaceMuted,
    surfaceContainerLowest = C.LightSurface,
    surfaceContainerLow = C.LightBackground,
    surfaceContainer = C.LightSurfaceVariant,
    surfaceContainerHigh = C.LightSurfaceElevated,
    surfaceContainerHighest = C.LightSurfaceHighest,
    surfaceBright = C.LightSurface,
    inverseSurface = C.LightOnSurface,
    inverseOnSurface = C.LightBackground,
    outline = C.LightOutline,
    outlineVariant = C.LightOutlineVariant,
    error = Color(0xFFD64545),
    onError = C.LightSurface
)

private val ZipSlideShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(DesignTokens.Radii.sm),
    medium = RoundedCornerShape(DesignTokens.Radii.md),
    large = RoundedCornerShape(DesignTokens.Radii.lg),
    extraLarge = RoundedCornerShape(DesignTokens.Radii.xl)
)

@Composable
fun ZipSlideTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    // Keep status/navigation bar icons legible against our backgrounds.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = if (isDark) ZipSlideDarkScheme else ZipSlideLightScheme,
        typography = ZipSlideTypography,
        shapes = ZipSlideShapes,
        content = content
    )
}
