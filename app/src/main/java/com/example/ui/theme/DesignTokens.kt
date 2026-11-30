package com.example.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object DesignTokens {
    object Colors {
        // Brand & Accents
        val AmberPrimary = Color(0xFFF59E0B)
        val AmberOnPrimary = Color(0xFF1A1100)
        val AmberContainerDark = Color(0xFF452B00)
        val AmberContainerLight = Color(0xFFFEF3C7)
        val CoralSecondary = Color(0xFFEA580C)
        val EmeraldMounted = Color(0xFF10B981)
        val RoseFavorite = Color(0xFFF43F5E)
        val WarningAmber = Color(0xFFFBBF24)
        val ErrorRed = Color(0xFFEF4444)

        // Dark surfaces (Archival Studio)
        val DarkBackground = Color(0xFF0E1015)
        val DarkSurface = Color(0xFF151821)
        val DarkSurfaceVariant = Color(0xFF1E222E)
        val DarkSurfaceElevated = Color(0xFF262B3A)
        val DarkOutline = Color(0xFF33394B)
        val DarkOnSurface = Color(0xFFF1F5F9)
        val DarkOnSurfaceMuted = Color(0xFF94A3B8)

        // Light surfaces (Warm Archival Paper)
        val LightBackground = Color(0xFFFAF8F5)
        val LightSurface = Color(0xFFFFFFFF)
        val LightSurfaceVariant = Color(0xFFF1EDE6)
        val LightSurfaceElevated = Color(0xFFE7E1D6)
        val LightOutline = Color(0xFFD6CFC2)
        val LightOnSurface = Color(0xFF171A21)
        val LightOnSurfaceMuted = Color(0xFF5E6573)

        // Slideshow scrims
        val SlideshowBackdrop = Color(0xFF050608)
        val ScrimDark = Color(0xCC0B0D12)
    }

    object Spacing {
        val xxs = 4.dp
        val xs = 8.dp
        val sm = 12.dp
        val md = 16.dp
        val lg = 24.dp
        val xl = 32.dp
        val xxl = 48.dp
    }

    object Radii {
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
        val xl = 24.dp
        val pill = 999.dp
    }

    object Motion {
        val standardSpring = spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
        const val CHROME_AUTOHIDE_MS = 3000L
        const val SEARCH_DEBOUNCE_MS = 200L
    }
}
