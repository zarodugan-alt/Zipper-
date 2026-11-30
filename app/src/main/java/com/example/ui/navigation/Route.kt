package com.example.ui.navigation

import android.net.Uri

sealed class Route(val path: String) {
    data object Onboarding : Route("onboarding")
    data object Browser : Route("browser")
    data object Settings : Route("settings")
    data object Diagnostics : Route("diagnostics")
    data object Storage : Route("storage")

    data class Slideshow(val zipPath: String, val startIndex: Int = -1) :
        Route("slideshow/${Uri.encode(zipPath)}?start=$startIndex")

    data class Contents(val zipPath: String) :
        Route("contents/${Uri.encode(zipPath)}")

    companion object {
        const val ARG_ZIP_PATH = "zipPath"
        const val ARG_START_INDEX = "start"
        const val PATTERN_SLIDESHOW = "slideshow/{zipPath}?start={start}"
        const val PATTERN_CONTENTS = "contents/{zipPath}"
    }
}
