package com.example.ui.viewmodel

import android.content.res.Resources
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
import kotlin.random.Random

data class SlideshowState(
    val zip: ZipItem? = null,
    val entries: List<String> = emptyList(),
    val order: List<String> = emptyList(),
    val currentIndex: Int = 0,
    /** Auto-advance has been removed from the UI; navigation is manual (tap / swipe / volume keys). */
    val playing: Boolean = false,
    val chromeVisible: Boolean = true,
    val currentBitmap: Bitmap? = null,
    val frameBitmaps: Map<Int, Bitmap> = emptyMap(),
    val preloading: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Cached cover thumbnail, shown instantly while the first full frame decodes. */
    val placeholder: Bitmap? = null,
    /** Entries that could not be decoded (shown as a broken-image tile instead of a spinner). */
    val failedEntries: Set<String> = emptySet(),
)

sealed interface SlideshowEvent {
    data class PageChanged(val index: Int) : SlideshowEvent
    data object TogglePlay : SlideshowEvent
    data object ToggleChrome : SlideshowEvent
    data object ToggleShuffle : SlideshowEvent
    data object ToggleLoop : SlideshowEvent
    data object CycleInterval : SlideshowEvent
    data object ToggleFit : SlideshowEvent
    /** User interacted with the controls; keep them on screen a little longer. */
    data object KeepChromeAlive : SlideshowEvent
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
    private val decodeJobs = mutableMapOf<String, Job>()

    /** Access-ordered LRU of decoded frames keyed by entry name. Touched only on Main. */
    private val frameCache = LinkedHashMap<String, Bitmap>(16, 0.75f, true)

    private val screenLong: Int
    private val screenShort: Int

    init {
        val dm = Resources.getSystem().displayMetrics
        screenLong = maxOf(dm.widthPixels, dm.heightPixels).coerceIn(1080, 3200)
        screenShort = minOf(dm.widthPixels, dm.heightPixels).coerceIn(720, 2000)
    }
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
                // Paint the cover immediately if it's already in memory.
                _state.update { it.copy(zip = zip, placeholder = zips.peekThumbnail(zip, appSettings.thumbnailPx)) }

                // One open serves both the entry listing and every frame read.
                zipSession?.close()
                val session = zips.openSlideshowSession(zip)
                zipSession = session
                val imageEntries = session.imageNames
                if (imageEntries.isEmpty()) {
                    throw ZipSlideError.FileNotFound("No images inside ${zip.displayName}")
                }

                val order = computeOrder(imageEntries, appSettings.slideShuffle)
                val restoredIndex = savedStateHandle.get<Int>(KEY_CURRENT_FRAME)
                val metaIndex = metaDao.get(zip.path)?.lastFrameIndex ?: 0
                val startIdx = when {
                    restoredIndex != null -> restoredIndex.coerceIn(order.indices)
                    requestedStartIndex >= 0 -> requestedStartIndex.coerceIn(order.indices)
                    else -> metaIndex.coerceIn(order.indices)
                }
                savedStateHandle[KEY_CURRENT_FRAME] = startIdx

