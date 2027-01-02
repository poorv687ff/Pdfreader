package com.example.ui.reader

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.pdf.HindiPdfTranslator
import com.example.data.pdf.PageTextExtractor
import com.example.data.pdf.PdfPageEngine
import com.example.data.pdf.SelectableTextBlock
import com.example.ui.screens.MonochromeTranslateIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class TextSelectionMode {
    PENCIL,
    TRANSLATE_PAGE
}

/**
 * Normalized in-place translated Hindi patch tied to a page or spread.
 * Hoisted into [PdfReaderScreen] so toggling Zoom (magnifying glass), Scrubber,
 * Sound, or Bookmark never wipes translated text — it only reverts on Save or Pencil.
 */
data class TranslatedPagePatch(
    val blockIndices: Set<Int>,
    val side: Int, // 0 = left/single, 1 = right
    val boundsLeftNorm: Float,
    val boundsTopNorm: Float,
    val boundsRightNorm: Float,
    val boundsBottomNorm: Float,
    val lineNormRects: List<RectF>,
    val medianLineHeightNorm: Float,
    val hindiText: String,
    val bgColorInt: Int,
    val fgColorInt: Int,
    val isBold: Boolean
)

/**
 * Read-only overlay that paints [TranslatedPagePatch] items over the PDF canvas.
 * Matches [FlipBookCanvas] / [SpreadFlipBookCanvas] zoom & pan transform pixel-for-pixel.
 */
@Composable
fun TranslatedPatchesOverlay(
    patches: List<TranslatedPagePatch>,
    leftBitmap: Bitmap?,
    rightBitmap: Bitmap?,
    isSpread: Boolean,
    zoomScale: Float = 1f,
    panOffset: Offset = Offset.Zero,
    isZoomMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (patches.isEmpty()) return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val (leftPageRect, rightPageRect) = remember(leftBitmap, rightBitmap, isSpread, canvasW, canvasH) {
            computeOverlayPageRects(leftBitmap, rightBitmap, isSpread, canvasW, canvasH)
        }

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
            val nativeCanvas = drawContext.canvas.nativeCanvas
            val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

            patches.forEach { patch ->
                val target = if (!isSpread || patch.side == 0) leftPageRect else rightPageRect
                val medianLineHPx = (patch.medianLineHeightNorm * target.height).coerceAtLeast(10f)

                // Erase original English lines cleanly using the sampled background color
                erasePaint.color = patch.bgColorInt
                patch.lineNormRects.forEach { lr ->
                    val padX = (medianLineHPx * 0.22f).coerceIn(2f, 8f)
                    val padY = (medianLineHPx * 0.16f).coerceIn(2f, 6f)
                    val rect = RectF(
                        (target.left + lr.left * target.width - padX).coerceAtLeast(target.left),
                        (target.top + lr.top * target.height - padY).coerceAtLeast(target.top),
                        (target.left + lr.right * target.width + padX).coerceAtMost(target.right),
                        (target.top + lr.bottom * target.height + padY).coerceAtMost(target.bottom)
                    )
                    nativeCanvas.drawRoundRect(rect, 4f, 4f, erasePaint)
                }

                // Draw translated Hindi text starting at the exact original (left, top) coordinate
                val startX = (target.left + patch.boundsLeftNorm * target.width)
                    .coerceIn(target.left, (target.right - 24f).coerceAtLeast(target.left))
                val startY = (target.top + patch.boundsTopNorm * target.height)
                    .coerceIn(target.top, (target.bottom - 14f).coerceAtLeast(target.top))

                val origWidth = (patch.boundsRightNorm - patch.boundsLeftNorm) * target.width
                val allowedWidth = origWidth
                    .coerceAtLeast(target.width * 0.24f)
                    .coerceAtMost((target.right - startX - 4f).coerceAtLeast(24f))
                    .toInt()
                    .coerceAtLeast(24)

                val origHeight = ((patch.boundsBottomNorm - patch.boundsTopNorm) * target.height)
                    .coerceAtLeast(medianLineHPx)
                val maxAllowedHeight = (origHeight * 1.12f)
                    .coerceAtMost((target.bottom - startY - 4f).coerceAtLeast(origHeight))

                var textSize = (medianLineHPx * 0.86f).coerceIn(12f, 88f)
                val minSize = max(textSize * 0.58f, 10f)

                val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = patch.fgColorInt
                    typeface = if (patch.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    this.textSize = textSize
                }

                var layout = StaticLayout.Builder
                    .obtain(patch.hindiText, 0, patch.hindiText.length, textPaint, allowedWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, 1.08f)
                    .setIncludePad(false)
                    .build()

                while (layout.height > maxAllowedHeight && textSize > minSize) {
                    textSize = (textSize * 0.92f).coerceAtLeast(minSize)
                    textPaint.textSize = textSize
                    layout = StaticLayout.Builder
                        .obtain(patch.hindiText, 0, patch.hindiText.length, textPaint, allowedWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(0f, 1.08f)
                        .setIncludePad(false)
                        .build()
                    if (textSize == minSize) break
                }

                nativeCanvas.save()
                nativeCanvas.translate(startX, startY)
                layout.draw(nativeCanvas)
                nativeCanvas.restore()
            }
        }
    }
}

