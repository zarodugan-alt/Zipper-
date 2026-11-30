package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import com.example.data.settings.ThemeMode

private val ZipSlideDarkScheme = darkColorScheme(
    primary = DesignTokens.Colors.AmberPrimary,
    onPrimary = DesignTokens.Colors.AmberOnPrimary,
    primaryContainer = DesignTokens.Colors.AmberContainerDark,
    onPrimaryContainer = DesignTokens.Colors.AmberContainerLight,
    secondary = DesignTokens.Colors.CoralSecondary,
    onSecondary = DesignTokens.Colors.DarkOnSurface,
    tertiary = DesignTokens.Colors.EmeraldMounted,
    background = DesignTokens.Colors.DarkBackground,
    onBackground = DesignTokens.Colors.DarkOnSurface,
    surface = DesignTokens.Colors.DarkSurface,
    onSurface = DesignTokens.Colors.DarkOnSurface,
    surfaceVariant = DesignTokens.Colors.DarkSurfaceVariant,
    onSurfaceVariant = DesignTokens.Colors.DarkOnSurfaceMuted,
    surfaceContainerHigh = DesignTokens.Colors.DarkSurfaceElevated,
    outline = DesignTokens.Colors.DarkOutline,
    error = DesignTokens.Colors.ErrorRed,
    onError = DesignTokens.Colors.DarkOnSurface
)

private val ZipSlideLightScheme = lightColorScheme(
    primary = DesignTokens.Colors.AmberPrimary,
    onPrimary = DesignTokens.Colors.AmberOnPrimary,
    primaryContainer = DesignTokens.Colors.AmberContainerLight,
    onPrimaryContainer = DesignTokens.Colors.AmberContainerDark,
    secondary = DesignTokens.Colors.CoralSecondary,
    onSecondary = DesignTokens.Colors.LightSurface,
    tertiary = DesignTokens.Colors.EmeraldMounted,
    background = DesignTokens.Colors.LightBackground,
    onBackground = DesignTokens.Colors.LightOnSurface,
    surface = DesignTokens.Colors.LightSurface,
    onSurface = DesignTokens.Colors.LightOnSurface,
    surfaceVariant = DesignTokens.Colors.LightSurfaceVariant,
    onSurfaceVariant = DesignTokens.Colors.LightOnSurfaceMuted,
    surfaceContainerHigh = DesignTokens.Colors.LightSurfaceElevated,
    outline = DesignTokens.Colors.LightOutline,
    error = DesignTokens.Colors.ErrorRed,
    onError = DesignTokens.Colors.LightSurface
)

private val ZipSlideShapes = Shapes(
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

    MaterialTheme(
        colorScheme = if (isDark) ZipSlideDarkScheme else ZipSlideLightScheme,
        typography = ZipSlideTypography,
        shapes = ZipSlideShapes,
        content = content
    )
}
