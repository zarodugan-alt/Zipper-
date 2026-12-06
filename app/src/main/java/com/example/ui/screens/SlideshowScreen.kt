package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Duration of a tap / volume-key page change. Short enough to feel instant, long enough to read as motion. */
private const val NAV_ANIM_MS = 260

/** A second tap landing this soon after the previous one is treated as a double-tap and ignored. */
private const val DOUBLE_TAP_WINDOW_MS = 230L

/** Tap zones: left 35 % = previous, right 35 % = next, centre = show / hide controls. */
private const val SIDE_ZONE_FRACTION = 0.35f

/** Remembers the last accepted tap across gestures (for double-tap suppression). */
private class TapMemory {
    var lastUpAt: Long = 0L
    var lastPos: Offset = Offset.Zero
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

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
    var dismissDragY by remember { mutableFloatStateOf(0f) }
    var hintText by remember { mutableStateOf<String?>(null) }
    var hintNonce by remember { mutableStateOf(0) }
    var showGestureGuide by rememberSaveable { mutableStateOf(true) }

    fun showHint(text: String) {
        hintText = text
        hintNonce++
    }

    BackHandler { viewModel.onEvent(SlideshowEvent.Dismiss) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onEvent(SlideshowEvent.StopAndPersist)
    }

    DisposableEffect(state.settings.slideKeepScreenOn) {
        view.keepScreenOn = state.settings.slideKeepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    // ---- Immersive full-screen: system bars follow the on-screen controls ----
    val insetsController = remember(view) {
        context.findActivity()?.window?.let { WindowCompat.getInsetsController(it, view) }
    }
    DisposableEffect(insetsController) {
        val previousLightStatus = insetsController?.isAppearanceLightStatusBars ?: false
        val previousLightNav = insetsController?.isAppearanceLightNavigationBars ?: false
        insetsController?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.isAppearanceLightStatusBars = false
        insetsController?.isAppearanceLightNavigationBars = false
        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            insetsController?.isAppearanceLightStatusBars = previousLightStatus
            insetsController?.isAppearanceLightNavigationBars = previousLightNav
        }
    }
    LaunchedEffect(state.chromeVisible, insetsController) {
        if (state.chromeVisible) {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController?.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(hintNonce) {
        if (hintText != null) {
            delay(1100L)
            hintText = null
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

    val dismissThresholdPx = with(density) { 140.dp.toPx() }
    fun dismissFraction(): Float = (dismissDragY / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)
    val draggingToDismiss by remember { derivedStateOf { dismissDragY > 0f } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesignTokens.Colors.SlideshowBackdrop)
    ) {
        when {
            state.loading -> {
                state.placeholder?.let { cover ->
                    AmbientBackdrop(bitmap = cover)
                    Image(
                        bitmap = cover.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.White.copy(alpha = 0.12f),
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(40.dp)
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
                val tapMemory = remember { TapMemory() }
                val nextFlash = remember { Animatable(0f) }
                val prevFlash = remember { Animatable(0f) }
                val edgeNudge = remember { Animatable(0f) }
                val nudgePx = with(density) { 42.dp.toPx() }

                fun resetZoomAnimated() {
                    val startZoom = zoom
                    val startPan = panOffset
                    if (startZoom <= 1.001f && startPan == Offset.Zero) return
                    scope.launch {
                        animate(
                            0f, 1f,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                        ) { t, _ ->
                            zoom = startZoom + (1f - startZoom) * t
                            panOffset = startPan * (1f - t)
                        }
                    }
                }

                fun flash(forward: Boolean) {
                    val a = if (forward) nextFlash else prevFlash
                    scope.launch {
                        a.snapTo(1f)
                        a.animateTo(0f, tween(520, easing = LinearOutSlowInEasing))
                    }
                }

                fun bounceAtEdge(forward: Boolean) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showHint(if (forward) "Last image" else "First image")
                    scope.launch {
                        edgeNudge.animateTo(if (forward) -nudgePx else nudgePx, tween(90, easing = FastOutSlowInEasing))
                        edgeNudge.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = 520f))
                    }
                }

                /**
                 * Moves by [delta] pages immediately. Rapid repeated taps stack on the page that is
                 * currently being animated to, so fast tapping never "loses" a step.
                 */
                fun navigate(delta: Int, withFlash: Boolean = true, fromUser: Boolean = true): Boolean {
                    val count = state.order.size
                    if (count <= 1) return false
                    val base = if (pagerState.isScrollInProgress) pagerState.targetPage else pagerState.currentPage
                    val raw = base + delta
                    val wraps = raw !in 0 until count
                    if (wraps && !state.settings.slideLoop) {
                        bounceAtEdge(forward = delta > 0)
                        return false
                    }
                    val target = ((raw % count) + count) % count
                    if (fromUser) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (withFlash) flash(forward = delta > 0)
                    if (wraps && fromUser) showHint(if (delta > 0) "Back to the start" else "Jumped to the end")
                    scope.launch {
                        if (wraps || state.settings.slideTransition == SlideTransitionStyle.NONE || abs(target - base) > 3) {
                            pagerState.scrollToPage(target)
                        } else {
                            pagerState.animateScrollToPage(
                                target,
                                animationSpec = tween(NAV_ANIM_MS, easing = FastOutSlowInEasing)
                            )
                        }
                    }
                    return true
                }

                fun handleTap(x: Float, width: Int) {
                    showGestureGuide = false
                    val zonesOn = state.settings.slideTapZones && state.order.size > 1 && zoom <= 1.05f
                    when {
                        zonesOn && x > width * (1f - SIDE_ZONE_FRACTION) -> navigate(+1) // right → next
                        zonesOn && x < width * SIDE_ZONE_FRACTION -> navigate(-1)        // left → previous
                        else -> viewModel.onEvent(SlideshowEvent.ToggleChrome)
                    }
                }

                // Hardware volume keys: Down = forward, Up = back.
                DisposableEffect(
                    volumeDispatcher,
                    state.settings.slideVolumeKeysNav,
                    state.settings.slideVolumeJumpStep,
                    state.order.size
                ) {
                    if (state.settings.slideVolumeKeysNav && state.order.size > 1) {
                        volumeDispatcher.listener = object : VolumeKeyListener {
                            override fun onVolumeDown(): Boolean {
                                val step = state.settings.slideVolumeJumpStep
                                if (navigate(step) && step > 1) {
                                    showHint("+$step  ·  ${(pagerState.targetPage + 1)} / ${state.order.size}")
                                }
                                return true
                            }

                            override fun onVolumeUp(): Boolean {
                                val step = state.settings.slideVolumeJumpStep
                                if (navigate(-step) && step > 1) {
                                    showHint("−$step  ·  ${(pagerState.targetPage + 1)} / ${state.order.size}")
                                }
                                return true
                            }
                        }
                    } else {
                        volumeDispatcher.listener = null
                    }
                    onDispose { volumeDispatcher.listener = null }
                }

                // Pager → ViewModel
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPage }.collect { page ->
                        zoom = 1f
                        panOffset = Offset.Zero
                        viewModel.onEvent(SlideshowEvent.PageChanged(page))
                    }
                }

                // ViewModel → pager (e.g. shuffle re-ordered the frames)
                LaunchedEffect(state.currentIndex, state.order.size) {
                    val target = state.currentIndex.coerceIn(state.order.indices)
                    if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
                        pagerState.scrollToPage(target)
                    }
                }

                // ---- Auto-play: the time line fills up, then the next image slides in ----
                val countdown = remember { Animatable(0f) }
                val holdTimer = zoom > 1.05f || draggingToDismiss
                LaunchedEffect(
                    state.playing,
                    pagerState.currentPage,
                    state.settings.slideIntervalMs,
                    state.order.size,
                    holdTimer
                ) {
                    countdown.snapTo(0f)
                    if (!state.playing || state.order.size <= 1 || holdTimer) return@LaunchedEffect
                    // Don't start counting until the current image is actually on screen.
                    snapshotFlow { state.frameBitmaps[pagerState.currentPage] != null || state.order.getOrNull(pagerState.currentPage) in state.failedEntries }
                        .first { it }
                    countdown.animateTo(
                        1f,
                        tween(state.settings.slideIntervalMs.coerceAtLeast(500), easing = LinearEasing)
                    )
                    val atEnd = pagerState.currentPage >= state.order.lastIndex
                    if (atEnd && !state.settings.slideLoop) {
                        viewModel.onEvent(SlideshowEvent.TogglePlay)
                        showHint("End of slideshow")
                    } else {
                        navigate(+1, withFlash = false, fromUser = false)
                    }
                }

                val playPulse = remember { Animatable(0f) }
                var pulsePlaying by remember { mutableStateOf(state.playing) }
                fun togglePlay() {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showGestureGuide = false
                    pulsePlaying = !state.playing
                    viewModel.onEvent(SlideshowEvent.TogglePlay)
                    scope.launch {
                        playPulse.snapTo(1f)
                        playPulse.animateTo(0f, tween(650, easing = LinearOutSlowInEasing))
                    }
                }

                LaunchedEffect(showGestureGuide) {
                    if (showGestureGuide) {
                        delay(2600L)
                        showGestureGuide = false
                    }
                }

                // ---- Ambient blurred backdrop (fit mode) ----
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - dismissFraction() }
                ) {
                    if (state.settings.slideFitToScreen) {
                        Crossfade(
                            targetState = state.currentBitmap,
                            animationSpec = tween(450),
                            label = "ambient"
                        ) { bmp ->
                            if (bmp != null) AmbientBackdrop(bitmap = bmp)
                        }
                    }
                }

