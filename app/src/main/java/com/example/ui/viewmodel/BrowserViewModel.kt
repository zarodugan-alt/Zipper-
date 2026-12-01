package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.ZipMeta
import com.example.data.db.ZipMetaDao
import com.example.data.model.ExtractProgress
import com.example.data.model.ScanProgress
import com.example.data.model.ZipItem
import com.example.data.model.ZipSlideError
import com.example.data.model.naturalKey
import com.example.data.model.toUserMessage
import com.example.data.settings.AppSettings
import com.example.data.settings.SortBy
import com.example.data.settings.SettingsRepository
import com.example.data.settings.ViewMode
import com.example.data.settings.VolumeFilter
import com.example.data.volume.VolumeRepository
import com.example.data.zip.ZipRepository
import com.example.ui.theme.DesignTokens
import com.example.worker.ExtractWorker
import com.example.worker.TransferStatus
import com.example.worker.WorkCoordinator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.random.Random

enum class BrowserFilter { ALL, FAVORITES, MISSING_COVER }

data class BrowserState(
    val items: List<ZipItem> = emptyList(),
    val filtered: List<ZipItem> = emptyList(),
    val scanProgress: ScanProgress = ScanProgress.Idle,
    val settings: AppSettings = AppSettings(),
    val selectedPaths: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    val searchQuery: String = "",
    val activeFilter: BrowserFilter = BrowserFilter.ALL,
    val menuTarget: ZipItem? = null,
    val infoTarget: ZipItem? = null,
    val renameTarget: ZipItem? = null,
    val deleteTarget: ZipItem? = null,
    val progressState: ExtractProgress? = null,
    val progressTitle: String = "",
    val sortSeed: Long = System.currentTimeMillis(),
    val error: String? = null,
    /** False until the cached library has been read once (avoids flashing the empty state). */
    val loaded: Boolean = false,
    /** Archives the user is part-way through, most recent first. */
    val continueItems: List<ZipItem> = emptyList(),
    val totalBytes: Long = 0L,
    val volumeCount: Int = 0,
)

sealed interface BrowserEvent {
    data class CardTap(val item: ZipItem) : BrowserEvent
    data class StartSlideshowFromStart(val item: ZipItem) : BrowserEvent
    data class CardLongPress(val item: ZipItem) : BrowserEvent
    data object SheetDismiss : BrowserEvent
    data class OpenContents(val item: ZipItem) : BrowserEvent
    data class ToggleFavorite(val item: ZipItem) : BrowserEvent
    data class RequestRename(val item: ZipItem) : BrowserEvent
    data class ConfirmRename(val item: ZipItem, val newName: String) : BrowserEvent
    data class RequestDelete(val item: ZipItem) : BrowserEvent
    data class ConfirmDelete(val item: ZipItem) : BrowserEvent
    data class Share(val item: ZipItem) : BrowserEvent
    data class Copy(val item: ZipItem, val destUri: Uri) : BrowserEvent
    data class Move(val item: ZipItem, val destUri: Uri) : BrowserEvent
    data class Extract(val item: ZipItem, val destUri: Uri) : BrowserEvent
    data class ExtractToGallery(val item: ZipItem) : BrowserEvent
    data class ShowInfo(val item: ZipItem) : BrowserEvent
    data object DismissDialogs : BrowserEvent
    data object CancelTransfer : BrowserEvent
    data class SearchChange(val query: String) : BrowserEvent
    data class FilterChange(val filter: BrowserFilter) : BrowserEvent
    data class SortChange(val sortBy: SortBy) : BrowserEvent
    data object ToggleAscending : BrowserEvent
    data class ViewModeChange(val viewMode: ViewMode) : BrowserEvent
    data class VolumeFilterChange(val filter: VolumeFilter) : BrowserEvent
    data object SelectAll : BrowserEvent
    data class SelectToggle(val path: String) : BrowserEvent
    data object ClearSelection : BrowserEvent
    data object DeleteSelected : BrowserEvent
    data object FavoriteSelected : BrowserEvent
    data object Rescan : BrowserEvent
    data object CheckPermissions : BrowserEvent
    data object DismissError : BrowserEvent
}

sealed interface BrowserEffect {
    data class NavigateToSlideshow(val path: String, val startIndex: Int = -1) : BrowserEffect
    data class NavigateToContents(val path: String) : BrowserEffect
    data object NavigateToOnboarding : BrowserEffect
    data class ShareZip(val uri: Uri, val displayName: String) : BrowserEffect
    data class ShowMessage(val message: String) : BrowserEffect
}

