package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.settings.SettingsRepository
import com.example.data.volume.VolumeRepository
import com.example.worker.WorkCoordinator
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class OnboardingState(
    val hasPermission: Boolean = false,
    val isChecking: Boolean = true,
    val availableFolders: List<Uri> = emptyList(),
) {
    val canProceed: Boolean get() = hasPermission || availableFolders.isNotEmpty()
}

sealed interface OnboardingEvent {
    data object GrantClicked : OnboardingEvent
    data object ChooseFolderClicked : OnboardingEvent
    data object OpenSettingsClicked : OnboardingEvent
    data object RecheckPermissions : OnboardingEvent
    data class FolderPicked(val uri: Uri?) : OnboardingEvent
}

sealed interface OnboardingEffect {
    data object LaunchAllFilesSettings : OnboardingEffect
    data object LaunchLegacyStoragePermission : OnboardingEffect
    data object LaunchDocumentTreePicker : OnboardingEffect
}

class OnboardingViewModel(
    private val volumes: VolumeRepository,
    private val settings: SettingsRepository,
    private val works: WorkCoordinator
) : ViewModel() {

    private val hasAllFiles = MutableStateFlow(volumes.hasAllFilesAccess())
    private val checking = MutableStateFlow(false)

    private val _effects = Channel<OnboardingEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val state: StateFlow<OnboardingState> = combine(
        hasAllFiles,
        checking,
        settings.settings
    ) { granted, isChecking, appSettings ->
        OnboardingState(
            hasPermission = granted,
            isChecking = isChecking,
            availableFolders = appSettings.customScanRoots.map { Uri.parse(it) }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = OnboardingState(
            hasPermission = hasAllFiles.value,
            isChecking = false
        )
    )

    fun onEvent(event: OnboardingEvent) {
        when (event) {
            OnboardingEvent.GrantClicked -> {
                val granted = volumes.hasAllFilesAccess()
                hasAllFiles.value = granted
                if (!granted) {
                    viewModelScope.launch {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            _effects.send(OnboardingEffect.LaunchAllFilesSettings)
                        } else {
                            _effects.send(OnboardingEffect.LaunchLegacyStoragePermission)
                        }
                    }
                } else {
                    volumes.refreshVolumes()
                    works.enqueueScan(replace = true)
                }
            }

            OnboardingEvent.ChooseFolderClicked -> {
                viewModelScope.launch {
                    _effects.send(OnboardingEffect.LaunchDocumentTreePicker)
                }
            }

            OnboardingEvent.OpenSettingsClicked -> {
                viewModelScope.launch {
                    _effects.send(OnboardingEffect.LaunchAllFilesSettings)
                }
            }

            OnboardingEvent.RecheckPermissions -> {
                checking.value = true
                val granted = volumes.hasAllFilesAccess()
                hasAllFiles.value = granted
                volumes.refreshVolumes()
                checking.value = false
                if (granted) {
                    works.enqueueScan(replace = true)
                }
            }

            is OnboardingEvent.FolderPicked -> {
                val uri = event.uri ?: return
                viewModelScope.launch {
                    volumes.persistTreePermission(uri)
                    settings.update { it.copy(customScanRoots = it.customScanRoots + uri.toString()) }
                    works.enqueueScan(replace = true)
                }
            }
        }
    }
}
