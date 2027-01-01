package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.ui.components.ConfirmBulkDeleteDialog
import com.example.ui.components.DraggablePillScrollbar
import com.example.ui.components.FloatingDragCover
import com.example.ui.components.ItemActionSheet
import com.example.ui.components.MultiSelectActionBar
import com.example.ui.components.PdfCard
import com.example.ui.components.verticalGridScrollbar
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Folder Detail Screen with:
 * - Folder-scoped Search bar
 * - Top-right Check-in-Circle Multi-Select toggle (outline + top-left tick circle,
 *   slide-up floating action bar: `[ X ]  [ Move to My Shelf ]  [ Delete (N) ]` with confirmation!)
 * - Reorder mode:
 *   - Dedicated right-side gutter hosting a wide, short, draggable rounded-pill scrollbar!
 *   - Drag gestures live on the stationary parent Box so removing a lifted PDF NEVER cancels the drag!
 *   - Grabbing `=` picks up immediately; holding any PDF cover (300ms) also picks it up;
 *     swiping on covers scrolls normally!
 *   - Holding 1s over another PDF slides neighbors right/down-left and shows the faded cover preview.
 *   - Smooth automatic scrolling UP/DOWN near top/bottom edge while holding a PDF.
 */
@Composable
fun FolderDetailScreen(
    folder: FolderEntity,
    books: List<PdfBookEntity>,
    isSelectingForTranslate: Boolean = false,
    getCoverPath: (String?) -> String?,
    onBack: () -> Unit,
    onOpenBook: (Long) -> Unit,
    onSelectForTranslate: (PdfBookEntity) -> Unit = {},
    onRenameBook: (Long, String) -> Unit,
    onDeleteBook: (Long) -> Unit,
    onDeleteBooks: (List<Long>) -> Unit = {},
    onMoveBookOut: (Long) -> Unit,
    onMoveBooksOut: (List<Long>) -> Unit = {},
    onSaveOrder: (List<Long>) -> Unit,
    modifier: Modifier = Modifier
) {
    var isReorderMode by remember { mutableStateOf(false) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedBookIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    var folderSearchQuery by remember { mutableStateOf("") }
    var actionTargetBook by remember { mutableStateOf<PdfBookEntity?>(null) }

    val reorderList = remember { mutableStateListOf<PdfBookEntity>() }
    var draggingBook by remember { mutableStateOf<PdfBookEntity?>(null) }
    var originalSnapshot by remember { mutableStateOf<List<PdfBookEntity>>(emptyList()) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var hoveredBookId by remember { mutableStateOf<Long?>(null) }
    var placeholderIndex by remember { mutableStateOf<Int?>(null) }

    val latestDragPointer by rememberUpdatedState(dragPointerRoot)
    val latestHoveredBookId by rememberUpdatedState(hoveredBookId)

    LaunchedEffect(books, isReorderMode, draggingBook?.id) {
        if (!isReorderMode && draggingBook == null) {
            reorderList.clear()
            reorderList.addAll(books)
        }
    }

    val displayedBooks = if (isReorderMode) {
        reorderList.toList()
    } else {
        val q = folderSearchQuery.trim().lowercase()
        if (q.isEmpty()) books else books.filter { it.title.lowercase().contains(q) }
    }

    val gridState = rememberLazyGridState()
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    var gridContainerOffsetInRoot by remember { mutableStateOf(Offset.Zero) }
    var gridBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val cardBounds = remember { mutableStateMapOf<Long, Rect>() }
    val handleBounds = remember { mutableStateMapOf<Long, Rect>() }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val handleExpandPx = with(density) { 10.dp.toPx() }

    val latestGridContainerOffset by rememberUpdatedState(gridContainerOffsetInRoot)

    var placeholderSlotRect by remember { mutableStateOf<Rect?>(null) }

    // Hold over another PDF cover for 0.4 seconds -> shift it right/down-left and show faded cover slot!
    LaunchedEffect(hoveredBookId, draggingBook?.id) {
        val active = draggingBook ?: return@LaunchedEffect
        val targetId = hoveredBookId ?: return@LaunchedEffect
        if (targetId == active.id) return@LaunchedEffect

        delay(400L)

        if (draggingBook?.id != active.id || latestHoveredBookId != targetId) return@LaunchedEffect
        val targetRawIdx = reorderList.indexOfFirst { it.id == targetId }
        if (targetRawIdx < 0) return@LaunchedEffect

        val curIdx = reorderList.indexOfFirst { it.id == active.id }
        if (curIdx == targetRawIdx) return@LaunchedEffect

        // Capture the target slot rect BEFORE animating the target card out of this slot
        val slotRect = cardBounds[targetId]
        if (curIdx >= 0) {
            reorderList.removeAt(curIdx)
        }
        val insertIdx = reorderList.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        reorderList.add(insertIdx, active)
        placeholderIndex = insertIdx
        placeholderSlotRect = slotRect
        hoveredBookId = null
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    // Smooth auto-scroll UP / DOWN while holding a PDF near the top or bottom edge
    LaunchedEffect(draggingBook?.id) {
        val active = draggingBook ?: return@LaunchedEffect
        val edgeZonePx = with(density) { 108.dp.toPx() }
        while (draggingBook?.id == active.id) {
            val b = gridBoundsInRoot
            if (b.height > 0f) {
                val topEdge = b.top + edgeZonePx
                val bottomEdge = b.bottom - edgeZonePx
                val dy = latestDragPointer.y
                val scrollStep = when {
                    dy < topEdge -> -((topEdge - dy) / edgeZonePx).coerceIn(0.25f, 1.6f) * 24f
                    dy > bottomEdge -> ((dy - bottomEdge) / edgeZonePx).coerceIn(0.25f, 1.6f) * 24f
                    else -> 0f
                }
                if (scrollStep != 0f) {
                    gridState.scrollBy(scrollStep)
                }
            }
            delay(16L)
        }
    }

    fun visibleBookIds(): Set<Long> {
        val validIds = reorderList.map { it.id }.toSet()
        val visKeys = gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }.toSet()
        return validIds.intersect(visKeys)
    }

    fun startDraggingBook(book: PdfBookEntity, startRoot: Offset) {
        originalSnapshot = reorderList.toList()
        draggingBook = book
        placeholderIndex = null
        placeholderSlotRect = null
        hoveredBookId = null
        dragPointerRoot = startRoot
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        // Immediately remove picked PDF so neighbors collapse & slide smoothly!
        // Safe because pointerInput lives on the stationary parent Box!
        reorderList.removeAll { it.id == book.id }
    }

    fun updateDraggingBook(pointerRoot: Offset) {
        dragPointerRoot = pointerRoot
        val active = draggingBook ?: return

        // If a faded placeholder is currently showing, keep it steady while finger stays inside that slot;
        // the instant finger moves AWAY, remove the placeholder so shifted PDFs slide right back forward!
        if (placeholderIndex != null) {
            val slot = placeholderSlotRect
            if (slot != null && slot.inflate(6f).contains(pointerRoot)) {
                hoveredBookId = null
                return
            } else {
                reorderList.removeAll { it.id == active.id }
                placeholderIndex = null
                placeholderSlotRect = null
            }
        }

        hoveredBookId = findHoveredFolderBookId(
            pointerRoot = pointerRoot,
            bounds = cardBounds,
            allowedIds = visibleBookIds(),
            excludeId = active.id
        )
    }

    fun finishDraggingBook() {
        val active = draggingBook
        if (active != null && placeholderIndex == null) {
            reorderList.clear()
            reorderList.addAll(originalSnapshot)
        }
        draggingBook = null
        hoveredBookId = null
        placeholderIndex = null
        placeholderSlotRect = null
    }

    fun cancelDraggingBook() {
        if (draggingBook != null) {
            reorderList.clear()
            reorderList.addAll(originalSnapshot)
        }
        draggingBook = null
        hoveredBookId = null
        placeholderIndex = null
        placeholderSlotRect = null
    }

    BackHandler {
        when {
            isMultiSelectMode -> {
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            }
            isReorderMode -> {
                cancelDraggingBook()
                isReorderMode = false
            }
            else -> onBack()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { coords ->
                rootOffset = coords.boundsInRoot().topLeft
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar: < Back | Folder Name | Reorder | Check-Circle Multi-Select
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        when {
                            isMultiSelectMode -> {
                                isMultiSelectMode = false
                                selectedBookIds = emptySet()
                            }
                            isReorderMode -> {
                                cancelDraggingBook()
                                isReorderMode = false
                            }
                            else -> onBack()
                        }
                    },
                    modifier = Modifier.testTag("folder_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = if (isMultiSelectMode) "${selectedBookIds.size} Selected" else folder.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isSelectingForTranslate -> "Tap any PDF to translate to Hindi"
                            isMultiSelectMode -> "Tap PDFs to select"
                            isReorderMode -> "Drag = or hold cover, pause 0.4s over PDF"
                            books.size == 1 -> "1 PDF"
                            else -> "${books.size} PDFs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isReorderMode || isSelectingForTranslate || isMultiSelectMode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                if (isReorderMode) {
                    Button(
                        onClick = {
                            cancelDraggingBook()
                            onSaveOrder(reorderList.map { it.id })
                            isReorderMode = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .padding(end = 4.dp)
                            .testTag("reorder_done_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Done")
                    }
                } else {
                    if (books.size >= 2 && !isSelectingForTranslate && !isMultiSelectMode) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .height(48.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    folderSearchQuery = ""
                                    reorderList.clear()
                                    reorderList.addAll(books)
                                    isReorderMode = true
                                }
                                .testTag("folder_reorder_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapVert,
                                    contentDescription = "Reorder PDFs",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Reorder",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    if (books.isNotEmpty() && !isSelectingForTranslate) {
                        IconButton(
                            onClick = {
                                if (isMultiSelectMode) {
                                    isMultiSelectMode = false
                                    selectedBookIds = emptySet()
                                } else {
                                    isMultiSelectMode = true
                                    selectedBookIds = emptySet()
                                }
                            },
                            modifier = Modifier.testTag("folder_multiselect_button")
                        ) {
                            Icon(
                                imageVector = if (isMultiSelectMode) Icons.Rounded.CheckCircle
                                else Icons.Outlined.CheckCircle,
                                contentDescription = "Select multiple PDFs",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }

            // Folder-scoped Search bar
            if (!isReorderMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(23.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (folderSearchQuery.isEmpty()) {
                            Text(
                                text = "Search inside ${folder.name}...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = folderSearchQuery,
                            onValueChange = { folderSearchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("folder_search_input")
                        )
                    }
                    if (folderSearchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { folderSearchQuery = "" },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear folder search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            if (displayedBooks.isEmpty() && draggingBook == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.size(76.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = if (folderSearchQuery.isNotBlank()) "No matching PDFs here"
                            else "No PDFs in this folder",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (folderSearchQuery.isNotBlank())
                                "Try a different search term inside ${folder.name}."
                            else
                                "Go back to My Books, tap Drag, and hold a PDF over this folder for 1 second to move it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                // Stationary parent Box holds pointerInput so removing lifted PDFs NEVER cancels drag!
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            gridContainerOffsetInRoot = coords.boundsInRoot().topLeft
                        }
                        .pointerInput(isReorderMode) {
                            if (!isReorderMode) return@pointerInput
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                val downRoot = latestGridContainerOffset + down.position
                                val visibleIds = visibleBookIds()

                                // Check `=` handle FIRST (generous +10dp hitbox for instant grab!)
                                val handleHitId = findHoveredFolderBookId(
                                    pointerRoot = downRoot,
                                    bounds = handleBounds,
                                    allowedIds = visibleIds,
                                    expandPx = handleExpandPx
                                )

                                if (handleHitId != null) {
                                    val book = reorderList.firstOrNull { it.id == handleHitId }
                                        ?: return@awaitEachGesture
                                    // Consume down immediately on `=` handle so grid never steals touch!
                                    down.consume()
                                    startDraggingBook(book, downRoot)
                                    val pointerId = down.id
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                finishDraggingBook()
                                                return@awaitEachGesture
                                            }
                                            change.consume()
                                            updateDraggingBook(latestGridContainerOffset + change.position)
                                        }
                                    } finally {
                                        if (draggingBook != null) finishDraggingBook()
                                    }
                                }

                                // Else check PDF cover/body: hold 300ms to lift, or swipe sooner to scroll!
                                val coverHitId = findHoveredFolderBookId(
                                    pointerRoot = downRoot,
                                    bounds = cardBounds,
                                    allowedIds = visibleIds
                                ) ?: return@awaitEachGesture

                                val book = reorderList.firstOrNull { it.id == coverHitId }
                                    ?: return@awaitEachGesture
                                val pointerId = down.id

                                val longPressTriggered = withTimeoutOrNull(300L) {
                                    while (true) {
                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == pointerId }
                                            ?: return@withTimeoutOrNull false
                                        if (!change.pressed) return@withTimeoutOrNull false
                                        val currentRoot = latestGridContainerOffset + change.position
                                        if (hypot(currentRoot.x - downRoot.x, currentRoot.y - downRoot.y) > touchSlop) {
                                            // User is scrolling vertically -> yield cleanly to LazyVerticalGrid
                                            return@withTimeoutOrNull false
                                        }
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    false
                                } == null

                                if (!longPressTriggered) return@awaitEachGesture

                                startDraggingBook(book, downRoot)
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            finishDraggingBook()
                                            return@awaitEachGesture
                                        }
                                        change.consume()
                                        updateDraggingBook(latestGridContainerOffset + change.position)
                                    }
                                } finally {
                                    if (draggingBook != null) finishDraggingBook()
                                }
                            }
                        }
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(2),
                            userScrollEnabled = draggingBook == null,
                            contentPadding = PaddingValues(
                                start = if (isReorderMode) 12.dp else 16.dp,
                                end = if (isReorderMode) 6.dp else 16.dp,
                                top = 6.dp,
                                bottom = if (isMultiSelectMode) 96.dp else 28.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(if (isReorderMode) 10.dp else 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .onGloballyPositioned { coords ->
                                    gridBoundsInRoot = coords.boundsInRoot()
                                }
                                .then(
                                    if (!isReorderMode) {
                                        Modifier.verticalGridScrollbar(
                                            gridState = gridState,
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            widePill = false
                                        )
                                    } else Modifier
                                )
                        ) {
                            items(
                                items = displayedBooks,
                                key = { it.id }
                            ) { book ->
                                val isPlaceholder = draggingBook?.id == book.id
                                val isSelected = selectedBookIds.contains(book.id)

                                PdfCard(
                                    book = book,
                                    coverPath = getCoverPath(book.coverFileName),
                                    isDropPlaceholder = isPlaceholder,
                                    isSelectForTranslate = isSelectingForTranslate,
                                    isMultiSelectMode = isMultiSelectMode,
                                    isSelected = isSelected,
                                    isReorderMode = isReorderMode,
                                    onHandleBoundsChanged = { rect ->
                                        handleBounds[book.id] = rect
                                    },
                                    modifier = Modifier
                                        .animateItem()
                                        .onGloballyPositioned { coords ->
                                            cardBounds[book.id] = coords.boundsInRoot()
                                        },
                                    onClick = {
                                        when {
                                            isMultiSelectMode -> {
                                                selectedBookIds = if (isSelected) selectedBookIds - book.id
                                                else selectedBookIds + book.id
                                            }
                                            isSelectingForTranslate -> onSelectForTranslate(book)
                                            else -> onOpenBook(book.id)
                                        }
                                    },
                                    onMenuClick = { actionTargetBook = book }
                                )
                            }
                        }

                        // Dedicated wide right-side gutter with short, chunky, interactive pill scrollbar!
                        if (isReorderMode) {
                            DraggablePillScrollbar(
                                gridState = gridState,
                                thumbColor = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                columns = 2,
                                fullWidthHeaderCount = 0,
                                modifier = Modifier
                                    .width(42.dp)
                                    .fillMaxHeight()
                                    .padding(end = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Slide-up + fade floating Multi-Select action bar: [ X ] [ Move to My Shelf ] [ Delete (N) ]
        MultiSelectActionBar(
            visible = isMultiSelectMode,
            selectedCount = selectedBookIds.size,
            primaryLabel = "Move to My Shelf",
            primaryIcon = Icons.Rounded.DriveFileMove,
            onClose = {
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            },
            onPrimaryAction = {
                onMoveBooksOut(selectedBookIds.toList())
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            },
            onDeleteAction = { showBulkDeleteDialog = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(20f)
                .padding(bottom = 12.dp)
        )

        // Floating dragged cover following user's finger inside the 2-column grid
        val activeDrag = draggingBook
        if (activeDrag != null) {
            val wPx = with(density) { 126.dp.toPx() }
            val hPx = with(density) { 168.dp.toPx() }
            val x = (dragPointerRoot.x - rootOffset.x - wPx / 2f).roundToInt()
            val y = (dragPointerRoot.y - rootOffset.y - hPx / 2f).roundToInt()
            FloatingDragCover(
                book = activeDrag,
                coverPath = getCoverPath(activeDrag.coverFileName),
                modifier = Modifier
                    .zIndex(30f)
                    .offset { IntOffset(x, y) }
                    .size(width = 126.dp, height = 168.dp)
            )
        }
    }

    if (showBulkDeleteDialog) {
        ConfirmBulkDeleteDialog(
            count = selectedBookIds.size,
            onConfirm = {
                onDeleteBooks(selectedBookIds.toList())
                showBulkDeleteDialog = false
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            },
            onDismiss = { showBulkDeleteDialog = false }
        )
    }

    actionTargetBook?.let { book ->
        ItemActionSheet(
            title = book.title,
            subtitle = "${book.pageCount} pages",
            canMoveOutToLibrary = true,
            onDismiss = { actionTargetBook = null },
            onRename = { newName -> onRenameBook(book.id, newName) },
            onDelete = { onDeleteBook(book.id) },
            onMoveToLibrary = { onMoveBookOut(book.id) }
        )
    }
}

private fun findHoveredFolderBookId(
    pointerRoot: Offset,
    bounds: Map<Long, Rect>,
    allowedIds: Set<Long>,
    excludeId: Long? = null,
    expandPx: Float = 0f
): Long? {
    return bounds.entries.firstOrNull { (id, rect) ->
        if (id == excludeId || id !in allowedIds) return@firstOrNull false
        val target = if (expandPx > 0f) rect.inflate(expandPx) else rect
        target.contains(pointerRoot)
    }?.key
}