@OptIn(FlowPreview::class)
class BrowserViewModel(
    private val zips: ZipRepository,
    private val settings: SettingsRepository,
    private val metaDao: ZipMetaDao,
    private val volumes: VolumeRepository,
    private val works: WorkCoordinator,
) : ViewModel() {

    private val searchQueryFlow = MutableStateFlow("")
    // Clearing the query applies instantly; typing is debounced.
    private val debouncedQueryFlow = searchQueryFlow
        .debounce { if (it.isEmpty()) 0L else DesignTokens.Motion.SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()

    private val activeFilterFlow = MutableStateFlow(BrowserFilter.ALL)
    private val selectedPathsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val menuTargetFlow = MutableStateFlow<ZipItem?>(null)
    private val infoTargetFlow = MutableStateFlow<ZipItem?>(null)
    private val renameTargetFlow = MutableStateFlow<ZipItem?>(null)
    private val deleteTargetFlow = MutableStateFlow<ZipItem?>(null)
    private val progressStateFlow = MutableStateFlow<ExtractProgress?>(null)
    private val progressTitleFlow = MutableStateFlow("")
    private val sortSeedFlow = MutableStateFlow(System.currentTimeMillis())
    private val errorFlow = MutableStateFlow<String?>(null)

    private var activeWorkId: UUID? = null
    private var activeWorkJob: Job? = null

    private val _effects = Channel<BrowserEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private data class UiMetaBundle(
        val selected: Set<String>,
        val query: String,
    )

    private data class ModalBundle(
        val menuTarget: ZipItem?,
        val infoTarget: ZipItem?,
        val renameTarget: ZipItem?,
        val deleteTarget: ZipItem?,
        val progress: ExtractProgress?,
        val progressTitle: String,
        val error: String?,
    )

    /** Result of the (potentially expensive) filter + sort pass, computed off the main thread. */
    private data class ListBundle(
        val items: List<ZipItem>,
        val filtered: List<ZipItem>,
        val continueItems: List<ZipItem>,
        val totalBytes: Long,
        val volumeCount: Int,
        val filter: BrowserFilter,
        val sortSeed: Long,
    )

    /** Natural-sort keys are cached per display name so re-sorts don't rebuild them. */
    private val sortKeyCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val uiMetaFlow = combine(selectedPathsFlow, searchQueryFlow) { selected, query ->
        UiMetaBundle(selected, query)
    }

    private val modalFlow = combine(
        combine(menuTargetFlow, infoTargetFlow, renameTargetFlow, deleteTargetFlow) { m, i, r, d ->
            arrayOf(m, i, r, d)
        },
        progressStateFlow,
        progressTitleFlow,
        errorFlow
    ) { targets, progress, title, err ->
        ModalBundle(
            menuTarget = targets[0],
            infoTarget = targets[1],
            renameTarget = targets[2],
            deleteTarget = targets[3],
            progress = progress,
            progressTitle = title,
            error = err
        )
    }

    private val listFlow = combine(
        zips.observeCached(),
        settings.settings,
        debouncedQueryFlow,
        activeFilterFlow,
        sortSeedFlow
    ) { items, appSettings, query, filter, seed ->
        val filtered = computeFiltered(
            items = items,
            filter = filter,
            query = query,
            appSettings = appSettings,
            sortSeed = seed
        )
        val continueItems = items
            .filter { it.lastFrameIndex > 0 && it.imageCount > 1 && it.isVolumeMounted && it.lastOpenedAt > 0L }
            .sortedByDescending { it.lastOpenedAt }
            .take(12)
        ListBundle(
            items = items,
            filtered = filtered,
            continueItems = continueItems,
            totalBytes = filtered.sumOf { it.sizeBytes },
            volumeCount = filtered.asSequence().map { it.volumeId }.distinct().count(),
            filter = filter,
            sortSeed = seed
        )
    }.flowOn(Dispatchers.Default)

    val state: StateFlow<BrowserState> = combine(
        listFlow,
        zips.scanProgressFlow,
        settings.settings,
        uiMetaFlow,
        modalFlow
    ) { list, scanProgress, appSettings, uiMeta, modals ->
        BrowserState(
            items = list.items,
            filtered = list.filtered,
            scanProgress = scanProgress,
            settings = appSettings,
            selectedPaths = uiMeta.selected,
            selectionMode = uiMeta.selected.isNotEmpty(),
            searchQuery = uiMeta.query,
            activeFilter = list.filter,
            menuTarget = modals.menuTarget,
            infoTarget = modals.infoTarget,
            renameTarget = modals.renameTarget,
            deleteTarget = modals.deleteTarget,
            progressState = modals.progress,
            progressTitle = modals.progressTitle,
            sortSeed = list.sortSeed,
            error = modals.error,
            loaded = true,
            continueItems = list.continueItems,
            totalBytes = list.totalBytes,
            volumeCount = list.volumeCount
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BrowserState()
    )

    private var lastAutoScanAt = 0L

    init {
        // Show cached rows immediately and revalidate the library in the background.
        lastAutoScanAt = System.currentTimeMillis()
        works.enqueueScan(replace = false)
    }

    fun onEvent(event: BrowserEvent) {
        when (event) {
            is BrowserEvent.CardTap -> {
                if (selectedPathsFlow.value.isNotEmpty()) {
                    toggleSelect(event.item.path)
                } else if (!event.item.isVolumeMounted) {
                    emitMessage("Storage volume is unmounted.")
                } else if (event.item.isCorrupt || event.item.isEncrypted) {
                    emitMessage(
                        if (event.item.isEncrypted) "Encrypted ZIP archives are not supported."
                        else "This archive appears corrupted."
                    )
                } else if (event.item.inspected && event.item.imageCount == 0) {
                    viewModelScope.launch {
                        _effects.send(BrowserEffect.NavigateToContents(event.item.path))
                    }
                } else {
                    viewModelScope.launch {
                        _effects.send(BrowserEffect.NavigateToSlideshow(event.item.path, startIndex = -1))
                    }
                }
            }

            is BrowserEvent.StartSlideshowFromStart -> {
                menuTargetFlow.value = null
                if (!event.item.isVolumeMounted) {
                    emitMessage("Storage volume is unmounted.")
                } else if (event.item.isCorrupt || event.item.isEncrypted) {
                    emitMessage("Cannot open this archive.")
                } else {
                    viewModelScope.launch {
                        _effects.send(BrowserEffect.NavigateToSlideshow(event.item.path, startIndex = 0))
                    }
                }
            }

            is BrowserEvent.CardLongPress -> {
                menuTargetFlow.value = event.item
            }

            BrowserEvent.SheetDismiss -> {
                menuTargetFlow.value = null
            }

            is BrowserEvent.OpenContents -> {
                menuTargetFlow.value = null
                viewModelScope.launch {
                    _effects.send(BrowserEffect.NavigateToContents(event.item.path))
                }
            }

            is BrowserEvent.ToggleFavorite -> {
                menuTargetFlow.value = null
                viewModelScope.launch {
                    val existing = metaDao.get(event.item.path) ?: ZipMeta(path = event.item.path)
                    metaDao.upsert(existing.copy(favorite = !existing.favorite))
                }
            }

            is BrowserEvent.RequestRename -> {
                menuTargetFlow.value = null
                renameTargetFlow.value = event.item
            }

            is BrowserEvent.ConfirmRename -> {
                renameTargetFlow.value = null
                viewModelScope.launch {
                    zips.rename(event.item, event.newName)
                        .onSuccess { emitMessage("Renamed to ${it.name}") }
                        .onFailure { emitError(it) }
                }
            }

            is BrowserEvent.RequestDelete -> {
                menuTargetFlow.value = null
                deleteTargetFlow.value = event.item
            }

            is BrowserEvent.ConfirmDelete -> {
                deleteTargetFlow.value = null
                viewModelScope.launch {
                    zips.delete(event.item)
                        .onSuccess { emitMessage("Deleted ${event.item.displayName}") }
                        .onFailure { emitError(it) }
                }
            }

            is BrowserEvent.Share -> {
                menuTargetFlow.value = null
                viewModelScope.launch {
                    runCatching { zips.shareUri(event.item) }
                        .onSuccess { uri ->
                            _effects.send(BrowserEffect.ShareZip(uri, event.item.displayName))
                        }
                        .onFailure { emitError(it) }
                }
            }

            is BrowserEvent.Copy -> {
                menuTargetFlow.value = null
                launchTransfer(
                    mode = ExtractWorker.MODE_COPY,
                    title = "Copying ${event.item.displayName}",
                    zipPath = event.item.path,
                    destUri = event.destUri
                )
            }

            is BrowserEvent.Move -> {
                menuTargetFlow.value = null
                launchTransfer(
                    mode = ExtractWorker.MODE_MOVE,
                    title = "Moving ${event.item.displayName}",
                    zipPath = event.item.path,
                    destUri = event.destUri
                )
            }

            is BrowserEvent.Extract -> {
                menuTargetFlow.value = null
                launchTransfer(
                    mode = ExtractWorker.MODE_EXTRACT,
                    title = "Extracting ${event.item.displayName}",
                    zipPath = event.item.path,
                    destUri = event.destUri
                )
            }

            is BrowserEvent.ExtractToGallery -> {
                menuTargetFlow.value = null
                launchTransfer(
                    mode = ExtractWorker.MODE_GALLERY,
                    title = "Saving images to Gallery",
                    zipPath = event.item.path,
                    destUri = null
                )
            }

            is BrowserEvent.ShowInfo -> {
                menuTargetFlow.value = null
                infoTargetFlow.value = event.item
            }

            BrowserEvent.DismissDialogs -> {
                infoTargetFlow.value = null
                renameTargetFlow.value = null
                deleteTargetFlow.value = null
            }

            BrowserEvent.CancelTransfer -> {
                activeWorkId?.let { works.cancelWork(it) }
                activeWorkJob?.cancel()
                activeWorkId = null
                progressStateFlow.value = null
                progressTitleFlow.value = ""
            }

            is BrowserEvent.SearchChange -> {
                searchQueryFlow.value = event.query
            }

            is BrowserEvent.FilterChange -> {
                activeFilterFlow.value = event.filter
            }

            is BrowserEvent.SortChange -> {
                viewModelScope.launch {
                    val current = settings.settings.first()
                    if (event.sortBy == SortBy.RANDOM && current.sortBy == SortBy.RANDOM) {
                        sortSeedFlow.value = System.currentTimeMillis()
                    } else if (event.sortBy == SortBy.RANDOM) {
                        sortSeedFlow.value = System.currentTimeMillis()
                    }
                    settings.update { it.copy(sortBy = event.sortBy) }
                }
            }

            BrowserEvent.ToggleAscending -> {
                viewModelScope.launch {
                    settings.update { it.copy(ascending = !it.ascending) }
                }
            }

            is BrowserEvent.ViewModeChange -> {
                viewModelScope.launch {
                    settings.update {
                        val syncedDp = when (event.viewMode) {
                            ViewMode.GRID_SMALL -> 112
                            ViewMode.GRID_MEDIUM -> 160
                            ViewMode.GRID_LARGE -> 260
                            ViewMode.LIST -> it.thumbnailGridDp
                        }
                        it.copy(viewMode = event.viewMode, thumbnailGridDp = syncedDp)
                    }
                }
            }

            is BrowserEvent.VolumeFilterChange -> {
                viewModelScope.launch {
                    settings.update { it.copy(volumeFilter = event.filter) }
                }
            }

            BrowserEvent.SelectAll -> {
                selectedPathsFlow.value = state.value.filtered.map { it.path }.toSet()
            }

            is BrowserEvent.SelectToggle -> {
                toggleSelect(event.path)
            }

            BrowserEvent.ClearSelection -> {
                selectedPathsFlow.value = emptySet()
            }

            BrowserEvent.DeleteSelected -> {
                val paths = selectedPathsFlow.value
                val targets = state.value.items.filter { it.path in paths }
                selectedPathsFlow.value = emptySet()
                viewModelScope.launch {
                    var deleted = 0
                    for (item in targets) {
                        if (zips.delete(item).isSuccess) deleted++
                    }
                    emitMessage("Deleted $deleted archive(s)")
                }
            }

            BrowserEvent.FavoriteSelected -> {
                val paths = selectedPathsFlow.value
                val targets = state.value.items.filter { it.path in paths }
                selectedPathsFlow.value = emptySet()
                viewModelScope.launch {
                    for (item in targets) {
                        val existing = metaDao.get(item.path) ?: ZipMeta(path = item.path)
                        metaDao.upsert(existing.copy(favorite = true))
                    }
                    emitMessage("Added ${targets.size} archive(s) to Favorites")
                }
            }

            BrowserEvent.Rescan -> {
                sortSeedFlow.value = System.currentTimeMillis()
                viewModelScope.launch {
                    val hasAll = volumes.hasAllFilesAccess()
                    val custom = settings.settings.first().customScanRoots
                    if (!hasAll && custom.isEmpty()) {
                        _effects.send(BrowserEffect.NavigateToOnboarding)
                        return@launch
                    }
                    volumes.refreshVolumes()
                    works.enqueueScan(replace = true)
                }
            }

            BrowserEvent.CheckPermissions -> {
                viewModelScope.launch {
                    val hasAll = volumes.hasAllFilesAccess()
                    val custom = settings.settings.first().customScanRoots
                    if (!hasAll && custom.isEmpty()) {
                        _effects.send(BrowserEffect.NavigateToOnboarding)
                        return@launch
                    }
                    // Returning to the app (e.g. after downloading a ZIP or granting access):
                    // revalidate quietly, but never more than once every 20 seconds.
                    val now = System.currentTimeMillis()
                    if (now - lastAutoScanAt > 20_000L) {
                        lastAutoScanAt = now
                        works.enqueueScan(replace = false)
                    }
                }
            }

            BrowserEvent.DismissError -> {
                errorFlow.value = null
            }
        }
    }

    private fun launchTransfer(
        mode: String,
        title: String,
        zipPath: String,
        destUri: Uri?
    ) {
        activeWorkJob?.cancel()
        progressTitleFlow.value = title
        progressStateFlow.value = ExtractProgress(0, 1, "Starting…")
        val workId = works.startTransfer(mode, zipPath, destUri)
        activeWorkId = workId
        activeWorkJob = viewModelScope.launch {
            works.observeTransfer(workId).collect { status ->
                when (status) {
                    is TransferStatus.Running -> {
                        progressStateFlow.value = status.progress
                    }

                    TransferStatus.Succeeded -> {
                        progressStateFlow.value = null
                        progressTitleFlow.value = ""
                        activeWorkId = null
                        emitMessage("Operation completed")
                        works.enqueueScan(replace = true)
                        activeWorkJob?.cancel()
                    }

                    is TransferStatus.Failed -> {
                        progressStateFlow.value = null
                        progressTitleFlow.value = ""
                        activeWorkId = null
                        emitMessage(status.message)
                        activeWorkJob?.cancel()
                    }

                    TransferStatus.Cancelled -> {
                        progressStateFlow.value = null
                        progressTitleFlow.value = ""
                        activeWorkId = null
                        activeWorkJob?.cancel()
                    }
                }
            }
        }
    }

    private fun toggleSelect(path: String) {
        val current = selectedPathsFlow.value
        selectedPathsFlow.value = if (path in current) current - path else current + path
    }

    private fun computeFiltered(
        items: List<ZipItem>,
        filter: BrowserFilter,
        query: String,
        appSettings: AppSettings,
        sortSeed: Long
    ): List<ZipItem> {
        val q = query.trim().lowercase()

        val filtered = items.asSequence()
            .filter { item ->
                when (appSettings.volumeFilter) {
                    VolumeFilter.ALL -> true
                    VolumeFilter.INTERNAL -> item.volumeId == "primary"
                    VolumeFilter.SD -> item.volumeId.startsWith("sdcard")
                    VolumeFilter.USB -> item.volumeId.startsWith("usb")
                }
            }
            .filter { item ->
                when (filter) {
                    BrowserFilter.ALL -> true
                    BrowserFilter.FAVORITES -> item.favorite
                    BrowserFilter.MISSING_COVER -> !item.hasCover
                }
            }
            .filter { item ->
                q.isEmpty() ||
                    item.displayName.lowercase().contains(q) ||
                    item.path.lowercase().contains(q)
            }
            .toList()

        if (appSettings.sortBy == SortBy.RANDOM) {
            return filtered.shuffled(Random(sortSeed))
        }

        val comparator: Comparator<ZipItem> = when (appSettings.sortBy) {
            SortBy.NAME -> if (appSettings.naturalSort) {
                compareBy { sortKeyCache.getOrPut(it.displayName) { naturalKey(it.displayName) } }
            } else {
                compareBy { it.displayName.lowercase() }
            }
            SortBy.DATE_MODIFIED -> compareBy<ZipItem> { it.lastModified }.thenBy { it.displayName.lowercase() }
            SortBy.DATE_CREATED -> compareBy<ZipItem> { it.lastModified }.thenBy { it.displayName.lowercase() }
            SortBy.SIZE -> compareBy { it.sizeBytes }
            SortBy.IMAGE_COUNT -> compareBy { it.imageCount }
            SortBy.RANDOM -> compareBy { it.displayName }
        }

        val finalComparator = if (appSettings.ascending) comparator else comparator.reversed()
        return filtered.sortedWith(finalComparator)
    }

    private fun emitMessage(msg: String) {
        viewModelScope.launch { _effects.send(BrowserEffect.ShowMessage(msg)) }
    }

    private fun emitError(t: Throwable) {
        val msg = if (t is ZipSlideError) t.toUserMessage() else (t.message ?: "Operation failed.")
        errorFlow.value = msg
        emitMessage(msg)
    }

    suspend fun loadThumbnail(item: ZipItem, px: Int) = zips.thumbnail(item, px)

    /** Synchronous memory-cache lookup so recycled cards draw their cover on the first frame. */
    fun peekThumbnail(item: ZipItem, px: Int) = zips.peekThumbnail(item, px)
}