                // ---- Gesture surface + pager ----
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = edgeNudge.value
                            translationY = dismissDragY
                            val s = 1f - 0.12f * dismissFraction()
                            scaleX = s
                            scaleY = s
                        }
                        .pointerInput(pagerState) {
                            val longPressMs = viewConfiguration.longPressTimeoutMillis
                            val slop = viewConfiguration.touchSlop
                            val doubleTapSlop = 56.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val downAt = down.uptimeMillis
                                val isSecondTapOfDouble =
                                    downAt - tapMemory.lastUpAt < DOUBLE_TAP_WINDOW_MS &&
                                        (down.position - tapMemory.lastPos).getDistance() < doubleTapSlop
                                var lastTime = downAt
                                var moved = false
                                var multiTouch = false
                                var longPressed = false
                                var trackingVertical = false
                                var upPos = down.position

                                while (true) {
                                    val waitingForLongPress = !longPressed && !moved && !multiTouch
                                    val event: PointerEvent? = if (waitingForLongPress) {
                                        val remaining = downAt + longPressMs - lastTime
                                        if (remaining <= 0L) null
                                        else withTimeoutOrNull(remaining) { awaitPointerEvent(PointerEventPass.Initial) }
                                    } else {
                                        awaitPointerEvent(PointerEventPass.Initial)
                                    }

                                    if (event == null) {
                                        // Finger held still: lock everything until it lifts.
                                        longPressed = true
                                        continue
                                    }
                                    lastTime = event.changes.maxOf { it.uptimeMillis }

                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) multiTouch = true

                                    when {
                                        // Long-press then move: nothing toggles, nothing moves.
                                        longPressed -> event.changes.forEach { it.consume() }

                                        pressed.size >= 2 -> {
                                            val z = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            if (event.calculateCentroidSize() > 0f) {
                                                zoom = (zoom * z).coerceIn(1f, 5f)
                                            }
                                            val maxX = (zoom - 1f) * size.width / 2f
                                            val maxY = (zoom - 1f) * size.height / 2f
                                            panOffset = if (zoom > 1f) {
                                                Offset(
                                                    (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                                    (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                                )
                                            } else Offset.Zero
                                            event.changes.forEach { it.consume() }
                                        }

                                        pressed.size == 1 -> {
                                            val c = pressed.first()
                                            val delta = c.position - c.previousPosition
                                            if (!moved && (c.position - down.position).getDistance() > slop) {
                                                moved = true
                                                val total = c.position - down.position
                                                trackingVertical = !multiTouch && zoom <= 1.01f &&
                                                    total.y > 0f && abs(total.y) > abs(total.x) * 1.3f
                                            }
                                            if (zoom > 1.01f) {
                                                val maxX = (zoom - 1f) * size.width / 2f
                                                val maxY = (zoom - 1f) * size.height / 2f
                                                panOffset = Offset(
                                                    (panOffset.x + delta.x).coerceIn(-maxX, maxX),
                                                    (panOffset.y + delta.y).coerceIn(-maxY, maxY)
                                                )
                                                c.consume()
                                            } else if (trackingVertical) {
                                                dismissDragY = (dismissDragY + delta.y).coerceAtLeast(0f)
                                                c.consume()
                                            }
                                            upPos = c.position
                                        }
                                    }

                                    if (event.changes.none { it.pressed }) {
                                        upPos = event.changes.first().position
                                        break
                                    }
                                }

                                // Swipe-down-to-close
                                if (trackingVertical) {
                                    if (dismissDragY > dismissThresholdPx) {
                                        viewModel.onEvent(SlideshowEvent.Dismiss)
                                    } else {
                                        val from = dismissDragY
                                        scope.launch {
                                            animate(from, 0f, animationSpec = spring(dampingRatio = 0.75f, stiffness = 500f)) { v, _ ->
                                                dismissDragY = v
                                            }
                                        }
                                    }
                                }

                                if (zoom < 1.02f && zoom != 1f) resetZoomAnimated()

                                val isTap = !moved && !longPressed && !multiTouch
                                if (isTap) {
                                    if (isSecondTapOfDouble) {
                                        // Second half of a double-tap: swallow it, and don't let a
                                        // third quick tap count as another double.
                                        tapMemory.lastUpAt = 0L
                                    } else {
                                        tapMemory.lastUpAt = lastTime
                                        tapMemory.lastPos = upPos
                                        handleTap(upPos.x, size.width)
                                    }
                                }
                            }
                        }
                ) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = zoom <= 1.01f,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val bmp = state.frameBitmaps[page]
                        val scaleType = if (state.settings.slideFitToScreen) ContentScale.Fit else ContentScale.Crop

                        // Frames that arrive after the page is on screen fade/scale in gently.
                        val readyOnFirstShow = remember(page) { bmp != null }
                        val reveal = remember(page) { Animatable(if (readyOnFirstShow) 1f else 0f) }
                        LaunchedEffect(page, bmp != null) {
                            if (bmp != null) reveal.animateTo(1f, tween(340, easing = LinearOutSlowInEasing))
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .graphicsLayer {
                                    val pageOffset =
                                        (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                    val f = abs(pageOffset).coerceIn(0f, 1f)
                                    when (state.settings.slideTransition) {
                                        SlideTransitionStyle.NONE -> Unit

                                        SlideTransitionStyle.SLIDE -> {
                                            // Soft depth on the page that's leaving / arriving.
                                            val s = 1f - 0.05f * f
                                            scaleX = s
                                            scaleY = s
                                            alpha = 1f - 0.35f * f
                                        }

                                        SlideTransitionStyle.FADE -> {
                                            translationX = size.width * pageOffset
                                            alpha = 1f - f
                                        }

                                        SlideTransitionStyle.ZOOM_FADE -> {
                                            val s = 0.88f + 0.12f * (1f - f)
                                            translationX = size.width * pageOffset
                                            alpha = 1f - f
                                            scaleX = s
                                            scaleY = s
                                        }

                                        SlideTransitionStyle.DEPTH -> {
                                            if (pageOffset > 0f) {
                                                val s = 0.85f + 0.15f * (1f - f)
                                                translationX = size.width * pageOffset
                                                alpha = 0.3f + 0.7f * (1f - f)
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
                                            val pageOffset =
                                                (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                            val r = reveal.value
                                            alpha = r
                                            var s = 0.965f + 0.035f * r
                                            if (state.settings.slideTransition == SlideTransitionStyle.SLIDE) {
                                                // Parallax: the picture travels slower than its page.
                                                translationX = pageOffset * size.width * 0.35f
                                            }
                                            if (page == pagerState.currentPage) {
                                                s *= zoom
                                                translationX += panOffset.x
                                                translationY = panOffset.y
                                            }
                                            scaleX = s
                                            scaleY = s
                                        }
                                )
                            } else {
                                val entryName = state.order.getOrNull(page)
                                val placeholder = state.placeholder
                                when {
                                    entryName != null && entryName in state.failedEntries -> BrokenFrame()

                                    placeholder != null && page == state.currentIndex -> Image(
                                        bitmap = placeholder.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = scaleType,
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    else -> CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = Color.White.copy(alpha = 0.1f),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // ---- Tap feedback: soft edge glow + chevron on the side that was tapped ----
                EdgeFlash(alignment = Alignment.CenterEnd, progress = nextFlash.value, icon = Icons.Filled.ChevronRight)
                EdgeFlash(alignment = Alignment.CenterStart, progress = prevFlash.value, icon = Icons.Filled.ChevronLeft)

                // ---- First-open gesture guide ----
                AnimatedVisibility(
                    visible = showGestureGuide && state.settings.slideTapZones && state.order.size > 1,
                    enter = fadeIn(tween(400)),
                    exit = fadeOut(tween(500)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    GestureGuide()
                }

                // ---- Centre play / pause pop ----
                if (playPulse.value > 0.001f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val p = playPulse.value
                                alpha = p
                                val sc = 1.25f - 0.25f * p
                                scaleX = sc
                                scaleY = sc
                            }
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (pulsePlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                // ---- Top chrome ----
                AnimatedVisibility(
                    visible = state.chromeVisible && !draggingToDismiss,
                    enter = fadeIn(tween(220)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 2 },
                    exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { -it / 2 },
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    TopChrome(
                        title = state.zip?.displayName.orEmpty(),
                        subtitle = state.order.getOrNull(state.currentIndex)?.substringAfterLast('/').orEmpty(),
                        onBack = { viewModel.onEvent(SlideshowEvent.Dismiss) }
                    )
                }

                // ---- Bottom floating dock ----
                AnimatedVisibility(
                    visible = state.chromeVisible && !draggingToDismiss,
                    enter = fadeIn(tween(220)) + slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 2 },
                    exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { it / 2 },
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    BottomDock(
                        playing = state.playing,
                        intervalMs = state.settings.slideIntervalMs,
                        onTogglePlay = { togglePlay() },
                        onCycleSpeed = {
                            val curr = state.settings.slideIntervalMs
                            val next = SlideshowViewModel.INTERVAL_PRESETS.firstOrNull { it > curr }
                                ?: SlideshowViewModel.INTERVAL_PRESETS.first()
                            showHint("${formatSeconds(next)} per image")
                            viewModel.onEvent(SlideshowEvent.CycleInterval)
                        },
                        shuffle = state.settings.slideShuffle,
                        loop = state.settings.slideLoop,
                        fit = state.settings.slideFitToScreen,
                        onShuffle = {
                            showHint(if (state.settings.slideShuffle) "Shuffle off" else "Shuffle on")
                            viewModel.onEvent(SlideshowEvent.ToggleShuffle)
                        },
                        onLoop = {
                            showHint(if (state.settings.slideLoop) "Loop off" else "Loop on")
                            viewModel.onEvent(SlideshowEvent.ToggleLoop)
                        },
                        onFit = {
                            showHint(if (state.settings.slideFitToScreen) "Fill screen" else "Fit to screen")
                            viewModel.onEvent(SlideshowEvent.ToggleFit)
                        },
                        onSave = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.onEvent(SlideshowEvent.KeepChromeAlive)
                            viewModel.onEvent(SlideshowEvent.SaveFrame)
                        }
                    )
                }

                // ---- Time indicator line (always on top, full width) ----
                val showTimeLine = state.playing && state.settings.slideShowProgressBar && state.order.size > 1
                AnimatedVisibility(
                    visible = showTimeLine,
                    enter = fadeIn(tween(250)),
                    exit = fadeOut(tween(250)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                ) {
                    TimeLine(progress = { countdown.value })
                }

                // ---- Page number (stays visible even when the controls hide) ----
                PageCounter(
                    index = state.currentIndex,
                    total = state.order.size,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.statusBars))
                        .padding(top = 14.dp, end = 16.dp)
                        .graphicsLayer { alpha = 1f - dismissFraction() }
                )

                // ---- Floating hint pill ----
                AnimatedVisibility(
                    visible = hintText != null,
                    enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.9f),
                    exit = fadeOut(tween(260)) + scaleOut(targetScale = 0.95f),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
                            .background(Color.Black.copy(alpha = 0.66f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(DesignTokens.Radii.pill))
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = hintText.orEmpty(),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White
                        )
                    }
                }

                // ---- Zoom indicator / reset ----
                AnimatedVisibility(
                    visible = zoom > 1.05f,
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut() + scaleOut(targetScale = 0.9f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (state.chromeVisible) 104.dp else 28.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
                            .background(Color.Black.copy(alpha = 0.7f))
                            .clickable { resetZoomAnimated() }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .testTag("zoom_reset_pill"),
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
                            text = "${String.format(java.util.Locale.US, "%.1f", zoom)}×  ·  Reset",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

/** Heavily blurred, dimmed copy of the current frame that fills the letterbox bars. */
@Composable
private fun AmbientBackdrop(bitmap: android.graphics.Bitmap) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return // blur needs RenderEffect (API 31+)
    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = 0.55f
                    scaleX = 1.15f
                    scaleY = 1.15f
                }
                .blur(56.dp)
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
        )
    }
}

@Composable
private fun BrokenFrame() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.BrokenImage,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Can't display this image",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.6f)
        )
    }
}

