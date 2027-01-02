package com.example.ui.reader

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Command emitted by `<` / `>` scrubber arrows to trigger a fast animated page turn. */
data class FlipCommand(val id: Long, val forward: Boolean)

/**
 * Portrait 3D Interactive Page Curl Canvas.
 *
 * - Grabbing the **lower half/bottom-right corner** folds the bottom edge cleanly UP & LEFT
 *   (just like the FlipHTML5 video corner fold!).
 * - Grabbing the **upper half/top-right corner** folds the top edge cleanly DOWN & LEFT!
 * - Double-tapping the right zone (`x >= width * 0.56f`) auto-flips forward smoothly.
 * - Supports Drive-style fluid pinch-to-zoom (`1.0x..4.5x`) + 1-finger pan when [isZoomMode] is ON.
 * - Responds to [externalFlipCommand] for fast animated turns from `<` / `>` buttons.
 */
@Composable
fun FlipBookCanvas(
    currentBitmap: Bitmap?,
    prevBitmap: Bitmap?,
    nextBitmap: Bitmap?,
    canGoNext: Boolean,
    canGoPrev: Boolean,
    isZoomMode: Boolean,
    zoomScale: Float,
    panOffset: Offset,
    externalFlipCommand: FlipCommand? = null,
    onZoomPanChange: (scale: Float, offset: Offset) -> Unit,
    onFlipNextComplete: () -> Unit,
    onFlipPrevComplete: () -> Unit,
    onFlipStarted: (forward: Boolean) -> Unit,
    onSingleTapCenter: () -> Unit,
    pageKey: Any,
    modifier: Modifier = Modifier
) {
    val latestCanGoNext by rememberUpdatedState(canGoNext)
    val latestCanGoPrev by rememberUpdatedState(canGoPrev)
    val latestOnFlipNext by rememberUpdatedState(onFlipNextComplete)
    val latestOnFlipPrev by rememberUpdatedState(onFlipPrevComplete)
    val latestOnFlipStarted by rememberUpdatedState(onFlipStarted)
    val latestOnSingleTap by rememberUpdatedState(onSingleTapCenter)
    val latestPageKey by rememberUpdatedState(pageKey)

    val scope = rememberCoroutineScope()
    var committedPageKey by remember { mutableStateOf(pageKey) }
    var waitingForPageKey by remember { mutableStateOf<Any?>(null) }
    var liveProgress by remember { mutableFloatStateOf(0f) }
    var isForwardCurl by remember { mutableStateOf(true) }
    var isAnimating by remember { mutableStateOf(false) }
    var animatingToComplete by remember { mutableStateOf(false) }
    var activeAnimJob by remember { mutableStateOf<Job?>(null) }
    // Vertical grab anchor: 0f = top corner, 1f = bottom corner
    var dragAnchorY by remember { mutableFloatStateOf(0.84f) }

    LaunchedEffect(pageKey) {
        if (committedPageKey != pageKey) {
            committedPageKey = pageKey
            if (waitingForPageKey != null && waitingForPageKey != pageKey) {
                activeAnimJob?.cancel()
                activeAnimJob = null
                waitingForPageKey = null
                liveProgress = 0f
                isAnimating = false
                animatingToComplete = false
            }
        }
    }

    fun commitPendingTurnImmediately() {
        activeAnimJob?.cancel()
        activeAnimJob = null
        if (waitingForPageKey != null) return
        val wasForward = isForwardCurl
        val canFinish = if (wasForward) latestCanGoNext else latestCanGoPrev
        if (canFinish) {
            waitingForPageKey = latestPageKey
            liveProgress = 1f
            isAnimating = false
            animatingToComplete = false
            if (wasForward) latestOnFlipNext() else latestOnFlipPrev()
        } else {
            liveProgress = 0f
            isAnimating = false
            animatingToComplete = false
        }
    }

    fun animateSettle(
        targetComplete: Boolean,
        forward: Boolean,
        fromProgress: Float,
        maxDurationMs: Int = 240
    ) {
        activeAnimJob?.cancel()
        isForwardCurl = forward
        isAnimating = true
        animatingToComplete = targetComplete
        if (targetComplete) {
            latestOnFlipStarted(forward)
        }
        val target = if (targetComplete) 1f else 0f
        val start = fromProgress.coerceIn(0f, 1f)
        val duration = if (targetComplete) {
            ((1f - start) * maxDurationMs).toInt().coerceIn(90, maxDurationMs)
        } else {
            (start * 170f).toInt().coerceIn(65, 160)
        }
        val originKey = latestPageKey
        activeAnimJob = scope.launch {
            try {
                val anim = Animatable(start)
                anim.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing)
                ) {
                    liveProgress = value
                }
                if (targetComplete) {
                    liveProgress = 1f
                    waitingForPageKey = originKey
                    isAnimating = false
                    animatingToComplete = false
                    if (forward) latestOnFlipNext() else latestOnFlipPrev()
                    // Safety net: if parent did not change pageKey, unlock so future swipes always work.
                    delay(140L)
                    if (waitingForPageKey == originKey && latestPageKey == originKey) {
                        waitingForPageKey = null
                        liveProgress = 0f
                    }
                } else {
                    liveProgress = 0f
                    isAnimating = false
                    animatingToComplete = false
                }
            } catch (_: CancellationException) {
                // Intentionally interrupted by next swipe or page commit.
            }
        }
    }

    LaunchedEffect(externalFlipCommand?.id) {
        val cmd = externalFlipCommand ?: return@LaunchedEffect
        if (isZoomMode) return@LaunchedEffect
        if (cmd.forward && !latestCanGoNext) return@LaunchedEffect
        if (!cmd.forward && !latestCanGoPrev) return@LaunchedEffect
        if (waitingForPageKey != null && waitingForPageKey != latestPageKey) {
            committedPageKey = latestPageKey
            waitingForPageKey = null
            liveProgress = 0f
            isAnimating = false
            animatingToComplete = false
        } else if (isAnimating && animatingToComplete) {
            commitPendingTurnImmediately()
        }
        dragAnchorY = if (cmd.forward) 0.82f else 0.78f
        animateSettle(targetComplete = true, forward = cmd.forward, fromProgress = 0f, maxDurationMs = 240)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF14171F))
            .then(
                if (isZoomMode) {
                    // Pure 2-finger pinch-to-zoom (1.0x..5.0x) + drag freely anywhere across the page!
                    Modifier.pointerInput(isZoomMode) {
                        var currentScale = zoomScale
                        var currentOffset = panOffset
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (currentScale * zoom).coerceIn(1.0f, 5.0f)
                            currentScale = newScale
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val maxPanX = (w * (newScale - 1f)) * 0.5f + w * 0.08f
                            val maxPanY = (h * (newScale - 1f)) * 0.5f + h * 0.08f
                            currentOffset = if (newScale <= 1.02f && zoom < 1f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    x = (currentOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                    y = (currentOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                                )
                            }
                            onZoomPanChange(currentScale, currentOffset)
                        }
                    }
                } else {
                    // Unified single pointerInput keyed on isZoomMode so pageKey updates NEVER cancel or drop touches!
                    Modifier.pointerInput(isZoomMode) {
                        var lastTapTime = 0L
                        var lastTapPos = Offset.Zero
                        val touchSlopPx = min(viewConfiguration.touchSlop * 0.45f, 14f)

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)

                            // Clear any finished turn waiting on recomposition, or settle an in-flight turn immediately.
                            if (waitingForPageKey != null) {
                                if (waitingForPageKey != latestPageKey) {
                                    committedPageKey = latestPageKey
                                    waitingForPageKey = null
                                    liveProgress = 0f
                                    isAnimating = false
                                    animatingToComplete = false
                                } else {
                                    // Literally waiting 1 frame for currentPage++ to recompose; avoid double-flip.
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        if (ev.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                }
                            } else if (isAnimating) {
                                if (animatingToComplete) {
                                    commitPendingTurnImmediately()
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        if (ev.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                } else {
                                    activeAnimJob?.cancel()
                                    activeAnimJob = null
                                    liveProgress = 0f
                                    isAnimating = false
                                }
                            }

                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                            val startPos = down.position
                            val startTime = down.uptimeMillis
                            var latestPos = down.position
                            var latestTime = down.uptimeMillis
                            var dragging = false
                            var dragForward = true
                            val pointerId = down.id

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount > 1) {
                                    if (dragging) {
                                        dragging = false
                                        animateSettle(targetComplete = false, forward = dragForward, fromProgress = liveProgress)
                                    }
                                    while (true) {
                                        val drain = awaitPointerEvent(PointerEventPass.Main)
                                        if (drain.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                }

                                val change = event.changes.firstOrNull { it.id == pointerId } ?: event.changes.firstOrNull()
                                if (change == null) {
                                    if (dragging) {
                                        animateSettle(targetComplete = false, forward = dragForward, fromProgress = liveProgress)
                                    }
                                    return@awaitEachGesture
                                }

                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                latestPos = change.position
                                latestTime = change.uptimeMillis

                                val totalDx = change.position.x - startPos.x
                                val totalDy = change.position.y - startPos.y
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)

                                if (!dragging) {
                                    val absDx = abs(totalDx)
                                    val absDy = abs(totalDy)
                                    if (absDx >= touchSlopPx && absDx >= absDy * 0.65f) {
                                        val goingForward = totalDx < 0f
                                        if ((goingForward && latestCanGoNext) || (!goingForward && latestCanGoPrev)) {
                                            dragging = true
                                            dragForward = goingForward
                                            isForwardCurl = goingForward
                                            dragAnchorY = (change.position.y / h).coerceIn(0.06f, 0.94f)
                                        }
                                    }
                                }

                                if (dragging) {
                                    change.consume()
                                    dragAnchorY = (change.position.y / h).coerceIn(0.06f, 0.94f)
                                    liveProgress = if (dragForward) {
                                        (-totalDx / (w * 0.72f)).coerceIn(0f, 1f)
                                    } else {
                                        (totalDx / (w * 0.72f)).coerceIn(0f, 1f)
                                    }
                                }

                                if (!change.pressed) {
                                    val elapsedMs = (latestTime - startTime).coerceAtLeast(1L)
                                    val absDx = abs(totalDx)
                                    val absDy = abs(totalDy)
                                    val trackerVx = velocityTracker.calculateVelocity().x
                                    val overallVx = totalDx / (elapsedMs / 1000f)
                                    val effectiveVx = if (abs(trackerVx) >= abs(overallVx)) trackerVx else overallVx

                                    if (dragging) {
                                        val isFlick = if (dragForward) effectiveVx < -140f else effectiveVx > 140f
                                        val movedEnough = absDx >= max(24f, w * 0.07f)
                                        val shouldComplete = movedEnough || isFlick
                                        animateSettle(
                                            targetComplete = shouldComplete,
                                            forward = dragForward,
                                            fromProgress = liveProgress
                                        )
                                    } else {
                                        // Ultra-fast short flick that lifted before drag loop activated
                                        val isQuickSwipe = absDx >= max(18f, w * 0.055f) &&
                                            absDx > absDy * 0.85f &&
                                            abs(effectiveVx) > 150f
                                        if (isQuickSwipe) {
                                            val goingForward = totalDx < 0f
                                            if ((goingForward && latestCanGoNext) || (!goingForward && latestCanGoPrev)) {
                                                dragAnchorY = (latestPos.y / h).coerceIn(0.06f, 0.94f)
                                                animateSettle(
                                                    targetComplete = true,
                                                    forward = goingForward,
                                                    fromProgress = 0.04f
                                                )
                                            }
                                        } else if (absDx < 20f && absDy < 20f) {
                                            val distFromLast = (latestPos - lastTapPos).getDistance()
                                            if (latestTime - lastTapTime in 40L..300L &&
                                                distFromLast < 110f &&
                                                latestPos.x >= size.width * 0.72f &&
                                                latestCanGoNext
                                            ) {
                                                lastTapTime = 0L
                                                dragAnchorY = 0.82f
                                                animateSettle(
                                                    targetComplete = true,
                                                    forward = true,
                                                    fromProgress = 0f,
                                                    maxDurationMs = 280
                                                )
                                            } else {
                                                lastTapTime = latestTime
                                                lastTapPos = latestPos
                                                latestOnSingleTap()
                                            }
                                        }
                                    }
                                    return@awaitEachGesture
                                }
                            }
                        }
                    }
                }
            )
    ) {
        val currentImg = remember(currentBitmap) { currentBitmap?.asImageBitmap() }
        val prevImg = remember(prevBitmap) { prevBitmap?.asImageBitmap() }
        val nextImg = remember(nextBitmap) { nextBitmap?.asImageBitmap() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = if (isZoomMode) zoomScale else 1f
                    scaleY = if (isZoomMode) zoomScale else 1f
                    translationX = if (isZoomMode) panOffset.x else 0f
                    translationY = if (isZoomMode) panOffset.y else 0f
                }
        ) {
            val progress = if (pageKey != committedPageKey) 0f else liveProgress
            val targetRect = computePageFitRect(currentBitmap, size.width, size.height)

            if (progress <= 0.002f) {
                drawPagePaper(currentImg, targetRect)
            } else if (isForwardCurl) {
                val nextRect = computePageFitRect(nextBitmap ?: currentBitmap, size.width, size.height)
                drawPagePaper(nextImg, nextRect)
                drawVideoStyleCornerCurl(
                    frontImg = currentImg,
                    pageRect = targetRect,
                    progress = progress,
                    anchorYNorm = dragAnchorY
                )
            } else {
                drawPagePaper(currentImg, targetRect)
                val prevRect = computePageFitRect(prevBitmap ?: currentBitmap, size.width, size.height)
                drawBackwardUnfoldCurl(
                    prevImg = prevImg,
                    pageRect = prevRect,
                    progress = progress,
                    anchorYNorm = dragAnchorY
                )
            }
        }
    }
}

