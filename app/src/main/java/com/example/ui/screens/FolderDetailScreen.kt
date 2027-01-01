package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.ui.components.ConfirmBulkDeleteDialog
import com.example.ui.components.FloatingDragCover
import com.example.ui.components.ItemActionSheet
import com.example.ui.components.MultiSelectActionBar
import com.example.ui.components.PdfCard
import com.example.ui.components.verticalGridScrollbar
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Folder Detail Screen with:
 * - Folder-scoped Search bar
 * - Top-right Check-in-Circle button to toggle Multi-Select mode (outline + top-left tick circle,
 *   slide-up floating action bar: `[ X ]  [ Move to My Shelf ]  [ Delete (N) ]` with confirmation!)
 * - In Reorder mode: PDFs shift slightly left leaving clean room for a Video-1 wide pill scrollbar!
 *   Grabbing `=` lifts the PDF immediately, collapsing neighbors smoothly; holding 1s over another
 *   PDF cascades neighbors right/down-left and shows the faded cover preview right in that slot!
 * - Smooth automatic scrolling UP/DOWN while dragging near the top or bottom edge.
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
    var gridBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val cardBounds = remember { mutableStateMapOf<Long, Rect>() }
    val density = LocalDensity.current

    // Hold over another PDF cover for 1 second -> shift it right/down-left and show faded cover slot!
    LaunchedEffect(hoveredBookId, draggingBook?.id) {
        val active = draggingBook ?: return@LaunchedEffect
        val targetId = hoveredBookId ?: return@LaunchedEffect
        if (targetId == active.id) return@LaunchedEffect

        delay(1000L)

        if (draggingBook?.id != active.id) return@LaunchedEffect
        val targetRawIdx = reorderList.indexOfFirst { it.id == targetId }
        if (targetRawIdx < 0) return@LaunchedEffect

        val curIdx = reorderList.indexOfFirst { it.id == active.id }
        if (curIdx == targetRawIdx) return@LaunchedEffect

        if (curIdx >= 0) {
            reorderList.removeAt(curIdx)
        }
        val insertIdx = reorderList.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        reorderList.add(insertIdx, active)
        placeholderIndex = insertIdx
    }

    // Smooth auto-scroll UP / DOWN while holding a PDF near the top or bottom edge (Video 1 style!)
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

    BackHandler {
        when {
            isMultiSelectMode -> {
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            }
            isReorderMode -> {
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
                            isReorderMode -> isReorderMode = false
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
                            isReorderMode -> "Drag = & hold 1s over any PDF"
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

                    // Replaced Delete icon with Check-in-Circle Multi-Select toggle!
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
                // In Reorder mode: PDFs shrink slightly left (end = 30.dp) to give clean room for the wide pill scrollbar!
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(2),
                    userScrollEnabled = draggingBook == null,
                    contentPadding = PaddingValues(
                        start = if (isReorderMode) 12.dp else 16.dp,
                        end = if (isReorderMode) 30.dp else 16.dp,
                        top = 6.dp,
                        bottom = if (isMultiSelectMode) 96.dp else 28.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(if (isReorderMode) 10.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            gridBoundsInRoot = coords.boundsInRoot()
                        }
                        .verticalGridScrollbar(
                            gridState = gridState,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            widePill = isReorderMode
                        )
                ) {
                    items(
                        items = displayedBooks,
                        key = { it.id }
                    ) { book ->
                        val isPlaceholder = draggingBook?.id == book.id
                        val isSelected = selectedBookIds.contains(book.id)

                        val handleModifier = if (isReorderMode && !isPlaceholder) {
                            Modifier.pointerInput(book.id, isReorderMode) {
                                detectDragGestures(
                                    onDragStart = { localOffset ->
                                        val origin = cardBounds[book.id]?.topLeft ?: Offset.Zero
                                        originalSnapshot = reorderList.toList()
                                        draggingBook = book
                                        placeholderIndex = null
                                        dragPointerRoot = origin + localOffset
                                        hoveredBookId = null
                                        // Immediately remove picked PDF so neighbors collapse & slide smoothly!
                                        reorderList.removeAll { it.id == book.id }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragPointerRoot += dragAmount
                                        hoveredBookId = findHoveredBookId(
                                            dragPointerRoot,
                                            cardBounds,
                                            excludeId = draggingBook?.id
                                        )
                                    },
                                    onDragEnd = {
                                        val active = draggingBook
                                        if (active != null && placeholderIndex == null) {
                                            // Released without hovering 1s on another PDF -> restore cleanly
                                            reorderList.clear()
                                            reorderList.addAll(originalSnapshot)
                                        }
                                        draggingBook = null
                                        hoveredBookId = null
                                        placeholderIndex = null
                                    },
                                    onDragCancel = {
                                        reorderList.clear()
                                        reorderList.addAll(originalSnapshot)
                                        draggingBook = null
                                        hoveredBookId = null
                                        placeholderIndex = null
                                    }
                                )
                            }
                        } else null

                        PdfCard(
                            book = book,
                            coverPath = getCoverPath(book.coverFileName),
                            isDropPlaceholder = isPlaceholder,
                            isSelectForTranslate = isSelectingForTranslate,
                            isMultiSelectMode = isMultiSelectMode,
                            isSelected = isSelected,
                            reorderHandleModifier = handleModifier,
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

private fun findHoveredBookId(
    pointerRoot: Offset,
    bounds: Map<Long, Rect>,
    excludeId: Long? = null
): Long? {
    return bounds.entries.firstOrNull { (id, rect) ->
        id != excludeId && rect.contains(pointerRoot)
    }?.key
}
