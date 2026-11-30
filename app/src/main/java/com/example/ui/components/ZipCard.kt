package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ZipItem
import com.example.ui.theme.DesignTokens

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
    modifier: Modifier = Modifier
) {
    var thumbnail by remember(item.path, item.lastModified, item.sizeBytes, thumbnailPx) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(item.path, item.lastModified, item.sizeBytes, thumbnailPx, item.isVolumeMounted) {
        if (item.isVolumeMounted && item.hasCover && !item.isCorrupt && !item.isEncrypted) {
            thumbnail = loadThumbnail(item, thumbnailPx)
        } else {
            thumbnail = null
        }
    }

    val cardAlpha = if (item.isVolumeMounted) 1f else 0.45f
    val borderMod = if (isSelected) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(DesignTokens.Radii.md))
    } else {
        Modifier.border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(DesignTokens.Radii.md))
    }

    val talkBackDesc = buildString {
        append(item.displayName)
        append(", ${item.imageCount} images")
        append(", ${formatBytes(item.sizeBytes)}")
        if (item.favorite) append(", favorite")
        if (!item.isVolumeMounted) append(", storage unmounted")
        if (item.isCorrupt) append(", corrupted archive")
        if (item.isEncrypted) append(", password protected")
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .alpha(cardAlpha)
            .then(borderMod)
            .clip(RoundedCornerShape(DesignTokens.Radii.md))
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress
            )
            .semantics(mergeDescendants = true) {
                contentDescription = talkBackDesc
            }
            .testTag("zip_card_${item.displayName}"),
        shape = RoundedCornerShape(DesignTokens.Radii.md),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.82f)
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ZipPlaceholderArtwork(item = item)
                }

                // Subtle bottom gradient scrim for readability
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                            )
                        )
                )

                // Top-left status badges (corrupt / encrypted / missing cover warning dot / unmounted)
                if (showBadges) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(DesignTokens.Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when {
                            item.isEncrypted -> StatusPill(
                                text = "Encrypted",
                                containerColor = DesignTokens.Colors.ErrorRed
                            )
                            item.isCorrupt -> StatusPill(
                                text = "Corrupt",
                                containerColor = DesignTokens.Colors.ErrorRed
                            )
                            !item.isVolumeMounted -> StatusPill(
                                text = "Unmounted",
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                            !item.hasCover -> Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(DesignTokens.Colors.WarningAmber)
                            )
                        }
                    }
                }

                // Top-right favorite or selection indicator
                if (selectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selected" else "Not selected",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(DesignTokens.Spacing.xs)
                            .size(24.dp)
                    )
                } else if (showBadges && item.favorite) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(DesignTokens.Spacing.xs)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = "Favorite",
                            tint = DesignTokens.Colors.RoseFavorite,
                            modifier = Modifier
                                .padding(5.dp)
                                .size(14.dp)
                        )
                    }
                }

                // Bottom-left volume badge + bottom-right count pill
                if (showBadges) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(DesignTokens.Spacing.xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(DesignTokens.Radii.sm)
                        ) {
                            Text(
                                text = volumeBadgeLabel(item.volumeId),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(DesignTokens.Radii.sm)
                        ) {
                            Text(
                                text = if (item.lastFrameIndex > 0 && item.imageCount > 0) {
                                    "${item.lastFrameIndex + 1}/${item.imageCount}"
                                } else {
                                    "${item.imageCount}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // Subtle reading progress bar along bottom edge when resumed mid-archive
                if (item.lastFrameIndex > 0 && item.imageCount > 1) {
                    val ratio = ((item.lastFrameIndex + 1).toFloat() / item.imageCount.toFloat()).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.45f))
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DesignTokens.Spacing.sm, vertical = DesignTokens.Spacing.xs)
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${formatBytes(item.sizeBytes)} · ${item.imageCount} imgs",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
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
    modifier: Modifier = Modifier
) {
    var thumbnail by remember(item.path, item.lastModified, item.sizeBytes, thumbnailPx) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(item.path, item.lastModified, item.sizeBytes, thumbnailPx, item.isVolumeMounted) {
        if (item.isVolumeMounted && item.hasCover && !item.isCorrupt && !item.isEncrypted) {
            thumbnail = loadThumbnail(item, thumbnailPx)
        } else {
            thumbnail = null
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (item.isVolumeMounted) 1f else 0.45f)
            .clip(RoundedCornerShape(DesignTokens.Radii.md))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .testTag("zip_row_${item.displayName}"),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        shape = RoundedCornerShape(DesignTokens.Radii.md)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DesignTokens.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(DesignTokens.Radii.sm))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ZipPlaceholderArtwork(item = item, compact = true)
                }
            }

            Spacer(modifier = Modifier.width(DesignTokens.Spacing.sm))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append("${item.imageCount} images · ${formatBytes(item.sizeBytes)}")
                        if (item.lastFrameIndex > 0) append(" · p.${item.lastFrameIndex + 1}")
                        if (!item.isVolumeMounted) append(" · Unmounted")
                        if (item.isCorrupt) append(" · Corrupt")
                        if (item.isEncrypted) append(" · Encrypted")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (showBadges) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (item.favorite) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = "Favorite",
                            tint = DesignTokens.Colors.RoseFavorite,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    StatusPill(
                        text = volumeBadgeLabel(item.volumeId),
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ZipPlaceholderArtwork(item: ZipItem, compact: Boolean = false) {
    val iconSize = if (compact) 24.dp else 36.dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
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
                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            },
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color = Color.White
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(DesignTokens.Radii.sm)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
