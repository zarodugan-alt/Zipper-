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
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.model.ScanProgress
import com.example.data.model.ZipItem
import com.example.data.settings.ViewMode
import com.example.ui.components.ContinueCard
import com.example.ui.components.DeleteZipDialog
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ErrorStateView
import com.example.ui.components.GlassIconButton
import com.example.ui.components.ProgressSheet
import com.example.ui.components.RenameZipDialog
import com.example.ui.components.SectionTitle
import com.example.ui.components.SkeletonCard
import com.example.ui.components.ZipActionSheet
import com.example.ui.components.ZipGridCard
import com.example.ui.components.ZipInfoDialog
import com.example.ui.components.ZipListRow
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.BrowserEffect
import com.example.ui.viewmodel.BrowserEvent
import com.example.ui.viewmodel.BrowserViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory
import kotlinx.coroutines.delay

/**
 * Home: a clean title bar (refresh + settings), an optional "Continue" row and the archive grid.
 * Searching, sorting chips, filters and statistics were intentionally removed to keep it simple.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    onOpenSlideshow: (path: String, startIndex: Int) -> Unit,
    onOpenContents: (path: String) -> Unit,
    onOpenSettings: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenStorage: () -> Unit,
    onRequireOnboarding: () -> Unit,
    viewModel: BrowserViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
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
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            if (!state.selectionMode) {
                HomeHeader(
                    isScanning = isScanning,
                    onRefresh = { viewModel.onEvent(BrowserEvent.Rescan) },
                    onOpenSettings = onOpenSettings
                )
            }

            // Slim, count-free activity line while the library is being refreshed.
            AnimatedVisibility(
                visible = isScanning && state.items.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                LinearProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainer,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DesignTokens.Spacing.screen)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .testTag("scan_status")
                )
            }

            PullToRefreshBox(
                isRefreshing = pullRefreshing,
                onRefresh = {
                    pullRefreshing = true
                    viewModel.onEvent(BrowserEvent.Rescan)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val minCell = state.settings.thumbnailGridDp.coerceIn(96, 300).dp
                LazyVerticalGrid(
                    state = gridState,
                    columns = if (isList) GridCells.Fixed(1) else GridCells.Adaptive(minSize = minCell),
                    contentPadding = PaddingValues(
                        start = DesignTokens.Spacing.screen,
                        end = DesignTokens.Spacing.screen,
                        top = DesignTokens.Spacing.sm,
                        bottom = innerPadding.calculateBottomPadding() + 32.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isList) 10.dp else 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val showContinue = state.continueItems.isNotEmpty() && !state.selectionMode
                    if (showContinue) {
                        fullSpan("continue_title") { SectionTitle(title = "Continue") }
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

                        state.filtered.isEmpty() -> fullSpan("empty") {
                            EmptyStateView(
                                icon = Icons.Filled.FolderZip,
                                title = stringResource(R.string.empty_no_zips_title),
                                body = stringResource(R.string.empty_no_zips_body),
                                actionLabel = stringResource(R.string.action_rescan),
                                onAction = { viewModel.onEvent(BrowserEvent.Rescan) },
                                scrollable = false
                            )
                        }

                        else -> {
                            if (showContinue) {
                                fullSpan("library_title") {
                                    SectionTitle(title = "Library", modifier = Modifier.padding(top = 4.dp))
                                }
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

private fun LazyGridScope.fullSpan(
    key: String,
    content: @Composable LazyGridItemScope.() -> Unit
) = item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key, content = content)

@Composable
private fun HomeHeader(
    isScanning: Boolean,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // The spinner only exists while scanning, so an idle home screen runs no animation.
    val angle = if (isScanning) {
        val spin = rememberInfiniteTransition(label = "refresh_spin")
        spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "refresh_angle"
        ).value
    } else 0f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = DesignTokens.Spacing.screen,
                end = DesignTokens.Spacing.screen,
                top = 14.dp,
                bottom = 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.browser_title),
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        GlassIconButton(
            icon = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.action_rescan),
            onClick = onRefresh,
            size = 42.dp,
            modifier = Modifier
                .testTag("rescan_fab")
                .graphicsLayer { rotationZ = angle }
        )
        Spacer(Modifier.width(8.dp))
        GlassIconButton(
            icon = Icons.Filled.Settings,
            contentDescription = stringResource(R.string.action_settings),
            onClick = onOpenSettings,
            size = 42.dp,
            modifier = Modifier.testTag("settings_button")
        )
    }
}
