package com.example.data.settings

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val viewMode: ViewMode = ViewMode.GRID_MEDIUM,
    val showFilenames: Boolean = true,
    val showBadges: Boolean = true,
    val sortBy: SortBy = SortBy.NAME,
    val ascending: Boolean = true,
    val naturalSort: Boolean = true,
    val volumeFilter: VolumeFilter = VolumeFilter.ALL,
    val customScanRoots: Set<String> = emptySet(),   // SAF tree URIs
    val includeSubfolders: Boolean = true,
    val showHidden: Boolean = false,
    val slideIntervalMs: Int = 3000,
    val slideShuffle: Boolean = false,
    val slideLoop: Boolean = true,
    val slideFitToScreen: Boolean = true,
    val slideKeepScreenOn: Boolean = true,
    val slideTransition: SlideTransitionStyle = SlideTransitionStyle.SLIDE,
    val slideVolumeKeysNav: Boolean = true,
    val slideVolumeJumpStep: Int = 1,
    val slideTapZones: Boolean = true,
    val slideShowProgressBar: Boolean = true,
    val slideAutoPlayOnOpen: Boolean = true,
    val thumbnailPx: Int = 512,
    val thumbnailGridDp: Int = 160,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ViewMode { GRID_SMALL, GRID_MEDIUM, GRID_LARGE, LIST }
enum class SortBy { NAME, DATE_MODIFIED, DATE_CREATED, SIZE, IMAGE_COUNT, RANDOM }
enum class VolumeFilter { ALL, INTERNAL, SD, USB }
enum class SlideTransitionStyle { SLIDE, FADE, ZOOM_FADE, DEPTH, NONE }
