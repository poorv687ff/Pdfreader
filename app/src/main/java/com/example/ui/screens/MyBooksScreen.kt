package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.ui.components.AddFolderSheet
import com.example.ui.components.ConfirmBulkDeleteDialog
import com.example.ui.components.FloatingDragCover
import com.example.ui.components.FolderCard
import com.example.ui.components.ItemActionSheet
import com.example.ui.components.MultiSelectActionBar
import com.example.ui.components.PdfCard
import com.example.ui.components.SelectFolderSheet
import com.example.ui.components.verticalGridScrollbar
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun MyBooksScreen(
    folders: List<FolderEntity>,
    books: List<PdfBookEntity>,
    folderCounts: Map<Long, Int>,
    searchQuery: String,
    isDragModeEnabled: Boolean,
    isSelectingForTranslate: Boolean = false,
    getCoverPath: (String?) -> String?,
    onSearchChange: (String) -> Unit,
    onToggleDragMode: () -> Unit,
    onAddFolder: (String) -> Unit,
    onRenameFolder: (Long, String) -> Unit,
    onDeleteFolder: (Long) -> Unit,
    onOpenFolder: (Long) -> Unit,
    onOpenBook: (Long) -> Unit,
    onSelectForTranslate: (PdfBookEntity) -> Unit = {},
    onCancelSelectTranslate: () -> Unit = {},
    onRenameBook: (Long, String) -> Unit,
    onDeleteBook: (Long) -> Unit,
    onDeleteBooks: (List<Long>) -> Unit = {},
    onMoveBookToFolder: (Long, Long, String) -> Unit,
    onMoveBooksToFolder: (List<Long>, Long, String) -> Unit = { _, _, _ -> },
    onSaveUnfiledOrder: (List<Long>) -> Unit = {},
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddFolderSheet by remember { mutableStateOf(false) }
    var actionTargetFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var actionTargetBook by remember { mutableStateOf<PdfBookEntity?>(null) }

    // Long-press Multi-Select state
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedBookIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showSelectFolderSheet by remember { mutableStateOf(false) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    // Clear multi-select if drag or translate mode turns on
    LaunchedEffect(isDragModeEnabled, isSelectingForTranslate) {
        if (isDragModeEnabled || isSelectingForTranslate) {
            isMultiSelectMode = false
            selectedBookIds = emptySet()
        }
    }

    // Live-reflow Drag & Drop state (both drag-to-folder AND drag-to-reorder!)
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    var gridBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val folderBounds = remember { mutableStateMapOf<Long, Rect>() }
    val bookBounds = remember { mutableStateMapOf<Long, Rect>() }

    val displayBooks = remember { mutableStateListOf<PdfBookEntity>() }
    var draggingBook by remember { mutableStateOf<PdfBookEntity?>(null) }
    var originalSnapshot by remember { mutableStateOf<List<PdfBookEntity>>(emptyList()) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var hoveredFolderId by remember { mutableStateOf<Long?>(null) }
    var hoveredBookId by remember { mutableStateOf<Long?>(null) }
    var isDropShrinkArmed by remember { mutableStateOf(false) }
    var placeholderIndex by remember { mutableStateOf<Int?>(null) }

    val latestDragPointer by rememberUpdatedState(dragPointerRoot)

    LaunchedEffect(books, draggingBook?.id) {
        if (draggingBook == null) {
            displayBooks.clear()
            displayBooks.addAll(books)
        }
    }

    val gridState = rememberLazyGridState()
    val density = LocalDensity.current

    // Hold over a folder for 1 second -> shrink dragged cover preview & remove book placeholder!
    LaunchedEffect(hoveredFolderId, draggingBook?.id) {
        val active = draggingBook
        if (hoveredFolderId != null && active != null) {
            isDropShrinkArmed = false
            delay(1000L)
            isDropShrinkArmed = true
            // Remove book placeholder while hovering inside a folder
            displayBooks.removeAll { it.id == active.id }
            placeholderIndex = null
        } else {
            isDropShrinkArmed = false
        }
    }

    // Hold over another PDF cover for 1 second -> shift it right/down-left and show faded placeholder!
    LaunchedEffect(hoveredBookId, hoveredFolderId, draggingBook?.id) {
        val active = draggingBook ?: return@LaunchedEffect
        val targetId = hoveredBookId ?: return@LaunchedEffect
        if (hoveredFolderId != null || targetId == active.id) return@LaunchedEffect

        delay(1000L)

        // Confirm still dragging & not over a folder
        if (draggingBook?.id != active.id || hoveredFolderId != null) return@LaunchedEffect

        val targetIdxRaw = displayBooks.indexOfFirst { it.id == targetId }
        if (targetIdxRaw < 0) return@LaunchedEffect

        val currentPlaceholderIdx = displayBooks.indexOfFirst { it.id == active.id }
        if (currentPlaceholderIdx == targetIdxRaw) return@LaunchedEffect

        if (currentPlaceholderIdx >= 0) {
            displayBooks.removeAt(currentPlaceholderIdx)
        }
        val insertIdx = displayBooks.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        displayBooks.add(insertIdx, active)
        placeholderIndex = insertIdx
    }

    // Smooth Video-1–style auto-scroll while holding a PDF near top or bottom edge!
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

    val floatingScale by animateFloatAsState(
        targetValue = if (isDropShrinkArmed) 0.56f else 1.0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 340f),
        label = "drag_cover_scale"
    )

    BackHandler(enabled = isMultiSelectMode) {
        isMultiSelectMode = false
        selectedBookIds = emptySet()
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
            // Header row: Title left | "Add Folder" | Settings icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isMultiSelectMode) "${selectedBookIds.size} Selected" else "My Books",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .height(48.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showAddFolderSheet = true }
                        .testTag("add_folder_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = "Add Folder",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Add Folder",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            // Search bar row + Drag toggle button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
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
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search PDFs...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("search_pdf_input")
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { onSearchChange("") },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Drag toggle (available whenever user has folders OR multiple unfiled PDFs to reorder)
                if (folders.isNotEmpty() || books.size >= 2) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (isDragModeEnabled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .height(48.dp)
                            .border(
                                width = 1.dp,
                                color = if (isDragModeEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(24.dp)
                            )
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(onClick = onToggleDragMode)
                            .testTag("drag_mode_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenWith,
                                contentDescription = "Toggle drag mode",
                                tint = if (isDragModeEnabled) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (isDragModeEnabled) "Done" else "Drag",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isDragModeEnabled) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (isSelectingForTranslate) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Select a PDF (here or inside any folder) to translate to Hindi.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onCancelSelectTranslate) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel selection",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            } else if (isDragModeEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Hold 1s over any folder to drop inside, or over any PDF to place it there.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Main scrollable library: Folders + 2-column PDF grid
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                userScrollEnabled = draggingBook == null,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = if (isDragModeEnabled) 28.dp else 16.dp,
                    top = 4.dp,
                    bottom = if (isMultiSelectMode) 96.dp else 24.dp
                ),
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
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        widePill = isDragModeEnabled
                    )
            ) {
                // Folders section
                if (folders.isNotEmpty() && searchQuery.isBlank()) {
                    items(
                        items = folders,
                        key = { "folder_${it.id}" },
                        span = { GridItemSpan(2) }
                    ) { folder ->
                        val count = folderCounts[folder.id] ?: 0
                        val isHovered = hoveredFolderId == folder.id
                        FolderCard(
                            folder = folder,
                            bookCount = count,
                            isDropTargetHovered = isHovered,
                            isDropArmed = isHovered && isDropShrinkArmed,
                            modifier = Modifier.onGloballyPositioned { coords ->
                                folderBounds[folder.id] = coords.boundsInRoot()
                            },
                            onClick = {
                                if (!isDragModeEnabled && !isMultiSelectMode) onOpenFolder(folder.id)
                            },
                            onMenuClick = { actionTargetFolder = folder }
                        )
                    }
                }

                // Empty library state
                if (displayBooks.isEmpty() && draggingBook == null) {
                    item(span = { GridItemSpan(2) }) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 56.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.size(80.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(38.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) "No matching PDFs" else "Your shelf is empty",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (searchQuery.isNotBlank())
                                    "Try searching with a different PDF name."
                                else
                                    "Tap Upload PDF below to add your books and start reading.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(
                        items = displayBooks,
                        key = { "book_${it.id}" }
                    ) { book ->
                        val isPlaceholder = draggingBook?.id == book.id
                        val isSelected = selectedBookIds.contains(book.id)
                        val cardModifier = Modifier
                            .animateItem()
                            .onGloballyPositioned { coords ->
                                bookBounds[book.id] = coords.boundsInRoot()
                            }
                            .then(
                                if (isDragModeEnabled && !isPlaceholder) {
                                    Modifier.pointerInput(book.id, isDragModeEnabled) {
                                        detectDragGestures(
                                            onDragStart = { localStart ->
                                                val origin = bookBounds[book.id]?.topLeft ?: Offset.Zero
                                                originalSnapshot = displayBooks.toList()
                                                draggingBook = book
                                                placeholderIndex = null
                                                dragPointerRoot = origin + localStart
                                                hoveredFolderId = findHoveredId(dragPointerRoot, folderBounds)
                                                hoveredBookId = null
                                                // Immediately remove picked PDF so neighbors collapse & slide smoothly!
                                                displayBooks.removeAll { it.id == book.id }
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragPointerRoot += dragAmount
                                                val fId = findHoveredId(dragPointerRoot, folderBounds)
                                                hoveredFolderId = fId
                                                hoveredBookId = if (fId == null) {
                                                    findHoveredId(
                                                        dragPointerRoot,
                                                        bookBounds,
                                                        excludeId = draggingBook?.id
                                                    )
                                                } else null
                                            },
                                            onDragEnd = {
                                                val active = draggingBook
                                                val targetFolderId = hoveredFolderId
                                                val droppedPlaceholderIdx = placeholderIndex

                                                if (active != null && targetFolderId != null) {
                                                    val targetName = folders.find { it.id == targetFolderId }?.name
                                                    onMoveBookToFolder(active.id, targetFolderId, targetName ?: "folder")
                                                } else if (active != null && droppedPlaceholderIdx != null && searchQuery.isBlank()) {
                                                    onSaveUnfiledOrder(displayBooks.map { it.id })
                                                } else {
                                                    displayBooks.clear()
                                                    displayBooks.addAll(originalSnapshot)
                                                }

                                                draggingBook = null
                                                hoveredFolderId = null
                                                hoveredBookId = null
                                                placeholderIndex = null
                                                isDropShrinkArmed = false
                                            },
                                            onDragCancel = {
                                                displayBooks.clear()
                                                displayBooks.addAll(originalSnapshot)
                                                draggingBook = null
                                                hoveredFolderId = null
                                                hoveredBookId = null
                                                placeholderIndex = null
                                                isDropShrinkArmed = false
                                            }
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            )

                        PdfCard(
                            book = book,
                            coverPath = getCoverPath(book.coverFileName),
                            isDropPlaceholder = isPlaceholder,
                            showDragHint = isDragModeEnabled && !isPlaceholder && folders.isNotEmpty(),
                            isSelectForTranslate = isSelectingForTranslate,
                            isMultiSelectMode = isMultiSelectMode,
                            isSelected = isSelected,
                            modifier = cardModifier,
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
                            onLongClick = if (!isDragModeEnabled && !isSelectingForTranslate) {
                                {
                                    isMultiSelectMode = true
                                    selectedBookIds = setOf(book.id)
                                }
                            } else null,
                            onMenuClick = { actionTargetBook = book }
                        )
                    }
                }
            }
        }

        // Slide-up + fade floating Multi-Select action bar: [ X ] [ Add to Folder ] [ Delete (N) ]
        MultiSelectActionBar(
            visible = isMultiSelectMode,
            selectedCount = selectedBookIds.size,
            primaryLabel = "Add to Folder",
            primaryIcon = Icons.Rounded.DriveFileMove,
            onClose = {
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            },
            onPrimaryAction = { showSelectFolderSheet = true },
            onDeleteAction = { showBulkDeleteDialog = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
        )

        // Floating dragged cover preview following user's finger
        val activeDragBook = draggingBook
        if (activeDragBook != null) {
            val wPx = with(density) { 126.dp.toPx() }
            val hPx = with(density) { 168.dp.toPx() }
            val x = (dragPointerRoot.x - rootOffset.x - wPx / 2f).roundToInt()
            val y = (dragPointerRoot.y - rootOffset.y - hPx / 2f).roundToInt()
            FloatingDragCover(
                book = activeDragBook,
                coverPath = getCoverPath(activeDragBook.coverFileName),
                modifier = Modifier
                    .offset { IntOffset(x, y) }
                    .size(width = 126.dp, height = 168.dp)
                    .graphicsLayer {
                        scaleX = floatingScale
                        scaleY = floatingScale
                    }
            )
        }
    }

    if (showAddFolderSheet) {
        AddFolderSheet(
            onDismiss = { showAddFolderSheet = false },
            onCreate = onAddFolder
        )
    }

    if (showSelectFolderSheet) {
        SelectFolderSheet(
            folders = folders,
            folderCounts = folderCounts,
            selectedCount = selectedBookIds.size,
            onSelectFolder = { folder ->
                onMoveBooksToFolder(selectedBookIds.toList(), folder.id, folder.name)
                isMultiSelectMode = false
                selectedBookIds = emptySet()
            },
            onDismiss = { showSelectFolderSheet = false }
        )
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

    actionTargetFolder?.let { folder ->
        val count = folderCounts[folder.id] ?: 0
        ItemActionSheet(
            title = folder.name,
            subtitle = if (count == 1) "1 PDF inside" else "$count PDFs inside",
            blockedDeleteMessage = if (count > 0) "This folder cannot be deleted while it contains PDFs. Please remove all PDFs first." else null,
            onDismiss = { actionTargetFolder = null },
            onRename = { newName -> onRenameFolder(folder.id, newName) },
            onDelete = { onDeleteFolder(folder.id) }
        )
    }

    actionTargetBook?.let { book ->
        ItemActionSheet(
            title = book.title,
            subtitle = "${book.pageCount} pages",
            onDismiss = { actionTargetBook = null },
            onRename = { newName -> onRenameBook(book.id, newName) },
            onDelete = { onDeleteBook(book.id) }
        )
    }
}

private fun findHoveredId(
    pointerRoot: Offset,
    bounds: Map<Long, Rect>,
    excludeId: Long? = null
): Long? {
    return bounds.entries.firstOrNull { (id, rect) ->
        id != excludeId && rect.contains(pointerRoot)
    }?.key
}
