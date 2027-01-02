package com.example.ui.reader

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.ScreenLockLandscape
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.AppSettings
import com.example.data.model.PdfBookEntity
import com.example.data.model.ReadingType
import com.example.data.pdf.PageFlipSoundPlayer
import com.example.data.pdf.PdfPageEngine
import com.example.ui.components.ReaderFilterOverlay
import com.example.ui.screens.MonochromeTranslateIcon
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Fullscreen Flip Book & Vertical PDF Reader Screen.
 *
 * Upgraded with:
 * - True physical open-book double-page curl in Landscape (zero loading flash, pre-cached leaves!).
 * - Diagonal corner curl in Portrait matching FlipHTML5 video.
 * - Upright, non-inverted Landscape side toolbar icons matching Portrait order.
 * - Fast animated `<` / `>` turns from the keyboard-aware `5/8` clear-on-tap jump box.
 * - Gentle Drive-style Zoom (`1.35x` initial tap, fluid `1.0x..4.5x` pinch/pan).
 * - Single draggable pointed Bookmark ribbon with orange→red shaking delete circle & DB persistence.
 */
@Composable
fun PdfReaderScreen(
    book: PdfBookEntity,
    settings: AppSettings,
    pdfPageEngine: PdfPageEngine,
    soundPlayer: PageFlipSoundPlayer,
    onSaveAndExit: (lastPage: Int) -> Unit,
    onSaveProgress: (lastPage: Int, flushSync: Boolean) -> Unit,
    onSaveBookmark: (page: Int?, x: Float, y: Float) -> Unit,
    onSoundToggle: (Boolean) -> Unit,
    onLandscapeToggle: (Boolean) -> Unit,
    initialPageOverride: Int? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val totalPages = book.pageCount.coerceAtLeast(1)
    val isBookMode = settings.readingType == ReadingType.BOOK

    var isLandscape by remember(book.id, isBookMode) {
        mutableStateOf(isBookMode && settings.isReaderLandscape)
    }

    var currentPage by remember(book.id) {
        val start = initialPageOverride ?: book.lastPage
        mutableIntStateOf(start.coerceIn(1, totalPages))
    }

    // Persisted single draggable bookmark state (only 1 active bookmark per PDF!)
    var bookmarkPage by remember(book.id) { mutableStateOf(book.bookmarkPage) }
    var bookmarkX by remember(book.id) { mutableStateOf(book.bookmarkX) }
    var bookmarkY by remember(book.id) { mutableStateOf(book.bookmarkY) }

    // Portrait <-> Landscape exact page mapping
    var landscapeEntryPage by remember(book.id) { mutableIntStateOf(currentPage) }
    var didFlipInLandscape by remember(book.id) { mutableStateOf(false) }

    // Overlay / tool state
    var showThumbnails by remember { mutableStateOf(false) }
    var showScrubber by remember { mutableStateOf(false) }
    var isZoomMode by remember { mutableStateOf(false) }
    var isTextSelectMode by remember { mutableStateOf(false) }
    var isTranslateSelectMode by remember { mutableStateOf(false) }
    var quickTranslateSourceText by remember { mutableStateOf<String?>(null) }
    var zoomScale by remember { mutableStateOf(1.0f) } // Stays 1.0x until user pinches with 2 fingers!
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var flipSeq by remember { mutableLongStateOf(0L) }
    var externalFlipCmd by remember { mutableStateOf<FlipCommand?>(null) }

    // Hoisted in-place Hindi translation patches keyed by page/spread so Zoom (magnifying glass),
    // Scrubber, Sound, or Bookmark never erase them — only Save or Pencil reverts to English.
    val translatedPatchesByKey = remember(book.id) { mutableStateMapOf<String, List<TranslatedPagePatch>>() }

    val verticalListState = rememberLazyListState(
        initialFirstVisibleItemIndex = (currentPage - 1).coerceAtLeast(0)
    )
    val bottomMostVisiblePage by remember {
        derivedStateOf {
            val info = verticalListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            (lastVisible + 1).coerceIn(1, totalPages)
        }
    }

    LaunchedEffect(bottomMostVisiblePage, isBookMode) {
        if (!isBookMode) currentPage = bottomMostVisiblePage
    }

    DisposableEffect(isLandscape, isBookMode) {
        activity?.requestedOrientation = if (isBookMode && isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Even page ALWAYS on LEFT, Odd page ALWAYS on RIGHT!
    fun spreadPairFor(anchor: Int): Pair<Int?, Int?> {
        val safe = anchor.coerceIn(1, totalPages)
        return if (safe % 2 == 0) {
            safe to (safe + 1).takeIf { it <= totalPages }
        } else {
            (safe - 1).takeIf { it >= 1 } to safe
        }
    }

    val currentSpread = spreadPairFor(currentPage)
    val canGoPrevSpread = (currentSpread.first ?: 1) > 1
    val canGoNextSpread = (currentSpread.second ?: currentSpread.first ?: 1) < totalPages

    fun stepSpread(delta: Int) {
        val (curLeft, curRight) = spreadPairFor(currentPage)
        if (delta > 0 && canGoNextSpread) {
            val nextEven = (curLeft ?: 0) + 2
            currentPage = if (nextEven in 2..totalPages) nextEven else ((curRight ?: 1) + 2).coerceAtMost(totalPages)
            didFlipInLandscape = true
        } else if (delta < 0 && canGoPrevSpread) {
            val prevEven = (curLeft ?: 2) - 2
            currentPage = if (prevEven >= 2) prevEven else 1
            didFlipInLandscape = true
        }
    }

    fun toggleLandscapeMode() {
        if (!isLandscape) {
            landscapeEntryPage = currentPage
            didFlipInLandscape = false
            isLandscape = true
            isZoomMode = false
            isTextSelectMode = false
            isTranslateSelectMode = false
            zoomScale = 1.0f
            panOffset = Offset.Zero
            onLandscapeToggle(true)
        } else {
            currentPage = if (didFlipInLandscape) {
                val (leftEven, rightOdd) = spreadPairFor(currentPage)
                leftEven ?: rightOdd ?: 1
            } else {
                landscapeEntryPage.coerceIn(1, totalPages)
            }
            isLandscape = false
            isZoomMode = false
            isTextSelectMode = false
            isTranslateSelectMode = false
            zoomScale = 1.0f
            panOffset = Offset.Zero
            onLandscapeToggle(false)
        }
    }

    fun placeOrReplaceBookmarkOnCurrentPage() {
        val targetPage = if (!isBookMode) bottomMostVisiblePage else currentPage
        // New bookmark on another page automatically replaces old bookmark!
        bookmarkPage = targetPage
        bookmarkX = 0.5f
        bookmarkY = 0.45f
        onSaveBookmark(targetPage, 0.5f, 0.45f)
    }

    fun deleteActiveBookmark() {
        bookmarkPage = null
        onSaveBookmark(null, 0.5f, 0.5f)
    }

    fun exitAndSave() {
        translatedPatchesByKey.clear()
        val pageToSave = if (!isBookMode) {
            bottomMostVisiblePage
        } else if (isLandscape && didFlipInLandscape) {
            val (leftEven, rightOdd) = spreadPairFor(currentPage)
            leftEven ?: rightOdd ?: 1
        } else {
            currentPage
        }
        onSaveAndExit(pageToSave.coerceIn(1, totalPages))
    }

    // Persist every page change immediately so killing the app from Recents keeps the exact page!
    LaunchedEffect(book.id, currentPage, bottomMostVisiblePage, isBookMode) {
        val pageToSave = if (!isBookMode) bottomMostVisiblePage else currentPage
        onSaveProgress(pageToSave.coerceIn(1, totalPages), false)
    }

    // Flush synchronously on ON_PAUSE / ON_STOP when user presses Home or opens Recents.
    DisposableEffect(lifecycleOwner, book.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                val pageToSave = if (!isBookMode) bottomMostVisiblePage else currentPage
                onSaveProgress(pageToSave.coerceIn(1, totalPages), true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val pageToSave = if (!isBookMode) bottomMostVisiblePage else currentPage
            onSaveProgress(pageToSave.coerceIn(1, totalPages), true)
        }
    }

    BackHandler {
        when {
            quickTranslateSourceText != null -> quickTranslateSourceText = null
            showThumbnails -> showThumbnails = false
            showScrubber -> showScrubber = false
            isTranslateSelectMode -> isTranslateSelectMode = false
            isTextSelectMode -> isTextSelectMode = false
            isZoomMode -> {
                isZoomMode = false
                zoomScale = 1f
                panOffset = Offset.Zero
            }
            else -> exitAndSave()
        }
    }

    // Instant synchronous bitmap maps backed by PdfPageEngine LruCache.
    // Preloads 2 pages behind + 2 pages ahead so flipping NEVER flashes an old page back for even 1 frame!
    val portraitPageMap = remember(book.fileName) { mutableStateMapOf<Int, Bitmap>() }
    val spreadPageMap = remember(book.fileName) { mutableStateMapOf<Int, Bitmap>() }

    LaunchedEffect(book.fileName, currentPage, isLandscape, isBookMode, totalPages) {
        if (!isBookMode || isLandscape) return@LaunchedEffect
        val targets = listOf(
            currentPage,
            currentPage + 1,
            currentPage - 1,
            currentPage + 2,
            currentPage - 2
        ).filter { it in 1..totalPages }.distinct()

        // Render closest missing pages in parallel so adjacent leaves are always hot in memory
        coroutineScope {
            targets.forEach { pg ->
                if (portraitPageMap[pg] == null) {
                    val cached = pdfPageEngine.getCachedPageSync(book.fileName, pg, targetWidth = 1080)
                    if (cached != null && !cached.isRecycled) {
                        portraitPageMap[pg] = cached
                    } else {
                        launch {
                            val bmp = pdfPageEngine.renderPage(book.fileName, pg, targetWidth = 1080)
                            if (bmp != null && !bmp.isRecycled) portraitPageMap[pg] = bmp
                        }
                    }
                }
            }
        }
        // Keep UI map lean (LruCache retains bitmaps for quick return)
        val keysToDrop = portraitPageMap.keys.filter { it < currentPage - 6 || it > currentPage + 6 }
        keysToDrop.forEach { portraitPageMap.remove(it) }
    }

    val nextSpreadPair = remember(currentSpread, totalPages, canGoNextSpread) {
        if (!canGoNextSpread) null
        else spreadPairFor(((currentSpread.first ?: 0) + 2).coerceAtMost(totalPages))
    }
    val next2SpreadPair = remember(nextSpreadPair, totalPages) {
        val np = nextSpreadPair ?: return@remember null
        val anchor = (np.first ?: 0) + 2
        if (anchor <= totalPages) spreadPairFor(anchor) else null
    }
    val prevSpreadPair = remember(currentSpread, totalPages, canGoPrevSpread) {
        if (!canGoPrevSpread) null
        else spreadPairFor(((currentSpread.first ?: 2) - 2).coerceAtLeast(1))
    }
    val prev2SpreadPair = remember(prevSpreadPair, totalPages) {
        val pp = prevSpreadPair ?: return@remember null
        val anchor = (pp.first ?: 2) - 2
        if (anchor >= 1) spreadPairFor(anchor) else null
    }

    LaunchedEffect(book.fileName, currentSpread, isLandscape, isBookMode, totalPages) {
        if (!isBookMode || !isLandscape) return@LaunchedEffect
        val targets = listOfNotNull(
            currentSpread.first, currentSpread.second,
            nextSpreadPair?.first, nextSpreadPair?.second,
            prevSpreadPair?.first, prevSpreadPair?.second,
            next2SpreadPair?.first, next2SpreadPair?.second,
            prev2SpreadPair?.first, prev2SpreadPair?.second
        ).filter { it in 1..totalPages }.distinct()

        coroutineScope {
            targets.forEach { pg ->
                if (spreadPageMap[pg] == null) {
                    val cached = pdfPageEngine.getCachedPageSync(book.fileName, pg, targetWidth = 860)
                    if (cached != null && !cached.isRecycled) {
                        spreadPageMap[pg] = cached
                    } else {
                        launch {
                            val bmp = pdfPageEngine.renderPage(book.fileName, pg, targetWidth = 860)
                            if (bmp != null && !bmp.isRecycled) spreadPageMap[pg] = bmp
                        }
                    }
                }
            }
        }
        val anchor = currentSpread.first ?: currentSpread.second ?: 1
        val keysToDrop = spreadPageMap.keys.filter { it < anchor - 10 || it > anchor + 10 }
        keysToDrop.forEach { spreadPageMap.remove(it) }
    }

    fun getPortraitBitmapSync(pg: Int): Bitmap? {
        if (pg !in 1..totalPages) return null
        return portraitPageMap[pg]?.takeIf { !it.isRecycled }
            ?: pdfPageEngine.getCachedPageSync(book.fileName, pg, targetWidth = 1080)
    }

    fun getSpreadBitmapSync(pg: Int?): Bitmap? {
        if (pg == null || pg !in 1..totalPages) return null
        return spreadPageMap[pg]?.takeIf { !it.isRecycled }
            ?: pdfPageEngine.getCachedPageSync(book.fileName, pg, targetWidth = 860)
    }

    val isBookmarkVisibleHere = bookmarkPage != null && (
        if (!isLandscape || !isBookMode) bookmarkPage == currentPage
        else bookmarkPage == currentSpread.first || bookmarkPage == currentSpread.second
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF14171F))
            .pointerInput(Unit) {
                // Prevent taps/drags between toolbar buttons or on margins from leaking through
                // to the shelf/folder screen underneath and opening another PDF accidentally.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        if (!isBookMode) {
            // === VERTICAL MODE ===
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                ReaderTopSaveBar(
                    currentPage = bottomMostVisiblePage,
                    totalPages = totalPages,
                    onSaveClick = ::exitAndSave
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyColumn(
                        state = verticalListState,
                        contentPadding = PaddingValues(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(items = (1..totalPages).toList(), key = { it }) { pageNum ->
                            VerticalPdfPageItem(
                                fileName = book.fileName,
                                pageNumber = pageNum,
                                pdfPageEngine = pdfPageEngine
                            )
                        }
                    }

                    val vKey = "v_$bottomMostVisiblePage"
                    val vPatches = translatedPatchesByKey[vKey].orEmpty()
                    val needVerticalBmp = vPatches.isNotEmpty() || isTextSelectMode || isTranslateSelectMode
                    val verticalBmp by produceState<Bitmap?>(
                        initialValue = null,
                        book.fileName,
                        bottomMostVisiblePage,
                        needVerticalBmp
                    ) {
                        if (needVerticalBmp) {
                            value = pdfPageEngine.renderPage(book.fileName, bottomMostVisiblePage, targetWidth = 1080)
                        }
                    }

                    if (vPatches.isNotEmpty()) {
                        TranslatedPatchesOverlay(
                            patches = vPatches,
                            leftBitmap = verticalBmp,
                            rightBitmap = null,
                            isSpread = false
                        )
                    }

                    if (isBookmarkVisibleHere) {
                        DraggableBookmarkOverlay(
                            normX = bookmarkX,
                            normY = bookmarkY,
                            onPositionSaved = { x, y ->
                                bookmarkX = x
                                bookmarkY = y
                                onSaveBookmark(bookmarkPage, x, y)
                            },
                            onDeleted = ::deleteActiveBookmark
                        )
                    }

                    if (isTextSelectMode || isTranslateSelectMode) {
                        TextSelectionOverlay(
                            fileName = book.fileName,
                            leftPage = bottomMostVisiblePage,
                            leftBitmap = verticalBmp,
                            rightPage = null,
                            rightBitmap = null,
                            isSpread = false,
                            pdfPageEngine = pdfPageEngine,
                            mode = if (isTranslateSelectMode) TextSelectionMode.TRANSLATE_PAGE else TextSelectionMode.PENCIL,
                            translatedPatches = vPatches,
                            onTranslatedPatchesChange = { updated ->
                                if (updated.isEmpty()) translatedPatchesByKey.remove(vKey)
                                else translatedPatchesByKey[vKey] = updated
                            },
                            onDoneForTranslate = { selected ->
                                isTranslateSelectMode = false
                                quickTranslateSourceText = selected
                            },
                            onClose = {
                                isTextSelectMode = false
                                isTranslateSelectMode = false
                            }
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showScrubber,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                    ) {
                        ScrubberJumpPanel(
                            fileName = book.fileName,
                            currentPage = bottomMostVisiblePage,
                            totalPages = totalPages,
                            pdfPageEngine = pdfPageEngine,
                            onJumpToPage = { target ->
                                showScrubber = false
                                currentPage = target
                            },
                            onStepAnimated = { delta ->
                                currentPage = (bottomMostVisiblePage + delta).coerceIn(1, totalPages)
                            }
                        )
                    }
                }

                // Vertical mode bottom toolbar: Pages + Scrubber + Select Text + Bookmark
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A1E28))
                        .padding(horizontal = 24.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ToolbarIconButton(
                        icon = Icons.Rounded.GridView,
                        label = "Pages",
                        active = showThumbnails,
                        testTag = "reader_thumbnails_button",
                        onClick = { showThumbnails = true }
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.Tune,
                        label = "Scrubber",
                        active = showScrubber,
                        testTag = "reader_scrubber_button",
                        onClick = {
                            isTextSelectMode = false
                            isTranslateSelectMode = false
                            showScrubber = !showScrubber
                        }
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.Edit,
                        label = "Select Text",
                        active = isTextSelectMode || translatedPatchesByKey["v_$bottomMostVisiblePage"].orEmpty().isNotEmpty(),
                        testTag = "reader_select_text_button",
                        onClick = {
                            val vKey = "v_$bottomMostVisiblePage"
                            val hasPatches = translatedPatchesByKey[vKey].orEmpty().isNotEmpty()
                            if (isTextSelectMode || hasPatches) {
                                translatedPatchesByKey.remove(vKey)
                                isTextSelectMode = false
                            } else {
                                isTextSelectMode = true
                                isTranslateSelectMode = false
                                showScrubber = false
                            }
                        }
                    )
                    ToolbarIconButton(
                        icon = MonochromeTranslateIcon,
                        label = "Translate Text",
                        active = isTranslateSelectMode,
                        testTag = "reader_translate_select_button",
                        onClick = {
                            isTranslateSelectMode = !isTranslateSelectMode
                            if (isTranslateSelectMode) {
                                isTextSelectMode = false
                                showScrubber = false
                            }
                        }
                    )
                    ToolbarIconButton(
                        icon = if (isBookmarkVisibleHere) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        label = "Bookmark",
                        active = isBookmarkVisibleHere,
                        testTag = "reader_bookmark_button",
                        onClick = ::placeOrReplaceBookmarkOnCurrentPage
                    )
                }
            }

            LaunchedEffect(currentPage, isBookMode) {
                if (!isBookMode) {
                    val idx = (currentPage - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                    if (verticalListState.firstVisibleItemIndex != idx &&
                        verticalListState.layoutInfo.visibleItemsInfo.none { it.index == idx }
                    ) {
                        verticalListState.scrollToItem(idx)
                    }
                }
            }
        } else if (!isLandscape) {
            // === PORTRAIT FLIP BOOK MODE ===
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                ReaderTopSaveBar(
                    currentPage = currentPage,
                    totalPages = totalPages,
                    onSaveClick = ::exitAndSave
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val curPortraitBmp = getPortraitBitmapSync(currentPage)
                    val prevPortraitBmp = getPortraitBitmapSync(currentPage - 1)
                    val nextPortraitBmp = getPortraitBitmapSync(currentPage + 1)
                    FlipBookCanvas(
                        currentBitmap = curPortraitBmp,
                        prevBitmap = prevPortraitBmp,
                        nextBitmap = nextPortraitBmp,
                        canGoNext = currentPage < totalPages,
                        canGoPrev = currentPage > 1,
                        isZoomMode = isZoomMode,
                        zoomScale = zoomScale,
                        panOffset = panOffset,
                        externalFlipCommand = externalFlipCmd,
                        onZoomPanChange = { s, o ->
                            zoomScale = s
                            panOffset = o
                        },
                        onFlipStarted = { forward ->
                            if (settings.isSoundEnabled) soundPlayer.playFlip(forward)
                        },
                        onFlipNextComplete = {
                            if (currentPage < totalPages) currentPage++
                        },
                        onFlipPrevComplete = {
                            if (currentPage > 1) currentPage--
                        },
                        onSingleTapCenter = {
                            if (showScrubber) showScrubber = false
                        },
                        pageKey = "p_${book.id}_$currentPage"
                    )

                    if (curPortraitBmp == null) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    val pKey = "p_$currentPage"
                    val pPatches = translatedPatchesByKey[pKey].orEmpty()
                    if (pPatches.isNotEmpty()) {
                        TranslatedPatchesOverlay(
                            patches = pPatches,
                            leftBitmap = curPortraitBmp,
                            rightBitmap = null,
                            isSpread = false,
                            zoomScale = zoomScale,
                            panOffset = panOffset,
                            isZoomMode = isZoomMode
                        )
                    }

                    if (isBookmarkVisibleHere) {
                        DraggableBookmarkOverlay(
                            normX = bookmarkX,
                            normY = bookmarkY,
                            onPositionSaved = { x, y ->
                                bookmarkX = x
                                bookmarkY = y
                                onSaveBookmark(bookmarkPage, x, y)
                            },
                            onDeleted = ::deleteActiveBookmark
                        )
                    }

                    if (isTextSelectMode || isTranslateSelectMode) {
                        TextSelectionOverlay(
                            fileName = book.fileName,
                            leftPage = currentPage,
                            leftBitmap = curPortraitBmp,
                            rightPage = null,
                            rightBitmap = null,
                            isSpread = false,
                            pdfPageEngine = pdfPageEngine,
                            mode = if (isTranslateSelectMode) TextSelectionMode.TRANSLATE_PAGE else TextSelectionMode.PENCIL,
                            translatedPatches = pPatches,
                            onTranslatedPatchesChange = { updated ->
                                if (updated.isEmpty()) translatedPatchesByKey.remove(pKey)
                                else translatedPatchesByKey[pKey] = updated
                            },
                            onDoneForTranslate = { selected ->
                                isTranslateSelectMode = false
                                quickTranslateSourceText = selected
                            },
                            onClose = {
                                isTextSelectMode = false
                                isTranslateSelectMode = false
                            }
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showScrubber,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                    ) {
                        ScrubberJumpPanel(
                            fileName = book.fileName,
                            currentPage = currentPage,
                            totalPages = totalPages,
                            pdfPageEngine = pdfPageEngine,
                            onJumpToPage = { target ->
                                if (target != currentPage && settings.isSoundEnabled) {
                                    soundPlayer.playFlip(forward = target > currentPage)
                                }
                                currentPage = target
                            },
                            onStepAnimated = { delta ->
                                val canStep = if (delta > 0) currentPage < totalPages else currentPage > 1
                                if (canStep) {
                                    flipSeq++
                                    externalFlipCmd = FlipCommand(flipSeq, forward = delta > 0)
                                }
                            }
                        )
                    }
                }

                // Portrait bottom toolbar (with dedicated Translate button right beside Pencil!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A1E28))
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ToolbarIconButton(
                        icon = Icons.Rounded.GridView,
                        label = "Pages",
                        active = showThumbnails,
                        testTag = "reader_thumbnails_button",
                        modifier = Modifier.weight(1f),
                        onClick = { showThumbnails = true }
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.Tune,
                        label = "Scrubber",
                        active = showScrubber,
                        testTag = "reader_scrubber_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            isTextSelectMode = false
                            isTranslateSelectMode = false
                            showScrubber = !showScrubber
                        }
                    )
                    ToolbarIconButton(
                        icon = if (isZoomMode) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                        label = if (isZoomMode) "Zoom Out" else "Zoom In",
                        active = isZoomMode,
                        testTag = "reader_zoom_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (isZoomMode) {
                                isZoomMode = false
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                isZoomMode = true
                                isTextSelectMode = false
                                isTranslateSelectMode = false
                                zoomScale = 1.0f // Do NOT auto-zoom; user zooms freely with 2 fingers!
                                panOffset = Offset.Zero
                                showScrubber = false
                            }
                        }
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.Edit,
                        label = "Select Text",
                        active = isTextSelectMode || translatedPatchesByKey["p_$currentPage"].orEmpty().isNotEmpty(),
                        testTag = "reader_select_text_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val pKey = "p_$currentPage"
                            val hasPatches = translatedPatchesByKey[pKey].orEmpty().isNotEmpty()
                            if (isTextSelectMode || hasPatches) {
                                translatedPatchesByKey.remove(pKey)
                                isTextSelectMode = false
                                if (hasPatches && isZoomMode) {
                                    isZoomMode = false
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                }
                            } else {
                                isTextSelectMode = true
                                isTranslateSelectMode = false
                                isZoomMode = false
                                zoomScale = 1f
                                panOffset = Offset.Zero
                                showScrubber = false
                            }
                        }
                    )
                    ToolbarIconButton(
                        icon = MonochromeTranslateIcon,
                        label = "Translate Text",
                        active = isTranslateSelectMode,
                        testTag = "reader_translate_select_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            isTranslateSelectMode = !isTranslateSelectMode
                            if (isTranslateSelectMode) {
                                isTextSelectMode = false
                                isZoomMode = false
                                zoomScale = 1f
                                panOffset = Offset.Zero
                                showScrubber = false
                            }
                        }
                    )
                    ToolbarIconButton(
                        icon = if (settings.isSoundEnabled) Icons.AutoMirrored.Rounded.VolumeUp
                        else Icons.AutoMirrored.Rounded.VolumeOff,
                        label = if (settings.isSoundEnabled) "Sound On" else "Sound Off",
                        active = settings.isSoundEnabled,
                        testTag = "reader_sound_button",
                        modifier = Modifier.weight(1f),
                        onClick = { onSoundToggle(!settings.isSoundEnabled) }
                    )
                    ToolbarIconButton(
                        icon = if (isBookmarkVisibleHere) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        label = "Bookmark",
                        active = isBookmarkVisibleHere,
                        testTag = "reader_bookmark_button",
                        modifier = Modifier.weight(1f),
                        onClick = ::placeOrReplaceBookmarkOnCurrentPage
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.ScreenLockLandscape,
                        label = "Landscape Book",
                        active = false,
                        testTag = "reader_landscape_button",
                        modifier = Modifier.weight(1f),
                        onClick = ::toggleLandscapeMode
                    )
                }
            }
        } else {
            // === LANDSCAPE DOUBLE-PAGE OPEN BOOK SPREAD MODE ===
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        val curLeftBmp = getSpreadBitmapSync(currentSpread.first)
                        val curRightBmp = getSpreadBitmapSync(currentSpread.second)
                        val nextLeftBmp = getSpreadBitmapSync(nextSpreadPair?.first)
                        val nextRightBmp = getSpreadBitmapSync(nextSpreadPair?.second)
                        val prevLeftBmp = getSpreadBitmapSync(prevSpreadPair?.first)
                        val prevRightBmp = getSpreadBitmapSync(prevSpreadPair?.second)
                        SpreadFlipBookCanvas(
                            curLeft = curLeftBmp,
                            curRight = curRightBmp,
                            nextLeft = nextLeftBmp,
                            nextRight = nextRightBmp,
                            prevLeft = prevLeftBmp,
                            prevRight = prevRightBmp,
                            canGoNext = canGoNextSpread,
                            canGoPrev = canGoPrevSpread,
                            isZoomMode = isZoomMode,
                            zoomScale = zoomScale,
                            panOffset = panOffset,
                            externalFlipCommand = externalFlipCmd,
                            onZoomPanChange = { s, o ->
                                zoomScale = s
                                panOffset = o
                            },
                            onFlipStarted = { forward ->
                                if (settings.isSoundEnabled) soundPlayer.playFlip(forward)
                            },
                            onFlipNextComplete = { stepSpread(+1) },
                            onFlipPrevComplete = { stepSpread(-1) },
                            onSingleTapCenter = {
                                if (showScrubber) showScrubber = false
                            },
                            spreadKey = "ls_${book.id}_${currentSpread.first}_${currentSpread.second}"
                        )

                        if (curRightBmp == null && curLeftBmp == null) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                        val lsKey = "ls_${currentSpread.first}_${currentSpread.second}"
                        val lsPatches = translatedPatchesByKey[lsKey].orEmpty()
                        if (lsPatches.isNotEmpty()) {
                            TranslatedPatchesOverlay(
                                patches = lsPatches,
                                leftBitmap = curLeftBmp,
                                rightBitmap = curRightBmp,
                                isSpread = true,
                                zoomScale = zoomScale,
                                panOffset = panOffset,
                                isZoomMode = isZoomMode
                            )
                        }

                        if (isBookmarkVisibleHere) {
                            DraggableBookmarkOverlay(
                                normX = bookmarkX,
                                normY = bookmarkY,
                                onPositionSaved = { x, y ->
                                    bookmarkX = x
                                    bookmarkY = y
                                    onSaveBookmark(bookmarkPage, x, y)
                                },
                                onDeleted = ::deleteActiveBookmark
                            )
                        }

                        if (isTextSelectMode || isTranslateSelectMode) {
                            TextSelectionOverlay(
                                fileName = book.fileName,
                                leftPage = currentSpread.first,
                                leftBitmap = curLeftBmp,
                                rightPage = currentSpread.second,
                                rightBitmap = curRightBmp,
                                isSpread = true,
                                pdfPageEngine = pdfPageEngine,
                                mode = if (isTranslateSelectMode) TextSelectionMode.TRANSLATE_PAGE else TextSelectionMode.PENCIL,
                                translatedPatches = lsPatches,
                                onTranslatedPatchesChange = { updated ->
                                    if (updated.isEmpty()) translatedPatchesByKey.remove(lsKey)
                                    else translatedPatchesByKey[lsKey] = updated
                                },
                                onDoneForTranslate = { selected ->
                                    isTranslateSelectMode = false
                                    quickTranslateSourceText = selected
                                },
                                onClose = {
                                    isTextSelectMode = false
                                    isTranslateSelectMode = false
                                }
                            )
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showScrubber,
                            enter = fadeIn() + slideInVertically { it / 2 },
                            exit = fadeOut() + slideOutVertically { it / 2 },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp, start = 16.dp, end = 16.dp)
                        ) {
                            ScrubberJumpPanel(
                                fileName = book.fileName,
                                currentPage = currentSpread.first ?: currentSpread.second ?: 1,
                                totalPages = totalPages,
                                pdfPageEngine = pdfPageEngine,
                                onJumpToPage = { target ->
                                    if (spreadPairFor(target) != currentSpread) {
                                        didFlipInLandscape = true
                                        if (settings.isSoundEnabled) soundPlayer.playFlip(forward = target > currentPage)
                                    }
                                    currentPage = target
                                },
                                onStepAnimated = { delta ->
                                    val canStep = if (delta > 0) canGoNextSpread else canGoPrevSpread
                                    if (canStep) {
                                        flipSeq++
                                        externalFlipCmd = FlipCommand(flipSeq, forward = delta > 0)
                                    }
                                }
                            )
                        }
                    }

                    // Right-side docked toolbar in Landscape — bottom-to-top mirrors portrait naturally without laterally inverting icons!
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(56.dp)
                            .background(Color(0xFF1A1E28))
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.SpaceEvenly,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ToolbarIconButton(
                            icon = Icons.Rounded.ScreenLockPortrait,
                            label = "Portrait Mode",
                            active = true,
                            testTag = "reader_portrait_button",
                            modifier = Modifier.weight(1f),
                            onClick = ::toggleLandscapeMode
                        )
                        ToolbarIconButton(
                            icon = if (isBookmarkVisibleHere) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            label = "Bookmark",
                            active = isBookmarkVisibleHere,
                            testTag = "reader_bookmark_button",
                            modifier = Modifier.weight(1f),
                            onClick = ::placeOrReplaceBookmarkOnCurrentPage
                        )
                        ToolbarIconButton(
                            icon = if (settings.isSoundEnabled) Icons.AutoMirrored.Rounded.VolumeUp
                            else Icons.AutoMirrored.Rounded.VolumeOff,
                            label = if (settings.isSoundEnabled) "Sound On" else "Sound Off",
                            active = settings.isSoundEnabled,
                            testTag = "reader_sound_button",
                            modifier = Modifier.weight(1f),
                            onClick = { onSoundToggle(!settings.isSoundEnabled) }
                        )
                        ToolbarIconButton(
                            icon = MonochromeTranslateIcon,
                            label = "Translate Text",
                            active = isTranslateSelectMode,
                            testTag = "reader_translate_select_button",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                isTranslateSelectMode = !isTranslateSelectMode
                                if (isTranslateSelectMode) {
                                    isTextSelectMode = false
                                    isZoomMode = false
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                    showScrubber = false
                                }
                            }
                        )
                        ToolbarIconButton(
                            icon = Icons.Rounded.Edit,
                            label = "Select Text",
                            active = isTextSelectMode ||
                                translatedPatchesByKey["ls_${currentSpread.first}_${currentSpread.second}"].orEmpty().isNotEmpty(),
                            testTag = "reader_select_text_button",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val lsKey = "ls_${currentSpread.first}_${currentSpread.second}"
                                val hasPatches = translatedPatchesByKey[lsKey].orEmpty().isNotEmpty()
                                if (isTextSelectMode || hasPatches) {
                                    translatedPatchesByKey.remove(lsKey)
                                    isTextSelectMode = false
                                    if (hasPatches && isZoomMode) {
                                        isZoomMode = false
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    }
                                } else {
                                    isTextSelectMode = true
                                    isTranslateSelectMode = false
                                    isZoomMode = false
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                    showScrubber = false
                                }
                            }
                        )
                        ToolbarIconButton(
                            icon = if (isZoomMode) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                            label = if (isZoomMode) "Zoom Out" else "Zoom In",
                            active = isZoomMode,
                            testTag = "reader_zoom_button",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (isZoomMode) {
                                    isZoomMode = false
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    isZoomMode = true
                                    isTextSelectMode = false
                                    isTranslateSelectMode = false
                                    zoomScale = 1.0f // Pure 2-finger pinch zoom!
                                    panOffset = Offset.Zero
                                    showScrubber = false
                                }
                            }
                        )
                        ToolbarIconButton(
                            icon = Icons.Rounded.Tune,
                            label = "Scrubber",
                            active = showScrubber,
                            testTag = "reader_scrubber_button",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                isTextSelectMode = false
                                isTranslateSelectMode = false
                                showScrubber = !showScrubber
                            }
                        )
                        ToolbarIconButton(
                            icon = Icons.Rounded.GridView,
                            label = "Pages",
                            active = showThumbnails,
                            testTag = "reader_thumbnails_button",
                            modifier = Modifier.weight(1f),
                            onClick = { showThumbnails = true }
                        )
                    }
                }

                // Landscape top-left `< Save` button
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xCC1A1E28),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = 12.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = ::exitAndSave)
                        .testTag("reader_save_back_button")
                ) {
                    Row(
                        modifier = Modifier
                            .height(48.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Save and exit",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Save",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        // Full-screen Eye Care (Reading Mode) & Dim Light overlay so zoomed/panned pages
        // keep the exact same tint everywhere on screen, including top and bottom edges.
        ReaderFilterOverlay(
            dimLightLevel = settings.dimLightLevel,
            eyeCareLevel = settings.eyeCareLevel,
            modifier = Modifier.fillMaxSize()
        )

        if (showThumbnails) {
            ThumbnailsOverlay(
                fileName = book.fileName,
                totalPages = totalPages,
                currentPage = if (isLandscape) (currentSpread.first ?: currentSpread.second ?: 1) else currentPage,
                pdfPageEngine = pdfPageEngine,
                onSelectPage = { selected ->
                    showThumbnails = false
                    if (isLandscape && spreadPairFor(selected) != currentSpread) {
                        didFlipInLandscape = true
                    }
                    currentPage = selected
                    if (settings.isSoundEnabled) soundPlayer.playFlip(forward = true)
                },
                onClose = { showThumbnails = false }
            )
        }

        val pendingTranslateText = quickTranslateSourceText
        if (pendingTranslateText != null) {
            QuickTranslatePage(
                initialText = pendingTranslateText,
                onBack = { quickTranslateSourceText = null }
            )
        }
    }
}

@Composable
private fun ReaderTopSaveBar(
    currentPage: Int,
    totalPages: Int,
    onSaveClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1A1E28))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.White.copy(alpha = 0.08f),
            modifier = Modifier
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onSaveClick)
                .testTag("reader_save_back_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Save and exit",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Save",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = "$currentPage / $totalPages",
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(end = 12.dp)
        )
    }
}

@Composable
private fun ToolbarIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Color(0xFF2563EB).copy(alpha = 0.3f) else Color.Transparent)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) Color(0xFF93C5FD) else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun VerticalPdfPageItem(
    fileName: String,
    pageNumber: Int,
    pdfPageEngine: PdfPageEngine
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, fileName, pageNumber) {
        value = pdfPageEngine.renderPage(fileName, pageNumber, targetWidth = 1080)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Page $pageNumber",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
