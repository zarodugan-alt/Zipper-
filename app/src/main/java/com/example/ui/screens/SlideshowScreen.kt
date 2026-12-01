package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.settings.SlideTransitionStyle
import com.example.ui.components.ErrorStateView
import com.example.ui.components.LocalVolumeKeyDispatcher
import com.example.ui.components.VolumeKeyListener
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.SlideshowEffect
import com.example.ui.viewmodel.SlideshowEvent
import com.example.ui.viewmodel.SlideshowViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SlideshowScreen(
    onBack: () -> Unit,
    viewModel: SlideshowViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val volumeDispatcher = LocalVolumeKeyDispatcher.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var jumpHintText by remember { mutableStateOf<String?>(null) }

    BackHandler {
        viewModel.onEvent(SlideshowEvent.Dismiss)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onEvent(SlideshowEvent.StopAndPersist)
    }

    DisposableEffect(state.settings.slideKeepScreenOn) {
        view.keepScreenOn = state.settings.slideKeepScreenOn
        onDispose {
            view.keepScreenOn = false
        }
    }

    LaunchedEffect(jumpHintText) {
        if (jumpHintText != null) {
            delay(1100L)
            jumpHintText = null
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SlideshowEffect.ShowToast ->
                    Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                SlideshowEffect.NavigateBack -> onBack()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesignTokens.Colors.SlideshowBackdrop)
    ) {
        when {
            state.loading -> {
                state.placeholder?.let { cover ->
                    Image(
                        bitmap = cover.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(36.dp)
                )
            }

            state.error != null -> {
                ErrorStateView(
                    message = state.error ?: "Unable to open archive.",
                    onRetry = { viewModel.onEvent(SlideshowEvent.Retry) }
                )
            }

            state.order.isNotEmpty() -> {
                val pagerState = rememberPagerState(
                    initialPage = state.currentIndex.coerceIn(state.order.indices),
                    pageCount = { state.order.size }
                )

                suspend fun goToPage(target: Int) {
                    val last = state.order.lastIndex
                    val wrapped = when {
                        target in 0..last -> target
                        state.settings.slideLoop && target > last -> target % state.order.size
                        state.settings.slideLoop && target < 0 ->
                            ((target % state.order.size) + state.order.size) % state.order.size
                        else -> target.coerceIn(0, last)
                    }
                    if (state.settings.slideTransition == SlideTransitionStyle.NONE) {
                        pagerState.scrollToPage(wrapped)
                    } else {
                        pagerState.animateScrollToPage(wrapped, animationSpec = spring())
                    }
                }

                fun jumpBy(delta: Int, showHint: Boolean = false) {
                    val target = pagerState.currentPage + delta
                    scope.launch {
                        goToPage(target)
                        if (showHint) {
                            val sign = if (delta > 0) "+" else ""
                            jumpHintText = "$sign$delta · ${pagerState.currentPage + 1}/${state.order.size}"
                        }
                    }
                }

                // Register hardware Volume Up / Down quick-jump listener
                DisposableEffect(
                    volumeDispatcher,
                    state.settings.slideVolumeKeysNav,
                    state.settings.slideVolumeJumpStep,
                    state.settings.slideLoop,
                    state.settings.slideTransition,
                    state.order.size
                ) {
                    if (state.settings.slideVolumeKeysNav && state.order.size > 1) {
                        volumeDispatcher.listener = object : VolumeKeyListener {
                            override fun onVolumeDown(): Boolean {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                jumpBy(state.settings.slideVolumeJumpStep, showHint = true)
                                return true
                            }

                            override fun onVolumeUp(): Boolean {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                jumpBy(-state.settings.slideVolumeJumpStep, showHint = true)
                                return true
                            }
                        }
                    } else {
                        volumeDispatcher.listener = null
                    }
                    onDispose {
                        volumeDispatcher.listener = null
                    }
                }

                // Sync pager -> ViewModel
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPage }.collect { page ->
                        zoom = 1f
                        panOffset = Offset.Zero
                        viewModel.onEvent(SlideshowEvent.PageChanged(page))
                    }
                }

                // If shuffle changed index externally, snap pager
                LaunchedEffect(state.currentIndex, state.order.size) {
                    val target = state.currentIndex.coerceIn(state.order.indices)
                    if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
                        pagerState.scrollToPage(target)
                    }
                }

                // Auto-advance timer + subtle countdown bar progress
                val countdownProgress = remember { Animatable(0f) }
                LaunchedEffect(
                    state.playing,
                    pagerState.currentPage,
                    state.settings.slideIntervalMs,
                    state.settings.slideLoop,
                    state.settings.slideTransition,
                    state.order.size
                ) {
                    countdownProgress.snapTo(0f)
                    if (!state.playing || state.order.size <= 1) return@LaunchedEffect
                    val duration = state.settings.slideIntervalMs.coerceAtLeast(500)
                    countdownProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = duration, easing = LinearEasing)
                    )
                    val next = pagerState.currentPage + 1
                    if (next < state.order.size) {
                        goToPage(next)
                    } else if (state.settings.slideLoop) {
                        goToPage(0)
                    } else {
                        viewModel.onEvent(SlideshowEvent.TogglePlay)
                    }
                }

                val dismissThresholdPx = with(density) { 120.dp.toPx() }

                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = zoom <= 1.01f,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(
                            state.settings.slideTapZones,
                            state.settings.slideTransition,
                            state.settings.slideLoop,
                            state.order.size
                        ) {
                            detectTapGestures(
                                onTap = { offset ->
                                    if (state.settings.slideTapZones && zoom <= 1.05f && state.order.size > 1) {
                                        val leftZoneEnd = size.width * 0.30f
                                        val rightZoneStart = size.width * 0.70f
                                        when {
                                            offset.x < leftZoneEnd -> {
                                                // Left side -> Next image
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                jumpBy(1)
                                            }

                                            offset.x > rightZoneStart -> {
                                                // Right side -> Previous image
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                jumpBy(-1)
                                            }

                                            else -> {
                                                viewModel.onEvent(SlideshowEvent.ToggleChrome)
                                            }
                                        }
                                    } else {
                                        viewModel.onEvent(SlideshowEvent.ToggleChrome)
                                    }
                                },
                                onDoubleTap = {
                                    if (zoom > 1.05f) {
                                        zoom = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoom = 2f
                                    }
                                },
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.onEvent(SlideshowEvent.SaveFrame)
                                }
                            )
                        }
                        .pointerInput(dismissThresholdPx) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var verticalDragTotal = 0f
                                var trackingVertical = false
                                do {
                                    val event = awaitPointerEvent()
                                    val pointerCount = event.changes.count { it.pressed }
                                    if (pointerCount >= 2) {
                                        val z = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        zoom = (zoom * z).coerceIn(1f, 4f)
                                        if (zoom > 1f) {
                                            panOffset += pan
                                        } else {
                                            panOffset = Offset.Zero
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    } else if (pointerCount == 1) {
                                        val change = event.changes.first()
                                        val delta = change.position - change.previousPosition
                                        if (zoom > 1.01f) {
                                            panOffset += delta
                                            change.consume()
                                        } else {
                                            if (!trackingVertical && abs(delta.y) > abs(delta.x) * 1.4f && delta.y > 0f) {
                                                trackingVertical = true
                                            }
                                            if (trackingVertical) {
                                                verticalDragTotal += delta.y
                                                change.consume()
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                if (trackingVertical && verticalDragTotal > dismissThresholdPx && zoom <= 1.01f) {
                                    viewModel.onEvent(SlideshowEvent.Dismiss)
                                }
                            }
                        }
                ) { page ->
                    val bmp = state.frameBitmaps[page]
                    val scaleType = if (state.settings.slideFitToScreen) {
                        ContentScale.Fit
                    } else {
                        ContentScale.Crop
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val pageOffset =
                                    (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                when (state.settings.slideTransition) {
                                    SlideTransitionStyle.SLIDE,
                                    SlideTransitionStyle.NONE -> Unit

                                    SlideTransitionStyle.FADE -> {
                                        translationX = size.width * pageOffset
                                        alpha = (1f - abs(pageOffset)).coerceIn(0f, 1f)
                                    }

                                    SlideTransitionStyle.ZOOM_FADE -> {
                                        val factor = (1f - abs(pageOffset)).coerceIn(0f, 1f)
                                        val s = 0.88f + 0.12f * factor
                                        translationX = size.width * pageOffset
                                        alpha = factor
                                        scaleX = s
                                        scaleY = s
                                    }

                                    SlideTransitionStyle.DEPTH -> {
                                        if (pageOffset > 0f) {
                                            val factor = (1f - pageOffset).coerceIn(0f, 1f)
                                            val s = 0.88f + 0.12f * factor
                                            translationX = size.width * pageOffset
                                            alpha = 0.35f + 0.65f * factor
                                            scaleX = s
                                            scaleY = s
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = state.order.getOrNull(page),
                                contentScale = scaleType,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        if (page == pagerState.currentPage) {
                                            scaleX = zoom
                                            scaleY = zoom
                                            translationX = panOffset.x
                                            translationY = panOffset.y
                                        }
                                    }
                            )
                        } else {
                            val entryName = state.order.getOrNull(page)
                            val placeholder = state.placeholder
                            when {
                                entryName != null && entryName in state.failedEntries -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            Icons.Filled.BrokenImage,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.5f),
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = "Can't display this image",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color.White.copy(alpha = 0.6f)
                                        )
                                    }
                                }

                                // While the first frame decodes, show the cached cover so the
                                // viewer opens instantly instead of on a blank spinner.
                                placeholder != null && page == state.currentIndex -> {
                                    Image(
                                        bitmap = placeholder.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = scaleType,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }

                                else -> CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                }

                // Subtle auto-advance countdown progress line along the very top
                if (state.playing && state.settings.slideShowProgressBar && state.order.size > 1) {
                    LinearProgressIndicator(
                        progress = { countdownProgress.value },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.15f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .align(Alignment.TopCenter)
                    )
                }

                // Floating Jump / Volume-key hint pill
                AnimatedVisibility(
                    visible = jumpHintText != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 120.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(DesignTokens.Radii.pill)
                    ) {
                        Text(
                            text = jumpHintText.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }

                // Zoom reset pill when zoomed in
                AnimatedVisibility(
                    visible = zoom > 1.05f,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (state.chromeVisible) 136.dp else 24.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(DesignTokens.Radii.pill),
                        modifier = Modifier
                            .clickable {
                                zoom = 1f
                                panOffset = Offset.Zero
                            }
                            .testTag("zoom_reset_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Filled.ZoomOutMap,
                                contentDescription = "Reset zoom",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${String.format("%.1f", zoom)}× · Reset",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
                    }
                }

                // Top Chrome Overlay
                AnimatedVisibility(
                    visible = state.chromeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(DesignTokens.Colors.ScrimDark, Color.Transparent)
                                )
                            )
                            .statusBarsPadding()
                            .padding(horizontal = DesignTokens.Spacing.sm, vertical = DesignTokens.Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { viewModel.onEvent(SlideshowEvent.Dismiss) },
                            modifier = Modifier.testTag("slideshow_back_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.zip?.displayName.orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = state.order.getOrNull(state.currentIndex)?.substringAfterLast('/').orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Quick interval chip
                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(DesignTokens.Radii.pill),
                            modifier = Modifier
                                .clickable { viewModel.onEvent(SlideshowEvent.CycleInterval) }
                                .testTag("slideshow_interval_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Timer,
                                    contentDescription = "Cycle interval",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${state.settings.slideIntervalMs / 1000.0}s",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(DesignTokens.Radii.pill)
                        ) {
                            Text(
                                text = "${state.currentIndex + 1} / ${state.order.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.onEvent(SlideshowEvent.SaveFrame)
                            },
                            modifier = Modifier.testTag("slideshow_save_button")
                        ) {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = "Save frame to Gallery",
                                tint = Color.White
                            )
                        }
                    }
                }

                // Bottom Chrome Overlay with Quick-Jump Scrubber + Transport
                AnimatedVisibility(
                    visible = state.chromeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, DesignTokens.Colors.ScrimDark)
                                )
                            )
                            .navigationBarsPadding()
                            .padding(horizontal = DesignTokens.Spacing.md, vertical = DesignTokens.Spacing.sm)
                    ) {
                        if (state.order.size > 1) {
                            Slider(
                                value = pagerState.currentPage.toFloat(),
                                onValueChange = { pos ->
                                    val idx = pos.roundToInt().coerceIn(state.order.indices)
                                    scope.launch { pagerState.scrollToPage(idx) }
                                },
                                valueRange = 0f..state.order.lastIndex.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("slideshow_scrubber")
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = DesignTokens.Spacing.xs),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { viewModel.onEvent(SlideshowEvent.ToggleShuffle) },
                                modifier = Modifier.testTag("slideshow_shuffle_button")
                            ) {
                                Icon(
                                    Icons.Filled.Shuffle,
                                    contentDescription = "Shuffle",
                                    tint = if (state.settings.slideShuffle) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f)
                                )
                            }

                            IconButton(
                                onClick = { jumpBy(-1) },
                                modifier = Modifier.testTag("slideshow_prev_button")
                            ) {
                                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White)
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                                modifier = Modifier.size(56.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.onEvent(SlideshowEvent.TogglePlay)
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("slideshow_play_pause_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (state.playing) "Pause" else "Play",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { jumpBy(1) },
                                modifier = Modifier.testTag("slideshow_next_button")
                            ) {
                                Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White)
                            }

                            IconButton(
                                onClick = { viewModel.onEvent(SlideshowEvent.ToggleLoop) },
                                modifier = Modifier.testTag("slideshow_loop_button")
                            ) {
                                Icon(
                                    Icons.Filled.Repeat,
                                    contentDescription = "Loop",
                                    tint = if (state.settings.slideLoop) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
