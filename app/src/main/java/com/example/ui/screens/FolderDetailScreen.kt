package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.ui.components.FloatingDragCover
import com.example.ui.components.ItemActionSheet
import com.example.ui.components.PdfCard
import com.example.ui.components.verticalGridScrollbar
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Folder Detail Screen with:
 * - Folder-scoped Search bar (searches ONLY PDFs inside this folder!)
 * - 2-column grid matching My Books (1 line me 2 PDFs)
 * - In Reorder mode: keeps the exact 2-column grid! Replaces each PDF's 3-dot icon with a BIG `=`
 *   drag handle! Holding/dragging lifts the PDF in hand, shifts neighbor PDFs smoothly, and
 *   automatically scrolls UP or DOWN when held near the top or bottom edge of the screen!
 * - Non-empty folder delete guard + Done button to persist new order!
 */
@Composable
fun FolderDetailScreen(
    folder: FolderEntity,
    books: List<PdfBookEntity>,
    isSelectingForTranslate: Boolean = false,
    getCoverPath: (String?) -> String?,
    onBack: () -> Unit,
    onDeleteFolder: () -> Unit,
    onOpenBook: (Long) -> Unit,
    onSelectForTranslate: (PdfBookEntity) -> Unit = {},
    onRenameBook: (Long, String) -> Unit,
    onDeleteBook: (Long) -> Unit,
    onMoveBookOut: (Long) -> Unit,
    onSaveOrder: (List<Long>) -> Unit,
    modifier: Modifier = Modifier
) {
    var isReorderMode by remember { mutableStateOf(false) }
    var folderSearchQuery by remember { mutableStateOf("") }
    var actionTargetBook by remember { mutableStateOf<PdfBookEntity?>(null) }
    var showFolderDeleteDialog by remember { mutableStateOf(false) }
    var showFolderNotEmptyDialog by remember { mutableStateOf(false) }

    val reorderList = remember { mutableStateListOf<PdfBookEntity>() }
    LaunchedEffect(books, isReorderMode) {
        if (!isReorderMode) {
            reorderList.clear()
            reorderList.addAll(books)
        }
    }

    val displayedBooks = remember(books, folderSearchQuery, isReorderMode, reorderList.toList()) {
        if (isReorderMode) {
            reorderList.toList()
        } else {
            val q = folderSearchQuery.trim().lowercase()
            if (q.isEmpty()) books else books.filter { it.title.lowercase().contains(q) }
        }
    }

    // Drag-to-reorder state inside 2-column grid with auto-scroll!
    val gridState = rememberLazyGridState()
    var gridBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val cardBounds = remember { mutableStateMapOf<Long, Rect>() }
    var draggingBook by remember { mutableStateOf<PdfBookEntity?>(null) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current

    // Auto-scroll UP / DOWN smoothly while holding a PDF near the top or bottom edge!
    LaunchedEffect(draggingBook?.id, dragPointerRoot) {
        val active = draggingBook ?: return@LaunchedEffect
        val edgeZonePx = with(density) { 110.dp.toPx() }
        while (draggingBook?.id == active.id) {
            val topEdge = gridBoundsInRoot.top + edgeZonePx
            val bottomEdge = gridBoundsInRoot.bottom - edgeZonePx
            val dy = dragPointerRoot.y
            val scrollStep = when {
                gridBoundsInRoot.height <= 0f -> 0f
                dy < topEdge -> -((topEdge - dy) / edgeZonePx).coerceIn(0.2f, 1.5f) * 24f
                dy > bottomEdge -> ((dy - bottomEdge) / edgeZonePx).coerceIn(0.2f, 1.5f) * 24f
                else -> 0f
            }
            if (scrollStep != 0f) {
                gridState.scrollBy(scrollStep)
            }
            delay(16L)
        }
    }

    // Live swap when dragging over another card's slot in the 2-column grid
    fun trySwapAtPointer(pointer: Offset) {
        val active = draggingBook ?: return
        val fromIdx = reorderList.indexOfFirst { it.id == active.id }
        if (fromIdx < 0) return
        val targetEntry = cardBounds.entries.firstOrNull { (id, rect) ->
            id != active.id && rect.contains(pointer)
        } ?: return
        val toIdx = reorderList.indexOfFirst { it.id == targetEntry.key }
        if (toIdx >= 0 && toIdx != fromIdx) {
            val moved = reorderList.removeAt(fromIdx)
            reorderList.add(toIdx, moved)
        }
    }

    BackHandler {
        if (isReorderMode) {
            isReorderMode = false
        } else {
            onBack()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar: < Back | Folder Name | Reorder | Delete
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { if (isReorderMode) isReorderMode = false else onBack() },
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
                        text = folder.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isSelectingForTranslate -> "Tap any PDF to translate to Hindi"
                            isReorderMode -> "Hold = and drag to swap"
                            books.size == 1 -> "1 PDF"
                            else -> "${books.size} PDFs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isReorderMode || isSelectingForTranslate) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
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
                    if (books.size >= 2 && !isSelectingForTranslate) {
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

                    IconButton(
                        onClick = {
                            if (books.isNotEmpty()) showFolderNotEmptyDialog = true
                            else showFolderDeleteDialog = true
                        },
                        modifier = Modifier.testTag("folder_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete Folder",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Folder-scoped Search bar (searches ONLY PDFs inside this folder!)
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

            if (displayedBooks.isEmpty()) {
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
                // ALWAYS 2-column grid (1 line me 2 PDFs) — even while reordering!
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(2),
                    userScrollEnabled = draggingBook == null,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            gridBoundsInRoot = coords.boundsInRoot()
                        }
                        .verticalGridScrollbar(
                            gridState = gridState,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                ) {
                    items(
                        items = displayedBooks,
                        key = { it.id }
                    ) { book ->
                        val isDraggingThis = draggingBook?.id == book.id
                        val handleModifier = if (isReorderMode) {
                            Modifier.pointerInput(book.id, isReorderMode) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { localOffset ->
                                        val origin = cardBounds[book.id]?.topLeft ?: Offset.Zero
                                        draggingBook = book
                                        dragPointerRoot = origin + localOffset
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragPointerRoot += dragAmount
                                        trySwapAtPointer(dragPointerRoot)
                                    },
                                    onDragEnd = {
                                        draggingBook = null
                                    },
                                    onDragCancel = {
                                        draggingBook = null
                                    }
                                )
                            }
                        } else null

                        PdfCard(
                            book = book,
                            coverPath = getCoverPath(book.coverFileName),
                            isBeingDragged = isDraggingThis,
                            isSelectForTranslate = isSelectingForTranslate,
                            reorderHandleModifier = handleModifier,
                            modifier = Modifier
                                .animateItem()
                                .onGloballyPositioned { coords ->
                                    cardBounds[book.id] = coords.boundsInRoot()
                                },
                            onClick = {
                                if (isSelectingForTranslate) onSelectForTranslate(book)
                                else onOpenBook(book.id)
                            },
                            onMenuClick = { actionTargetBook = book }
                        )
                    }
                }
            }
        }

        // Floating dragged cover following user's finger inside the 2-col folder grid
        val activeDrag = draggingBook
        if (activeDrag != null) {
            val wPx = with(density) { 128.dp.toPx() }
            val hPx = with(density) { 172.dp.toPx() }
            val x = (dragPointerRoot.x - wPx / 2f).roundToInt()
            val y = (dragPointerRoot.y - hPx / 2f).roundToInt()
            FloatingDragCover(
                book = activeDrag,
                coverPath = getCoverPath(activeDrag.coverFileName),
                modifier = Modifier
                    .offset { IntOffset(x, y) }
                    .size(width = 128.dp, height = 172.dp)
            )
        }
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

    if (showFolderNotEmptyDialog) {
        AlertDialog(
            onDismissRequest = { showFolderNotEmptyDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            },
            title = { Text("Cannot Delete Folder") },
            text = {
                Text("This folder cannot be deleted while it still contains PDFs. Please remove or move all PDFs out of it first.")
            },
            confirmButton = {
                Button(onClick = { showFolderNotEmptyDialog = false }) {
                    Text("OK")
                }
            }
        )
    }

    if (showFolderDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showFolderDeleteDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Delete \"${folder.name}\"?") },
            text = { Text("This folder is empty and will be permanently deleted.") },
            dismissButton = {
                TextButton(onClick = { showFolderDeleteDialog = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showFolderDeleteDialog = false
                        onDeleteFolder()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Confirm Delete")
                }
            }
        )
    }
}
