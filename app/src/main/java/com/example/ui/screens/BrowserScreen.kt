package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.example.data.model.ZipItem
import com.example.data.settings.SortBy
import com.example.data.settings.ViewMode
import com.example.data.settings.VolumeFilter
import com.example.ui.components.ContinueCard
import com.example.ui.components.DeleteZipDialog
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ErrorStateView
import com.example.ui.components.Eyebrow
import com.example.ui.components.GlassIconButton
import com.example.ui.components.PremiumChip
import com.example.ui.components.ProgressSheet
import com.example.ui.components.RenameZipDialog
import com.example.ui.components.SectionTitle
import com.example.ui.components.SkeletonCard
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
import com.example.ui.viewmodel.BrowserState
import com.example.ui.viewmodel.BrowserViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory
import kotlinx.coroutines.delay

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
    var pullRefreshing by remember { mutableStateOf(false) }

    // Re-checks access and quietly revalidates the library whenever the app comes back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onEvent(BrowserEvent.CheckPermissions)
    }

    LaunchedEffect(pullRefreshing) {
        if (pullRefreshing) {
            delay(900)
            pullRefreshing = false
        }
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

    val isScanning = state.scanProgress is ScanProgress.Scanning
    val isList = state.settings.viewMode == ViewMode.LIST
    val gridState = rememberLazyGridState()
    val thumbPx = state.settings.thumbnailPx
    val loadThumb: suspend (ZipItem, Int) -> android.graphics.Bitmap? =
        remember(viewModel) { { z, px -> viewModel.loadThumbnail(z, px) } }
    val peekThumb: (ZipItem, Int) -> android.graphics.Bitmap? =
        remember(viewModel) { { z, px -> viewModel.peekThumbnail(z, px) } }
    val continuePx = with(LocalDensity.current) { 260.dp.roundToPx() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            AnimatedVisibility(
                visible = state.selectionMode,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                TopAppBar(
                    title = {
                        Text(
                            "${state.selectedPaths.size} selected",
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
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
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                )
            }
        },
        floatingActionButton = {
            if (!state.selectionMode) {
                val spin = rememberInfiniteTransition(label = "fab_spin")
                val angle by spin.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
                    label = "fab_angle"
                )
                FloatingActionButton(
                    onClick = { viewModel.onEvent(BrowserEvent.Rescan) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
                    modifier = Modifier.testTag("rescan_fab")
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.action_rescan),
                        modifier = Modifier.graphicsLayer { rotationZ = if (isScanning) angle else 0f }
                    )
                }
            }
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = pullRefreshing,
            onRefresh = {
                pullRefreshing = true
                viewModel.onEvent(BrowserEvent.Rescan)
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            val minCell = state.settings.thumbnailGridDp.coerceIn(96, 300).dp
            LazyVerticalGrid(
                state = gridState,
                columns = if (isList) GridCells.Fixed(1) else GridCells.Adaptive(minSize = minCell),
                contentPadding = PaddingValues(
                    start = DesignTokens.Spacing.screen,
                    end = DesignTokens.Spacing.screen,
                    top = DesignTokens.Spacing.xs,
                    bottom = innerPadding.calculateBottomPadding() + 104.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (isList) 10.dp else 20.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                fullSpan("header") {
                    LibraryHeader(
                        state = state,
                        onOpenStorage = onOpenStorage,
                        onOpenSettings = onOpenSettings,
                        showViewMenu = showViewMenu,
                        onShowViewMenu = { showViewMenu = it },
                        showSortMenu = showSortMenu,
                        onShowSortMenu = { showSortMenu = it },
                        onEvent = viewModel::onEvent
                    )
                }

                fullSpan("search") {
                    SearchAndFilters(
                        state = state,
                        showVolumeMenu = showVolumeMenu,
                        onShowVolumeMenu = { showVolumeMenu = it },
                        onEvent = viewModel::onEvent
                    )
                }

                fullSpan("scan_status") {
                    ScanStatusBanner(state.scanProgress)
                }

                val showContinue = state.continueItems.isNotEmpty() &&
                    state.searchQuery.isEmpty() &&
                    state.activeFilter == BrowserFilter.ALL &&
                    !state.selectionMode
                if (showContinue) {
                    fullSpan("continue_title") {
                        SectionTitle(
                            title = "Continue watching",
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    fullSpan("continue_rail") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(end = DesignTokens.Spacing.screen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(state.continueItems, key = { "c_" + it.path }) { item ->
                                ContinueCard(
                                    item = item,
                                    thumbnailPx = continuePx,
                                    loadThumbnail = loadThumb,
                                    peekThumbnail = peekThumb,
                                    onTap = { viewModel.onEvent(BrowserEvent.CardTap(item)) }
                                )
                            }
                        }
                    }
                }

                val showSkeleton = !state.loaded || (state.items.isEmpty() && isScanning)
                when {
                    showSkeleton -> {
                        if (!isList) {
                            items(6, key = { "sk_$it" }) { SkeletonCard() }
                        } else {
                            fullSpan("skeleton_list") { SkeletonCard(Modifier.height(80.dp)) }
                        }
                    }

                    state.error != null && state.items.isEmpty() -> fullSpan("error") {
                        ErrorStateView(
                            message = state.error ?: "Unable to load archives.",
                            onRetry = {
                                viewModel.onEvent(BrowserEvent.DismissError)
                                viewModel.onEvent(BrowserEvent.Rescan)
                            },
                            scrollable = false
                        )
                    }

                    state.items.isEmpty() -> fullSpan("empty") {
                        EmptyStateView(
                            icon = Icons.Filled.FolderZip,
                            title = stringResource(R.string.empty_no_zips_title),
                            body = stringResource(R.string.empty_no_zips_body),
                            actionLabel = stringResource(R.string.action_rescan),
                            onAction = { viewModel.onEvent(BrowserEvent.Rescan) },
                            scrollable = false
                        )
                    }

                    state.filtered.isEmpty() -> fullSpan("empty_filter") {
                        EmptyStateView(
                            icon = emptySearchIcon(),
                            title = stringResource(R.string.empty_filter_title),
                            body = stringResource(R.string.empty_filter_body),
                            actionLabel = "Reset filters",
                            onAction = {
                                viewModel.onEvent(BrowserEvent.SearchChange(""))
                                viewModel.onEvent(BrowserEvent.FilterChange(BrowserFilter.ALL))
                                viewModel.onEvent(BrowserEvent.VolumeFilterChange(VolumeFilter.ALL))
                            },
                            scrollable = false
                        )
                    }

                    else -> {
                        fullSpan("library_title") {
                            SectionTitle(
                                title = when (state.activeFilter) {
                                    BrowserFilter.ALL -> "All archives"
                                    BrowserFilter.FAVORITES -> "Favorites"
                                    BrowserFilter.MISSING_COVER -> "Without cover"
                                },
                                trailing = "${state.filtered.size}",
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(
                            items = state.filtered,
                            key = { it.path },
                            contentType = { if (isList) "row" else "card" }
                        ) { item ->
                            if (isList) {
                                ZipListRow(
                                    item = item,
                                    thumbnailPx = thumbPx,
                                    showBadges = state.settings.showBadges,
                                    selectionMode = state.selectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    loadThumbnail = loadThumb,
                                    peekThumbnail = peekThumb,
                                    onTap = { viewModel.onEvent(BrowserEvent.CardTap(item)) },
                                    onLongPress = { viewModel.onEvent(BrowserEvent.CardLongPress(item)) },
                                    modifier = Modifier.animateItem()
                                )
                            } else {
                                ZipGridCard(
                                    item = item,
                                    thumbnailPx = thumbPx,
                                    showFilename = state.settings.showFilenames,
                                    showBadges = state.settings.showBadges,
                                    selectionMode = state.selectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    loadThumbnail = loadThumb,
                                    peekThumbnail = peekThumb,
                                    onTap = { viewModel.onEvent(BrowserEvent.CardTap(item)) },
                                    onLongPress = { viewModel.onEvent(BrowserEvent.CardLongPress(item)) },
                                    modifier = Modifier.animateItem()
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

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.fullSpan(
    key: String,
    content: @Composable androidx.compose.foundation.lazy.grid.LazyGridItemScope.() -> Unit
) = item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key, content = content)

@Composable
private fun LibraryHeader(
    state: BrowserState,
    onOpenStorage: () -> Unit,
    onOpenSettings: () -> Unit,
    showViewMenu: Boolean,
    onShowViewMenu: (Boolean) -> Unit,
    showSortMenu: Boolean,
    onShowSortMenu: (Boolean) -> Unit,
    onEvent: (BrowserEvent) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Eyebrow("Your library")
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.browser_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassIconButton(
                    icon = Icons.Filled.Storage,
                    contentDescription = stringResource(R.string.action_storage),
                    onClick = onOpenStorage,
                    size = 42.dp,
                    modifier = Modifier.testTag("storage_button")
                )
                GlassIconButton(
                    icon = Icons.Filled.Settings,
                    contentDescription = stringResource(R.string.action_settings),
                    onClick = onOpenSettings,
                    size = 42.dp,
                    modifier = Modifier.testTag("settings_button")
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // Hero stats card
        val shape = RoundedCornerShape(DesignTokens.Radii.lg)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surfaceContainer
                        )
                    )
                )
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), shape)
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatTile(
                value = if (state.loaded) "${state.filtered.size}" else "—",
                label = "Archives",
                modifier = Modifier.weight(1f)
            )
            StatDivider()
            StatTile(
                value = if (state.loaded) formatBytes(state.totalBytes) else "—",
                label = "Total size",
                modifier = Modifier.weight(1f)
            )
            StatDivider()
            StatTile(
                value = if (state.loaded) "${state.volumeCount}" else "—",
                label = if (state.volumeCount == 1) "Volume" else "Volumes",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(16.dp))

        // View + sort controls
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                PremiumChip(
                    label = when (state.settings.viewMode) {
                        ViewMode.GRID_SMALL -> "Compact"
                        ViewMode.GRID_MEDIUM -> "Grid"
                        ViewMode.GRID_LARGE -> "Large"
                        ViewMode.LIST -> "List"
                    },
                    selected = false,
                    leadingIcon = Icons.Filled.GridView,
                    onClick = { onShowViewMenu(true) },
                    modifier = Modifier.testTag("view_mode_button")
                )
                DropdownMenu(expanded = showViewMenu, onDismissRequest = { onShowViewMenu(false) }) {
                    ViewMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when (mode) {
                                        ViewMode.GRID_SMALL -> "Small grid"
                                        ViewMode.GRID_MEDIUM -> "Medium grid"
                                        ViewMode.GRID_LARGE -> "Large grid"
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
                                onShowViewMenu(false)
                                onEvent(BrowserEvent.ViewModeChange(mode))
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box {
                PremiumChip(
                    label = sortLabel(state.settings.sortBy),
                    selected = false,
                    leadingIcon = Icons.AutoMirrored.Filled.Sort,
                    onClick = { onShowSortMenu(true) },
                    modifier = Modifier.testTag("sort_button")
                )
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { onShowSortMenu(false) }) {
                    SortBy.entries.forEach { sort ->
                        DropdownMenuItem(
                            text = { Text(sortLabel(sort)) },
                            trailingIcon = {
                                if (state.settings.sortBy == sort) {
                                    Icon(Icons.Filled.Check, contentDescription = null)
                                }
                            },
                            onClick = {
                                onShowSortMenu(false)
                                onEvent(BrowserEvent.SortChange(sort))
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (state.settings.ascending) "Ascending" else "Descending") },
                        trailingIcon = {
                            Icon(
                                if (state.settings.ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            onShowSortMenu(false)
                            onEvent(BrowserEvent.ToggleAscending)
                        }
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            GlassIconButton(
                icon = if (state.settings.ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                contentDescription = if (state.settings.ascending) "Ascending" else "Descending",
                onClick = { onEvent(BrowserEvent.ToggleAscending) },
                size = 36.dp
            )
        }
    }
}

private fun sortLabel(sort: SortBy): String = when (sort) {
    SortBy.NAME -> "Name"
    SortBy.DATE_MODIFIED -> "Modified"
    SortBy.DATE_CREATED -> "Created"
    SortBy.SIZE -> "Size"
    SortBy.IMAGE_COUNT -> "Images"
    SortBy.RANDOM -> "Shuffle"
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun StatDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(32.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

@Composable
private fun SearchAndFilters(
    state: BrowserState,
    showVolumeMenu: Boolean,
    onShowVolumeMenu: (Boolean) -> Unit,
    onEvent: (BrowserEvent) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = { onEvent(BrowserEvent.SearchChange(it)) },
            placeholder = {
                Text(
                    stringResource(R.string.search_placeholder),
                    style = MaterialTheme.typography.bodyLarge
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onEvent(BrowserEvent.SearchChange("")) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            shape = RoundedCornerShape(DesignTokens.Radii.md),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                cursorColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_input")
        )

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrowserFilter.entries.forEach { filter ->
                PremiumChip(
                    label = when (filter) {
                        BrowserFilter.ALL -> "All"
                        BrowserFilter.FAVORITES -> "Favorites"
                        BrowserFilter.MISSING_COVER -> "No cover"
                    },
                    leadingIcon = when (filter) {
                        BrowserFilter.ALL -> Icons.Filled.Apps
                        BrowserFilter.FAVORITES -> Icons.Filled.Favorite
                        BrowserFilter.MISSING_COVER -> Icons.Filled.ImageNotSupported
                    },
                    selected = state.activeFilter == filter,
                    onClick = { onEvent(BrowserEvent.FilterChange(filter)) },
                    modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                )
            }
            Box {
                PremiumChip(
                    label = when (state.settings.volumeFilter) {
                        VolumeFilter.ALL -> "All storage"
                        VolumeFilter.INTERNAL -> "Internal"
                        VolumeFilter.SD -> "SD card"
                        VolumeFilter.USB -> "USB"
                    },
                    leadingIcon = Icons.Filled.SdCard,
                    selected = state.settings.volumeFilter != VolumeFilter.ALL,
                    onClick = { onShowVolumeMenu(true) },
                    modifier = Modifier.testTag("volume_filter_chip")
                )
                DropdownMenu(expanded = showVolumeMenu, onDismissRequest = { onShowVolumeMenu(false) }) {
                    VolumeFilter.entries.forEach { vf ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when (vf) {
                                        VolumeFilter.ALL -> "All storage"
                                        VolumeFilter.INTERNAL -> "Internal storage"
                                        VolumeFilter.SD -> "SD card"
                                        VolumeFilter.USB -> "USB drive"
                                    }
                                )
                            },
                            trailingIcon = {
                                if (state.settings.volumeFilter == vf) {
                                    Icon(Icons.Filled.Check, contentDescription = null)
                                }
                            },
                            onClick = {
                                onShowVolumeMenu(false)
                                onEvent(BrowserEvent.VolumeFilterChange(vf))
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanStatusBanner(progress: ScanProgress) {
    val scanning = progress as? ScanProgress.Scanning
    // Keep the last values on screen while the banner animates out.
    val lastShown = remember { arrayOfNulls<ScanProgress.Scanning>(1) }
    if (scanning != null) lastShown[0] = scanning
    AnimatedVisibility(
        visible = scanning != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        val p = scanning ?: lastShown[0] ?: ScanProgress.Scanning(0, 0, 0)
        val shape = RoundedCornerShape(DesignTokens.Radii.md)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("scan_status"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (p.pending > 0) "Analysing archives…" else "Scanning storage…",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = buildString {
                        append("${p.found} found")
                        if (p.pending > 0) append("  ·  ${p.pending} left")
                        if (p.volumesTotal > 0) append("  ·  volume ${minOf(p.volumesDone + 1, p.volumesTotal)}/${p.volumesTotal}")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
