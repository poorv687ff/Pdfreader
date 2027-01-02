package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.example.data.model.FolderEntity
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EyeCareDeepTint
import com.example.ui.theme.EyeCareWarmBase
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Applies Dim Light (-5..+5) and Eye Care (0..5) visual overlay directly over PDF page content.
 * Eye Care level 4 matches standard mobile reading-mode warmth; level 5 deepens warmth further.
 */
@Composable
fun ReaderFilterOverlay(
    dimLightLevel: Int,
    eyeCareLevel: Int,
    modifier: Modifier = Modifier
) {
    val dimLevel = dimLightLevel.coerceIn(-5, 5)
    val eyeLevel = eyeCareLevel.coerceIn(0, 5)

    // Left (-5..-1) smoothly dims the page; Right (+1..+5) subtly lifts brightness cleanly
    val dimAlpha = if (dimLevel < 0) (-dimLevel / 5f) * 0.62f else 0f
    val brightAlpha = if (dimLevel > 0) (dimLevel / 5f) * 0.22f else 0f

    // Warm yellow/amber reading mode overlay; level 4 ~= natural phone Eye Care, 5 = extra strong
    val eyeCareColor = when (eyeLevel) {
        0 -> Color.Transparent
        1 -> EyeCareWarmBase.copy(alpha = 0.08f)
        2 -> EyeCareWarmBase.copy(alpha = 0.16f)
        3 -> EyeCareWarmBase.copy(alpha = 0.24f)
        4 -> EyeCareWarmBase.copy(alpha = 0.34f)
        else -> EyeCareDeepTint.copy(alpha = 0.45f)
    }

    Box(modifier = modifier) {
        if (eyeLevel > 0) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(eyeCareColor)
            )
        }
        if (dimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
            )
        }
        if (brightAlpha > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.White.copy(alpha = brightAlpha))
            )
        }
    }
}

/**
 * Draws a sleek vertical scrollbar indicator on the right edge of a scrollable grid
 * whenever content exceeds the viewport (especially helpful when there are 4–5+ rows).
 */
