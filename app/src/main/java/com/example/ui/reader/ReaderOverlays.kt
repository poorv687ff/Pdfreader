package com.example.ui.reader

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.pdf.PdfPageEngine
import kotlin.math.hypot
import kotlin.math.roundToInt
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size

/**
 * Full-screen Thumbnails Grid overlay.
 */
@Composable
fun ThumbnailsOverlay(
    fileName: String,
    totalPages: Int,
    currentPage: Int,
    pdfPageEngine: PdfPageEngine,
    onSelectPage: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchText by remember { mutableStateOf("") }
    val allPages = remember(totalPages) { (1..totalPages.coerceAtLeast(1)).toList() }
    val filteredPages = remember(allPages, searchText) {
        val q = searchText.trim()
        if (q.isEmpty()) allPages else allPages.filter { it.toString().contains(q) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF1F2D46))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("thumbnails_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to reading",
                    tint = Color.White
                )
            }
            Text(
                text = "Thumbnails",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(48.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (searchText.isEmpty()) {
                    Text(text = "Page number...", color = Color(0xFF7B8494), fontSize = 14.sp)
                }
                BasicTextField(
                    value = searchText,
                    onValueChange = { value -> searchText = value.filter { it.isDigit() } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color(0xFF14171F)),
                    cursorBrush = SolidColor(Color(0xFF2563EB)),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (searchText.isNotEmpty()) {
                IconButton(onClick = { searchText = "" }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = Color(0xFF5D6472))
                }
            } else {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF5D6472))
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(items = filteredPages, key = { it }) { pageNum ->
                val isCurrent = pageNum == currentPage
                val bitmap by produceState<Bitmap?>(initialValue = null, fileName, pageNum) {
                    value = pdfPageEngine.renderPage(fileName, pageNum, targetWidth = 220, isThumbnail = true)
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSelectPage(pageNum) }
                        .testTag("thumbnail_page_$pageNum")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.72f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF2D4266))
                            .border(
                                width = if (isCurrent) 3.dp else 1.dp,
                                color = if (isCurrent) Color(0xFFF06D5E) else Color.White.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = bitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Page $pageNum",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            CircularProgressIndicator(
                                color = Color.White.copy(alpha = 0.8f),
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = pageNum.toString(),
                        color = if (isCurrent) Color(0xFFFFB4AA) else Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

/**
 * Upgraded Scrubber + Jump Bar:
 * - Box initially shows `5/8` (`"$currentPage/$totalPages"`).
 * - Tapping ANYWHERE on the box immediately clears everything inside so user types ONLY the page number.
 * - Uses keyboard **Search** button (`ImeAction.Search`) to jump!
 * - Uses `imePadding()` so the box lifts cleanly ABOVE the keyboard and never hides behind it!
 * - `<` and `>` arrows call [onStepAnimated] for fast animated page-turns!
 */
@Composable
fun ScrubberJumpPanel(
    fileName: String,
    currentPage: Int,
    totalPages: Int,
    pdfPageEngine: PdfPageEngine,
    onJumpToPage: (Int) -> Unit,
    onStepAnimated: (delta: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeTotal = totalPages.coerceAtLeast(1)
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember(currentPage, isScrubbing) {
        mutableFloatStateOf(currentPage.coerceIn(1, safeTotal).toFloat())
    }
    var isEditingJumpBox by remember { mutableStateOf(false) }
    var typedDigits by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(isEditingJumpBox) {
        if (isEditingJumpBox) {
            focusRequester.requestFocus()
        }
    }

    val previewPage = scrubValue.roundToInt().coerceIn(1, safeTotal)
    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = isScrubbing,
        key2 = previewPage
    ) {
        value = if (isScrubbing) {
            pdfPageEngine.renderPage(fileName, previewPage, targetWidth = 180, isThumbnail = true)
        } else null
    }

    fun submitTypedPage() {
        val parsed = typedDigits.trim().toIntOrNull()
        when {
            parsed == null -> {
                isEditingJumpBox = false
                errorMsg = null
                focusManager.clearFocus()
            }
            parsed > safeTotal -> {
                errorMsg = "This PDF doesn't have that many pages (max $safeTotal)."
            }
            parsed < 1 -> {
                errorMsg = "Page number must be at least 1."
            }
            else -> {
                errorMsg = null
                isEditingJumpBox = false
                focusManager.clearFocus()
                onJumpToPage(parsed)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (isScrubbing) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .padding(horizontal = 12.dp)
            ) {
                val fraction = if (safeTotal <= 1) 0f else (previewPage - 1).toFloat() / (safeTotal - 1).toFloat()
                val bubbleW = 74.dp
                val density = LocalDensity.current
                val maxXPx = with(density) { (maxWidth - bubbleW).toPx().coerceAtLeast(0f) }
                val offsetX = (maxXPx * fraction).roundToInt()

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF232936),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .offset { IntOffset(offsetX, 0) }
                        .width(bubbleW)
                        .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.74f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = previewBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Preview page $previewPage",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "$previewPage",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xEB222630),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    IconButton(
                        onClick = {
                            errorMsg = null
                            isEditingJumpBox = false
                            focusManager.clearFocus()
                            onStepAnimated(-1)
                        },
                        enabled = currentPage > 1,
                        modifier = Modifier.testTag("scrubber_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Previous page",
                            tint = if (currentPage > 1) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    // Tap ANYWHERE on this box -> clears `5/8` immediately and shows empty input for numeric Search!
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFFE5E8EE))
                            .clickable {
                                if (!isEditingJumpBox) {
                                    typedDigits = ""
                                    errorMsg = null
                                    isEditingJumpBox = true
                                }
                            }
                            .padding(horizontal = 16.dp)
                            .testTag("page_jump_box"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!isEditingJumpBox) {
                            Text(
                                text = "$currentPage/$safeTotal",
                                color = Color(0xFF14171F),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            BasicTextField(
                                value = typedDigits,
                                onValueChange = { raw ->
                                    typedDigits = raw.filter { it.isDigit() }
                                    errorMsg = null
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Search
                                ),
                                keyboardActions = KeyboardActions(
                                    onSearch = { submitTypedPage() },
                                    onGo = { submitTypedPage() },
                                    onDone = { submitTypedPage() }
                                ),
                                textStyle = MaterialTheme.typography.titleMedium.copy(
                                    color = Color(0xFF14171F),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                ),
                                cursorBrush = SolidColor(Color(0xFF2563EB)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .testTag("page_jump_input")
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            errorMsg = null
                            isEditingJumpBox = false
                            focusManager.clearFocus()
                            onStepAnimated(1)
                        },
                        enabled = currentPage < safeTotal,
                        modifier = Modifier.testTag("scrubber_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Next page",
                            tint = if (currentPage < safeTotal) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                if (errorMsg != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = errorMsg ?: "",
                        color = Color(0xFFFFB4AB),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }

                Slider(
                    value = scrubValue,
                    onValueChange = {
                        isScrubbing = true
                        scrubValue = it
                        errorMsg = null
                    },
                    onValueChangeFinished = {
                        val target = scrubValue.roundToInt().coerceIn(1, safeTotal)
                        isScrubbing = false
                        if (target != currentPage) {
                            onJumpToPage(target)
                        }
                    },
                    valueRange = 1f..safeTotal.toFloat().coerceAtLeast(1.01f),
                    enabled = safeTotal > 1,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF60A5FA),
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("page_scrubber_slider")
                )
            }
        }
    }
}

/**
 * Clean Draggable Dark-Yellow 45° Angled Pencil Bookmark + Orange→Red Delete Circle!
 *
 * - Drag tracking runs in the **stationary full-screen parent Box** (never on the offset node itself)
 *   so dragging follows the user's finger 1:1 with zero jitter, snapping, or stuck movement.
 * - Touches outside the pencil's hitbox pass straight through to page flip/scroll gestures.
 * - Styled like a tilted ✏️ pencil angled 45° from top-right down to bottom-left in rich dark yellow.
 * - Saved `(normX, normY)` anchors directly at the sharp bottom-left graphite tip.
 * - Dragging into the bottom orange→red circle turns both red and shakes the pencil; releasing deletes it!
 */
@Composable
fun DraggableBookmarkOverlay(
    normX: Float,
    normY: Float,
    onPositionSaved: (Float, Float) -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val bookmarkW = 60.dp
        val bookmarkH = 60.dp
        val bmWPx = with(density) { bookmarkW.toPx() }
        val bmHPx = with(density) { bookmarkH.toPx() }
        val grabPadPx = with(density) { 14.dp.toPx() }

        // Exact sharp graphite tip position at bottom-left of the 45° rotated pencil
        val tipFracX = 0.175f
        val tipFracY = 0.825f

        var posX by remember {
            mutableFloatStateOf(
                (normX * containerW - bmWPx * tipFracX).coerceIn(0f, (containerW - bmWPx).coerceAtLeast(0f))
            )
        }
        var posY by remember {
            mutableFloatStateOf(
                (normY * containerH - bmHPx * tipFracY).coerceIn(0f, (containerH - bmHPx).coerceAtLeast(0f))
            )
        }
        var isDragging by remember { mutableStateOf(false) }
        var isOverDeleteZone by remember { mutableStateOf(false) }

        // Sync saved position only when NOT actively dragging
        LaunchedEffect(normX, normY, containerW, containerH) {
            if (!isDragging) {
                posX = (normX * containerW - bmWPx * tipFracX).coerceIn(0f, (containerW - bmWPx).coerceAtLeast(0f))
                posY = (normY * containerH - bmHPx * tipFracY).coerceIn(0f, (containerH - bmHPx).coerceAtLeast(0f))
            }
        }

        // Delete target geometry directly in parent-local coordinates (immune to offset feedback loops!)
        val deleteBottomMarginPx = with(density) { 20.dp.toPx() }
        val deleteBaseRadiusPx = with(density) { 31.dp.toPx() }
        val deleteHitRadiusPx = with(density) { 64.dp.toPx() }
        val deleteCenterLocal = Offset(
            x = containerW / 2f,
            y = containerH - deleteBottomMarginPx - deleteBaseRadiusPx
        )

        val currentOnPositionSaved by rememberUpdatedState(onPositionSaved)
        val currentOnDeleted by rememberUpdatedState(onDeleted)

        // Shake/wiggle animation when hovering inside the delete circle!
        val infiniteTransition = rememberInfiniteTransition(label = "bm_shake")
        val shakeAngle by infiniteTransition.animateFloat(
            initialValue = -11f,
            targetValue = 11f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 80, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bm_shake_angle"
        )

        val deleteCircleColor by animateColorAsState(
            targetValue = if (isOverDeleteZone) Color(0xFFDC2626) else Color(0xFFF97316),
            label = "delete_circle_color"
        )

        // Stationary full-screen gesture host — tracks touches in parent space with zero lag or drift!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(containerW, containerH, bmWPx, bmHPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        val hitLeft = posX - grabPadPx
                        val hitRight = posX + bmWPx + grabPadPx
                        val hitTop = posY - grabPadPx
                        val hitBottom = posY + bmHPx + grabPadPx

                        // Pass through touches outside the pencil so page flipping & scrolling stay instant
                        if (downPos.x !in hitLeft..hitRight || downPos.y !in hitTop..hitBottom) {
                            return@awaitEachGesture
                        }

                        // Grabbed the bookmark! Consume down + all move events so page doesn't flip.
                        down.consume()
                        val grabOffset = Offset(downPos.x - posX, downPos.y - posY)
                        isDragging = true
                        isOverDeleteZone = false

                        val maxX = (containerW - bmWPx).coerceAtLeast(0f)
                        val maxY = (containerH - bmHPx).coerceAtLeast(0f)

                        try {
                            var pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                    ?: event.changes.firstOrNull()
                                    ?: break

                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }

                                if (change.positionChange() != Offset.Zero) {
                                    val p = change.position
                                    posX = (p.x - grabOffset.x).coerceIn(0f, maxX)
                                    posY = (p.y - grabOffset.y).coerceIn(0f, maxY)

                                    val bmCenter = Offset(posX + bmWPx / 2f, posY + bmHPx / 2f)
                                    val distCenter = hypot(
                                        bmCenter.x - deleteCenterLocal.x,
                                        bmCenter.y - deleteCenterLocal.y
                                    )
                                    val distFinger = hypot(
                                        p.x - deleteCenterLocal.x,
                                        p.y - deleteCenterLocal.y
                                    )
                                    isOverDeleteZone = distCenter <= deleteHitRadiusPx || distFinger <= deleteHitRadiusPx
                                }
                                change.consume()
                            }

                            val deleteNow = isOverDeleteZone
                            isDragging = false
                            isOverDeleteZone = false
                            if (deleteNow) {
                                currentOnDeleted()
                            } else {
                                val savedNormX = ((posX + bmWPx * tipFracX) / containerW).coerceIn(0.01f, 0.96f)
                                val savedNormY = ((posY + bmHPx * tipFracY) / containerH).coerceIn(0.04f, 0.98f)
                                currentOnPositionSaved(savedNormX, savedNormY)
                            }
                        } catch (_: Throwable) {
                            isDragging = false
                            isOverDeleteZone = false
                        }
                    }
                }
        ) {
            // Orange -> Red circular delete target centered above the bottom toolbar while dragging!
            if (isDragging) {
                Surface(
                    shape = CircleShape,
                    color = deleteCircleColor,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp)
                        .size(if (isOverDeleteZone) 74.dp else 62.dp)
                        .testTag("bookmark_delete_circle")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Drop here to delete bookmark",
                            tint = Color.White,
                            modifier = Modifier.size(if (isOverDeleteZone) 34.dp else 28.dp)
                        )
                    }
                }
            }

            // Purely visual Dark-Yellow 45° Angled Pencil Bookmark (no pointer modifier on offset node!)
            Box(
                modifier = Modifier
                    .offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
                    .size(width = bookmarkW, height = bookmarkH)
                    .graphicsLayer {
                        rotationZ = if (isOverDeleteZone) shakeAngle else 0f
                        scaleX = if (isDragging) 1.12f else 1f
                        scaleY = if (isDragging) 1.12f else 1f
                    }
                    .testTag("active_bookmark_ribbon")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val center = Offset(w / 2f, h / 2f)

                    // Rotate 45° so the top eraser points upper-right and sharp tip points lower-left (exact ✏️ tilt!)
                    rotate(degrees = 45f, pivot = center) {
                        val bodyW = w * 0.28f
                        val left = center.x - bodyW / 2f
                        val right = center.x + bodyW / 2f

                        val eraserTop = h * 0.08f
                        val ferruleTop = h * 0.20f
                        val bodyTop = h * 0.29f
                        val bodyBottom = h * 0.72f
                        val tipY = h * 0.96f

                        // Palette: rich dark yellow pencil (shifts bright crimson red when hovering delete!)
                        val outlineColor = if (isOverDeleteZone) Color(0xFF7F1D1D) else Color(0xFF4A3100)
                        val bodyCenterColor = if (isOverDeleteZone) Color(0xFFEF4444) else Color(0xFFE0A400)
                        val bodyLeftHighlight = if (isOverDeleteZone) Color(0xFFFCA5A5) else Color(0xFFF4C531)
                        val bodyRightShade = if (isOverDeleteZone) Color(0xFFB91C1C) else Color(0xFFA97100)
                        val woodColor = if (isOverDeleteZone) Color(0xFFFECACA) else Color(0xFFE6BE8A)
                        val woodShadeColor = if (isOverDeleteZone) Color(0xFFEF4444) else Color(0xFFC5965C)
                        val eraserColor = if (isOverDeleteZone) Color(0xFFDC2626) else Color(0xFFC95C5C)
                        val ferruleColor = if (isOverDeleteZone) Color(0xFFFCA5A5) else Color(0xFFB4BCC8)
                        val ferruleDarkColor = if (isOverDeleteZone) Color(0xFF991B1B) else Color(0xFF6B7280)
                        val graphiteColor = if (isOverDeleteZone) Color(0xFF450A0A) else Color(0xFF2B2D35)

                        // Soft drop shadow offset downward slightly for crisp depth on white & dark pages
                        val shadowPath = Path().apply {
                            moveTo(left + 2.5f, eraserTop + 3.5f)
                            lineTo(right + 2.5f, eraserTop + 3.5f)
                            lineTo(right + 2.5f, bodyBottom + 3.5f)
                            lineTo(center.x + 2.5f, tipY + 3.5f)
                            lineTo(left + 2.5f, bodyBottom + 3.5f)
                            close()
                        }
                        drawPath(path = shadowPath, color = Color.Black.copy(alpha = 0.28f))

                        // Rounded Eraser cap at top-right (in unrotated space: top)
                        drawRoundRect(
                            color = eraserColor,
                            topLeft = Offset(left, eraserTop),
                            size = Size(bodyW, ferruleTop - eraserTop + 4f),
                            cornerRadius = CornerRadius(bodyW * 0.36f, bodyW * 0.36f)
                        )
                        drawRoundRect(
                            color = outlineColor,
                            topLeft = Offset(left, eraserTop),
                            size = Size(bodyW, ferruleTop - eraserTop + 4f),
                            cornerRadius = CornerRadius(bodyW * 0.36f, bodyW * 0.36f),
                            style = Stroke(width = 2.0f)
                        )

                        // Silver metal ferrule band
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color(0xFFE2E8F0), ferruleColor, ferruleDarkColor),
                                startX = left,
                                endX = right
                            ),
                            topLeft = Offset(left, ferruleTop),
                            size = Size(bodyW, bodyTop - ferruleTop)
                        )
                        drawRect(
                            color = outlineColor,
                            topLeft = Offset(left, ferruleTop),
                            size = Size(bodyW, bodyTop - ferruleTop),
                            style = Stroke(width = 2.0f)
                        )
                        // Two subtle ferrule crimp lines
                        val ridge1Y = ferruleTop + (bodyTop - ferruleTop) * 0.35f
                        val ridge2Y = ferruleTop + (bodyTop - ferruleTop) * 0.68f
                        drawLine(ferruleDarkColor, Offset(left + 1.5f, ridge1Y), Offset(right - 1.5f, ridge1Y), strokeWidth = 1.6f)
                        drawLine(ferruleDarkColor, Offset(left + 1.5f, ridge2Y), Offset(right - 1.5f, ridge2Y), strokeWidth = 1.6f)

                        // Dark yellow hexagonal pencil shaft (3 facets for realistic 3D look!)
                        val facetW = bodyW / 3f
                        drawRect(
                            color = bodyLeftHighlight,
                            topLeft = Offset(left, bodyTop),
                            size = Size(facetW + 0.5f, bodyBottom - bodyTop)
                        )
                        drawRect(
                            color = bodyCenterColor,
                            topLeft = Offset(left + facetW, bodyTop),
                            size = Size(facetW + 0.5f, bodyBottom - bodyTop)
                        )
                        drawRect(
                            color = bodyRightShade,
                            topLeft = Offset(left + facetW * 2f, bodyTop),
                            size = Size(facetW, bodyBottom - bodyTop)
                        )
                        // Subtle facet divider lines
                        drawLine(
                            color = outlineColor.copy(alpha = 0.38f),
                            start = Offset(left + facetW, bodyTop),
                            end = Offset(left + facetW, bodyBottom),
                            strokeWidth = 1.2f
                        )
                        drawLine(
                            color = outlineColor.copy(alpha = 0.38f),
                            start = Offset(left + facetW * 2f, bodyTop),
                            end = Offset(left + facetW * 2f, bodyBottom),
                            strokeWidth = 1.2f
                        )
                        drawRect(
                            color = outlineColor,
                            topLeft = Offset(left, bodyTop),
                            size = Size(bodyW, bodyBottom - bodyTop),
                            style = Stroke(width = 2.2f)
                        )

                        // Sharpened wooden cone with subtle scalloped collar
                        val conePath = Path().apply {
                            moveTo(left, bodyBottom)
                            quadraticTo(left + bodyW * 0.18f, bodyBottom + 5f, left + bodyW * 0.34f, bodyBottom)
                            quadraticTo(center.x, bodyBottom + 5.5f, left + bodyW * 0.66f, bodyBottom)
                            quadraticTo(left + bodyW * 0.82f, bodyBottom + 5f, right, bodyBottom)
                            lineTo(center.x, tipY)
                            close()
                        }
                        drawPath(
                            path = conePath,
                            brush = Brush.horizontalGradient(
                                colors = listOf(woodColor, woodColor, woodShadeColor),
                                startX = left,
                                endX = right
                            )
                        )
                        drawPath(
                            path = conePath,
                            color = outlineColor,
                            style = Stroke(width = 2.0f, join = StrokeJoin.Round)
                        )

                        // Sharp dark graphite tip pointing straight at the bookmarked word/line!
                        val tipStartY = bodyBottom + (tipY - bodyBottom) * 0.60f
                        val tipHalfW = (bodyW / 2f) * 0.40f
                        val leadPath = Path().apply {
                            moveTo(center.x - tipHalfW, tipStartY)
                            lineTo(center.x + tipHalfW, tipStartY)
                            lineTo(center.x, tipY)
                            close()
                        }
                        drawPath(path = leadPath, color = graphiteColor)
                        drawCircle(
                            color = Color.White.copy(alpha = 0.7f),
                            radius = 1.6f,
                            center = Offset(center.x, tipY)
                        )
                    }
                }
            }
        }
    }
}