@Composable
private fun EdgeFlash(alignment: Alignment, progress: Float, icon: ImageVector) {
    if (progress <= 0.001f) return
    val isEnd = alignment == Alignment.CenterEnd
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(alignment)
                .fillMaxHeight()
                .width(140.dp)
                .graphicsLayer { alpha = progress }
                .background(
                    Brush.horizontalGradient(
                        colors = if (isEnd) {
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.10f))
                        } else {
                            listOf(Color.White.copy(alpha = 0.10f), Color.Transparent)
                        }
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(alignment)
                .padding(horizontal = 18.dp)
                .graphicsLayer {
                    alpha = progress
                    val travel = (1f - progress) * 28.dp.toPx()
                    translationX = if (isEnd) travel else -travel
                    val s = 0.85f + 0.15f * progress
                    scaleX = s
                    scaleY = s
                }
                .size(52.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .border(0.5.dp, Color.White.copy(alpha = 0.2f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun GestureGuide() {
    Row(Modifier.fillMaxSize()) {
        GuideZone("Previous", Icons.Filled.ChevronLeft, Modifier.weight(SIDE_ZONE_FRACTION), alignEnd = false)
        Box(
            Modifier
                .weight(1f - 2 * SIDE_ZONE_FRACTION)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Tap for\ncontrols",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        GuideZone("Next", Icons.Filled.ChevronRight, Modifier.weight(SIDE_ZONE_FRACTION), alignEnd = true)
    }
}

@Composable
private fun GuideZone(label: String, icon: ImageVector, modifier: Modifier, alignEnd: Boolean) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(
                Brush.horizontalGradient(
                    if (alignEnd) listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f))
                    else listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White
            )
        }
    }
}

@Composable
private fun TopChrome(title: String, subtitle: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent))
            )
            .statusBarsPadding()
            .padding(start = 12.dp, end = 104.dp, top = 8.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DockButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Back",
            onClick = onBack,
            modifier = Modifier.testTag("slideshow_back_button")
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Crossfade(targetState = subtitle, animationSpec = tween(180), label = "entry_name") { name ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BottomDock(
    playing: Boolean,
    intervalMs: Int,
    onTogglePlay: () -> Unit,
    onCycleSpeed: () -> Unit,
    shuffle: Boolean,
    loop: Boolean,
    fit: Boolean,
    onShuffle: () -> Unit,
    onLoop: () -> Unit,
    onFit: () -> Unit,
    onSave: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            .navigationBarsPadding()
            .padding(top = 28.dp, bottom = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(DesignTokens.Radii.pill))
                .background(Color.Black.copy(alpha = 0.55f))
                .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(DesignTokens.Radii.pill))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DockButton(
                icon = Icons.Filled.Shuffle,
                contentDescription = "Shuffle",
                onClick = onShuffle,
                active = shuffle,
                modifier = Modifier.testTag("slideshow_shuffle_button")
            )
            DockButton(
                icon = Icons.Filled.Repeat,
                contentDescription = "Loop",
                onClick = onLoop,
                active = loop,
                modifier = Modifier.testTag("slideshow_loop_button")
            )

            // Speed chip: tap to cycle 1s → 2s → 3s → 5s → 8s → 15s
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(DesignTokens.Radii.pill))
                    .clickable(onClick = onCycleSpeed)
                    .padding(horizontal = 10.dp)
                    .testTag("slideshow_interval_chip"),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Timer,
                        contentDescription = "Change speed",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    AnimatedContent(
                        targetState = formatSeconds(intervalMs),
                        transitionSpec = {
                            (slideInVertically(tween(200)) { it } + fadeIn(tween(200)))
                                .togetherWith(slideOutVertically(tween(200)) { -it } + fadeOut(tween(150)))
                                .using(SizeTransform(clip = false))
                        },
                        label = "speed"
                    ) { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White
                        )
                    }
                }
            }

            // Big play / pause
            val playInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(
                        interactionSource = playInteraction,
                        indication = ripple(color = Color.White),
                        onClick = onTogglePlay
                    )
                    .testTag("slideshow_play_pause_button"),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(targetState = playing, animationSpec = tween(160), label = "play_icon") { isPlaying ->
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            DockButton(
                icon = if (fit) Icons.Filled.FitScreen else Icons.Filled.CropFree,
                contentDescription = if (fit) "Fill screen" else "Fit to screen",
                onClick = onFit,
                modifier = Modifier.testTag("slideshow_fit_button")
            )
            DockButton(
                icon = Icons.Filled.Download,
                contentDescription = "Save image to Gallery",
                onClick = onSave,
                modifier = Modifier.testTag("slideshow_save_button")
            )
        }
    }
}