@Composable
fun Modifier.verticalGridScrollbar(
    gridState: LazyGridState,
    thumbColor: Color,
    trackColor: Color,
    widePill: Boolean = false
): Modifier {
    val showScrollbar by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            info.totalItemsCount > info.visibleItemsInfo.size
        }
    }
    return this.drawWithContent {
        drawContent()
        if (showScrollbar) {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount.coerceAtLeast(1)
            val visible = info.visibleItemsInfo.size.coerceAtLeast(1)
            val firstIdx = gridState.firstVisibleItemIndex

            val padV = 14.dp.toPx()
            val trackHeight = (size.height - padV * 2).coerceAtLeast(48f)
            val barWidth = if (widePill) 11.dp.toPx() else 5.dp.toPx()
            val barX = size.width - barWidth - (if (widePill) 6.dp.toPx() else 3.dp.toPx())

            drawRoundRect(
                color = trackColor.copy(alpha = if (widePill) 0.50f else 0.35f),
                topLeft = Offset(barX, padV),
                size = Size(barWidth, trackHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )

            val thumbFraction = (visible.toFloat() / total.toFloat()).coerceIn(0.12f, 0.80f)
            val thumbHeight = (trackHeight * thumbFraction).coerceAtLeast(if (widePill) 42.dp.toPx() else 28.dp.toPx())
            val maxScrollItems = (total - visible).coerceAtLeast(1)
            val scrollFraction = (firstIdx.toFloat() / maxScrollItems.toFloat()).coerceIn(0f, 1f)
            val thumbTop = padV + (trackHeight - thumbHeight) * scrollFraction

            drawRoundRect(
                color = thumbColor.copy(alpha = if (widePill) 0.94f else 0.78f),
                topLeft = Offset(barX, thumbTop),
                size = Size(barWidth, thumbHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * Wide, short, interactive rounded-pill scrollbar placed in a dedicated right gutter.
 * Uses exact pixel-ratio math between total content height and viewport height so:
 *  - Top (0%) shows the very top of the grid
 *  - Bottom (100%) shows the very bottom of the last row
 *  - Dragging the pill locks smoothly 1:1 under the user's finger with zero glitching
 */
@Composable
fun DraggablePillScrollbar(
    gridState: LazyGridState,
    thumbColor: Color,
    trackColor: Color,
    columns: Int = 2,
    fullWidthHeaderCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // Plain non-snapshot cache so height estimates never wobble or trigger snapshot writes in derivedStateOf
    val cachedHeights = remember { FloatArray(2) } // [0] = headerHeightPx, [1] = bookHeightPx

    // Lock thumb to user's finger during active drag so grid recompositions never fight the thumb
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }

    data class ScrollMetrics(
        val canScroll: Boolean,
        val scrollFraction: Float,
        val maxScrollPx: Float,
        val beforePadPx: Float,
        val spacingPx: Float,
        val headerHeightPx: Float,
        val bookHeightPx: Float,
        val totalItems: Int
    )

    val metrics by remember(columns, fullWidthHeaderCount) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val visibleItems = info.visibleItemsInfo
            val viewportH = info.viewportSize.height.toFloat()
            val beforePad = info.beforeContentPadding.toFloat()
            val afterPad = info.afterContentPadding.toFloat()
            val spacing = info.mainAxisItemSpacing.toFloat()

            if (total == 0 || visibleItems.isEmpty() || viewportH <= 0f) {
                ScrollMetrics(false, 0f, 0f, beforePad, spacing, cachedHeights[0], cachedHeights[1], total)
            } else {
                val safeHeaders = fullWidthHeaderCount.coerceIn(0, total)
                val headerSample = visibleItems.firstOrNull { it.index < safeHeaders }?.size?.height?.toFloat()
                if (headerSample != null && headerSample > 0f) {
                    cachedHeights[0] = headerSample
                }
                val bookSample = visibleItems.firstOrNull { it.index >= safeHeaders }?.size?.height?.toFloat()
                if (bookSample != null && bookSample > 0f) {
                    cachedHeights[1] = bookSample
                }

                val hH = cachedHeights[0].takeIf { it > 0f } ?: with(density) { 64.dp.toPx() }
                val bH = cachedHeights[1].takeIf { it > 0f } ?: visibleItems.first().size.height.toFloat().coerceAtLeast(100f)

                val bookCount = (total - safeHeaders).coerceAtLeast(0)
                val bookRows = (bookCount + columns - 1) / columns

                val headersTotalPx = when {
                    safeHeaders == 0 -> 0f
                    bookRows > 0 -> safeHeaders * (hH + spacing)
                    else -> safeHeaders * hH + (safeHeaders - 1) * spacing
                }
                val booksTotalPx = if (bookRows > 0) {
                    bookRows * bH + (bookRows - 1) * spacing
                } else 0f

                val totalContentPx = beforePad + headersTotalPx + booksTotalPx + afterPad
                val maxScrollPx = (totalContentPx - viewportH).coerceAtLeast(0f)
                val canScroll = maxScrollPx > 8f && (gridState.canScrollForward || gridState.canScrollBackward)

                val fraction = when {
                    !canScroll -> 0f
                    !gridState.canScrollBackward -> 0f
                    !gridState.canScrollForward -> 1f
                    else -> {
                        val first = visibleItems.first()
                        val idx = first.index
                        val currentScrollPx = if (idx < safeHeaders) {
                            beforePad + idx * (hH + spacing) - first.offset.y
                        } else {
                            val bookRowIdx = (idx - safeHeaders) / columns
                            beforePad + headersTotalPx + bookRowIdx * (bH + spacing) - first.offset.y
                        }
                        (currentScrollPx / maxScrollPx).coerceIn(0f, 1f)
                    }
                }

                ScrollMetrics(canScroll, fraction, maxScrollPx, beforePad, spacing, hH, bH, total)
            }
        }
    }

    val latestMetrics by rememberUpdatedState(metrics)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        if (metrics.canScroll) {
            val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(80f)
            val thumbHeightDp = 52.dp
            val thumbWidthDp = 18.dp
            val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
            val scrollableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

            val displayedFraction = if (isDragging) dragFraction else metrics.scrollFraction
            val thumbTopPx = (scrollableTrackPx * displayedFraction.coerceIn(0f, 1f)).roundToInt()

            fun applyScrollFraction(frac: Float) {
                val m = latestMetrics
                val clamped = frac.coerceIn(0f, 1f)
                val safeTotal = m.totalItems
                if (safeTotal <= 0) return

                scope.launch {
                    when {
                        clamped <= 0.004f -> gridState.scrollToItem(0, 0)
                        clamped >= 0.996f -> gridState.scrollToItem((safeTotal - 1).coerceAtLeast(0), 100000)
                        else -> {
                            val safeHeaders = fullWidthHeaderCount.coerceIn(0, safeTotal)
                            val targetScrollPx = clamped * m.maxScrollPx
                            val yInContent = (targetScrollPx - m.beforePadPx).coerceAtLeast(0f)
                            val headerStep = (m.headerHeightPx + m.spacingPx).coerceAtLeast(1f)
                            val bookStep = (m.bookHeightPx + m.spacingPx).coerceAtLeast(1f)
                            val headersTotalPx = safeHeaders * headerStep

                            if (safeHeaders > 0 && yInContent < headersTotalPx) {
                                val headerIdx = (yInContent / headerStep).toInt().coerceIn(0, safeHeaders - 1)
                                val offsetInHeader = (yInContent - headerIdx * headerStep).roundToInt().coerceAtLeast(0)
                                gridState.scrollToItem(headerIdx, offsetInHeader)
                            } else {
                                val yInBooks = (yInContent - headersTotalPx).coerceAtLeast(0f)
                                val bookRowIdx = (yInBooks / bookStep).toInt().coerceAtLeast(0)
                                val offsetInRow = (yInBooks - bookRowIdx * bookStep).roundToInt().coerceAtLeast(0)
                                val itemIdx = (safeHeaders + bookRowIdx * columns).coerceIn(0, safeTotal - 1)
                                gridState.scrollToItem(itemIdx, offsetInRow)
                            }
                        }
                    }
                }
            }

            fun fractionFromTouchY(yPx: Float): Float {
                return ((yPx - thumbHeightPx / 2f) / scrollableTrackPx).coerceIn(0f, 1f)
            }

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(36.dp)
                    .pointerInput(scrollableTrackPx) {
                        detectTapGestures { offset ->
                            val frac = fractionFromTouchY(offset.y)
                            applyScrollFraction(frac)
                        }
                    }
                    .pointerInput(scrollableTrackPx) {
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                val frac = fractionFromTouchY(offset.y)
                                dragFraction = frac
                                applyScrollFraction(frac)
                            },
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                val frac = fractionFromTouchY(change.position.y)
                                dragFraction = frac
                                applyScrollFraction(frac)
                            },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false }
                        )
                    }
                    .testTag("reorder_pill_scrollbar"),
                contentAlignment = Alignment.TopCenter
            ) {
                // Subtle slim guide track behind the wide pill thumb
                Box(
                    modifier = Modifier
                        .width(12.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(6.dp))
                        .background(trackColor.copy(alpha = 0.42f))
                )

                // Short, wide, chunky rounded-pill thumb matching the reorder video
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, thumbTopPx) }
                        .size(width = thumbWidthDp, height = thumbHeightDp)
                        .clip(RoundedCornerShape(50))
                        .background(thumbColor.copy(alpha = 0.96f))
                )
            }
        }
    }
}

