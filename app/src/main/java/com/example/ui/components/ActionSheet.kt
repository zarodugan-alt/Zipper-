package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ZipItem
import com.example.ui.theme.DesignTokens

private enum class PendingTreeAction { COPY, MOVE, EXTRACT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZipActionSheet(
    target: ZipItem,
    onDismiss: () -> Unit,
    onPlaySlideshow: (ZipItem) -> Unit,
    onStartFromBeginning: (ZipItem) -> Unit = onPlaySlideshow,
    onOpenContents: (ZipItem) -> Unit,
    onToggleFavorite: (ZipItem) -> Unit,
    onRename: (ZipItem) -> Unit,
    onShare: (ZipItem) -> Unit,
    onCopy: (ZipItem, Uri) -> Unit,
    onMove: (ZipItem, Uri) -> Unit,
    onExtract: (ZipItem, Uri) -> Unit,
    onExtractToGallery: (ZipItem) -> Unit,
    onInfo: (ZipItem) -> Unit,
    onDelete: (ZipItem) -> Unit,
) {
    var pendingAction by remember { mutableStateOf<PendingTreeAction?>(null) }

    val treeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val action = pendingAction
        pendingAction = null
        if (uri != null && action != null) {
            when (action) {
                PendingTreeAction.COPY -> onCopy(target, uri)
                PendingTreeAction.MOVE -> onMove(target, uri)
                PendingTreeAction.EXTRACT -> onExtract(target, uri)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = DesignTokens.Spacing.lg)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Spacing.lg, vertical = DesignTokens.Spacing.sm)
            ) {
                Text(
                    text = target.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${target.imageCount} images · ${formatBytes(target.sizeBytes)} · ${volumeBadgeLabel(target.volumeId)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = DesignTokens.Spacing.xs))

            ActionRow(
                icon = Icons.Filled.PlayArrow,
                label = if (target.lastFrameIndex > 0) {
                    "Resume Slideshow (Frame ${target.lastFrameIndex + 1})"
                } else {
                    "Start Slideshow"
                },
                tag = "action_slideshow",
                onClick = { onPlaySlideshow(target) }
            )
            if (target.lastFrameIndex > 0) {
                ActionRow(
                    icon = Icons.Filled.RestartAlt,
                    label = "Start from Frame 1",
                    tag = "action_restart_slideshow",
                    onClick = { onStartFromBeginning(target) }
                )
            }
            ActionRow(
                icon = Icons.Filled.FolderOpen,
                label = "Browse Archive Contents",
                tag = "action_contents",
                onClick = { onOpenContents(target) }
            )
            ActionRow(
                icon = if (target.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                label = if (target.favorite) "Remove from Favorites" else "Add to Favorites",
                tint = if (target.favorite) DesignTokens.Colors.RoseFavorite else MaterialTheme.colorScheme.onSurface,
                tag = "action_favorite",
                onClick = { onToggleFavorite(target) }
            )
            ActionRow(
                icon = Icons.Filled.DriveFileRenameOutline,
                label = "Rename",
                tag = "action_rename",
                onClick = { onRename(target) }
            )
            ActionRow(
                icon = Icons.Filled.Share,
                label = "Share Archive",
                tag = "action_share",
                onClick = { onShare(target) }
            )
            ActionRow(
                icon = Icons.Filled.FileCopy,
                label = "Copy to…",
                tag = "action_copy",
                onClick = {
                    pendingAction = PendingTreeAction.COPY
                    treeLauncher.launch(null)
                }
            )
            ActionRow(
                icon = Icons.AutoMirrored.Filled.DriveFileMove,
                label = "Move to…",
                tag = "action_move",
                onClick = {
                    pendingAction = PendingTreeAction.MOVE
                    treeLauncher.launch(null)
                }
            )
            ActionRow(
                icon = Icons.Filled.Unarchive,
                label = "Extract All to Folder…",
                tag = "action_extract",
                onClick = {
                    pendingAction = PendingTreeAction.EXTRACT
                    treeLauncher.launch(null)
                }
            )
            ActionRow(
                icon = Icons.Filled.Collections,
                label = "Extract Images to Gallery",
                tag = "action_extract_gallery",
                onClick = { onExtractToGallery(target) }
            )
            ActionRow(
                icon = Icons.Filled.Info,
                label = "Archive Details",
                tag = "action_info",
                onClick = { onInfo(target) }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = DesignTokens.Spacing.xs))

            ActionRow(
                icon = Icons.Filled.Delete,
                label = "Delete Archive",
                tint = MaterialTheme.colorScheme.error,
                tag = "action_delete",
                onClick = { onDelete(target) }
            )
        }
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    tag: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Spacing.lg, vertical = DesignTokens.Spacing.sm)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(DesignTokens.Spacing.md))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint
        )
    }
}