/**
 * True physical Open-Book Double-Page Spread Flip Canvas for LANDSCAPE mode!
 *
 * - Keeps the **left page flat** while lifting the **right page** up off the right side.
 * - Immediately reveals the **next spread's right page text** underneath as soon as peeling begins
 *   (zero blank loading flash!).
 * - Swings the lifting right page across the center spine **all the way onto the left half**:
 *     - First half (`0.0 .. 0.5`): shows front face (current right page) narrowing with 3D foreshortening.
 *     - Second half (`0.5 .. 1.0`): smoothly reveals back face (**next spread's even left page**)
 *       laying flat right over the old left page!
 * - Mirrors symmetrically for backward left-to-right flips!
 */
@Composable
fun SpreadFlipBookCanvas(
    curLeft: Bitmap?,
    curRight: Bitmap?,
    nextLeft: Bitmap?,
    nextRight: Bitmap?,
    prevLeft: Bitmap?,
    prevRight: Bitmap?,
    canGoNext: Boolean,
    canGoPrev: Boolean,
    isZoomMode: Boolean,
    zoomScale: Float,
    panOffset: Offset,
    externalFlipCommand: FlipCommand? = null,
    onZoomPanChange: (scale: Float, offset: Offset) -> Unit,
    onFlipNextComplete: () -> Unit,
    onFlipPrevComplete: () -> Unit,
    onFlipStarted: (forward: Boolean) -> Unit,
    onSingleTapCenter: () -> Unit,
    spreadKey: Any,
    modifier: Modifier = Modifier
) {
    val latestCanGoNext by rememberUpdatedState(canGoNext)
    val latestCanGoPrev by rememberUpdatedState(canGoPrev)
    val latestOnFlipNext by rememberUpdatedState(onFlipNextComplete)
    val latestOnFlipPrev by rememberUpdatedState(onFlipPrevComplete)
    val latestOnFlipStarted by rememberUpdatedState(onFlipStarted)
    val latestOnSingleTap by rememberUpdatedState(onSingleTapCenter)
    val latestSpreadKey by rememberUpdatedState(spreadKey)

    val scope = rememberCoroutineScope()
    var committedSpreadKey by remember { mutableStateOf(spreadKey) }
    var waitingForSpreadKey by remember { mutableStateOf<Any?>(null) }
    var liveProgress by remember { mutableFloatStateOf(0f) }
    var isForwardTurn by remember { mutableStateOf(true) }
    var isAnimating by remember { mutableStateOf(false) }
    var animatingToComplete by remember { mutableStateOf(false) }
    var activeAnimJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(spreadKey) {
        if (committedSpreadKey != spreadKey) {
            committedSpreadKey = spreadKey
            if (waitingForSpreadKey != null && waitingForSpreadKey != spreadKey) {
                activeAnimJob?.cancel()
                activeAnimJob = null
                waitingForSpreadKey = null
                liveProgress = 0f
                isAnimating = false
                animatingToComplete = false
            }
        }
    }

    fun commitPendingSpreadTurnImmediately() {
        activeAnimJob?.cancel()
        activeAnimJob = null
        if (waitingForSpreadKey != null) return
        val wasForward = isForwardTurn
        val canFinish = if (wasForward) latestCanGoNext else latestCanGoPrev
        if (canFinish) {
            waitingForSpreadKey = latestSpreadKey
            liveProgress = 1f
            isAnimating = false
            animatingToComplete = false
            if (wasForward) latestOnFlipNext() else latestOnFlipPrev()
        } else {
            liveProgress = 0f
            isAnimating = false
            animatingToComplete = false
        }
    }

    fun animateSpreadSettle(
        targetComplete: Boolean,
        forward: Boolean,
        fromProgress: Float,
        maxDurationMs: Int = 300
    ) {
        activeAnimJob?.cancel()
        isForwardTurn = forward
        isAnimating = true
        animatingToComplete = targetComplete
        if (targetComplete) {
            latestOnFlipStarted(forward)
        }
        val target = if (targetComplete) 1f else 0f
        val start = fromProgress.coerceIn(0f, 1f)
        val duration = if (targetComplete) {
            ((1f - start) * maxDurationMs).toInt().coerceIn(110, maxDurationMs)
        } else {
            (start * 180f).toInt().coerceIn(65, 170)
        }
        val originKey = latestSpreadKey
        activeAnimJob = scope.launch {
            try {
                val anim = Animatable(start)
                anim.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing)
                ) {
                    liveProgress = value
                }
                if (targetComplete) {
                    liveProgress = 1f
                    waitingForSpreadKey = originKey
                    isAnimating = false
                    animatingToComplete = false
                    if (forward) latestOnFlipNext() else latestOnFlipPrev()
                    delay(140L)
                    if (waitingForSpreadKey == originKey && latestSpreadKey == originKey) {
                        waitingForSpreadKey = null
                        liveProgress = 0f
                    }
                } else {
                    liveProgress = 0f
                    isAnimating = false
                    animatingToComplete = false
                }
            } catch (_: CancellationException) {
                // Intentionally interrupted by next swipe or spread commit.
            }
        }
    }

    LaunchedEffect(externalFlipCommand?.id) {
        val cmd = externalFlipCommand ?: return@LaunchedEffect
        if (isZoomMode) return@LaunchedEffect
        if (cmd.forward && !latestCanGoNext) return@LaunchedEffect
        if (!cmd.forward && !latestCanGoPrev) return@LaunchedEffect
        if (waitingForSpreadKey != null && waitingForSpreadKey != latestSpreadKey) {
            committedSpreadKey = latestSpreadKey
            waitingForSpreadKey = null
            liveProgress = 0f
            isAnimating = false
            animatingToComplete = false
        } else if (isAnimating && animatingToComplete) {
            commitPendingSpreadTurnImmediately()
        }
        animateSpreadSettle(targetComplete = true, forward = cmd.forward, fromProgress = 0f, maxDurationMs = 280)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF14171F))
            .then(
                if (isZoomMode) {
                    Modifier.pointerInput(isZoomMode) {
                        var currentScale = zoomScale
                        var currentOffset = panOffset
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (currentScale * zoom).coerceIn(1.0f, 5.0f)
                            currentScale = newScale
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val maxPanX = (w * (newScale - 1f)) * 0.5f + w * 0.08f
                            val maxPanY = (h * (newScale - 1f)) * 0.5f + h * 0.08f
                            currentOffset = if (newScale <= 1.02f && zoom < 1f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    x = (currentOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                    y = (currentOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                                )
                            }
                            onZoomPanChange(currentScale, currentOffset)
                        }
                    }
                } else {
                    // Unified single pointerInput keyed on isZoomMode so spreadKey updates NEVER drop swipes!
                    Modifier.pointerInput(isZoomMode) {
                        var lastTapTime = 0L
                        var lastTapPos = Offset.Zero
                        val touchSlopPx = min(viewConfiguration.touchSlop * 0.45f, 14f)

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)

                            if (waitingForSpreadKey != null) {
                                if (waitingForSpreadKey != latestSpreadKey) {
                                    committedSpreadKey = latestSpreadKey
                                    waitingForSpreadKey = null
                                    liveProgress = 0f
                                    isAnimating = false
                                    animatingToComplete = false
                                } else {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        if (ev.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                }
                            } else if (isAnimating) {
                                if (animatingToComplete) {
                                    commitPendingSpreadTurnImmediately()
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        if (ev.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                } else {
                                    activeAnimJob?.cancel()
                                    activeAnimJob = null
                                    liveProgress = 0f
                                    isAnimating = false
                                }
                            }

                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                            val startPos = down.position
                            val startTime = down.uptimeMillis
                            var latestPos = down.position
                            var latestTime = down.uptimeMillis
                            var dragging = false
                            var dragForward = true
                            val pointerId = down.id

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount > 1) {
                                    if (dragging) {
                                        dragging = false
                                        animateSpreadSettle(targetComplete = false, forward = dragForward, fromProgress = liveProgress)
                                    }
                                    while (true) {
                                        val drain = awaitPointerEvent(PointerEventPass.Main)
                                        if (drain.changes.none { it.pressed }) break
                                    }
                                    return@awaitEachGesture
                                }

                                val change = event.changes.firstOrNull { it.id == pointerId } ?: event.changes.firstOrNull()
                                if (change == null) {
                                    if (dragging) {
                                        animateSpreadSettle(targetComplete = false, forward = dragForward, fromProgress = liveProgress)
                                    }
                                    return@awaitEachGesture
                                }

                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                latestPos = change.position
                                latestTime = change.uptimeMillis

                                val totalDx = change.position.x - startPos.x
                                val totalDy = change.position.y - startPos.y
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val halfW = (w * 0.72f).coerceAtLeast(1f)

                                if (!dragging) {
                                    val absDx = abs(totalDx)
                                    val absDy = abs(totalDy)
                                    if (absDx >= touchSlopPx && absDx >= absDy * 0.65f) {
                                        val goingForward = totalDx < 0f
                                        if ((goingForward && latestCanGoNext) || (!goingForward && latestCanGoPrev)) {
                                            dragging = true
                                            dragForward = goingForward
                                            isForwardTurn = goingForward
                                        }
                                    }
                                }

                                if (dragging) {
                                    change.consume()
                                    liveProgress = if (dragForward) {
                                        (-totalDx / halfW).coerceIn(0f, 1f)
                                    } else {
                                        (totalDx / halfW).coerceIn(0f, 1f)
                                    }
                                }

                                if (!change.pressed) {
                                    val elapsedMs = (latestTime - startTime).coerceAtLeast(1L)
                                    val absDx = abs(totalDx)
                                    val absDy = abs(totalDy)
                                    val trackerVx = velocityTracker.calculateVelocity().x
                                    val overallVx = totalDx / (elapsedMs / 1000f)
                                    val effectiveVx = if (abs(trackerVx) >= abs(overallVx)) trackerVx else overallVx

                                    if (dragging) {
                                        val isFlick = if (dragForward) effectiveVx < -140f else effectiveVx > 140f
                                        val movedEnough = absDx >= max(28f, w * 0.07f)
                                        val shouldComplete = movedEnough || isFlick
                                        animateSpreadSettle(
                                            targetComplete = shouldComplete,
                                            forward = dragForward,
                                            fromProgress = liveProgress
                                        )
                                    } else {
                                        val isQuickSwipe = absDx >= max(20f, w * 0.055f) &&
                                            absDx > absDy * 0.85f &&
                                            abs(effectiveVx) > 150f
                                        if (isQuickSwipe) {
                                            val goingForward = totalDx < 0f
                                            if ((goingForward && latestCanGoNext) || (!goingForward && latestCanGoPrev)) {
                                                animateSpreadSettle(
                                                    targetComplete = true,
                                                    forward = goingForward,
                                                    fromProgress = 0.04f
                                                )
                                            }
                                        } else if (absDx < 20f && absDy < 20f) {
                                            val distFromLast = (latestPos - lastTapPos).getDistance()
                                            if (latestTime - lastTapTime in 40L..300L &&
                                                distFromLast < 110f &&
                                                latestPos.x >= size.width * 0.72f &&
                                                latestCanGoNext
                                            ) {
                                                lastTapTime = 0L
                                                animateSpreadSettle(
                                                    targetComplete = true,
                                                    forward = true,
                                                    fromProgress = 0f,
                                                    maxDurationMs = 340
                                                )
                                            } else {
                                                lastTapTime = latestTime
                                                lastTapPos = latestPos
                                                latestOnSingleTap()
                                            }
                                        }
                                    }
                                    return@awaitEachGesture
                                }
                            }
                        }
                    }
                }
            )
    ) {
        val curLeftImg = remember(curLeft) { curLeft?.asImageBitmap() }
        val curRightImg = remember(curRight) { curRight?.asImageBitmap() }
        val nextLeftImg = remember(nextLeft) { nextLeft?.asImageBitmap() }
        val nextRightImg = remember(nextRight) { nextRight?.asImageBitmap() }
        val prevLeftImg = remember(prevLeft) { prevLeft?.asImageBitmap() }
        val prevRightImg = remember(prevRight) { prevRight?.asImageBitmap() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = if (isZoomMode) zoomScale else 1f
                    scaleY = if (isZoomMode) zoomScale else 1f
                    translationX = if (isZoomMode) panOffset.x else 0f
                    translationY = if (isZoomMode) panOffset.y else 0f
                }
        ) {
            val refBmp = curRight ?: curLeft ?: nextRight ?: prevLeft
            val pageAspect = if (refBmp != null && refBmp.height > 0) {
                refBmp.width.toFloat() / refBmp.height.toFloat()
            } else 0.707f

            val halfCanvasW = size.width / 2f
            val fittedPageH = min(size.height, halfCanvasW / pageAspect)
            val fittedPageW = fittedPageH * pageAspect
            val bookLeft = (size.width - fittedPageW * 2f) / 2f
            val bookTop = (size.height - fittedPageH) / 2f
            val spineX = bookLeft + fittedPageW

            val leftRect = Rect(bookLeft, bookTop, spineX, bookTop + fittedPageH)
            val rightRect = Rect(spineX, bookTop, spineX + fittedPageW, bookTop + fittedPageH)

            val p = if (spreadKey != committedSpreadKey) 0f else liveProgress

            if (p <= 0.002f) {
                // Resting flat open book
                drawSingleBookLeaf(curLeftImg, leftRect, isBlankCoverInside = curLeftImg == null)
                drawSingleBookLeaf(curRightImg, rightRect, isBlankCoverInside = curRightImg == null)
                drawCenterBookSpine(spineX, bookTop, fittedPageH)
            } else if (isForwardTurn) {
                // Underneath: Current LEFT stays visible + NEXT RIGHT text is ALREADY revealed underneath right leaf!
                drawSingleBookLeaf(curLeftImg, leftRect, isBlankCoverInside = curLeftImg == null)
                drawSingleBookLeaf(nextRightImg, rightRect, isBlankCoverInside = nextRightImg == null)

                val angle = p * PI.toFloat()
                val cosA = cos(angle)
                val sinA = sin(angle)
                // Gentle vertical arc lift mimicking real rigid/curved paper sweeping over the spine
                val arcLift = sinA * fittedPageH * 0.06f

                if (p < 0.5f) {
                    // Cast shadow onto next right page beneath the lifting leaf
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.45f * sinA), Color.Transparent),
                            startX = spineX,
                            endX = spineX + fittedPageW * (0.65f + 0.35f * (1f - cosA))
                        ),
                        topLeft = rightRect.topLeft,
                        size = rightRect.size
                    )
                    // Current RIGHT page swinging upward toward center spine
                    val edgeW = (fittedPageW * cosA).coerceAtLeast(2f)
                    val leafPath = Path().apply {
                        moveTo(spineX, bookTop)
                        lineTo(spineX + edgeW, bookTop - arcLift * 0.55f)
                        lineTo(spineX + edgeW, bookTop + fittedPageH + arcLift * 0.55f)
                        lineTo(spineX, bookTop + fittedPageH)
                        close()
                    }
                    clipPath(leafPath) {
                        val destRect = Rect(spineX, bookTop - arcLift * 0.55f, spineX + edgeW, bookTop + fittedPageH + arcLift * 0.55f)
                        drawSingleBookLeaf(curRightImg, destRect, isBlankCoverInside = curRightImg == null)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.14f * sinA), Color.Transparent, Color.Black.copy(alpha = 0.22f * sinA)),
                                startX = spineX,
                                endX = spineX + edgeW
                            ),
                            topLeft = destRect.topLeft,
                            size = destRect.size
                        )
                    }
                    // Moving paper edge specular highlight
                    drawLine(
                        color = Color.White.copy(alpha = 0.7f * sinA),
                        start = Offset(spineX + edgeW, bookTop - arcLift * 0.55f),
                        end = Offset(spineX + edgeW, bookTop + fittedPageH + arcLift * 0.55f),
                        strokeWidth = 2.5f
                    )
                } else {
                    // Second half: back side (NEXT LEFT even page!) sweeps down smoothly onto LEFT half!
                    val edgeW = (fittedPageW * (-cosA)).coerceAtLeast(2f)
                    // Shadow falling onto old left page underneath
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f * sinA)),
                            startX = (spineX - edgeW - fittedPageW * 0.35f).coerceAtLeast(bookLeft),
                            endX = spineX
                        ),
                        topLeft = leftRect.topLeft,
                        size = leftRect.size
                    )
                    val leafPath = Path().apply {
                        moveTo(spineX - edgeW, bookTop - arcLift * 0.55f)
                        lineTo(spineX, bookTop)
                        lineTo(spineX, bookTop + fittedPageH)
                        lineTo(spineX - edgeW, bookTop + fittedPageH + arcLift * 0.55f)
                        close()
                    }
                    clipPath(leafPath) {
                        val destRect = Rect(spineX - edgeW, bookTop - arcLift * 0.55f, spineX, bookTop + fittedPageH + arcLift * 0.55f)
                        drawSingleBookLeaf(nextLeftImg, destRect, isBlankCoverInside = nextLeftImg == null)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.18f * sinA), Color.Transparent, Color.Black.copy(alpha = 0.16f * sinA)),
                                startX = spineX - edgeW,
                                endX = spineX
                            ),
                            topLeft = destRect.topLeft,
                            size = destRect.size
                        )
                    }
                    drawLine(
                        color = Color.White.copy(alpha = 0.7f * sinA),
                        start = Offset(spineX - edgeW, bookTop - arcLift * 0.55f),
                        end = Offset(spineX - edgeW, bookTop + fittedPageH + arcLift * 0.55f),
                        strokeWidth = 2.5f
                    )
                }
                drawCenterBookSpine(spineX, bookTop, fittedPageH)
            } else {
                // Backward turn: Previous LEFT already visible underneath left leaf + Current RIGHT stays flat
                drawSingleBookLeaf(prevLeftImg, leftRect, isBlankCoverInside = prevLeftImg == null)
                drawSingleBookLeaf(curRightImg, rightRect, isBlankCoverInside = curRightImg == null)

                val angle = p * PI.toFloat()
                val cosA = cos(angle)
                val sinA = sin(angle)
                val arcLift = sinA * fittedPageH * 0.06f

                if (p < 0.5f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f * sinA)),
                            startX = bookLeft,
                            endX = spineX
                        ),
                        topLeft = leftRect.topLeft,
                        size = leftRect.size
                    )
                    val edgeW = (fittedPageW * cosA).coerceAtLeast(2f)
                    val destRect = Rect(spineX - edgeW, bookTop - arcLift * 0.55f, spineX, bookTop + fittedPageH + arcLift * 0.55f)
                    val leafPath = Path().apply {
                        moveTo(spineX - edgeW, destRect.top)
                        lineTo(spineX, bookTop)
                        lineTo(spineX, bookTop + fittedPageH)
                        lineTo(spineX - edgeW, destRect.bottom)
                        close()
                    }
                    clipPath(leafPath) {
                        drawSingleBookLeaf(curLeftImg, destRect, isBlankCoverInside = curLeftImg == null)
                    }
                } else {
                    val edgeW = (fittedPageW * (-cosA)).coerceAtLeast(2f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.42f * sinA), Color.Transparent),
                            startX = spineX,
                            endX = spineX + fittedPageW
                        ),
                        topLeft = rightRect.topLeft,
                        size = rightRect.size
                    )
                    val destRect = Rect(spineX, bookTop - arcLift * 0.55f, spineX + edgeW, bookTop + fittedPageH + arcLift * 0.55f)
                    val leafPath = Path().apply {
                        moveTo(spineX, bookTop)
                        lineTo(spineX + edgeW, destRect.top)
                        lineTo(spineX + edgeW, destRect.bottom)
                        lineTo(spineX, bookTop + fittedPageH)
                        close()
                    }
                    clipPath(leafPath) {
                        drawSingleBookLeaf(prevRightImg, destRect, isBlankCoverInside = prevRightImg == null)
                    }
                }
                drawCenterBookSpine(spineX, bookTop, fittedPageH)
            }
        }
    }
}