/**
 * Reorder-style chunky draggable rounded-pill scrollbar for standard vertically scrolling
 * Compose screens (backed by [ScrollState]), such as the dedicated Translate page.
 */
@Composable
fun DraggableScrollStatePillScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    thumbColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    var activeScrollJob by remember { mutableStateOf<Job?>(null) }

    val canScroll by remember {
        derivedStateOf { scrollState.maxValue > 12 }
    }
    val scrollFraction by remember {
        derivedStateOf {
            val max = scrollState.maxValue
            if (max <= 0) 0f else (scrollState.value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        }
    }
    val latestMax by rememberUpdatedState(scrollState.maxValue)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        if (canScroll) {
            val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(80f)
            val thumbHeightDp = 60.dp
            val thumbWidthDp = 14.dp
            val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
            val scrollableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
            val displayedFraction = if (isDragging) dragFraction else scrollFraction
            val thumbTopPx = (scrollableTrackPx * displayedFraction.coerceIn(0f, 1f)).roundToInt()

            fun fractionFromTouchY(yPx: Float): Float {
                return ((yPx - thumbHeightPx / 2f) / scrollableTrackPx).coerceIn(0f, 1f)
            }

            fun applyFraction(frac: Float) {
                val maxVal = latestMax
                if (maxVal <= 0) return
                val targetPx = (frac.coerceIn(0f, 1f) * maxVal).roundToInt()
                activeScrollJob?.cancel()
                activeScrollJob = scope.launch {
                    scrollState.scrollTo(targetPx)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(48.dp)
                    .systemGestureExclusion()
                    .pointerInput(scrollableTrackPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            isDragging = true
                            val startFrac = fractionFromTouchY(down.position.y)
                            dragFraction = startFrac
                            applyFraction(startFrac)

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                if (change == null || !change.pressed) {
                                    isDragging = false
                                    break
                                }
                                change.consume()
                                val nextFrac = fractionFromTouchY(change.position.y)
                                dragFraction = nextFrac
                                applyFraction(nextFrac)
                            }
                        }
                    }
                    .testTag("translate_pill_scrollbar"),
                contentAlignment = Alignment.TopEnd
            ) {
                // Visual slim guide track docked near the right edge inside the generous 48dp touch strip
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .width(thumbWidthDp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(trackColor.copy(alpha = 0.42f))
                )
                // Chunky rounded pill thumb locked 1:1 to finger position
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .offset { IntOffset(0, thumbTopPx) }
                        .size(width = thumbWidthDp, height = thumbHeightDp)
                        .clip(RoundedCornerShape(50))
                        .background(thumbColor.copy(alpha = if (isDragging) 1.0f else 0.94f))
                )
            }
        }
    }
}

