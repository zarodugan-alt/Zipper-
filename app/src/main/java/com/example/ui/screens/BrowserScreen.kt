package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.model.ScanProgress
import com.example.data.settings.SortBy
import com.example.data.settings.ViewMode
import com.example.data.settings.VolumeFilter
import com.example.ui.components.DeleteZipDialog
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ErrorStateView
import com.example.ui.components.ProgressSheet
import com.example.ui.components.RenameZipDialog
import com.example.ui.components.SkeletonGrid
import com.example.ui.components.ZipActionSheet
import com.example.ui.components.ZipGridCard
import com.example.ui.components.ZipInfoDialog
import com.example.ui.components.ZipListRow
import com.example.ui.components.emptySearchIcon
import com.example.ui.components.formatBytes
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.BrowserEffect
import com.example.ui.viewmodel.BrowserEvent
import com.example.ui.viewmodel.BrowserFilter
import com.example.ui.viewmodel.BrowserViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    onOpenSlideshow: (path: String, startIndex: Int) -> Unit,
    onOpenContents: (path: String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStorage: () -> Unit,
    onRequireOnboarding: () -> Unit,
    viewModel: BrowserViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSortMenu by remember { mutableStateOf(false) }
    var showViewMenu by remember { mutableStateOf(false) }
    var showVolumeMenu by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onEvent(BrowserEvent.CheckPermissions)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is BrowserEffect.NavigateToSlideshow ->
                    onOpenSlideshow(effect.path, effect.startIndex)
                is BrowserEffect.NavigateToContents ->
                    onOpenContents(effect.path)
                BrowserEffect.NavigateToOnboarding ->
                    onRequireOnboarding()
                is BrowserEffect.ShareZip -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, effect.uri)
                        putExtra(Intent.EXTRA_SUBJECT, effect.displayName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share ${effect.displayName}"))
                }
                is BrowserEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(effect.message)
                }
            }
        }
    }

    val totalBytes = remember(state.filtered) { state.filtered.sumOf { it.sizeBytes } }
    val volumeCount = remember(state.filtered) { state.filtered.map { it.volumeId }.distinct().size }
    val isScanning = state.scanProgress is ScanProgress.Scanning

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.selectionMode) {
                TopAppBar(
                    title = { Text("${state.selectedPaths.size} selected") },
                    navigationIcon = {
                        IconButton(
                            onClick = { viewModel.onEvent(BrowserEvent.ClearSelection) },
                            modifier = Modifier.testTag("clear_selection_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.onEvent(BrowserEvent.SelectAll) },
                            modifier = Modifier.testTag("select_all_button")
                        ) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(
                            onClick = { viewModel.onEvent(BrowserEvent.FavoriteSelected) },
                            modifier = Modifier.testTag("favorite_selected_button")
                        ) {
                            Icon(Icons.Filled.Favorite, contentDescription = "Favorite selected")
                        }
                        IconButton(
                            onClick = { viewModel.onEvent(BrowserEvent.DeleteSelected) },
                            modifier = Modifier.testTag("delete_selected_button")
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete selected")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.browser_title),
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Text(
                                text = "${state.filtered.size} archives · ${formatBytes(totalBytes)} · $volumeCount vol",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        Box {
                            IconButton(
                                onClick = { showViewMenu = true },
                                modifier = Modifier.testTag("view_mode_button")
                            ) {
                                Icon(Icons.Filled.GridView, contentDescription = "View mode")
                            }
                            DropdownMenu(
                                expanded = showViewMenu,
                                onDismissRequest = { showViewMenu = false }
                            ) {
                                ViewMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when (mode) {
                                                    ViewMode.GRID_SMALL -> "Small Grid"
                                                    ViewMode.GRID_MEDIUM -> "Medium Grid"
                                                    ViewMode.GRID_LARGE -> "Large Grid"
                                                    ViewMode.LIST -> "List"
                                                }
                                            )
                                        },
                                        trailingIcon = {
                                            if (state.settings.viewMode == mode) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        },
                                        onClick = {
                                            showViewMenu = false
                                            viewModel.onEvent(BrowserEvent.ViewModeChange(mode))
                                        }
                                    )
                                }
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.testTag("sort_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                SortBy.entries.forEach { sort ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when (sort) {
                                                    SortBy.NAME -> "Name"
                                                    SortBy.DATE_MODIFIED -> "Date Modified"
                                                    SortBy.DATE_CREATED -> "Date Created"
                                                    SortBy.SIZE -> "Size"
                                                    SortBy.IMAGE_COUNT -> "Image Count"
                                                    SortBy.RANDOM -> "Random"
                                                }
                                            )
                                        },
                                        trailingIcon = {
                                            if (state.settings.sortBy == sort) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        },
                                        onClick = {
                                            showSortMenu = false
                                            viewModel.onEvent(BrowserEvent.SortChange(sort))
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (state.settings.ascending) "Order: Ascending" else "Order: Descending") },
                                    trailingIcon = {
                                        Icon(
                                            if (state.settings.ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showSortMenu = false
                                        viewModel.onEvent(BrowserEvent.ToggleAscending)
                                    }
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenStorage,
                            modifier = Modifier.testTag("storage_button")
                        ) {
                            Icon(Icons.Filled.Storage, contentDescription = stringResource(R.string.action_storage))
                        }

                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("settings_button")
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.action_settings))
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!state.selectionMode) {
                FloatingActionButton(
                    onClick = { viewModel.onEvent(BrowserEvent.Rescan) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.testTag("rescan_fab")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_rescan))
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = isScanning) {
                val prog = state.scanProgress as? ScanProgress.Scanning
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (prog != null) {
                        Text(
                            text = "Scanning volumes (${prog.volumesDone}/${prog.volumesTotal}) · ${prog.found} found",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = DesignTokens.Spacing.md, vertical = 4.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.onEvent(BrowserEvent.SearchChange(it)) },
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onEvent(BrowserEvent.SearchChange("")) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(DesignTokens.Radii.pill),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Spacing.md, vertical = DesignTokens.Spacing.xs)
                    .testTag("search_input")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = DesignTokens.Spacing.md, vertical = DesignTokens.Spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrowserFilter.entries.forEach { filter ->
                    val label = when (filter) {
                        BrowserFilter.ALL -> "All"
                        BrowserFilter.FAVORITES -> "Favorites"
                        BrowserFilter.MISSING_COVER -> "No Cover"
                    }
                    FilterChip(
                        selected = state.activeFilter == filter,
                        onClick = { viewModel.onEvent(BrowserEvent.FilterChange(filter)) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Box {
                    FilterChip(
                        selected = state.settings.volumeFilter != VolumeFilter.ALL,
                        onClick = { showVolumeMenu = true },
                        label = {
                            Text(
                                when (state.settings.volumeFilter) {
                                    VolumeFilter.ALL -> "Volume: All"
                                    VolumeFilter.INTERNAL -> "Volume: Internal"
                                    VolumeFilter.SD -> "Volume: SD"
                                    VolumeFilter.USB -> "Volume: USB"
                                }
                            )
                        },
                        modifier = Modifier.testTag("volume_filter_chip")
                    )
                    DropdownMenu(
                        expanded = showVolumeMenu,
                        onDismissRequest = { showVolumeMenu = false }
                    ) {
                        VolumeFilter.entries.forEach { vf ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        when (vf) {
                                            VolumeFilter.ALL -> "All Volumes"
                                            VolumeFilter.INTERNAL -> "Internal Storage"
                                            VolumeFilter.SD -> "SD Card"
                                            VolumeFilter.USB -> "USB Drive"
                                        }
                                    )
                                },
                                onClick = {
                                    showVolumeMenu = false
                                    viewModel.onEvent(BrowserEvent.VolumeFilterChange(vf))
                                }
                            )
                        }
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = isScanning,
                onRefresh = { viewModel.onEvent(BrowserEvent.Rescan) },
                modifier = Modifier.weight(1f)
            ) {
                when {
                    state.error != null && state.items.isEmpty() -> {
                        ErrorStateView(
                            message = state.error ?: "Unable to load archives.",
                            onRetry = {
                                viewModel.onEvent(BrowserEvent.DismissError)
                                viewModel.onEvent(BrowserEvent.Rescan)
                            }
                        )
                    }

                    isScanning && state.items.isEmpty() -> {
                        SkeletonGrid(columns = 2)
                    }

                    state.items.isEmpty() -> {
                        EmptyStateView(
                            icon = Icons.Filled.FolderZip,
                            title = stringResource(R.string.empty_no_zips_title),
                            body = stringResource(R.string.empty_no_zips_body),
                            actionLabel = stringResource(R.string.action_rescan),
                            onAction = { viewModel.onEvent(BrowserEvent.Rescan) }
                        )
                    }

                    state.filtered.isEmpty() -> {
                        EmptyStateView(
                            icon = emptySearchIcon(),
                            title = stringResource(R.string.empty_filter_title),
                            body = stringResource(R.string.empty_filter_body),
                            actionLabel = "Reset Filters",
                            onAction = {
                                viewModel.onEvent(BrowserEvent.SearchChange(""))
                                viewModel.onEvent(BrowserEvent.FilterChange(BrowserFilter.ALL))
                                viewModel.onEvent(BrowserEvent.VolumeFilterChange(VolumeFilter.ALL))
                            }
                        )
                    }

                    state.settings.viewMode == ViewMode.LIST -> {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = DesignTokens.Spacing.md,
                                end = DesignTokens.Spacing.md,
                                top = DesignTokens.Spacing.xs,
                                bottom = 88.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.filtered, key = { it.path }) { item ->
                                ZipListRow(
                                    item = item,
                                    thumbnailPx = state.settings.thumbnailPx,
                                    showBadges = state.settings.showBadges,
                                    selectionMode = state.selectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    loadThumbnail = { z, px -> viewModel.loadThumbnail(z, px) },
                                    onTap = { viewModel.onEvent(BrowserEvent.CardTap(item)) },
                                    onLongPress = { viewModel.onEvent(BrowserEvent.CardLongPress(item)) }
                                )
                            }
                        }
                    }

                    else -> {
                        val minCellSize = state.settings.thumbnailGridDp.coerceIn(96, 300).dp
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = minCellSize),
                            contentPadding = PaddingValues(
                                start = DesignTokens.Spacing.md,
                                end = DesignTokens.Spacing.md,
                                top = DesignTokens.Spacing.xs,
                                bottom = 88.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.sm),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.filtered, key = { it.path }) { item ->
                                ZipGridCard(
                                    item = item,
                                    thumbnailPx = state.settings.thumbnailPx,
                                    showFilename = state.settings.showFilenames,
                                    showBadges = state.settings.showBadges,
                                    selectionMode = state.selectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    loadThumbnail = { z, px -> viewModel.loadThumbnail(z, px) },
                                    onTap = { viewModel.onEvent(BrowserEvent.CardTap(item)) },
                                    onLongPress = { viewModel.onEvent(BrowserEvent.CardLongPress(item)) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    state.menuTarget?.let { target ->
        ZipActionSheet(
            target = target,
            onDismiss = { viewModel.onEvent(BrowserEvent.SheetDismiss) },
            onPlaySlideshow = {
                viewModel.onEvent(BrowserEvent.SheetDismiss)
                viewModel.onEvent(BrowserEvent.CardTap(it))
            },
            onStartFromBeginning = {
                viewModel.onEvent(BrowserEvent.StartSlideshowFromStart(it))
            },
            onOpenContents = { viewModel.onEvent(BrowserEvent.OpenContents(it)) },
            onToggleFavorite = { viewModel.onEvent(BrowserEvent.ToggleFavorite(it)) },
            onRename = { viewModel.onEvent(BrowserEvent.RequestRename(it)) },
            onShare = { viewModel.onEvent(BrowserEvent.Share(it)) },
            onCopy = { item, uri -> viewModel.onEvent(BrowserEvent.Copy(item, uri)) },
            onMove = { item, uri -> viewModel.onEvent(BrowserEvent.Move(item, uri)) },
            onExtract = { item, uri -> viewModel.onEvent(BrowserEvent.Extract(item, uri)) },
            onExtractToGallery = { viewModel.onEvent(BrowserEvent.ExtractToGallery(it)) },
            onInfo = { viewModel.onEvent(BrowserEvent.ShowInfo(it)) },
            onDelete = { viewModel.onEvent(BrowserEvent.RequestDelete(it)) }
        )
    }

    state.renameTarget?.let { target ->
        RenameZipDialog(
            target = target,
            onDismiss = { viewModel.onEvent(BrowserEvent.DismissDialogs) },
            onConfirm = { newName -> viewModel.onEvent(BrowserEvent.ConfirmRename(target, newName)) }
        )
    }

    state.deleteTarget?.let { target ->
        DeleteZipDialog(
            target = target,
            onDismiss = { viewModel.onEvent(BrowserEvent.DismissDialogs) },
            onConfirm = { viewModel.onEvent(BrowserEvent.ConfirmDelete(target)) }
        )
    }

    state.infoTarget?.let { target ->
        ZipInfoDialog(
            target = target,
            onDismiss = { viewModel.onEvent(BrowserEvent.DismissDialogs) }
        )
    }

    state.progressState?.let { prog ->
        ProgressSheet(
            title = state.progressTitle,
            progress = prog,
            onCancel = { viewModel.onEvent(BrowserEvent.CancelTransfer) }
        )
    }
}
