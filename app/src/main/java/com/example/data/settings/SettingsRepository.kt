package com.example.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val VIEW_MODE = stringPreferencesKey("view_mode")
        val SHOW_FILENAMES = booleanPreferencesKey("show_filenames")
        val SHOW_BADGES = booleanPreferencesKey("show_badges")
        val SORT_BY = stringPreferencesKey("sort_by")
        val ASCENDING = booleanPreferencesKey("ascending")
        val NATURAL_SORT = booleanPreferencesKey("natural_sort")
        val VOLUME_FILTER = stringPreferencesKey("volume_filter")
        val CUSTOM_SCAN_ROOTS = stringSetPreferencesKey("custom_scan_roots")
        val INCLUDE_SUBFOLDERS = booleanPreferencesKey("include_subfolders")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val SLIDE_INTERVAL_MS = intPreferencesKey("slide_interval_ms")
        val SLIDE_SHUFFLE = booleanPreferencesKey("slide_shuffle")
        val SLIDE_LOOP = booleanPreferencesKey("slide_loop")
        val SLIDE_FIT_TO_SCREEN = booleanPreferencesKey("slide_fit_to_screen")
        val SLIDE_KEEP_SCREEN_ON = booleanPreferencesKey("slide_keep_screen_on")
        val SLIDE_TRANSITION = stringPreferencesKey("slide_transition")
        val SLIDE_VOLUME_KEYS_NAV = booleanPreferencesKey("slide_volume_keys_nav")
        val SLIDE_VOLUME_JUMP_STEP = intPreferencesKey("slide_volume_jump_step")
        val SLIDE_TAP_ZONES = booleanPreferencesKey("slide_tap_zones")
        val SLIDE_SHOW_PROGRESS_BAR = booleanPreferencesKey("slide_show_progress_bar")
        val SLIDE_AUTO_PLAY_ON_OPEN = booleanPreferencesKey("slide_auto_play_on_open")
        val THUMBNAIL_PX = intPreferencesKey("thumbnail_px")
        val THUMBNAIL_GRID_DP = intPreferencesKey("thumbnail_grid_dp")
    }

    private fun readSettings(prefs: Preferences): AppSettings = AppSettings(
        theme = prefs[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM,
        viewMode = prefs[Keys.VIEW_MODE]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() }
            ?: ViewMode.GRID_MEDIUM,
        showFilenames = prefs[Keys.SHOW_FILENAMES] ?: true,
        showBadges = prefs[Keys.SHOW_BADGES] ?: true,
        sortBy = prefs[Keys.SORT_BY]?.let { runCatching { SortBy.valueOf(it) }.getOrNull() }
            ?: SortBy.NAME,
        ascending = prefs[Keys.ASCENDING] ?: true,
        naturalSort = prefs[Keys.NATURAL_SORT] ?: true,
        volumeFilter = prefs[Keys.VOLUME_FILTER]?.let { runCatching { VolumeFilter.valueOf(it) }.getOrNull() }
            ?: VolumeFilter.ALL,
        customScanRoots = prefs[Keys.CUSTOM_SCAN_ROOTS] ?: emptySet(),
        includeSubfolders = prefs[Keys.INCLUDE_SUBFOLDERS] ?: true,
        showHidden = prefs[Keys.SHOW_HIDDEN] ?: false,
        slideIntervalMs = prefs[Keys.SLIDE_INTERVAL_MS] ?: 3000,
        slideShuffle = prefs[Keys.SLIDE_SHUFFLE] ?: false,
        slideLoop = prefs[Keys.SLIDE_LOOP] ?: true,
        slideFitToScreen = prefs[Keys.SLIDE_FIT_TO_SCREEN] ?: true,
        slideKeepScreenOn = prefs[Keys.SLIDE_KEEP_SCREEN_ON] ?: true,
        slideTransition = prefs[Keys.SLIDE_TRANSITION]?.let {
            runCatching { SlideTransitionStyle.valueOf(it) }.getOrNull()
        } ?: SlideTransitionStyle.SLIDE,
        slideVolumeKeysNav = prefs[Keys.SLIDE_VOLUME_KEYS_NAV] ?: true,
        slideVolumeJumpStep = (prefs[Keys.SLIDE_VOLUME_JUMP_STEP] ?: 1).coerceIn(1, 20),
        slideTapZones = prefs[Keys.SLIDE_TAP_ZONES] ?: true,
        slideShowProgressBar = prefs[Keys.SLIDE_SHOW_PROGRESS_BAR] ?: true,
        slideAutoPlayOnOpen = prefs[Keys.SLIDE_AUTO_PLAY_ON_OPEN] ?: true,
        thumbnailPx = prefs[Keys.THUMBNAIL_PX] ?: 512,
        thumbnailGridDp = (prefs[Keys.THUMBNAIL_GRID_DP] ?: 160).coerceIn(96, 300),
    )

    val settings: Flow<AppSettings> = context.dataStore.data
        .map { prefs -> readSettings(prefs) }
        .distinctUntilChanged()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val current = readSettings(prefs)
            val next = transform(current)
            prefs[Keys.THEME] = next.theme.name
            prefs[Keys.VIEW_MODE] = next.viewMode.name
            prefs[Keys.SHOW_FILENAMES] = next.showFilenames
            prefs[Keys.SHOW_BADGES] = next.showBadges
            prefs[Keys.SORT_BY] = next.sortBy.name
            prefs[Keys.ASCENDING] = next.ascending
            prefs[Keys.NATURAL_SORT] = next.naturalSort
            prefs[Keys.VOLUME_FILTER] = next.volumeFilter.name
            prefs[Keys.CUSTOM_SCAN_ROOTS] = next.customScanRoots
            prefs[Keys.INCLUDE_SUBFOLDERS] = next.includeSubfolders
            prefs[Keys.SHOW_HIDDEN] = next.showHidden
            prefs[Keys.SLIDE_INTERVAL_MS] = next.slideIntervalMs
            prefs[Keys.SLIDE_SHUFFLE] = next.slideShuffle
            prefs[Keys.SLIDE_LOOP] = next.slideLoop
            prefs[Keys.SLIDE_FIT_TO_SCREEN] = next.slideFitToScreen
            prefs[Keys.SLIDE_KEEP_SCREEN_ON] = next.slideKeepScreenOn
            prefs[Keys.SLIDE_TRANSITION] = next.slideTransition.name
            prefs[Keys.SLIDE_VOLUME_KEYS_NAV] = next.slideVolumeKeysNav
            prefs[Keys.SLIDE_VOLUME_JUMP_STEP] = next.slideVolumeJumpStep
            prefs[Keys.SLIDE_TAP_ZONES] = next.slideTapZones
            prefs[Keys.SLIDE_SHOW_PROGRESS_BAR] = next.slideShowProgressBar
            prefs[Keys.SLIDE_AUTO_PLAY_ON_OPEN] = next.slideAutoPlayOnOpen
            prefs[Keys.THUMBNAIL_PX] = next.thumbnailPx
            prefs[Keys.THUMBNAIL_GRID_DP] = next.thumbnailGridDp
        }
    }
}