/**
 * Floating pill multi-select action bar modeled after the user's screenshot:
 * `[ X ]  [ Add to Folder / Move to My Shelf ]  [ Delete (N) ]`
 * Animates smoothly with fade + slide up.
 */
@Composable
fun MultiSelectActionBar(
    visible: Boolean,
    selectedCount: Int,
    primaryLabel: String,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onClose: () -> Unit,
    onPrimaryAction: () -> Unit,
    onDeleteAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            shadowElevation = 12.dp,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(30.dp))
                .testTag("multi_select_action_bar")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Circular close (X) button
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose)
                        .testTag("multi_select_close_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit multi-select",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Wide primary action button ("Move to My Shelf" or "Add to Folder")
                val hasSelection = selectedCount > 0
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (hasSelection) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(enabled = hasSelection, onClick = onPrimaryAction)
                        .testTag("multi_select_primary_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = primaryIcon,
                            contentDescription = primaryLabel,
                            tint = if (hasSelection) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (hasSelection) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Outlined red Delete (N) pill button
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.Transparent,
                    modifier = Modifier
                        .height(48.dp)
                        .border(
                            width = 1.dp,
                            color = if (hasSelection) MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                            else MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(24.dp)
                        )
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(enabled = hasSelection, onClick = onDeleteAction)
                        .testTag("multi_select_delete_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete selected PDFs",
                            tint = if (hasSelection) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (selectedCount > 0) "Delete ($selectedCount)" else "Delete",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (hasSelection) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** Slide-up bottom sheet letting the user pick a destination folder for all selected PDFs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectFolderSheet(
    folders: List<FolderEntity>,
    folderCounts: Map<Long, Int>,
    selectedCount: Int,
    onSelectFolder: (FolderEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = if (selectedCount == 1) "Add 1 PDF to Folder" else "Add $selectedCount PDFs to Folder",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(8.dp))

            if (folders.isEmpty()) {
                Text(
                    text = "No folders yet. Tap Add Folder first to create one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 20.dp)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(folders, key = { it.id }) { folder ->
                        val count = folderCounts[folder.id] ?: 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                                .clickable {
                                    onSelectFolder(folder)
                                    onDismiss()
                                }
                                .padding(horizontal = 16.dp)
                                .testTag("select_folder_option_${folder.id}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (count == 1) "1 PDF" else "$count PDFs",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

/** Confirmation popup before bulk-deleting selected PDFs. */
@Composable
fun ConfirmBulkDeleteDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(if (count == 1) "Delete 1 PDF?" else "Delete $count PDFs?") },
        text = { Text("These selected PDFs will be permanently deleted from your library.") },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("confirm_bulk_delete_button")
            ) {
                Text("Confirm Delete")
            }
        }
    )
}

/**
 * Centered slide-up action sheet used for Rename / Delete on both PDFs and Folders,
 * matching the user's request ("bich me slide up hoke aane chaiye, 3 dot ke side box me nhi").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionSheet(
    title: String,
    subtitle: String? = null,
    canMoveOutToLibrary: Boolean = false,
    blockedDeleteMessage: String? = null,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onMoveToLibrary: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var step by remember { mutableStateOf(ActionSheetStep.MENU) }
    var renameText by remember(title) { mutableStateOf(title) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (step) {
                ActionSheetStep.MENU -> {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))

                    ActionSheetRow(
                        icon = Icons.Rounded.DriveFileRenameOutline,
                        label = "Rename",
                        tint = MaterialTheme.colorScheme.onSurface,
                        testTag = "sheet_rename_button",
                        onClick = { step = ActionSheetStep.RENAME }
                    )

                    if (canMoveOutToLibrary && onMoveToLibrary != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        ActionSheetRow(
                            icon = Icons.Rounded.DriveFileMove,
                            label = "Move to My Books",
                            tint = MaterialTheme.colorScheme.primary,
                            testTag = "sheet_move_out_button",
                            onClick = {
                                onMoveToLibrary()
                                onDismiss()
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    ActionSheetRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete",
                        tint = MaterialTheme.colorScheme.error,
                        testTag = "sheet_delete_button",
                        onClick = {
                            if (blockedDeleteMessage != null) {
                                step = ActionSheetStep.BLOCKED_DELETE
                            } else {
                                step = ActionSheetStep.CONFIRM_DELETE
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.RENAME -> {
                    Text(
                        text = "Rename",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        singleLine = true,
                        label = { Text("New name") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rename_input")
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = ActionSheetStep.MENU },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                val cleaned = renameText.trim()
                                if (cleaned.isNotEmpty()) {
                                    onRename(cleaned)
                                    onDismiss()
                                }
                            },
                            enabled = renameText.trim().isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("rename_save_button")
                        ) {
                            Text("Save")
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.CONFIRM_DELETE -> {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Delete \"$title\"?",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "This action cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                onDelete()
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_delete_button")
                        ) {
                            Text("Confirm Delete")
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.BLOCKED_DELETE -> {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Cannot Delete Folder",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = blockedDeleteMessage ?: "Remove all PDFs from this folder first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Got it")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

private enum class ActionSheetStep {
    MENU,
    RENAME,
    CONFIRM_DELETE,
    BLOCKED_DELETE
}

@Composable
private fun ActionSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = tint
        )
    }
}

/** Slide-up modal for creating a new folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFolderSheet(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "New Folder",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Folder name") },
                placeholder = { Text("e.g. Novels, Study Notes") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("folder_name_input")
            )
            Spacer(modifier = Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val cleaned = name.trim()
                        if (cleaned.isNotEmpty()) {
                            onCreate(cleaned)
                            onDismiss()
                        }
                    },
                    enabled = name.trim().isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("create_folder_confirm_button")
                ) {
                    Text("Create")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
