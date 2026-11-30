package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.ZipSlideApp

object ZipSlideViewModelFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val app = checkNotNull(extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) as ZipSlideApp
        val c = app.container
        return when {
            modelClass.isAssignableFrom(OnboardingViewModel::class.java) ->
                OnboardingViewModel(c.volumes, c.settings, c.works) as T

            modelClass.isAssignableFrom(BrowserViewModel::class.java) ->
                BrowserViewModel(c.zips, c.settings, c.metaDao, c.volumes, c.works) as T

            modelClass.isAssignableFrom(SlideshowViewModel::class.java) ->
                SlideshowViewModel(
                    zips = c.zips,
                    metaDao = c.metaDao,
                    settings = c.settings,
                    savedStateHandle = extras.createSavedStateHandle()
                ) as T

            modelClass.isAssignableFrom(ContentsViewModel::class.java) ->
                ContentsViewModel(
                    zips = c.zips,
                    works = c.works,
                    savedStateHandle = extras.createSavedStateHandle()
                ) as T

            modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
                SettingsViewModel(c.settings, c.zips, c.volumes, c.works) as T

            modelClass.isAssignableFrom(VolumeDiagnosticsViewModel::class.java) ->
                VolumeDiagnosticsViewModel(c.volumes, c.zips, c.scanCache) as T

            modelClass.isAssignableFrom(StorageOverviewViewModel::class.java) ->
                StorageOverviewViewModel(c.volumes, c.scanCache) as T

            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
