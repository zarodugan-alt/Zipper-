package com.example.ui.viewmodel

import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.ScanCacheDao
import com.example.data.model.Volume
import com.example.data.volume.VolumeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

data class VolumeStorageInfo(
    val volume: Volume,
    val totalBytes: Long,
    val freeBytes: Long,
    val usedBytes: Long,
    val zipCount: Int,
    val totalZipBytes: Long,
)

data class FolderZipSummary(
    val folderPath: String,
    val displayName: String,
    val zipCount: Int,
    val totalBytes: Long,
)

data class StorageOverviewState(
    val volumes: List<VolumeStorageInfo> = emptyList(),
    val topFolders: List<FolderZipSummary> = emptyList(),
    val totalZips: Int = 0,
    val totalZipBytes: Long = 0L,
    val loading: Boolean = true,
)

class StorageOverviewViewModel(
    private val volumes: VolumeRepository,
    scanCache: ScanCacheDao
) : ViewModel() {

    val state: StateFlow<StorageOverviewState> = combine(
        volumes.observeVolumes(),
        scanCache.observeAll()
    ) { volumeList, entries ->
        val byVol = entries.groupBy { it.volumeId }
        val volStats = volumeList.map { vol ->
            val stat = vol.root?.let { root ->
                runCatching {
                    val sf = StatFs(root.absolutePath)
                    val total = sf.totalBytes
                    val free = sf.availableBytes
                    Triple(total, free, (total - free).coerceAtLeast(0L))
                }.getOrNull()
            } ?: Triple(0L, 0L, 0L)

            val volZips = byVol[vol.id].orEmpty()
            VolumeStorageInfo(
                volume = vol,
                totalBytes = stat.first,
                freeBytes = stat.second,
                usedBytes = stat.third,
                zipCount = volZips.size,
                totalZipBytes = volZips.sumOf { it.sizeBytes }
            )
        }

        // Aggregate top-level folders containing zips
        val volRootsById = volumeList.associateBy { it.id }
        val folderGroups = entries.groupBy { entry ->
            val volRoot = volRootsById[entry.volumeId]?.root?.absolutePath
            if (volRoot != null && entry.path.startsWith("$volRoot/")) {
                val rel = entry.path.removePrefix("$volRoot/")
                val topSeg = rel.substringBefore('/', "")
                if (topSeg.isNotEmpty() && rel.contains('/')) "$volRoot/$topSeg" else volRoot
            } else {
                entry.path.substringBeforeLast('/', entry.volumeId)
            }
        }

        val topFolders = folderGroups.map { (folderPath, list) ->
            FolderZipSummary(
                folderPath = folderPath,
                displayName = folderPath.substringAfterLast('/').ifBlank { folderPath },
                zipCount = list.size,
                totalBytes = list.sumOf { it.sizeBytes }
            )
        }.sortedByDescending { it.totalBytes }

        StorageOverviewState(
            volumes = volStats,
            topFolders = topFolders,
            totalZips = entries.size,
            totalZipBytes = entries.sumOf { it.sizeBytes },
            loading = false
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = StorageOverviewState()
        )

    fun refresh() {
        volumes.refreshVolumes()
    }
}
