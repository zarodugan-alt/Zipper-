package com.example.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

interface VolumeKeyListener {
    fun onVolumeUp(): Boolean
    fun onVolumeDown(): Boolean
}

class VolumeKeyDispatcher {
    var listener: VolumeKeyListener? = null
}

val LocalVolumeKeyDispatcher = staticCompositionLocalOf { VolumeKeyDispatcher() }