private fun DrawScope.drawSingleBookLeaf(img: ImageBitmap?, rect: Rect, isBlankCoverInside: Boolean) {
    drawRect(
        color = if (isBlankCoverInside) Color(0xFFF3F1EC) else Color.White,
        topLeft = rect.topLeft,
        size = rect.size
    )
    if (img != null) {
        drawImage(
            image = img,
            dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
            dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
        )
    }
}

private fun DrawScope.drawCenterBookSpine(spineX: Float, top: Float, height: Float) {
    val halfW = 18.dp.toPx()
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.24f),
                Color.Black.copy(alpha = 0.08f),
                Color.Transparent
            ),
            startX = spineX - halfW,
            endX = spineX + halfW
        ),
        topLeft = Offset(spineX - halfW, top),
        size = Size(halfW * 2f, height)
    )
}

fun computePageFitRect(bitmap: Bitmap?, canvasW: Float, canvasH: Float): Rect {
    if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
        val h = min(canvasH, canvasW * 1.414f)
        val top = (canvasH - h) / 2f
        return Rect(0f, top, canvasW, top + h)
    }
    val bmpRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
    val fullWidthHeight = canvasW / bmpRatio
    return if (fullWidthHeight <= canvasH) {
        val top = (canvasH - fullWidthHeight) / 2f
        Rect(0f, top, canvasW, top + fullWidthHeight)
    } else {
        val fittedW = canvasH * bmpRatio
        val left = (canvasW - fittedW) / 2f
        Rect(left, 0f, left + fittedW, canvasH)
    }
}