private fun computeOverlayPageRects(
    leftBitmap: Bitmap?,
    rightBitmap: Bitmap?,
    isSpread: Boolean,
    canvasW: Float,
    canvasH: Float
): Pair<Rect, Rect> {
    return if (!isSpread) {
        val single = computePageFitRect(leftBitmap ?: rightBitmap, canvasW, canvasH)
        single to single
    } else {
        val refBmp = rightBitmap ?: leftBitmap
        val pageAspect = if (refBmp != null && refBmp.height > 0) {
            refBmp.width.toFloat() / refBmp.height.toFloat()
        } else 0.707f
        val halfW = canvasW / 2f
        val fittedH = min(canvasH, halfW / pageAspect)
        val fittedW = fittedH * pageAspect
        val bookLeft = (canvasW - fittedW * 2f) / 2f
        val bookTop = (canvasH - fittedH) / 2f
        val spineX = bookLeft + fittedW
        Rect(bookLeft, bookTop, spineX, bookTop + fittedH) to
            Rect(spineX, bookTop, spineX + fittedW, bookTop + fittedH)
    }
}

/**
 * Interactive text selector overlay for single pages or open-book spreads.
 *
 * - In [TextSelectionMode.PENCIL]: Copy copies text & exits Pencil mode; Translate replaces
 *   the selected English lines in-place with Hindi via [onTranslatedPatchesChange] and hides
 *   the toolbar/selection while keeping the translated Hindi cleanly visible across Zoom/Scrubber.
 * - In [TextSelectionMode.TRANSLATE_PAGE]: Shows Done & Cancel buttons; tapping Done opens
 *   the dedicated full-screen Translate page with the selected text.
 */
