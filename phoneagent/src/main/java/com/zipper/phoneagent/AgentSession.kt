package com.zipper.phoneagent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScreenFrame(val jpeg: ByteArray, val width: Int, val height: Int)

object AgentSession {
    private val _status = MutableStateFlow("Set up screen control and add a model key to begin.")
    val status = _status.asStateFlow()

    private val _latestFrame = MutableStateFlow<ScreenFrame?>(null)
    val latestFrame = _latestFrame.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing = _isCapturing.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _instruction = MutableStateFlow("")
    val instruction = _instruction.asStateFlow()

    fun updateInstruction(value: String) { _instruction.value = value }
    fun status(message: String) { _status.value = message }
    fun frame(value: ScreenFrame?) { _latestFrame.value = value }
    fun capture(active: Boolean) { _isCapturing.value = active }
    fun running(active: Boolean) { _isRunning.value = active }
}
