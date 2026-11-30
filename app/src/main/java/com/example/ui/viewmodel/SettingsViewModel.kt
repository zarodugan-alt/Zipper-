package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.settings.SlideTransitionStyle
import com.example.data.settings.SortBy
import com.example.data.settings.ThemeMode
import com.example.data.settings.ViewMode
import com.example.data.settings.VolumeFilter
import com.example.data.volume.VolumeRepository
import com.example.data.zip.ZipRepository
import com.example.worker.WorkCoordinator
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsState(
    val settings: AppSettings = AppSettings(),
    val cacheSizeBytes: Long = 0L,
    val working: Boolean = false
)

sealed interface SettingsEvent {
    data class SetTheme(val theme: ThemeMode) : SettingsEvent
    data class SetViewMode(val viewMode: ViewMode) : SettingsEvent
    data class SetShowFilenames(val enabled: Boolean) : SettingsEvent
    data class SetShowBadges(val enabled: Boolean) : SettingsEvent
    data class SetSortBy(val sortBy: SortBy) : SettingsEvent
    data class SetAscending(val ascending: Boolean) : SettingsEvent
    data class SetNaturalSort(val naturalSort: Boolean) : SettingsEvent
    data class SetVolumeFilter(val filter: VolumeFilter) : SettingsEvent
    data class SetIncludeSubfolders(val enabled: Boolean) : SettingsEvent
    data class SetShowHidden(val enabled: Boolean) : SettingsEvent
    data class SetSlideIntervalMs(val ms: Int) : SettingsEvent
    data class SetSlideShuffle(val enabled: Boolean) : SettingsEvent
    data class SetSlideLoop(val enabled: Boolean) : SettingsEvent
    data class SetSlideFitToScreen(val enabled: Boolean) : SettingsEvent
    data class SetSlideKeepScreenOn(val enabled: Boolean) : SettingsEvent
    data class SetSlideTransition(val style: SlideTransitionStyle) : SettingsEvent
    data class SetSlideVolumeKeysNav(val enabled: Boolean) : SettingsEvent
    data class SetSlideVolumeJumpStep(val step: Int) : SettingsEvent
    data class SetSlideTapZones(val enabled: Boolean) : SettingsEvent
    data class SetSlideShowProgressBar(val enabled: Boolean) : SettingsEvent
    data class SetSlideAutoPlayOnOpen(val enabled: Boolean) : SettingsEvent
    data class SetThumbnailPx(val px: Int) : SettingsEvent
    data class SetThumbnailGridDp(val dp: Int) : SettingsEvent
    data class AddScanFolder(val uri: Uri) : SettingsEvent
    data class RemoveScanFolder(val uriString: String) : SettingsEvent
    data object ClearCache : SettingsEvent
    data object RegenerateAll : SettingsEvent
    data object RefreshCacheSize : SettingsEvent
}

sealed interface SettingsEffect {
    data class ShowMessage(val message: String) : SettingsEffect
}

