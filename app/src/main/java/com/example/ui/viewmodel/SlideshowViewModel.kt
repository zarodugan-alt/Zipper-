package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.ZipMeta
import com.example.data.db.ZipMetaDao
import com.example.data.model.ZipItem
import com.example.data.model.ZipSlideError
import com.example.data.model.toUserMessage
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.zip.SlideshowZipSession
import com.example.data.zip.ZipRepository
import com.example.ui.navigation.Route
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.random.Random

data class SlideshowState(
    val zip: ZipItem? = null,
    val entries: List<String> = emptyList(),
    val order: List<String> = emptyList(),
    val currentIndex: Int = 0,
    val playing: Boolean = true,
    val chromeVisible: Boolean = true,
    val currentBitmap: Bitmap? = null,
    val frameBitmaps: Map<Int, Bitmap> = emptyMap(),
    val preloading: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val loading: Boolean = true,
    val error: String? = null,
)

sealed interface SlideshowEvent {
    data class PageChanged(val index: Int) : SlideshowEvent
    data object TogglePlay : SlideshowEvent
    data object ToggleChrome : SlideshowEvent
    data object ToggleShuffle : SlideshowEvent
    data object ToggleLoop : SlideshowEvent
    data object CycleInterval : SlideshowEvent
    data object SaveFrame : SlideshowEvent
    data object StopAndPersist : SlideshowEvent
    data object Dismiss : SlideshowEvent
    data object Retry : SlideshowEvent
}

sealed interface SlideshowEffect {
    data class ShowToast(val message: String) : SlideshowEffect
    data object NavigateBack : SlideshowEffect
}