@Composable
fun TextSelectionOverlay(
    fileName: String,
    leftPage: Int?,
    leftBitmap: Bitmap?,
    rightPage: Int?,
    rightBitmap: Bitmap?,
    isSpread: Boolean,
    pdfPageEngine: PdfPageEngine,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    mode: TextSelectionMode = TextSelectionMode.PENCIL,
    translatedPatches: List<TranslatedPagePatch> = emptyList(),
    onTranslatedPatchesChange: (List<TranslatedPagePatch>) -> Unit = {},
    zoomScale: Float = 1f,
    panOffset: Offset = Offset.Zero,
    isZoomMode: Boolean = false,
    onDoneForTranslate: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val translator = remember(context) { HindiPdfTranslator(context.applicationContext) }

    data class PositionedBlock(
        val globalIndex: Int,
        val text: String,
        val side: Int, // 0 = left/single, 1 = right
        val topNorm: Float,
        val leftNorm: Float,
        val bottomNorm: Float,
        val rightNorm: Float
    )

    var isLoading by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf(true) }
    var isTranslating by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf(false) }
    var errorMsg by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<String?>(null) }
    var translateErrorMsg by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<String?>(null) }
    var blocks by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<List<PositionedBlock>>(emptyList()) }

    var rangeStart by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<Int?>(null) }
    var rangeEnd by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<Int?>(null) }
    var copiedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(copiedBanner) {
        if (copiedBanner) {
            delay(1800L)
            copiedBanner = false
        }
    }

    LaunchedEffect(translateErrorMsg) {
        if (translateErrorMsg != null) {
            delay(3600L)
            translateErrorMsg = null
        }
    }

    LaunchedEffect(fileName, leftPage, rightPage, isSpread) {
        isLoading = true
        errorMsg = null
        val collected = mutableListOf<PositionedBlock>()
        var firstError: String? = null

        val pagesToRead: List<Pair<Int, Int>> = if (isSpread) {
            listOfNotNull(
                leftPage?.let { 0 to it },
                rightPage?.let { 1 to it }
            )
        } else {
            val single = leftPage ?: rightPage
            if (single != null) listOf(0 to single) else emptyList()
        }

        for ((side, pg) in pagesToRead) {
            val res = PageTextExtractor.extractLines(context, fileName, pg, pdfPageEngine)
            val lines = res.getOrNull()
            if (lines != null) {
                lines.forEach { b: SelectableTextBlock ->
                    collected.add(
                        PositionedBlock(
                            globalIndex = collected.size,
                            text = b.text,
                            side = side,
                            topNorm = b.topNorm,
                            leftNorm = b.leftNorm,
                            bottomNorm = b.bottomNorm,
                            rightNorm = b.rightNorm
                        )
                    )
                }
            } else if (firstError == null) {
                firstError = res.exceptionOrNull()?.message ?: "Could not extract text."
            }
        }

        blocks = collected
        errorMsg = if (collected.isEmpty()) firstError else null
        isLoading = false
    }

    val selectedRange: IntRange? = if (rangeStart != null && rangeEnd != null) {
        min(rangeStart!!, rangeEnd!!)..max(rangeStart!!, rangeEnd!!)
    } else null

    val selectedBlocks = remember(blocks, selectedRange) {
        if (selectedRange == null) emptyList()
        else blocks.filter { it.globalIndex in selectedRange }
    }

    val selectedText = remember(selectedBlocks) {
        if (selectedBlocks.isEmpty()) ""
        else selectedBlocks.joinToString("\n") { it.text }
    }

    fun computeAdaptiveParaGap(side: Int): Float {
        val allOnSide = blocks.filter { it.side == side }
            .sortedWith(compareBy({ it.topNorm }, { it.leftNorm }))
        if (allOnSide.isEmpty()) return 0.015f
        val heights = allOnSide.map { (it.bottomNorm - it.topNorm).coerceAtLeast(0.008f) }.sorted()
        val medianH = heights[heights.size / 2]
        val smallGaps = mutableListOf<Float>()
        for (i in 1 until allOnSide.size) {
            val gap = allOnSide[i].topNorm - allOnSide[i - 1].bottomNorm
            if (gap >= -medianH * 0.4f && gap <= medianH * 1.4f) {
                smallGaps.add(gap)
            }
        }
        return if (smallGaps.size >= 3) {
            smallGaps.sort()
            val typicalGap = smallGaps[(smallGaps.size * 0.25f).toInt()]
            max(typicalGap + medianH * 0.34f, typicalGap * 1.50f)
                .coerceIn(medianH * 0.42f, medianH * 0.95f)
        } else {
            medianH * 0.68f
        }
    }

    fun formatSelectedAsParagraphs(): String {
        if (selectedBlocks.isEmpty()) return ""
        val paragraphs = mutableListOf<String>()
        val bySide = selectedBlocks.groupBy { it.side }
        for ((side, sideLines) in bySide) {
            val sorted = sideLines.sortedWith(compareBy({ it.topNorm }, { it.leftNorm }))
            val gapThreshold = computeAdaptiveParaGap(side)

            val current = mutableListOf(sorted.first())
            for (i in 1 until sorted.size) {
                val prev = current.last()
                val next = sorted[i]
                if (next.topNorm - prev.bottomNorm > gapThreshold) {
                    paragraphs.add(current.joinToString(" ") { it.text })
                    current.clear()
                }
                current.add(next)
            }
            if (current.isNotEmpty()) {
                paragraphs.add(current.joinToString(" ") { it.text })
            }
        }
        return paragraphs.joinToString("\n\n")
            .replace(Regex("([A-Za-z])-\\s+([A-Za-z])"), "$1$2")
            .trim()
    }

    fun copySelected() {
        if (selectedText.isEmpty()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Selected PDF Text", selectedText))
        Toast.makeText(context, "Copied!", Toast.LENGTH_SHORT).show()
        // Copy exits Pencil mode and hides the selection toolbar immediately.
        onClose()
    }

    fun openSelectedInGoogleTranslate() {
        val text = formatSelectedAsParagraphs()
        if (text.isBlank()) return
        openInGoogleTranslate(context, text)
        // Close text selection so returning to PeroFlip lands on the clean PDF page.
        onClose()
    }

    fun translateSelectedInPlace() {
        if (selectedBlocks.isEmpty() || isTranslating) return
        val toTranslate = selectedBlocks.toList()
        isTranslating = true
        translateErrorMsg = null

        scope.launch {
            // Group contiguous selected lines on the same page side by adaptive paragraph gap
            val groups = mutableListOf<List<PositionedBlock>>()
            val bySide = toTranslate.groupBy { it.side }
            for ((side, sideLines) in bySide) {
                val sorted = sideLines.sortedWith(compareBy({ it.topNorm }, { it.leftNorm }))
                val paraGapThreshold = computeAdaptiveParaGap(side)

                var current = mutableListOf(sorted.first())
                for (i in 1 until sorted.size) {
                    val prev = current.last()
                    val next = sorted[i]
                    val vGap = next.topNorm - prev.bottomNorm
                    if (vGap > paraGapThreshold) {
                        groups.add(current)
                        current = mutableListOf(next)
                    } else {
                        current.add(next)
                    }
                }
                groups.add(current)
            }

            val englishTexts = groups.map { grp -> grp.joinToString(" ") { it.text } }
            val result = translator.translateTexts(englishTexts)

            result.onSuccess { hindiList ->
                val newPatches = withContext(Dispatchers.Default) {
                    groups.mapIndexedNotNull { idx, grp ->
                        val hi = hindiList.getOrNull(idx)?.trim().orEmpty()
                        if (hi.isEmpty()) return@mapIndexedNotNull null
                        val side = grp.first().side
                        val bmp = if (isSpread) {
                            if (side == 0) leftBitmap else rightBitmap
                        } else {
                            leftBitmap ?: rightBitmap
                        }
                        val lineRects = grp.map { RectF(it.leftNorm, it.topNorm, it.rightNorm, it.bottomNorm) }
                        val (bgInt, fgInt, isBold) = translator.sampleStyleForNormLines(bmp, lineRects)
                        val gHeights = grp.map { (it.bottomNorm - it.topNorm).coerceAtLeast(0.008f) }.sorted()
                        val gMedianH = gHeights[gHeights.size / 2]

                        TranslatedPagePatch(
                            blockIndices = grp.map { it.globalIndex }.toSet(),
                            side = side,
                            boundsLeftNorm = grp.minOf { it.leftNorm },
                            boundsTopNorm = grp.minOf { it.topNorm },
                            boundsRightNorm = grp.maxOf { it.rightNorm },
                            boundsBottomNorm = grp.maxOf { it.bottomNorm },
                            lineNormRects = lineRects,
                            medianLineHeightNorm = gMedianH,
                            hindiText = hi,
                            bgColorInt = bgInt,
                            fgColorInt = fgInt,
                            isBold = isBold
                        )
                    }
                }

                val replacedIndices = newPatches.flatMap { it.blockIndices }.toSet()
                val updated = translatedPatches.filter { existing ->
                    existing.blockIndices.none { it in replacedIndices }
                } + newPatches
                onTranslatedPatchesChange(updated)
                // Hide selection highlight & floating toolbar while keeping Pencil mode ON
                // so the translated Hindi text stays cleanly on the page.
                if (newPatches.isNotEmpty()) {
                    rangeStart = null
                    rangeEnd = null
                }
            }.onFailure { err ->
                translateErrorMsg = err.message ?: "Translation failed."
            }

            isTranslating = false
        }
    }

    // When user taps Clear while translated Hindi is present, hide selection boxes & floating buttons
    // so only the clean translated Hindi text shows (while keeping Pencil mode ON!).
    val isCleanTranslatedView = selectedRange == null && translatedPatches.isNotEmpty() && !isTranslating

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(if (isCleanTranslatedView) Color.Transparent else Color.Black.copy(alpha = 0.08f))
    ) {
        val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val (leftPageRect, rightPageRect) = remember(leftBitmap, rightBitmap, isSpread, canvasW, canvasH) {
            computeOverlayPageRects(leftBitmap, rightBitmap, isSpread, canvasW, canvasH)
        }

        val blockRects: List<Pair<PositionedBlock, Rect>> = remember(
            blocks, leftPageRect, rightPageRect, isSpread
        ) {
            blocks.map { b ->
                val target = if (!isSpread || b.side == 0) leftPageRect else rightPageRect
                b to Rect(
                    left = target.left + b.leftNorm * target.width,
                    top = target.top + b.topNorm * target.height,
                    right = target.left + b.rightNorm * target.width,
                    bottom = target.top + b.bottomNorm * target.height
                )
            }
        }

        fun findNearestBlock(pt: Offset): Int? {
            if (blockRects.isEmpty()) return null
            val direct = blockRects.firstOrNull { (_, r) ->
                pt.x in (r.left - 14f)..(r.right + 14f) &&
                    pt.y in (r.top - 10f)..(r.bottom + 10f)
            }
            if (direct != null) return direct.first.globalIndex

            return blockRects.minByOrNull { (_, r) ->
                val dy = abs(pt.y - r.center.y)
                val dx = abs(pt.x - r.center.x)
                dy * 2.2f + dx * 0.45f
            }?.first?.globalIndex
        }

        // Translated Hindi text is rendered by TranslatedPatchesOverlay underneath this layer
        // in PdfReaderScreen so it persists across Zoom (magnifying glass), Scrubber, Sound, etc.
        // Interactive selection hit canvas & highlights (aligned pixel-for-pixel with Zoom/Pan!)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .graphicsLayer {
                    scaleX = if (isZoomMode) zoomScale else 1f
                    scaleY = if (isZoomMode) zoomScale else 1f
                    translationX = if (isZoomMode) panOffset.x else 0f
                    translationY = if (isZoomMode) panOffset.y else 0f
                }
                .pointerInput(blockRects) {
                    detectTapGestures(
                        onTap = { pt ->
                            val hit = findNearestBlock(pt) ?: return@detectTapGestures
                            val s = rangeStart
                            val e = rangeEnd
                            if (s == null || e == null) {
                                rangeStart = hit
                                rangeEnd = hit
                            } else if (s == e && hit != s) {
                                rangeEnd = hit
                            } else {
                                rangeStart = hit
                                rangeEnd = hit
                            }
                        }
                    )
                }
                .pointerInput(blockRects) {
                    var dragAnchor: Int? = null
                    detectDragGestures(
                        onDragStart = { pt ->
                            val hit = findNearestBlock(pt)
                            dragAnchor = hit
                            if (hit != null) {
                                rangeStart = hit
                                rangeEnd = hit
                            }
                        },
                        onDrag = { change, _ ->
                            val anchor = dragAnchor ?: return@detectDragGestures
                            change.consume()
                            val hit = findNearestBlock(change.position) ?: return@detectDragGestures
                            rangeStart = anchor
                            rangeEnd = hit
                        },
                        onDragEnd = { dragAnchor = null },
                        onDragCancel = { dragAnchor = null }
                    )
                }
        ) {
            if (!isCleanTranslatedView) {
                blockRects.forEach { (block, rect) ->
                    val isSelected = selectedRange != null && block.globalIndex in selectedRange
                    if (isSelected) {
                        drawRoundRect(
                            color = Color(0x663B82F6),
                            topLeft = Offset(rect.left - 3f, rect.top - 2f),
                            size = Size(rect.width + 6f, rect.height + 4f),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawRoundRect(
                            color = Color(0xFF2563EB),
                            topLeft = Offset(rect.left - 3f, rect.top - 2f),
                            size = Size(rect.width + 6f, rect.height + 4f),
                            cornerRadius = CornerRadius(6f, 6f),
                            style = Stroke(width = 2f)
                        )
                    } else {
                        drawRoundRect(
                            color = Color(0x1860A5FA),
                            topLeft = Offset(rect.left - 2f, rect.top - 1f),
                            size = Size(rect.width + 4f, rect.height + 2f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        drawRoundRect(
                            color = Color(0x553B82F6),
                            topLeft = Offset(rect.left - 2f, rect.top - 1f),
                            size = Size(rect.width + 4f, rect.height + 2f),
                            cornerRadius = CornerRadius(4f, 4f),
                            style = Stroke(width = 1f)
                        )
                    }
                }
            }
        }

        // Top compact status & action pill (hidden in clean translated view after tapping Clear)
        val showStatusPill = isLoading ||
            isTranslating ||
            errorMsg != null ||
            translateErrorMsg != null ||
            copiedBanner ||
            !isCleanTranslatedView

        if (showStatusPill) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xEB1A1E28),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp, start = 16.dp, end = 16.dp)
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                    .testTag("text_select_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    when {
                        isLoading -> {
                            CircularProgressIndicator(
                                color = Color(0xFF93C5FD),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Detecting text...",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        isTranslating -> {
                            CircularProgressIndicator(
                                color = Color(0xFF93C5FD),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Translating to Hindi...",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        translateErrorMsg != null -> {
                            Text(
                                text = translateErrorMsg ?: "",
                                color = Color(0xFFFFB4AB),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        errorMsg != null -> {
                            Text(
                                text = errorMsg ?: "",
                                color = Color(0xFFFFB4AB),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        blocks.isEmpty() -> {
                            Text(
                                text = "No readable text found on this page",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 13.sp
                            )
                        }
                        copiedBanner -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Copied!",
                                color = Color(0xFF4ADE80),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        else -> {
                            Text(
                                text = when {
                                    selectedRange != null -> "${selectedRange.count()} line(s) selected"
                                    mode == TextSelectionMode.TRANSLATE_PAGE -> "Select text • Tap Done to translate"
                                    else -> "Tap any line • Tap 2nd line or drag"
                                },
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("text_select_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit text select mode",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Bottom floating bar:
        //  - PENCIL mode: [ Copy ] [ Google Translate ] [ Clear ]
        //  - TRANSLATE_PAGE mode: [ Done ] [ Cancel ]
        val showBottomBar = !isLoading && blocks.isNotEmpty() && !isCleanTranslatedView
        if (showBottomBar) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xF01E2430),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 10.dp, end = 10.dp, bottom = 14.dp)
                    .border(1.dp, Color(0xFF60A5FA).copy(alpha = 0.4f), RoundedCornerShape(24.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (mode == TextSelectionMode.TRANSLATE_PAGE) {
                        val canProceed = selectedText.isNotEmpty()
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (canProceed) Color(0xFF2563EB) else Color.White.copy(alpha = 0.1f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(enabled = canProceed) {
                                    onDoneForTranslate(formatSelectedAsParagraphs())
                                }
                                .testTag("translate_select_done_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Done selecting text to translate",
                                    tint = if (canProceed) Color.White else Color.White.copy(alpha = 0.45f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Done",
                                    color = if (canProceed) Color.White else Color.White.copy(alpha = 0.45f),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White.copy(alpha = 0.12f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(onClick = onClose)
                                .testTag("translate_select_cancel_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Cancel",
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (selectedText.isNotEmpty()) Color(0xFF2563EB) else Color.White.copy(alpha = 0.1f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(enabled = selectedText.isNotEmpty(), onClick = ::copySelected)
                                .testTag("text_select_copy_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy selected text",
                                    tint = if (selectedText.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.45f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Copy",
                                    color = if (selectedText.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.45f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        val canOpenTranslate = selectedText.isNotEmpty()
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (canOpenTranslate) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(enabled = canOpenTranslate, onClick = ::openSelectedInGoogleTranslate)
                                .testTag("text_select_google_translate_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = "Open selected text in Google Translate (English to Hindi)",
                                    tint = if (canOpenTranslate) Color.White else Color.White.copy(alpha = 0.45f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Google Translate",
                                    color = if (canOpenTranslate) Color.White else Color.White.copy(alpha = 0.45f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Opens Google Translate app pre-filled with English -> Hindi and [rawText].
 * If standalone Google Translate app is not installed, copies [rawText] to the clipboard
 * and opens the exact inline "english to hindi translate" widget inside the Google App
 * (never Chrome and never a broken long-query search results page!).
 */
private fun openInGoogleTranslate(context: Context, rawText: String) {
    val text = rawText.trim()
    if (text.isEmpty()) return

    val translateUri = Uri.Builder()
        .scheme("https")
        .authority("translate.google.com")
        .appendQueryParameter("sl", "en")
        .appendQueryParameter("tl", "hi")
        .appendQueryParameter("text", text)
        .appendQueryParameter("op", "translate")
        .build()

    val translateMobileUri = Uri.Builder()
        .scheme("https")
        .authority("translate.google.com")
        .path("/m/translate")
        .appendQueryParameter("sl", "en")
        .appendQueryParameter("tl", "hi")
        .appendQueryParameter("q", text)
        .build()

    // 1. Official standalone Google Translate app (explicit English -> Hindi pre-filled!)
    val googleTranslateAppIntents = listOf(
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            component = ComponentName(
                "com.google.android.apps.translate",
                "com.google.android.apps.translate.TranslateActivity"
            )
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra("key_text_input", text)
            putExtra("key_language_from", "en")
            putExtra("key_language_to", "hi")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_VIEW, translateUri).apply {
            setPackage("com.google.android.apps.translate")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_VIEW, translateMobileUri).apply {
            setPackage("com.google.android.apps.translate")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            setPackage("com.google.android.apps.translate")
            putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage("com.google.android.apps.translate")
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    )

    for (intent in googleTranslateAppIntents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }

    // Always copy text before opening the Google App inline translator widget, because Google Search's
    // inline box cannot be pre-filled via URL and long queries open a different search results page.
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Selected PDF Text", text))

    // 2. Open the exact inline English -> Hindi translator card inside the Google App (NOT Chrome!)
    val inlineWidgetQuery = "english to hindi translate"
    val googleSearchUri = Uri.Builder()
        .scheme("https")
        .authority("www.google.com")
        .path("/search")
        .appendQueryParameter("q", inlineWidgetQuery)
        .build()

    val googleAppIntents = listOf(
        Intent(Intent.ACTION_WEB_SEARCH).apply {
            setPackage("com.google.android.googlequicksearchbox")
            putExtra(SearchManager.QUERY, inlineWidgetQuery)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_VIEW, googleSearchUri).apply {
            setPackage("com.google.android.googlequicksearchbox")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    )

    for (intent in googleAppIntents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) {
            Toast.makeText(context, "Text copied — paste in Enter text", Toast.LENGTH_LONG).show()
            return
        }
    }

    Toast.makeText(context, "Text copied — install Google Translate app for 1-tap auto-fill", Toast.LENGTH_LONG).show()
}
