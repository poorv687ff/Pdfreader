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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
 * Clean Draggable Carved Wooden Leaf Bookmark + Orange→Red Delete Circle!
 *
 * - Clean cutout leaf inspired by the user's wooden leaf bookmark (zero text, zero watermark).
 * - Sharp pointed tip aims **upper-left** toward the left edge of the text line.
 * - Leaf body arches gracefully down-right, and the curved wooden stem trails **back toward lower-left**.
 * - Saved `(normX, normY)` coordinates anchor precisely at the sharp upper-left tip.
 * - While dragging, a circular **orange delete zone** appears centered above the bottom toolbar.
 * - Dragging over it turns the circle and leaf **red** and shakes the leaf; releasing deletes it!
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

        val bookmarkW = 62.dp
        val bookmarkH = 58.dp
        val bmWPx = with(density) { bookmarkW.toPx() }
        val bmHPx = with(density) { bookmarkH.toPx() }
        // Exact sharp upper-left tip position within the bookmark box
        val tipFracX = 0.08f
        val tipFracY = 0.08f

        var posX by remember(normX, containerW) {
            mutableFloatStateOf(
                (normX * containerW - bmWPx * tipFracX).coerceIn(0f, (containerW - bmWPx).coerceAtLeast(0f))
            )
        }
        var posY by remember(normY, containerH) {
            mutableFloatStateOf(
                (normY * containerH - bmHPx * tipFracY).coerceIn(0f, (containerH - bmHPx).coerceAtLeast(0f))
            )
        }
        var isDragging by remember { mutableStateOf(false) }
        var deleteCenterRoot by remember { mutableStateOf(Offset.Zero) }
        var containerTopLeftRoot by remember { mutableStateOf(Offset.Zero) }
        var isOverDeleteZone by remember { mutableStateOf(false) }

        val deleteRadiusPx = with(density) { 46.dp.toPx() }

        // Shake/wiggle animation when hovering inside the delete circle!
        val infiniteTransition = rememberInfiniteTransition(label = "bm_shake")
        val shakeAngle by infiniteTransition.animateFloat(
            initialValue = -10f,
            targetValue = 10f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 85, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bm_shake_angle"
        )

        val deleteCircleColor by animateColorAsState(
            targetValue = if (isOverDeleteZone) Color(0xFFDC2626) else Color(0xFFF97316),
            label = "delete_circle_color"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    containerTopLeftRoot = coords.boundsInRoot().topLeft
                }
        ) {
            // Orange -> Red circular delete target shown centered right above bottom toolbar while dragging!
            if (isDragging) {
                Surface(
                    shape = CircleShape,
                    color = deleteCircleColor,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp)
                        .size(if (isOverDeleteZone) 74.dp else 62.dp)
                        .onGloballyPositioned { coords ->
                            deleteCenterRoot = coords.boundsInRoot().center
                        }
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

            // Clean Carved Wooden Leaf Bookmark (sharp tip upper-left, stem trailing back-left!)
            Box(
                modifier = Modifier
                    .offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
                    .size(width = bookmarkW, height = bookmarkH)
                    .graphicsLayer {
                        rotationZ = if (isOverDeleteZone) shakeAngle else 0f
                        scaleX = if (isDragging) 1.09f else 1f
                        scaleY = if (isDragging) 1.09f else 1f
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                isDragging = true
                                isOverDeleteZone = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                posX = (posX + dragAmount.x).coerceIn(0f, (containerW - bmWPx).coerceAtLeast(0f))
                                posY = (posY + dragAmount.y).coerceIn(0f, (containerH - bmHPx).coerceAtLeast(0f))
                                val bmCenterRoot = containerTopLeftRoot + Offset(posX + bmWPx / 2f, posY + bmHPx / 2f)
                                val dist = hypot(
                                    bmCenterRoot.x - deleteCenterRoot.x,
                                    bmCenterRoot.y - deleteCenterRoot.y
                                )
                                isOverDeleteZone = deleteCenterRoot != Offset.Zero && dist <= deleteRadiusPx * 1.35f
                            },
                            onDragEnd = {
                                val deleteNow = isOverDeleteZone
                                isDragging = false
                                isOverDeleteZone = false
                                if (deleteNow) {
                                    onDeleted()
                                } else {
                                    val savedNormX = ((posX + bmWPx * tipFracX) / containerW).coerceIn(0.01f, 0.94f)
                                    val savedNormY = ((posY + bmHPx * tipFracY) / containerH).coerceIn(0.02f, 0.94f)
                                    onPositionSaved(savedNormX, savedNormY)
                                }
                            },
                            onDragCancel = {
                                isDragging = false
                                isOverDeleteZone = false
                            }
                        )
                    }
                    .testTag("active_bookmark_ribbon")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    val tip = Offset(w * tipFracX, h * tipFracY)

                    // Outer carved leaf blade (sharp tip at upper-left, rounded arch down-right)
                    val bladePath = Path().apply {
                        moveTo(tip.x, tip.y)
                        // Upper/outer right arc sweeping away from tip
                        cubicTo(
                            w * 0.44f, h * 0.04f,
                            w * 0.80f, h * 0.24f,
                            w * 0.82f, h * 0.56f
                        )
                        // Lower curve sweeping back toward the stem base
                        cubicTo(
                            w * 0.83f, h * 0.72f,
                            w * 0.62f, h * 0.84f,
                            w * 0.36f, h * 0.80f
                        )
                        // Inner/left arc curving gently back up to the sharp tip
                        cubicTo(
                            w * 0.14f, h * 0.72f,
                            w * 0.08f, h * 0.40f,
                            tip.x, tip.y
                        )
                        close()
                    }

                    // Clean outer wooden frame rim (no text, echoing the carved cutout bookmark silhouette)
                    val rimPath = Path().apply {
                        moveTo(w * 0.06f, h * 0.06f)
                        cubicTo(
                            w * 0.50f, h * -0.02f,
                            w * 0.96f, h * 0.22f,
                            w * 0.94f, h * 0.60f
                        )
                        cubicTo(
                            w * 0.92f, h * 0.84f,
                            w * 0.62f, h * 0.94f,
                            w * 0.34f, h * 0.85f
                        )
                        cubicTo(
                            w * 0.06f, h * 0.75f,
                            w * -0.01f, h * 0.38f,
                            w * 0.06f, h * 0.06f
                        )
                        close()
                    }

                    // Curved wooden stem continuing out of the spine and trailing back toward LOWER-LEFT!
                    val stemPath = Path().apply {
                        moveTo(w * 0.38f, h * 0.74f)
                        quadraticTo(
                            w * 0.24f, h * 0.86f,
                            w * 0.06f, h * 0.92f
                        )
                    }

                    // Central curved rib from upper-left tip through the leaf to the stem base
                    val ribPath = Path().apply {
                        moveTo(tip.x + w * 0.02f, tip.y + h * 0.02f)
                        cubicTo(
                            w * 0.32f, h * 0.26f,
                            w * 0.48f, h * 0.52f,
                            w * 0.37f, h * 0.76f
                        )
                    }

                    // Soft drop shadow for clean lift on both dark & white pages
                    val shadowColor = Color.Black.copy(alpha = 0.34f)
                    drawPath(
                        path = rimPath,
                        color = shadowColor,
                        style = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = stemPath,
                        color = shadowColor,
                        style = Stroke(width = w * 0.095f, cap = StrokeCap.Round)
                    )

                    val rimBrush = if (isOverDeleteZone) {
                        Brush.linearGradient(
                            colors = listOf(Color(0xFFEF4444), Color(0xFFB91C1C)),
                            start = tip,
                            end = Offset(w * 0.92f, h * 0.86f)
                        )
                    } else {
                        Brush.linearGradient(
                            colors = listOf(Color(0xFFC87424), Color(0xFF9C5114), Color(0xFF7D3E0D)),
                            start = tip,
                            end = Offset(w * 0.92f, h * 0.86f)
                        )
                    }

                    val bladeBrush = if (isOverDeleteZone) {
                        Brush.linearGradient(
                            colors = listOf(Color(0xFFFCA5A5), Color(0xFFDC2626), Color(0xFF991B1B)),
                            start = Offset(w * 0.14f, h * 0.16f),
                            end = Offset(w * 0.82f, h * 0.76f)
                        )
                    } else {
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFF2BE42), // Warm sunlit golden amber
                                Color(0xFFC9781E), // Honey oak
                                Color(0xFF7C3A10)  // Deep carved walnut edge
                            ),
                            start = Offset(w * 0.18f, h * 0.18f),
                            end = Offset(w * 0.80f, h * 0.78f)
                        )
                    }

                    val veinColor = if (isOverDeleteZone) Color(0xFF7F1D1D) else Color(0xFF5C2909)
                    val rimOutline = if (isOverDeleteZone) Color(0xFFFECACA) else Color(0xFFF5D08A)

                    // Outer clean wooden frame rim
                    drawPath(
                        path = rimPath,
                        brush = rimBrush,
                        style = Stroke(width = w * 0.068f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Subtle warm specular rim highlight for crisp contrast on dark mode pages
                    drawPath(
                        path = rimPath,
                        color = rimOutline.copy(alpha = 0.55f),
                        style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    // Inner filled leaf blade
                    drawPath(path = bladePath, brush = bladeBrush)
                    drawPath(
                        path = bladePath,
                        color = veinColor.copy(alpha = 0.8f),
                        style = Stroke(width = 1.8f, join = StrokeJoin.Round)
                    )

                    // Angled side veins above/right of the central rib
                    val veinStroke = Stroke(width = w * 0.022f, cap = StrokeCap.Round)
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.28f, h * 0.27f),
                        end = Offset(w * 0.50f, h * 0.15f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.38f, h * 0.40f),
                        end = Offset(w * 0.68f, h * 0.28f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.43f, h * 0.54f),
                        end = Offset(w * 0.78f, h * 0.44f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.41f, h * 0.67f),
                        end = Offset(w * 0.73f, h * 0.64f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )

                    // Angled side veins below/left of the central rib
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.25f, h * 0.28f),
                        end = Offset(w * 0.15f, h * 0.44f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.34f, h * 0.41f),
                        end = Offset(w * 0.17f, h * 0.60f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = veinColor,
                        start = Offset(w * 0.39f, h * 0.55f),
                        end = Offset(w * 0.25f, h * 0.72f),
                        strokeWidth = veinStroke.width,
                        cap = StrokeCap.Round
                    )

                    // Central carved wooden stem flowing smoothly back to the lower-left!
                    drawPath(
                        path = stemPath,
                        color = veinColor,
                        style = Stroke(width = w * 0.088f, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = stemPath,
                        color = if (isOverDeleteZone) Color(0xFFDC2626) else Color(0xFF9C5114),
                        style = Stroke(width = w * 0.056f, cap = StrokeCap.Round)
                    )

                    // Raised central spine/rib over the veins
                    drawPath(
                        path = ribPath,
                        color = veinColor,
                        style = Stroke(width = w * 0.068f, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = ribPath,
                        color = if (isOverDeleteZone) Color(0xFFFCA5A5) else Color(0xFFD98B38),
                        style = Stroke(width = w * 0.026f, cap = StrokeCap.Round)
                    )

                    // Crisp tiny aiming gleam right at the upper-left sharp tip
                    drawCircle(
                        color = if (isOverDeleteZone) Color.White else Color(0xFFFFF3C4),
                        radius = 2.6f,
                        center = tip
                    )
                }
            }
        }
    }
}
