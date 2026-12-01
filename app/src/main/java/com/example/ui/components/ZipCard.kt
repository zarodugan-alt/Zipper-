package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ZipItem
import com.example.ui.theme.DesignTokens

private fun ZipItem.canHaveThumbnail(): Boolean =
    isVolumeMounted && !isCorrupt && !isEncrypted && (hasCover || !inspected)

/**
 * Holds a card's cover bitmap. The memory cache is consulted synchronously so recycled cards
 * draw instantly; misses are decoded off the main thread and faded in.
 */
@Composable
private fun rememberCover(
    item: ZipItem,
    px: Int,
    peek: (ZipItem, Int) -> Bitmap?,
    load: suspend (ZipItem, Int) -> Bitmap?,
): Pair<Bitmap?, Boolean> {
    val key = remember(item.path, item.lastModified, item.sizeBytes, px) { Any() }
    var bitmap by remember(key) {
        mutableStateOf(if (item.canHaveThumbnail()) peek(item, px) else null)
    }
    // Instant when it came from the cache; fade only freshly decoded covers.
    val fromCache = remember(key) { bitmap != null }
    LaunchedEffect(key, item.isVolumeMounted, item.inspected, item.hasCover) {
        if (!item.canHaveThumbnail()) {
            bitmap = null
        } else if (bitmap == null && item.inspected) {
            bitmap = load(item, px)
        }
    }
    return bitmap to fromCache
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZipGridCard(
    item: ZipItem,
    thumbnailPx: Int,
    showFilename: Boolean,
    showBadges: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    loadThumbnail: suspend (ZipItem, Int) -> Bitmap?,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    peekThumbnail: (ZipItem, Int) -> Bitmap? = { _, _ -> null },
) {
    val (thumbnail, fromCache) = rememberCover(item, thumbnailPx, peekThumbnail, loadThumbnail)
    val shape = RoundedCornerShape(DesignTokens.Radii.lg)
    val interaction = remember { MutableInteractionSource() }

    val talkBackDesc = buildString {
        append(item.displayName)
        if (item.inspected) append(", ${item.imageCount} images") else append(", analysing")
        append(", ${formatBytes(item.sizeBytes)}")
        if (item.favorite) append(", favorite")
        if (!item.isVolumeMounted) append(", storage unmounted")
        if (item.isCorrupt) append(", corrupted archive")
        if (item.isEncrypted) append(", password protected")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (item.isVolumeMounted) 1f else 0.45f)
            .pressScale(interaction)
            .semantics(mergeDescendants = true) { contentDescription = talkBackDesc }
            .testTag("zip_card_${item.displayName}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.74f)
                .clip(shape)
                .background(coverGradient(item.path))
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    shape = shape
                )
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    onClick = onTap,
                    onLongClick = onLongPress
                )
        ) {
            if (thumbnail != null) {
                val fade = remember(thumbnail) { Animatable(if (fromCache) 1f else 0f) }
                LaunchedEffect(thumbnail) {
                    fade.animateTo(1f, tween(DesignTokens.Motion.THUMB_FADE_MS))
                }
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = fade.value }
                )
            } else {
                PlaceholderArt(item = item, compact = false)
            }

            // Cinematic bottom scrim
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.42f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.78f)
                        )
                    )
            )

            if (showBadges) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when {
                        item.isEncrypted -> StatusPill("Locked", DesignTokens.Colors.ErrorRed)
                        item.isCorrupt -> StatusPill("Damaged", DesignTokens.Colors.ErrorRed)
                        !item.isVolumeMounted -> StatusPill("Offline", Color.Black.copy(alpha = 0.6f))
                        !item.inspected -> Unit
                        !item.hasCover -> Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(DesignTokens.Colors.WarningAmber)
                        )
                    }
                }
            }

            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(24.dp)
                )
            } else if (showBadges && item.favorite) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = "Favorite",
                        tint = DesignTokens.Colors.RoseFavorite,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // Bottom meta row on the artwork
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        !item.inspected -> "Analysing…"
                        item.lastFrameIndex > 0 && item.imageCount > 0 ->
                            "${item.lastFrameIndex + 1} / ${item.imageCount}"
                        else -> "${item.imageCount} images"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                if (showBadges) {
                    GlassPill {
                        Text(
                            text = volumeBadgeLabel(item.volumeId),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }

            if (item.lastFrameIndex > 0 && item.imageCount > 1) {
                val ratio = ((item.lastFrameIndex + 1).toFloat() / item.imageCount).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter)
                        .background(Color.White.copy(alpha = 0.18f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(ratio)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }

        if (showFilename) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            Text(
                text = formatBytes(item.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZipListRow(
    item: ZipItem,
    thumbnailPx: Int,
    showBadges: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    loadThumbnail: suspend (ZipItem, Int) -> Bitmap?,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    peekThumbnail: (ZipItem, Int) -> Bitmap? = { _, _ -> null },
) {
    val (thumbnail, _) = rememberCover(item, thumbnailPx, peekThumbnail, loadThumbnail)
    val shape = RoundedCornerShape(DesignTokens.Radii.md)
    val interaction = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (item.isVolumeMounted) 1f else 0.45f)
            .pressScale(interaction, 0.985f)
            .clip(shape)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(),
                onClick = onTap,
                onLongClick = onLongPress
            )
            .padding(10.dp)
            .testTag("zip_row_${item.displayName}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 54.dp, height = 70.dp)
                .clip(RoundedCornerShape(DesignTokens.Radii.sm))
                .background(coverGradient(item.path))
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                PlaceholderArt(item = item, compact = true)
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = buildString {
                    if (item.inspected) append("${item.imageCount} images") else append("Analysing…")
                    append("  ·  ${formatBytes(item.sizeBytes)}")
                    if (item.lastFrameIndex > 0) append("  ·  p.${item.lastFrameIndex + 1}")
                    if (!item.isVolumeMounted) append("  ·  Offline")
                    if (item.isCorrupt) append("  ·  Damaged")
                    if (item.isEncrypted) append("  ·  Locked")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.lastFrameIndex > 0 && item.imageCount > 1) {
                Spacer(Modifier.height(8.dp))
                val ratio = ((item.lastFrameIndex + 1).toFloat() / item.imageCount).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showBadges && item.favorite) {
                    Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = "Favorite",
                        tint = DesignTokens.Colors.RoseFavorite,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (showBadges) {
                    Text(
                        text = volumeBadgeLabel(item.volumeId).uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/** Large "Continue watching" card used on the home rail. */
@Composable
fun ContinueCard(
    item: ZipItem,
    thumbnailPx: Int,
    loadThumbnail: suspend (ZipItem, Int) -> Bitmap?,
    peekThumbnail: (ZipItem, Int) -> Bitmap?,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (thumbnail, _) = rememberCover(item, thumbnailPx, peekThumbnail, loadThumbnail)
    val shape = RoundedCornerShape(DesignTokens.Radii.lg)
    val interaction = remember { MutableInteractionSource() }
    val ratio = if (item.imageCount > 0) {
        ((item.lastFrameIndex + 1).toFloat() / item.imageCount).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = modifier
            .width(260.dp)
            .height(150.dp)
            .pressScale(interaction)
            .clip(shape)
            .background(coverGradient(item.path))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .combinedClickableCompat(interaction, onTap)
            .testTag("continue_card_${item.displayName}")
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            PlaceholderArt(item = item, compact = false)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.82f),
                        0.75f to Color.Black.copy(alpha = 0.15f),
                        1f to Color.Transparent
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
                .fillMaxWidth(0.72f)
        ) {
            Text(
                text = item.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${item.lastFrameIndex + 1} of ${item.imageCount}  ·  ${(ratio * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.75f)
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(ratio)
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = "Resume",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(
    interaction: MutableInteractionSource,
    onTap: () -> Unit,
): Modifier = this.then(
    Modifier.combinedClickable(
        interactionSource = interaction,
        indication = null,
        onClick = onTap
    )
)

@Composable
private fun PlaceholderArt(item: ZipItem, compact: Boolean) {
    val pending = !item.inspected && item.isVolumeMounted
    Box(
        modifier = Modifier
            .fillMaxSize()
            .let { if (pending) it.shimmer(0.12f) else it },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = when {
                item.isEncrypted -> Icons.Filled.Lock
                item.isCorrupt -> Icons.Filled.BrokenImage
                !item.isVolumeMounted -> Icons.Filled.SdStorage
                else -> Icons.Filled.FolderZip
            },
            contentDescription = null,
            tint = when {
                item.isEncrypted || item.isCorrupt -> DesignTokens.Colors.ErrorRed
                else -> Color.White.copy(alpha = 0.55f)
            },
            modifier = Modifier.size(if (compact) 22.dp else 34.dp)
        )
        if (!compact) {
            Text(
                text = item.displayName.take(1).uppercase(),
                style = MaterialTheme.typography.displayMedium,
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 28.dp)
            )
        }
    }
}

@Composable
private fun StatusPill(text: String, containerColor: Color, contentColor: Color = Color.White) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor
        )
    }
}