                // Kick off the first decode before the UI recomposes with the pager.
                _state.update {
                    it.copy(
                        zip = zip,
                        entries = imageEntries,
                        order = order,
                        currentIndex = startIdx,
                        playing = false,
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
                _state.update { it.copy(currentIndex = clamped) }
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
                scheduleChromeAutoHide()
                viewModelScope.launch {
                    val nextShuffle = !_state.value.settings.slideShuffle
                    settings.update { it.copy(slideShuffle = nextShuffle) }
                    val curr = _state.value
                    val currentEntry = curr.order.getOrNull(curr.currentIndex)
                    val newOrder = computeOrder(curr.entries, nextShuffle)
                    val newIdx = currentEntry?.let { newOrder.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
                    savedStateHandle[KEY_CURRENT_FRAME] = newIdx
                    _state.update { it.copy(order = newOrder, currentIndex = newIdx) }
                    preloadWindow(newIdx, newOrder)
                }
            }

            SlideshowEvent.ToggleLoop -> {
                scheduleChromeAutoHide()
                viewModelScope.launch {
                    settings.update { it.copy(slideLoop = !it.slideLoop) }
                }
            }

            SlideshowEvent.ToggleFit -> {
                scheduleChromeAutoHide()
                viewModelScope.launch {
                    settings.update { it.copy(slideFitToScreen = !it.slideFitToScreen) }
                }
            }

            SlideshowEvent.KeepChromeAlive -> {
                if (_state.value.chromeVisible) scheduleChromeAutoHide()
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
                val session = zipSession
                viewModelScope.launch {
                    (if (session != null) zips.saveFrameToGallery(session, entryName) else zips.saveFrameToGallery(zip, entryName))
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

    /**
     * Keeps the current frame plus a forward-biased window decoded. Frames are cached by entry
     * name, so shuffling or jumping back never re-decodes something still in memory.
     */
    private fun preloadWindow(center: Int, order: List<String>) {
        if (order.isEmpty()) return
        val session = zipSession ?: return

        val wantedIdx = buildList {
            add(center)
            add(center + 1)
            add(center - 1)
            add(center + 2)
            add(center - 2)
            add(center + 3)
        }.mapNotNull { i ->
            when {
                i in order.indices -> i
                _state.value.settings.slideLoop && order.size > 2 -> ((i % order.size) + order.size) % order.size
                else -> null
            }
        }.distinct()
        val wantedNames = wantedIdx.map { order[it] }.toSet()

        // Cancel decodes that scrolled out of the window.
        decodeJobs.keys.filter { it !in wantedNames }.forEach { decodeJobs.remove(it)?.cancel() }

        // Trim the cache: keep the window plus a couple of recently viewed frames.
        val iter = frameCache.entries.iterator()
        var excess = frameCache.size - (wantedNames.size + EXTRA_CACHED_FRAMES)
        while (iter.hasNext() && excess > 0) {
            val e = iter.next()
            if (e.key !in wantedNames) {
                iter.remove()
                excess--
            }
        }

        publishFrames()

        for (idx in wantedIdx) {
            val name = order[idx]
            if (frameCache.containsKey(name) || decodeJobs[name]?.isActive == true) continue
            if (name in _state.value.failedEntries) continue
            decodeJobs[name] = viewModelScope.launch {
                val bmp = runCatching {
                    zips.readFrame(session, name, screenLong, screenShort)
                }.getOrNull()
                decodeJobs.remove(name)
                if (bmp != null) {
                    frameCache[name] = bmp
                } else {
                    _state.update { it.copy(failedEntries = it.failedEntries + name) }
                }
                publishFrames()
            }
        }
    }

    /** Projects the name-keyed cache onto pager indices around the current page. */
    private fun publishFrames() {
        _state.update { curr ->
            val order = curr.order
            val center = curr.currentIndex
            val map = HashMap<Int, Bitmap>()
            for (i in (center - 3)..(center + 4)) {
                if (i in order.indices) frameCache[order[i]]?.let { map[i] = it }
            }
            // Wrap-around neighbours for looping slideshows.
            if (order.size > 2) {
                frameCache[order[0]]?.let { map[0] = it }
                frameCache[order[order.lastIndex]]?.let { map[order.lastIndex] = it }
            }
            val current = map[center]
            curr.copy(
                frameBitmaps = map,
                currentBitmap = current,
                preloading = current == null && order.getOrNull(center) !in curr.failedEntries
            )
        }
    }

    private fun scheduleChromeAutoHide() {
        chromeHideJob?.cancel()
        chromeHideJob = viewModelScope.launch {
            delay(com.example.ui.theme.DesignTokens.Motion.CHROME_AUTOHIDE_MS)
            _state.update { it.copy(chromeVisible = false) }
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
        frameCache.clear()
        zipSession?.close()
        zipSession = null
    }

    companion object {
        private const val EXTRA_CACHED_FRAMES = 2
        private const val KEY_SHUFFLE_SEED = "slideshow_shuffle_seed"
        private const val KEY_CURRENT_FRAME = "slideshow_current_frame"
    }
}
