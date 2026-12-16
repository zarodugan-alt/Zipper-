package com.example

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.settings.AppSettings
import com.example.ui.components.LocalVolumeKeyDispatcher
import com.example.ui.components.VolumeKeyDispatcher
import com.example.ui.navigation.Route
import com.example.ui.navigation.ZipSlideNavHost
import com.example.ui.theme.ZipSlideTheme
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private val volumeKeyDispatcher = VolumeKeyDispatcher()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as ZipSlideApp).container

        setContent {
            val settings by container.settings.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            val startRoute by produceState<String?>(initialValue = null) {
                val initialSettings = container.settings.settings.first()
                val authorized = container.volumes.hasAllFilesAccess() ||
                    initialSettings.customScanRoots.isNotEmpty()
                value = if (authorized) Route.Browser.path else Route.Onboarding.path
            }

            CompositionLocalProvider(LocalVolumeKeyDispatcher provides volumeKeyDispatcher) {
                ZipSlideTheme(themeMode = settings.theme) {
                    startRoute?.let { route ->
                        ZipSlideNavHost(startDestination = route)
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val listener = volumeKeyDispatcher.listener
        if (listener != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (event.repeatCount % 3 == 0) {
                        if (listener.onVolumeUp()) return true
                    } else {
                        return true
                    }
                }

                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (event.repeatCount % 3 == 0) {
                        if (listener.onVolumeDown()) return true
                    } else {
                        return true
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (volumeKeyDispatcher.listener != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
