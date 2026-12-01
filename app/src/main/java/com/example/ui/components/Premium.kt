package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.DesignTokens
import kotlin.math.abs

/** True when the current scheme is dark (used for a few tone decisions). */
@Composable
fun isDarkScheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Animated diagonal sheen used for skeletons and archives still being analysed. */
fun Modifier.shimmer(intensity: Float = 0.10f): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_progress"
    )
    val highlight = if (isDarkScheme()) Color.White else Color.Black
    drawWithContent {
        drawContent()
        val w = size.width
        val start = Offset(w * progress - w, 0f)
        val end = Offset(w * progress, size.height)
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.Transparent,
                    highlight.copy(alpha = intensity),
                    Color.Transparent
                ),
                start = start,
                end = end
            )
        )
    }
}

/** Subtle press-down scale for tappable cards. */
fun Modifier.pressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.97f): Modifier =
    composed {
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) pressedScale else 1f,
            animationSpec = tween(durationMillis = 140),
            label = "press_scale"
        )
        graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

/** Deterministic two-tone gradient per archive so placeholders feel designed, not empty. */
@Composable
fun coverGradient(seed: String): Brush {
    val dark = isDarkScheme()
    return remember(seed, dark) {
        val hue = (abs(seed.hashCode()) % 360).toFloat()
        val hue2 = (hue + 38f) % 360f
        if (dark) {
            Brush.linearGradient(
                listOf(
                    Color.hsl(hue, 0.32f, 0.24f),
                    Color.hsl(hue2, 0.38f, 0.11f)
                )
            )
        } else {
            Brush.linearGradient(
                listOf(
                    Color.hsl(hue, 0.42f, 0.86f),
                    Color.hsl(hue2, 0.36f, 0.72f)
                )
            )
        }
    }
}

/** Round, glassy icon button used in headers and overlays. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
    highlighted: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .pressScale(interaction, 0.92f)
            .clip(CircleShape)
            .background(if (highlighted) MaterialTheme.colorScheme.primary else container)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (highlighted) 0f else 0.9f),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (highlighted) MaterialTheme.colorScheme.onPrimary else tint,
            modifier = Modifier.size(size * 0.46f)
        )
    }
}

/** Pill-shaped filter chip with a filled champagne selected state. */
@Composable
fun PremiumChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    count: Int? = null,
) {
    val container by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(180),
        label = "chip_container"
    )
    val content by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(180),
        label = "chip_content"
    )
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .height(36.dp)
            .pressScale(interaction, 0.95f)
            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
            .background(container)
            .border(
                1.dp,
                if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(DesignTokens.Radii.pill)
            )
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = content
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = content.copy(alpha = 0.7f)
            )
        }
    }
}

/** Small uppercase eyebrow label ("YOUR LIBRARY"). */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium.copy(
            letterSpacing = 2.2.sp,
            fontWeight = FontWeight.Medium
        ),
        color = color,
        modifier = modifier
    )
}

/** Frosted dark pill used on top of artwork. */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    container: Color = Color.Black.copy(alpha = 0.48f),
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
            .background(container)
            .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(DesignTokens.Radii.pill))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    testTag: String? = null,
) {
    Row(
        modifier = modifier.let { if (testTag != null) it.testTag(testTag) else it },
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
    }
}