private fun formatSeconds(ms: Int): String =
    if (ms % 1000 == 0) "${ms / 1000}s" else String.format(java.util.Locale.US, "%.1fs", ms / 1000f)

/** Thin champagne line along the very top edge that fills up until the next image. */
@Composable
private fun TimeLine(progress: () -> Float) {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(Color.White.copy(alpha = 0.14f))
            .testTag("slideshow_time_line")
    ) {
        // Drawn in the draw phase so the per-frame progress never triggers recomposition.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val w = size.width * progress().coerceIn(0f, 1f)
                    drawRect(color = primary, size = androidx.compose.ui.geometry.Size(w, size.height))
                    // Soft glowing head
                    if (w > 0f) {
                        drawCircle(
                            color = primary.copy(alpha = 0.55f),
                            radius = size.height * 1.6f,
                            center = Offset(w, size.height / 2f)
                        )
                    }
                }
        )
    }
}

/** Glass pill with an odometer-style "12 / 80" page number. */
@Composable
private fun PageCounter(index: Int, total: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(DesignTokens.Radii.pill))
            .background(Color.Black.copy(alpha = 0.5f))
            .border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(DesignTokens.Radii.pill))
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("slideshow_page_counter"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                val up = targetState > initialState
                (slideInVertically(tween(220)) { if (up) it else -it } + fadeIn(tween(220)))
                    .togetherWith(slideOutVertically(tween(220)) { if (up) -it else it } + fadeOut(tween(160)))
                    .using(SizeTransform(clip = false))
            },
            label = "page_counter"
        ) { i ->
            Text(
                text = "${i + 1}",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White
            )
        }
        Text(
            text = " / $total",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun DockButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = ripple(color = Color.White), onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) MaterialTheme.colorScheme.primary else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}
