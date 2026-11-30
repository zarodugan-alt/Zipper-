package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.ScanCacheDao
import com.example.data.model.Volume
import com.example.data.volume.VolumeRepository
import com.example.data.zip.ZipRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VolumeDiagnosticRow(
    val volume: Volume,
    val mountPoint: String,
    val zipCount: Int,
    val rescanning: Boolean
)

data class VolumeDiagnosticsState(
    val rows: List<VolumeDiagnosticRow> = emptyList(),
    val loading: Boolean = true
)

sealed interface VolumeDiagnosticsEvent {
    data class RescanVolume(val volumeId: String) : VolumeDiagnosticsEvent
    data object Refresh : VolumeDiagnosticsEvent
}

class VolumeDiagnosticsViewModel(
    private val volumes: VolumeRepository,
    private val zips: ZipRepository,
    scanCache: ScanCacheDao
) : ViewModel() {

    private val rescanningIdFlow = MutableStateFlow<String?>(null)

    val state: StateFlow<VolumeDiagnosticsState> = combine(
        volumes.observeVolumes(),
        scanCache.observeAll(),
        rescanningIdFlow
    ) { volumeList, cacheEntries, rescanningId ->
        val countByVol = cacheEntries.groupingBy { it.volumeId }.eachCount()
        val rows = volumeList.map { vol ->
            VolumeDiagnosticRow(
                volume = vol,
                mountPoint = vol.root?.absolutePath ?: vol.safUri?.toString() ?: "Unavailable",
                zipCount = countByVol[vol.id] ?: 0,
                rescanning = rescanningId == vol.id
            )
        }
        VolumeDiagnosticsState(rows = rows, loading = false)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VolumeDiagnosticsState()
    )

    fun onEvent(event: VolumeDiagnosticsEvent) {
        when (event) {
            is VolumeDiagnosticsEvent.RescanVolume -> {
                viewModelScope.launch {
                    rescanningIdFlow.value = event.volumeId
                    runCatching { zips.rescanVolumeNow(event.volumeId) }
                    rescanningIdFlow.value = null
                }
            }

            VolumeDiagnosticsEvent.Refresh -> {
                volumes.refreshVolumes()
            }
        }
    }
}