private fun DrawScope.drawPagePaper(img: ImageBitmap?, rect: Rect) {
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.45f),
        topLeft = Offset(rect.left, rect.top + 3f),
        size = Size(rect.width, rect.height),
        cornerRadius = CornerRadius(2f, 2f)
    )
    drawRect(color = Color.White, topLeft = rect.topLeft, size = rect.size)
    if (img != null) {
        drawImage(
            image = img,
            dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
            dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
        )
    }
}

/**
 * Video-accurate diagonal corner fold for portrait mode!
 * - Grabbing the **lower part** (`anchorYNorm >= 0.5`) tilts the fold strongly from bottom-left to right-mid-lower!
 * - Grabbing the **upper part** (`anchorYNorm < 0.5`) tilts the fold strongly from top-left to right-mid-upper!
 */
private fun DrawScope.drawVideoStyleCornerCurl(
    frontImg: ImageBitmap?,
    pageRect: Rect,
    progress: Float,
    anchorYNorm: Float
) {
    val left = pageRect.left
    val right = pageRect.right
    val top = pageRect.top
    val bottom = pageRect.bottom
    val w = pageRect.width
    val h = pageRect.height

    val env = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
    // Carry the fold ALL THE WAY past the left edge (-0.28 * w) so the page NEVER vanishes in the middle!
    val foldCenterX = right - (w * 1.28f) * progress

    // Strong diagonal corner bend matching video frames 00:03 (upper) and 00:05–00:11 (lower)!
    val isLowerGrab = anchorYNorm >= 0.5f
    val grabStrength = abs(anchorYNorm - 0.5f) * 2f
    val tiltSpan = w * (0.28f + 0.34f * grabStrength) * env
    val topFoldX = foldCenterX + (if (isLowerGrab) tiltSpan else -tiltSpan)
    val bottomFoldX = foldCenterX + (if (isLowerGrab) -tiltSpan else tiltSpan)

    val clippedTopFoldX = topFoldX.coerceIn(left, right)
    val clippedBottomFoldX = bottomFoldX.coerceIn(left, right)

    // Cast shadow onto next page underneath (sweeps smoothly off left edge too)
    val shadowW = max(20f, w * 0.16f * env)
    if (max(topFoldX, bottomFoldX) + shadowW > left) {
        val shadowPath = Path().apply {
            moveTo(clippedTopFoldX, top)
            lineTo(min(right, topFoldX + shadowW).coerceAtLeast(left), top)
            lineTo(min(right, bottomFoldX + shadowW).coerceAtLeast(left), bottom)
            lineTo(clippedBottomFoldX, bottom)
            close()
        }
        clipPath(shadowPath) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.45f * env), Color.Transparent),
                    startX = min(clippedTopFoldX, clippedBottomFoldX),
                    endX = max(clippedTopFoldX, clippedBottomFoldX) + shadowW
                ),
                topLeft = pageRect.topLeft,
                size = pageRect.size
            )
        }
    }

    // Remaining visible front page (only disappears once the fold actually exits PAST the left edge!)
    if (max(topFoldX, bottomFoldX) > left) {
        val frontClip = Path().apply {
            moveTo(left, top)
            lineTo(clippedTopFoldX, top)
            lineTo(clippedBottomFoldX, bottom)
            lineTo(left, bottom)
            close()
        }
        clipPath(frontClip) {
            drawPagePaper(frontImg, pageRect)
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f * env)),
                    startX = max(left, min(clippedTopFoldX, clippedBottomFoldX) - 65f),
                    endX = max(clippedTopFoldX, clippedBottomFoldX)
                ),
                topLeft = pageRect.topLeft,
                size = pageRect.size
            )
        }
    }

    // Curled-back white underside flap glides completely past the left edge off-screen!
    val flapWidth = (w * 0.42f * env + w * progress * 0.25f).coerceAtMost(w * 0.85f)
    val flapLeftTop = topFoldX - flapWidth
    val flapLeftBottom = bottomFoldX - flapWidth

    if (max(topFoldX, bottomFoldX) > left - 8f) {
        val underShadow = Path().apply {
            moveTo((flapLeftTop - 30f * env).coerceAtLeast(left), top)
            lineTo(flapLeftTop.coerceAtLeast(left), top)
            lineTo(flapLeftBottom.coerceAtLeast(left), bottom)
            lineTo((flapLeftBottom - 30f * env).coerceAtLeast(left), bottom)
            close()
        }
        clipPath(underShadow) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.30f * env)),
                    startX = min(flapLeftTop, flapLeftBottom).coerceAtLeast(left) - 30f * env,
                    endX = max(flapLeftTop, flapLeftBottom).coerceAtLeast(left)
                ),
                topLeft = pageRect.topLeft,
                size = pageRect.size
            )
        }

        val flapPath = Path().apply {
            moveTo(flapLeftTop.coerceAtLeast(left - 24f), top)
            lineTo(topFoldX.coerceAtLeast(left - 24f), top)
            lineTo(bottomFoldX.coerceAtLeast(left - 24f), bottom)
            lineTo(flapLeftBottom.coerceAtLeast(left - 24f), bottom)
            close()
        }
        clipPath(flapPath) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color(0xFFECE9E2), Color(0xFFFAF9F5), Color(0xFFFFFFFF), Color(0xFFE0DDD5)),
                    startX = min(flapLeftTop, flapLeftBottom),
                    endX = max(topFoldX, bottomFoldX)
                ),
                topLeft = Offset(min(flapLeftTop, flapLeftBottom) - 6f, top),
                size = Size(flapWidth + abs(topFoldX - bottomFoldX) + 28f, h)
            )
            if (frontImg != null) {
                withTransform({
                    scale(scaleX = -1f, scaleY = 1f, pivot = Offset(foldCenterX, pageRect.center.y))
                }) {
                    drawImage(
                        image = frontImg,
                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                        alpha = 0.16f
                    )
                }
            }
        }

        // Crisp crease highlight along the diagonal fold ridge until it leaves screen
        drawLine(
            color = Color.White.copy(alpha = 0.72f * env),
            start = Offset(topFoldX, top),
            end = Offset(bottomFoldX, bottom),
            strokeWidth = 3f
        )
    }
}