class SettingsViewModel(
    private val settings: SettingsRepository,
    private val zips: ZipRepository,
    private val volumes: VolumeRepository,
    private val works: WorkCoordinator
) : ViewModel() {

    private val cacheSizeFlow = MutableStateFlow(0L)
    private val workingFlow = MutableStateFlow(false)

    private val _effects = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val state: StateFlow<SettingsState> = combine(
        settings.settings,
        cacheSizeFlow,
        workingFlow
    ) { appSettings, cacheBytes, working ->
        SettingsState(appSettings, cacheBytes, working)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsState()
    )

    init {
        refreshCacheSize()
    }

    fun onEvent(event: SettingsEvent) {
        when (event) {
            is SettingsEvent.SetTheme -> update { it.copy(theme = event.theme) }
            is SettingsEvent.SetViewMode -> update {
                val syncedDp = when (event.viewMode) {
                    ViewMode.GRID_SMALL -> 112
                    ViewMode.GRID_MEDIUM -> 160
                    ViewMode.GRID_LARGE -> 260
                    ViewMode.LIST -> it.thumbnailGridDp
                }
                it.copy(viewMode = event.viewMode, thumbnailGridDp = syncedDp)
            }
            is SettingsEvent.SetShowFilenames -> update { it.copy(showFilenames = event.enabled) }
            is SettingsEvent.SetShowBadges -> update { it.copy(showBadges = event.enabled) }
            is SettingsEvent.SetSortBy -> update { it.copy(sortBy = event.sortBy) }
            is SettingsEvent.SetAscending -> update { it.copy(ascending = event.ascending) }
            is SettingsEvent.SetNaturalSort -> update { it.copy(naturalSort = event.naturalSort) }
            is SettingsEvent.SetVolumeFilter -> update { it.copy(volumeFilter = event.filter) }
            is SettingsEvent.SetIncludeSubfolders -> {
                updateAndRescan { it.copy(includeSubfolders = event.enabled) }
            }
            is SettingsEvent.SetShowHidden -> {
                updateAndRescan { it.copy(showHidden = event.enabled) }
            }
            is SettingsEvent.SetSlideIntervalMs -> update { it.copy(slideIntervalMs = event.ms) }
            is SettingsEvent.SetSlideShuffle -> update { it.copy(slideShuffle = event.enabled) }
            is SettingsEvent.SetSlideLoop -> update { it.copy(slideLoop = event.enabled) }
            is SettingsEvent.SetSlideFitToScreen -> update { it.copy(slideFitToScreen = event.enabled) }
            is SettingsEvent.SetSlideKeepScreenOn -> update { it.copy(slideKeepScreenOn = event.enabled) }
            is SettingsEvent.SetSlideTransition -> update { it.copy(slideTransition = event.style) }
            is SettingsEvent.SetSlideVolumeKeysNav -> update { it.copy(slideVolumeKeysNav = event.enabled) }
            is SettingsEvent.SetSlideVolumeJumpStep -> update { it.copy(slideVolumeJumpStep = event.step.coerceIn(1, 20)) }
            is SettingsEvent.SetSlideTapZones -> update { it.copy(slideTapZones = event.enabled) }
            is SettingsEvent.SetSlideShowProgressBar -> update { it.copy(slideShowProgressBar = event.enabled) }
            is SettingsEvent.SetSlideAutoPlayOnOpen -> update { it.copy(slideAutoPlayOnOpen = event.enabled) }
            is SettingsEvent.SetThumbnailPx -> {
                viewModelScope.launch {
                    settings.update { it.copy(thumbnailPx = event.px) }
                    zips.clearCache()
                    refreshCacheSize()
                    works.enqueueScan(replace = true)
                }
            }
            is SettingsEvent.SetThumbnailGridDp -> update {
                val clamped = event.dp.coerceIn(96, 300)
                val nextMode = when {
                    it.viewMode == ViewMode.LIST -> ViewMode.LIST
                    clamped <= 128 -> ViewMode.GRID_SMALL
                    clamped <= 210 -> ViewMode.GRID_MEDIUM
                    else -> ViewMode.GRID_LARGE
                }
                it.copy(thumbnailGridDp = clamped, viewMode = nextMode)
            }
            is SettingsEvent.AddScanFolder -> {
                viewModelScope.launch {
                    volumes.persistTreePermission(event.uri)
                    settings.update {
                        it.copy(customScanRoots = it.customScanRoots + event.uri.toString())
                    }
                    works.enqueueScan(replace = true)
                    _effects.send(SettingsEffect.ShowMessage("Added scan folder"))
                }
            }
            is SettingsEvent.RemoveScanFolder -> {
                viewModelScope.launch {
                    settings.update {
                        it.copy(customScanRoots = it.customScanRoots - event.uriString)
                    }
                    works.enqueueScan(replace = true)
                }
            }
            SettingsEvent.ClearCache -> {
                viewModelScope.launch {
                    workingFlow.value = true
                    zips.clearCache()
                    refreshCacheSize()
                    workingFlow.value = false
                    _effects.send(SettingsEffect.ShowMessage("Thumbnail cache cleared"))
                }
            }
            SettingsEvent.RegenerateAll -> {
                viewModelScope.launch {
                    workingFlow.value = true
                    zips.regenerateAll()
                    refreshCacheSize()
                    workingFlow.value = false
                    _effects.send(SettingsEffect.ShowMessage("Cache cleared and rescanning"))
                }
            }
            SettingsEvent.RefreshCacheSize -> refreshCacheSize()
        }
    }

    private fun refreshCacheSize() {
        viewModelScope.launch {
            cacheSizeFlow.value = zips.cacheSizeBytes()
        }
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settings.update(transform)
        }
    }

    private fun updateAndRescan(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settings.update(transform)
            works.enqueueScan(replace = true)
        }
    }
}
