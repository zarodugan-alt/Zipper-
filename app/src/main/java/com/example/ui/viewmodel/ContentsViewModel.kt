package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ExtractProgress
import com.example.data.model.ZipEntryInfo
import com.example.data.model.ZipItem
import com.example.data.model.ZipSlideError
import com.example.data.model.isImageFileName
import com.example.data.model.toUserMessage
import com.example.data.zip.ZipRepository
import com.example.ui.navigation.Route
import com.example.worker.ExtractWorker
import com.example.worker.TransferStatus
import com.example.worker.WorkCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ContentsState(
    val zip: ZipItem? = null,
    val images: List<ZipEntryInfo> = emptyList(),
    val others: List<ZipEntryInfo> = emptyList(),
    val loading: Boolean = true,
    val extractProgress: ExtractProgress? = null,
    val error: String? = null,
)

sealed interface ContentsEvent {
    data class ImageTap(val imageIndex: Int) : ContentsEvent
    data class ExtractAll(val destUri: Uri) : ContentsEvent
    data object ExtractToGallery : ContentsEvent
    data object CancelExtract : ContentsEvent
    data object Retry : ContentsEvent
}

sealed interface ContentsEffect {
    data class NavigateToSlideshow(val zipPath: String, val startIndex: Int) : ContentsEffect
    data class ShowMessage(val message: String) : ContentsEffect
}

class ContentsViewModel(
    private val zips: ZipRepository,
    private val works: WorkCoordinator,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val rawZipPath: String = savedStateHandle.get<String>(Route.ARG_ZIP_PATH).orEmpty()
    private val zipPath: String = if (rawZipPath.startsWith("%2F") || rawZipPath.startsWith("content%3A")) {
        Uri.decode(rawZipPath)
    } else {
        rawZipPath
    }

    private val _state = MutableStateFlow(ContentsState())
    val state: StateFlow<ContentsState> = _state.asStateFlow()

    private val _effects = Channel<ContentsEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var activeWorkId: UUID? = null
    private var activeWorkJob: Job? = null

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val zip = zips.getZipItem(zipPath) ?: throw ZipSlideError.FileNotFound(zipPath)
                val images = zips.listImageEntries(zip)
                val all = zips.listEntries(zip)
                val others = all.filter { !it.isDirectory && !isImageFileName(it.name) }
                _state.update {
                    it.copy(
                        zip = zip,
                        images = images,
                        others = others,
                        loading = false,
                        error = null
                    )
                }
            } catch (t: Throwable) {
                val msg = if (t is ZipSlideError) t.toUserMessage() else (t.message ?: "Failed to read archive.")
                _state.update { it.copy(loading = false, error = msg) }
            }
        }
    }

    fun onEvent(event: ContentsEvent) {
        when (event) {
            is ContentsEvent.ImageTap -> {
                val zip = _state.value.zip ?: return
                viewModelScope.launch {
                    _effects.send(ContentsEffect.NavigateToSlideshow(zip.path, event.imageIndex))
                }
            }

            is ContentsEvent.ExtractAll -> {
                val zip = _state.value.zip ?: return
                startTransfer(ExtractWorker.MODE_EXTRACT, zip.path, event.destUri)
            }

            ContentsEvent.ExtractToGallery -> {
                val zip = _state.value.zip ?: return
                startTransfer(ExtractWorker.MODE_GALLERY, zip.path, null)
            }

            ContentsEvent.CancelExtract -> {
                activeWorkId?.let { works.cancelWork(it) }
                activeWorkJob?.cancel()
                activeWorkId = null
                _state.update { it.copy(extractProgress = null) }
            }

            ContentsEvent.Retry -> load()
        }
    }

    private fun startTransfer(mode: String, path: String, destUri: Uri?) {
        activeWorkJob?.cancel()
        val id = works.startTransfer(mode, path, destUri)
        activeWorkId = id
        _state.update { it.copy(extractProgress = ExtractProgress(0, 1, "Starting…")) }
        activeWorkJob = viewModelScope.launch {
            works.observeTransfer(id).collect { status ->
                when (status) {
                    is TransferStatus.Running -> _state.update { it.copy(extractProgress = status.progress) }
                    TransferStatus.Succeeded -> {
                        _state.update { it.copy(extractProgress = null) }
                        activeWorkId = null
                        _effects.send(ContentsEffect.ShowMessage("Extraction complete"))
                        activeWorkJob?.cancel()
                    }
                    is TransferStatus.Failed -> {
                        _state.update { it.copy(extractProgress = null) }
                        activeWorkId = null
                        _effects.send(ContentsEffect.ShowMessage(status.message))
                        activeWorkJob?.cancel()
                    }
                    TransferStatus.Cancelled -> {
                        _state.update { it.copy(extractProgress = null) }
                        activeWorkId = null
                        activeWorkJob?.cancel()
                    }
                }
            }
        }
    }
}
