package com.example.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object DesignTokens {
    object Colors {
        // Brand — warm champagne gold on obsidian
        val Champagne = Color(0xFFE9C58F)
        val ChampagneDeep = Color(0xFFB8843D)
        val ChampagneOn = Color(0xFF1E1508)
        val ChampagneContainerDark = Color(0xFF3A2C15)
        val ChampagneContainerLight = Color(0xFFF7E9D1)
        val RoseGold = Color(0xFFE6A189)
        val Mint = Color(0xFF7ED9B5)

        // Kept for existing call sites
        val AmberPrimary = Champagne
        val AmberOnPrimary = ChampagneOn
        val AmberContainerDark = ChampagneContainerDark
        val AmberContainerLight = ChampagneContainerLight
        val CoralSecondary = RoseGold
        val EmeraldMounted = Mint
        val RoseFavorite = Color(0xFFFF5A7A)
        val WarningAmber = Color(0xFFF5C451)
        val ErrorRed = Color(0xFFFF6B6B)

        // Dark surfaces (Obsidian)
        val DarkBackground = Color(0xFF07080B)
        val DarkSurface = Color(0xFF0D0F14)
        val DarkSurfaceVariant = Color(0xFF14171F)
        val DarkSurfaceElevated = Color(0xFF1B1F2A)
        val DarkSurfaceHighest = Color(0xFF232836)
        val DarkOutline = Color(0xFF2A2F3D)
        val DarkOutlineVariant = Color(0xFF1E222D)
        val DarkOnSurface = Color(0xFFF5F2EC)
        val DarkOnSurfaceMuted = Color(0xFF9BA1AF)

        // Light surfaces (Ivory)
        val LightBackground = Color(0xFFF7F5F0)
        val LightSurface = Color(0xFFFFFFFF)
        val LightSurfaceVariant = Color(0xFFEFECE6)
        val LightSurfaceElevated = Color(0xFFE7E2D9)
        val LightSurfaceHighest = Color(0xFFDDD7CB)
        val LightOutline = Color(0xFFD8D2C6)
        val LightOutlineVariant = Color(0xFFE8E3DA)
        val LightOnSurface = Color(0xFF14151A)
        val LightOnSurfaceMuted = Color(0xFF5E6371)

        // Slideshow scrims
        val SlideshowBackdrop = Color(0xFF000000)
        val ScrimDark = Color(0xD9050608)
    }

    object Spacing {
        val xxs = 4.dp
        val xs = 8.dp
        val sm = 12.dp
        val md = 16.dp
        val lg = 24.dp
        val xl = 32.dp
        val xxl = 48.dp
        val screen = 20.dp
    }

    object Radii {
        val sm = 10.dp
        val md = 16.dp
        val lg = 22.dp
        val xl = 28.dp
        val pill = 999.dp
    }

    object Motion {
        val standardSpring = spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
        const val CHROME_AUTOHIDE_MS = 3000L
        const val SEARCH_DEBOUNCE_MS = 180L
        const val THUMB_FADE_MS = 260
    }
}