class SlideshowViewModel(
    private val zips: ZipRepository,
    private val metaDao: ZipMetaDao,
    private val settings: SettingsRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val rawZipPath: String = savedStateHandle.get<String>(Route.ARG_ZIP_PATH).orEmpty()
    private val zipPath: String = if (rawZipPath.startsWith("%2F") || rawZipPath.startsWith("content%3A")) {
        Uri.decode(rawZipPath)
    } else {
        rawZipPath
    }
    private val requestedStartIndex: Int = savedStateHandle.get<Int>(Route.ARG_START_INDEX) ?: -1

    private val sessionSeed: Long = savedStateHandle.get<Long>(KEY_SHUFFLE_SEED)
        ?: System.currentTimeMillis().also { savedStateHandle[KEY_SHUFFLE_SEED] = it }

    private val _state = MutableStateFlow(SlideshowState())
    val state: StateFlow<SlideshowState> = _state.asStateFlow()

    private val _effects = Channel<SlideshowEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var zipSession: SlideshowZipSession? = null
    private val decodeJobs = mutableMapOf<Int, Job>()
    private var chromeHideJob: Job? = null
    private var persistedOnExit = false

    init {
        loadSlideshow()
        viewModelScope.launch {
            settings.settings.collect { appSettings ->
                val prevShuffle = _state.value.settings.slideShuffle
                _state.update { curr ->
                    val newOrder = if (curr.entries.isNotEmpty() && prevShuffle != appSettings.slideShuffle) {
                        computeOrder(curr.entries, appSettings.slideShuffle)
                    } else {
                        curr.order
                    }
                    curr.copy(settings = appSettings, order = newOrder)
                }
            }
        }
    }

    private fun loadSlideshow() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val appSettings = settings.settings.first()
                val zip = zips.getZipItem(zipPath) ?: throw ZipSlideError.FileNotFound(zipPath)
                val imageEntries = zips.listImageEntries(zip).map { it.name }
                if (imageEntries.isEmpty()) {
                    throw ZipSlideError.FileNotFound("No images inside ${zip.displayName}")
                }

                zipSession?.close()
                zipSession = zips.openSlideshowSession(zip)

                val order = computeOrder(imageEntries, appSettings.slideShuffle)
                val restoredIndex = savedStateHandle.get<Int>(KEY_CURRENT_FRAME)
                val metaIndex = metaDao.get(zip.path)?.lastFrameIndex ?: 0
                val startIdx = when {
                    restoredIndex != null -> restoredIndex.coerceIn(order.indices)
                    requestedStartIndex >= 0 -> requestedStartIndex.coerceIn(order.indices)
                    else -> metaIndex.coerceIn(order.indices)
                }
                savedStateHandle[KEY_CURRENT_FRAME] = startIdx

                _state.update {
                    it.copy(
                        zip = zip,
                        entries = imageEntries,
                        order = order,
                        currentIndex = startIdx,
                        playing = appSettings.slideAutoPlayOnOpen,
                        settings = appSettings,
                        loading = false,
                        error = null
                    )
                }

                preloadWindow(startIdx, order)
                scheduleChromeAutoHide()
            } catch (t: Throwable) {
                val msg = if (t is ZipSlideError) t.toUserMessage() else (t.message ?: "Unable to open slideshow.")
                _state.update { it.copy(loading = false, error = msg) }
            }
        }
    }

    fun onEvent(event: SlideshowEvent) {
        when (event) {
            is SlideshowEvent.PageChanged -> {
                val curr = _state.value
                if (curr.order.isEmpty()) return
                val clamped = event.index.coerceIn(curr.order.indices)
                savedStateHandle[KEY_CURRENT_FRAME] = clamped
                _state.update {
                    it.copy(
                        currentIndex = clamped,
                        currentBitmap = it.frameBitmaps[clamped]
                    )
                }
                preloadWindow(clamped, curr.order)
            }

            SlideshowEvent.TogglePlay -> {
                _state.update { it.copy(playing = !it.playing) }
                scheduleChromeAutoHide()
            }

            SlideshowEvent.ToggleChrome -> {
                val nextVisible = !_state.value.chromeVisible
                _state.update { it.copy(chromeVisible = nextVisible) }
                if (nextVisible) {
                    scheduleChromeAutoHide()
                } else {
                    chromeHideJob?.cancel()
                }
            }

            SlideshowEvent.ToggleShuffle -> {
                viewModelScope.launch {
                    val nextShuffle = !_state.value.settings.slideShuffle
                    settings.update { it.copy(slideShuffle = nextShuffle) }
                    val curr = _state.value
                    val currentEntry = curr.order.getOrNull(curr.currentIndex)
                    val newOrder = computeOrder(curr.entries, nextShuffle)
                    val newIdx = currentEntry?.let { newOrder.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
                    savedStateHandle[KEY_CURRENT_FRAME] = newIdx
                    decodeJobs.values.forEach { it.cancel() }
                    decodeJobs.clear()
                    _state.update {
                        it.copy(
                            order = newOrder,
                            currentIndex = newIdx,
                            frameBitmaps = emptyMap(),
                            currentBitmap = null
                        )
                    }
                    preloadWindow(newIdx, newOrder)
                }
            }

            SlideshowEvent.ToggleLoop -> {
                viewModelScope.launch {
                    settings.update { it.copy(slideLoop = !it.slideLoop) }
                }
            }

            SlideshowEvent.CycleInterval -> {
                viewModelScope.launch {
                    val presets = listOf(1500, 3000, 5000, 8000, 15000)
                    val currMs = _state.value.settings.slideIntervalMs
                    val nextMs = presets.firstOrNull { it > currMs } ?: presets.first()
                    settings.update { it.copy(slideIntervalMs = nextMs) }
                    _effects.send(
                        SlideshowEffect.ShowToast("Interval: ${nextMs / 1000.0}s")
                    )
                }
            }

            SlideshowEvent.SaveFrame -> {
                val curr = _state.value
                val zip = curr.zip ?: return
                val entryName = curr.order.getOrNull(curr.currentIndex) ?: return
                viewModelScope.launch {
                    zips.saveFrameToGallery(zip, entryName)
                        .onSuccess {
                            _effects.send(SlideshowEffect.ShowToast("Saved to Pictures/ZipSlide"))
                        }
                        .onFailure { t ->
                            val msg = if (t is ZipSlideError) t.toUserMessage() else "Save failed."
                            _effects.send(SlideshowEffect.ShowToast(msg))
                        }
                }
            }

            SlideshowEvent.StopAndPersist -> {
                persistProgress(incrementWatch = false)
            }

            SlideshowEvent.Dismiss -> {
                persistProgress(incrementWatch = true)
                viewModelScope.launch {
                    _effects.send(SlideshowEffect.NavigateBack)
                }
            }

            SlideshowEvent.Retry -> loadSlideshow()
        }
    }

    private fun computeOrder(entries: List<String>, shuffle: Boolean): List<String> =
        if (shuffle) entries.shuffled(Random(sessionSeed)) else entries

    private fun preloadWindow(center: Int, order: List<String>) {
        if (order.isEmpty()) return
        val session = zipSession ?: return

        // Cancel decodes more than 1 away
        val toCancel = decodeJobs.keys.filter { abs(it - center) > 1 }
        for (idx in toCancel) {
            decodeJobs.remove(idx)?.cancel()
        }

        // Evict bitmaps outside [center - 1, center + 1] (no explicit recycle on API 26+)
        _state.update { curr ->
            val kept = curr.frameBitmaps.filterKeys { abs(it - center) <= 1 }
            curr.copy(frameBitmaps = kept, currentBitmap = kept[center])
        }

        val indicesToLoad = listOf(center, center + 1, center - 1)
            .filter { it in order.indices }

        for (idx in indicesToLoad) {
            if (_state.value.frameBitmaps.containsKey(idx) || decodeJobs[idx]?.isActive == true) continue
            decodeJobs[idx] = viewModelScope.launch {
                if (idx == center) {
                    _state.update { it.copy(preloading = true) }
                }
                val bmp = runCatching {
                    zips.readEntryFromSession(session, order[idx], TARGET_FRAME_PX)
                }.getOrNull()
                if (bmp != null) {
                    _state.update { curr ->
                        if (abs(curr.currentIndex - idx) <= 1) {
                            val nextMap = curr.frameBitmaps.toMutableMap().apply { put(idx, bmp) }
                            curr.copy(
                                frameBitmaps = nextMap,
                                currentBitmap = if (curr.currentIndex == idx) bmp else curr.currentBitmap,
                                preloading = if (idx == curr.currentIndex) false else curr.preloading
                            )
                        } else {
                            curr
                        }
                    }
                } else if (idx == center) {
                    _state.update { it.copy(preloading = false) }
                }
            }
        }
    }

    private fun scheduleChromeAutoHide() {
        chromeHideJob?.cancel()
        chromeHideJob = viewModelScope.launch {
            delay(3000L)
            if (_state.value.playing) {
                _state.update { it.copy(chromeVisible = false) }
            }
        }
    }

    private fun persistProgress(incrementWatch: Boolean) {
        val curr = _state.value
        val zip = curr.zip ?: return
        val frameIdx = curr.currentIndex
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            val existing = metaDao.get(zip.path) ?: ZipMeta(path = zip.path)
            val nextWatch = if (incrementWatch && !persistedOnExit) {
                persistedOnExit = true
                existing.watchCount + 1
            } else {
                existing.watchCount
            }
            metaDao.upsert(
                existing.copy(
                    lastFrameIndex = frameIdx,
                    watchCount = nextWatch,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        persistProgress(incrementWatch = true)
        decodeJobs.values.forEach { it.cancel() }
        zipSession?.close()
        zipSession = null
    }

    companion object {
        private const val TARGET_FRAME_PX = 1600
        private const val KEY_SHUFFLE_SEED = "slideshow_shuffle_seed"
        private const val KEY_CURRENT_FRAME = "slideshow_current_frame"
    }
}