private fun DrawScope.drawBackwardUnfoldCurl(
    prevImg: ImageBitmap?,
    pageRect: Rect,
    progress: Float,
    anchorYNorm: Float
) {
    val left = pageRect.left
    val top = pageRect.top
    val bottom = pageRect.bottom
    val w = pageRect.width
    val env = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
    val foldX = left + w * progress
    val isLowerGrab = anchorYNorm >= 0.5f
    val tiltPx = w * 0.24f * (if (isLowerGrab) -1f else 1f) * env
    val topFoldX = (foldX + tiltPx).coerceIn(left, pageRect.right)
    val bottomFoldX = (foldX - tiltPx).coerceIn(left, pageRect.right)

    val shadowW = max(18f, w * 0.15f * env)
    val shadowPath = Path().apply {
        moveTo(topFoldX, top)
        lineTo(min(pageRect.right, topFoldX + shadowW), top)
        lineTo(min(pageRect.right, bottomFoldX + shadowW), bottom)
        lineTo(bottomFoldX, bottom)
        close()
    }
    clipPath(shadowPath) {
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Black.copy(alpha = 0.36f * env), Color.Transparent),
                startX = min(topFoldX, bottomFoldX),
                endX = max(topFoldX, bottomFoldX) + shadowW
            ),
            topLeft = pageRect.topLeft,
            size = pageRect.size
        )
    }

    val prevClip = Path().apply {
        moveTo(left, top)
        lineTo(topFoldX, top)
        lineTo(bottomFoldX, bottom)
        lineTo(left, bottom)
        close()
    }
    clipPath(prevClip) {
        drawPagePaper(prevImg, pageRect)
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f * env)),
                startX = max(left, min(topFoldX, bottomFoldX) - 65f),
                endX = max(topFoldX, bottomFoldX)
            ),
            topLeft = pageRect.topLeft,
            size = pageRect.size
        )
    }

    drawLine(
        color = Color.White.copy(alpha = 0.65f * env),
        start = Offset(topFoldX, top),
        end = Offset(bottomFoldX, bottom),
        strokeWidth = 3f
    )
}
