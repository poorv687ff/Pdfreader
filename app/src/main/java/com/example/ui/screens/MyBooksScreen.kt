package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.ui.components.AddFolderSheet
import com.example.ui.components.FloatingDragCover
import com.example.ui.components.FolderCard
import com.example.ui.components.ItemActionSheet
import com.example.ui.components.PdfCard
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
    onMoveBookToFolder: (Long, Long, String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddFolderSheet by remember { mutableStateOf(false) }
    var actionTargetFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var actionTargetBook by remember { mutableStateOf<PdfBookEntity?>(null) }

    // Drag-to-folder state
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    val folderBounds = remember { mutableStateMapOf<Long, Rect>() }
    val bookBounds = remember { mutableStateMapOf<Long, Rect>() }

    var draggingBook by remember { mutableStateOf<PdfBookEntity?>(null) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var hoveredFolderId by remember { mutableStateOf<Long?>(null) }
    var isDropShrinkArmed by remember { mutableStateOf(false) }

    // Hold over a folder for 1 second -> shrink dragged PDF cover preview!
    // Moving outside resets immediately -> cover grows back to normal size!
    LaunchedEffect(hoveredFolderId, draggingBook?.id) {
        if (hoveredFolderId != null && draggingBook != null) {
            isDropShrinkArmed = false
            delay(1000L)
            isDropShrinkArmed = true
        } else {
            isDropShrinkArmed = false
        }
    }

    val floatingScale by animateFloatAsState(
        targetValue = if (isDropShrinkArmed) 0.56f else 1.0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 340f),
        label = "drag_cover_scale"
    )

    val gridState = rememberLazyGridState()
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { coords ->
                val b = coords.boundsInRoot()
                rootOffset = b.topLeft
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header row matching screenshot: Title left | "Add Folder" (yellow box slot) | Settings icon (red circle slot)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "My Books",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )

                // Yellow box slot from screenshot: "Add Folder" button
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

                // Red circle slot from screenshot: Settings icon button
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

            // Search bar row (matching screenshot) + Drag-mode toggle button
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

                // Drag toggle button (PDFs only drag into folders when this is turned ON!)
                if (folders.isNotEmpty()) {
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
                            text = "Select a PDF (here or inside any folder) to translate to simple Hindi.",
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
                        text = "Drag any PDF onto a folder and hold for 1 second to drop it inside.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Main scrollable library: Folders (full width stacked vertically) + 2-col PDF grid below
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                userScrollEnabled = draggingBook == null,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalGridScrollbar(
                        gridState = gridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
            ) {
                // Folders section (stacked vertically one below another, matching purple box height)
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
                                if (!isDragModeEnabled) onOpenFolder(folder.id)
                            },
                            onMenuClick = { actionTargetFolder = folder }
                        )
                    }
                }

                // Empty library state
                if (books.isEmpty()) {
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
                        items = books,
                        key = { "book_${it.id}" }
                    ) { book ->
                        val isBeingDragged = draggingBook?.id == book.id
                        val cardModifier = Modifier
                            .onGloballyPositioned { coords ->
                                bookBounds[book.id] = coords.boundsInRoot()
                            }
                            .then(
                                if (isDragModeEnabled && folders.isNotEmpty()) {
                                    Modifier.pointerInput(book.id, isDragModeEnabled, folders) {
                                        detectDragGestures(
                                            onDragStart = { localStart ->
                                                val origin = bookBounds[book.id]?.topLeft ?: Offset.Zero
                                                draggingBook = book
                                                dragPointerRoot = origin + localStart
                                                hoveredFolderId = findHoveredFolder(dragPointerRoot, folderBounds)
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragPointerRoot += dragAmount
                                                hoveredFolderId = findHoveredFolder(dragPointerRoot, folderBounds)
                                            },
                                            onDragEnd = {
                                                val targetId = hoveredFolderId
                                                val movedBook = draggingBook
                                                if (targetId != null && movedBook != null) {
                                                    val targetName = folders.find { it.id == targetId }?.name
                                                    onMoveBookToFolder(movedBook.id, targetId, targetName ?: "folder")
                                                }
                                                draggingBook = null
                                                hoveredFolderId = null
                                                isDropShrinkArmed = false
                                            },
                                            onDragCancel = {
                                                draggingBook = null
                                                hoveredFolderId = null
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
                            isBeingDragged = isBeingDragged,
                            showDragHint = isDragModeEnabled && !isBeingDragged && folders.isNotEmpty(),
                            isSelectForTranslate = isSelectingForTranslate,
                            modifier = cardModifier,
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

        // Floating dragged cover preview (shrinks after 1s hold on a folder, grows back if moved off!)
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

private fun findHoveredFolder(pointerRoot: Offset, bounds: Map<Long, Rect>): Long? {
    return bounds.entries.firstOrNull { (_, rect) -> rect.contains(pointerRoot) }?.key
}
