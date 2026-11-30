package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ErrorStateView
import com.example.ui.components.ProgressSheet
import com.example.ui.components.formatBytes
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.ContentsEffect
import com.example.ui.viewmodel.ContentsEvent
import com.example.ui.viewmodel.ContentsViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsScreen(
    onBack: () -> Unit,
    onOpenSlideshow: (zipPath: String, startIndex: Int) -> Unit,
    viewModel: ContentsViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val extractTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onEvent(ContentsEvent.ExtractAll(uri))
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ContentsEffect.NavigateToSlideshow ->
                    onOpenSlideshow(effect.zipPath, effect.startIndex)
                is ContentsEffect.ShowMessage ->
                    snackbarHostState.showSnackbar(effect.message)
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = state.zip?.displayName ?: "Archive Contents",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!state.loading && state.error == null) {
                            Text(
                                text = "${state.images.size} images · ${state.others.size} other files",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("contents_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.onEvent(ContentsEvent.ExtractToGallery) },
                        enabled = state.images.isNotEmpty(),
                        modifier = Modifier.testTag("contents_extract_gallery_button")
                    ) {
                        Icon(Icons.Filled.Collections, contentDescription = "Save images to Gallery")
                    }
                    IconButton(
                        onClick = { extractTreeLauncher.launch(null) },
                        enabled = state.zip != null,
                        modifier = Modifier.testTag("contents_extract_all_button")
                    ) {
                        Icon(Icons.Filled.Unarchive, contentDescription = "Extract all")
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                state.loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                state.error != null -> {
                    ErrorStateView(
                        message = state.error ?: "Unable to inspect archive.",
                        onRetry = { viewModel.onEvent(ContentsEvent.Retry) }
                    )
                }

                state.images.isEmpty() && state.others.isEmpty() -> {
                    EmptyStateView(
                        title = "Empty Archive",
                        body = "This ZIP file does not contain any files."
                    )
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(DesignTokens.Spacing.md),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (state.images.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Images (${state.images.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(vertical = DesignTokens.Spacing.xs)
                                )
                            }
                            itemsIndexed(state.images, key = { _, item -> "img_${item.name}" }) { index, entry ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(DesignTokens.Radii.md),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .clickable { viewModel.onEvent(ContentsEvent.ImageTap(index)) }
                                        .testTag("contents_image_row_$index")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(DesignTokens.Spacing.sm),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.Image,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(modifier = Modifier.width(DesignTokens.Spacing.sm))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.name.substringAfterLast('/'),
                                                style = MaterialTheme.typography.bodyLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${entry.name} · ${formatBytes(entry.sizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "#${index + 1}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (state.others.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Other Files (${state.others.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = DesignTokens.Spacing.md, bottom = DesignTokens.Spacing.xs)
                                )
                            }
                            items(state.others, key = { "other_${it.name}" }) { entry ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(DesignTokens.Radii.md),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(DesignTokens.Spacing.sm),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.Description,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(DesignTokens.Spacing.sm))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.name.substringAfterLast('/'),
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = formatBytes(entry.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.extractProgress?.let { prog ->
        ProgressSheet(
            title = "Extracting ${state.zip?.displayName.orEmpty()}",
            progress = prog,
            onCancel = { viewModel.onEvent(ContentsEvent.CancelExtract) }
        )
    }
}
