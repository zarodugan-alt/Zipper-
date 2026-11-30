package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.settings.SlideTransitionStyle
import com.example.data.settings.SortBy
import com.example.data.settings.ThemeMode
import com.example.data.settings.ViewMode
import com.example.data.settings.VolumeFilter
import com.example.ui.components.formatBytes
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.SettingsEffect
import com.example.ui.viewmodel.SettingsEvent
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenStorage: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val s = state.settings
    val snackbarHostState = remember { SnackbarHostState() }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onEvent(SettingsEvent.AddScanFolder(uri))
        }
    }

    LaunchedEffect(Unit) {
        viewModel.onEvent(SettingsEvent.RefreshCacheSize)
        viewModel.effects.collect { effect ->
            when (effect) {
                is SettingsEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(DesignTokens.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.md),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Appearance
            item {
                SettingsSectionCard(title = "Appearance") {
                    Text("Theme", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = s.theme == mode,
                                onClick = { viewModel.onEvent(SettingsEvent.SetTheme(mode)) },
                                label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(DesignTokens.Spacing.xs))
                    Text("Grid & Layout", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        ViewMode.entries.forEach { mode ->
                            val label = when (mode) {
                                ViewMode.GRID_SMALL -> "Small"
                                ViewMode.GRID_MEDIUM -> "Medium"
                                ViewMode.GRID_LARGE -> "Large"
                                ViewMode.LIST -> "List"
                            }
                            FilterChip(
                                selected = s.viewMode == mode,
                                onClick = { viewModel.onEvent(SettingsEvent.SetViewMode(mode)) },
                                label = { Text(label) }
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Show filenames",
                        subtitle = "Display archive names below cover thumbnails",
                        checked = s.showFilenames,
                        tag = "toggle_show_filenames",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetShowFilenames(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Show badges",
                        subtitle = "Image counts, volume tags, and warning badges",
                        checked = s.showBadges,
                        tag = "toggle_show_badges",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetShowBadges(it)) }
                    )
                }
            }

            // Sorting & Scanning
            item {
                SettingsSectionCard(title = "Sorting & Scanning") {
                    Text("Sort by", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        SortBy.entries.forEach { sort ->
                            FilterChip(
                                selected = s.sortBy == sort,
                                onClick = { viewModel.onEvent(SettingsEvent.SetSortBy(sort)) },
                                label = {
                                    Text(
                                        when (sort) {
                                            SortBy.NAME -> "Name"
                                            SortBy.DATE_MODIFIED -> "Modified"
                                            SortBy.DATE_CREATED -> "Created"
                                            SortBy.SIZE -> "Size"
                                            SortBy.IMAGE_COUNT -> "Count"
                                            SortBy.RANDOM -> "Random"
                                        }
                                    )
                                }
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Ascending order",
                        checked = s.ascending,
                        tag = "toggle_ascending",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetAscending(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Natural sort",
                        subtitle = "Order 2.jpg before 10.jpg across grid and slideshow",
                        checked = s.naturalSort,
                        tag = "toggle_natural_sort",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNaturalSort(it)) }
                    )

                    Text("Default volume filter", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        VolumeFilter.entries.forEach { vf ->
                            FilterChip(
                                selected = s.volumeFilter == vf,
                                onClick = { viewModel.onEvent(SettingsEvent.SetVolumeFilter(vf)) },
                                label = { Text(vf.name) }
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Include subfolders",
                        subtitle = "Walk nested directories up to 8 levels deep",
                        checked = s.includeSubfolders,
                        tag = "toggle_include_subfolders",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetIncludeSubfolders(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Show hidden files",
                        subtitle = "Include dot-prefixed folders and archives",
                        checked = s.showHidden,
                        tag = "toggle_show_hidden",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetShowHidden(it)) }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = DesignTokens.Spacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Custom scan folders (${s.customScanRoots.size})", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(
                            onClick = { folderPicker.launch(null) },
                            modifier = Modifier.testTag("add_scan_folder_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Scan folder")
                        }
                    }

                    s.customScanRoots.forEach { uriStr ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = uriStr,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { viewModel.onEvent(SettingsEvent.RemoveScanFolder(uriStr)) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove folder")
                            }
                        }
                    }
                }
            }

            // Slideshow
            item {
                SettingsSectionCard(title = "Slideshow Playback & Controls") {
                    var sliderIntervalMs by remember(s.slideIntervalMs) {
                        mutableFloatStateOf(s.slideIntervalMs.toFloat())
                    }
                    val snappedPreviewMs = ((sliderIntervalMs / 500f).roundToInt() * 500).coerceIn(500, 30000)
                    val seconds = (snappedPreviewMs / 1000f)
                    Text(
                        text = "Slide duration: ${String.format("%.1f", seconds)}s",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = sliderIntervalMs,
                        onValueChange = { sliderIntervalMs = it },
                        onValueChangeFinished = {
                            val snapped = ((sliderIntervalMs / 500f).roundToInt() * 500).coerceIn(500, 30000)
                            viewModel.onEvent(SettingsEvent.SetSlideIntervalMs(snapped))
                        },
                        valueRange = 500f..30000f,
                        modifier = Modifier.testTag("slide_interval_slider")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        listOf(1000, 2000, 3000, 5000, 10000, 15000).forEach { ms ->
                            FilterChip(
                                selected = s.slideIntervalMs == ms,
                                onClick = { viewModel.onEvent(SettingsEvent.SetSlideIntervalMs(ms)) },
                                label = { Text("${ms / 1000}s") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(DesignTokens.Spacing.xs))
                    Text("Next image animation", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        SlideTransitionStyle.entries.forEach { style ->
                            val label = when (style) {
                                SlideTransitionStyle.SLIDE -> "Slide"
                                SlideTransitionStyle.FADE -> "Fade"
                                SlideTransitionStyle.ZOOM_FADE -> "Zoom Fade"
                                SlideTransitionStyle.DEPTH -> "Depth"
                                SlideTransitionStyle.NONE -> "Instant"
                            }
                            FilterChip(
                                selected = s.slideTransition == style,
                                onClick = { viewModel.onEvent(SettingsEvent.SetSlideTransition(style)) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("transition_chip_${style.name.lowercase()}")
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Auto-play on open",
                        subtitle = "Start advancing slides automatically when opening an archive",
                        checked = s.slideAutoPlayOnOpen,
                        tag = "toggle_slide_autoplay",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideAutoPlayOnOpen(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Countdown progress bar",
                        subtitle = "Show subtle timer line at top edge while playing",
                        checked = s.slideShowProgressBar,
                        tag = "toggle_slide_progress_bar",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideShowProgressBar(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Left / Right tap navigation",
                        subtitle = "Tap left side for next image, right side for previous, center for controls",
                        checked = s.slideTapZones,
                        tag = "toggle_slide_tap_zones",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideTapZones(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Volume buttons quick-jump",
                        subtitle = "Use Volume Down / Up keys to jump forward or back",
                        checked = s.slideVolumeKeysNav,
                        tag = "toggle_slide_volume_keys",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideVolumeKeysNav(it)) }
                    )
                    if (s.slideVolumeKeysNav) {
                        Text(
                            text = "Volume button jump step: ${s.slideVolumeJumpStep} image(s)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                        ) {
                            listOf(1, 5, 10).forEach { step ->
                                FilterChip(
                                    selected = s.slideVolumeJumpStep == step,
                                    onClick = { viewModel.onEvent(SettingsEvent.SetSlideVolumeJumpStep(step)) },
                                    label = { Text("${step}x") },
                                    modifier = Modifier.testTag("volume_step_$step")
                                )
                            }
                        }
                    }
                    SettingsSwitchRow(
                        title = "Shuffle slides",
                        checked = s.slideShuffle,
                        tag = "toggle_slide_shuffle",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideShuffle(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Loop archive",
                        checked = s.slideLoop,
                        tag = "toggle_slide_loop",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideLoop(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Fit to screen",
                        subtitle = "Scale whole image into view instead of cropping",
                        checked = s.slideFitToScreen,
                        tag = "toggle_slide_fit",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideFitToScreen(it)) }
                    )
                    SettingsSwitchRow(
                        title = "Keep screen on",
                        checked = s.slideKeepScreenOn,
                        tag = "toggle_keep_screen_on",
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.SetSlideKeepScreenOn(it)) }
                    )
                }
            }

            // Thumbnails & Cache
            item {
                SettingsSectionCard(title = "Thumbnails & Cache") {
                    var sliderThumbDp by remember(s.thumbnailGridDp) {
                        mutableFloatStateOf(s.thumbnailGridDp.toFloat())
                    }
                    val snappedPreviewDp = ((sliderThumbDp / 8f).roundToInt() * 8).coerceIn(96, 300)
                    Text(
                        text = "Thumbnail card size: ${snappedPreviewDp}dp",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = sliderThumbDp,
                        onValueChange = { sliderThumbDp = it },
                        onValueChangeFinished = {
                            val snapped = ((sliderThumbDp / 8f).roundToInt() * 8).coerceIn(96, 300)
                            viewModel.onEvent(SettingsEvent.SetThumbnailGridDp(snapped))
                        },
                        valueRange = 96f..300f,
                        modifier = Modifier.testTag("thumbnail_size_slider")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        listOf(
                            112 to "Compact",
                            160 to "Medium",
                            224 to "Large",
                            280 to "XL"
                        ).forEach { (dpVal, label) ->
                            FilterChip(
                                selected = s.thumbnailGridDp == dpVal,
                                onClick = { viewModel.onEvent(SettingsEvent.SetThumbnailGridDp(dpVal)) },
                                label = { Text(label) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(DesignTokens.Spacing.xs))
                    Text("Thumbnail decode resolution", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                    ) {
                        listOf(192, 256, 384, 512, 768, 1024).forEach { px ->
                            FilterChip(
                                selected = s.thumbnailPx == px,
                                onClick = { viewModel.onEvent(SettingsEvent.SetThumbnailPx(px)) },
                                label = { Text("${px}px") },
                                modifier = Modifier.testTag("thumb_px_$px")
                            )
                        }
                    }

                    Text(
                        text = "Disk cache used: ${formatBytes(state.cacheSizeBytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.sm)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.onEvent(SettingsEvent.ClearCache) },
                            enabled = !state.working,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("clear_cache_button")
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear cache")
                        }
                        Button(
                            onClick = { viewModel.onEvent(SettingsEvent.RegenerateAll) },
                            enabled = !state.working,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("regenerate_all_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Regenerate all")
                        }
                    }
                }
            }

            // Diagnostics & Storage Links
            item {
                SettingsSectionCard(title = "System & Storage") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onOpenDiagnostics)
                            .padding(vertical = DesignTokens.Spacing.xs)
                            .testTag("open_diagnostics_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.SdStorage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(DesignTokens.Spacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Volume diagnostics", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Inspect mount status, permission path, and per-volume scans",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onOpenStorage)
                            .padding(vertical = DesignTokens.Spacing.xs)
                            .testTag("open_storage_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(DesignTokens.Spacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Storage overview", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Capacity breakdown and top folders containing archives",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(DesignTokens.Radii.lg),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DesignTokens.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(DesignTokens.Spacing.sm))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
