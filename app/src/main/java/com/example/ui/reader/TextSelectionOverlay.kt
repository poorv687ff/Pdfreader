package com.example.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.SelectAll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.pdf.PageTextExtractor
import com.example.data.pdf.PdfPageEngine
import com.example.data.pdf.SelectableTextBlock
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Pencil-mode text selector & copy overlay for single pages or open-book spreads.
 *
 * - Extracts clickable text lines (with bounding boxes) once per page via [PageTextExtractor].
 * - Single-tap any line to select it immediately; tap another line anywhere on the page to expand
 *   the selection range between them; OR drag across lines to sweep-select seamlessly!
 * - Floating toolbar offers Copy, Select All, Clear, and Close actions.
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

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
    var errorMsg by remember(fileName, leftPage, rightPage, isSpread) { mutableStateOf<String?>(null) }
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

    val selectedText = remember(blocks, selectedRange) {
        if (selectedRange == null) ""
        else blocks.filter { it.globalIndex in selectedRange }.joinToString("\n") { it.text }
    }

    fun copySelected() {
        if (selectedText.isEmpty()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Selected PDF Text", selectedText))
        copiedBanner = true
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.08f))
    ) {
        val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val blockRects: List<Pair<PositionedBlock, Rect>> = remember(
            blocks, leftBitmap, rightBitmap, isSpread, canvasW, canvasH
        ) {
            if (!isSpread) {
                val pageRect = computePageFitRect(leftBitmap ?: rightBitmap, canvasW, canvasH)
                blocks.map { b ->
                    b to Rect(
                        left = pageRect.left + b.leftNorm * pageRect.width,
                        top = pageRect.top + b.topNorm * pageRect.height,
                        right = pageRect.left + b.rightNorm * pageRect.width,
                        bottom = pageRect.top + b.bottomNorm * pageRect.height
                    )
                }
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
                val leftRect = Rect(bookLeft, bookTop, spineX, bookTop + fittedH)
                val rightRect = Rect(spineX, bookTop, spineX + fittedW, bookTop + fittedH)
                blocks.map { b ->
                    val target = if (b.side == 0) leftRect else rightRect
                    b to Rect(
                        left = target.left + b.leftNorm * target.width,
                        top = target.top + b.topNorm * target.height,
                        right = target.left + b.rightNorm * target.width,
                        bottom = target.top + b.bottomNorm * target.height
                    )
                }
            }
        }

        fun findNearestBlock(pt: Offset): Int? {
            if (blockRects.isEmpty()) return null
            // First check exact hit with forgiving padding
            val direct = blockRects.firstOrNull { (_, r) ->
                pt.x in (r.left - 14f)..(r.right + 14f) &&
                    pt.y in (r.top - 10f)..(r.bottom + 10f)
            }
            if (direct != null) return direct.first.globalIndex

            // Fallback to closest line center (for easy single-tap & smooth drag selection!)
            return blockRects.minByOrNull { (_, r) ->
                val dy = abs(pt.y - r.center.y)
                val dx = abs(pt.x - r.center.x)
                dy * 2.2f + dx * 0.45f
            }?.first?.globalIndex
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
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
                                // Second single tap expands selection smoothly from first to second line!
                                rangeEnd = hit
                            } else {
                                // Start fresh at the newly tapped line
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

        // Top compact status & action pill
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
                            text = if (selectedRange == null) {
                                "Tap any line • Tap 2nd line or drag"
                            } else {
                                "${selectedRange.count()} line(s) selected"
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

        // Bottom floating Copy / All / Clear bar when text blocks are ready
        if (!isLoading && blocks.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xF01E2430),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .border(1.dp, Color(0xFF60A5FA).copy(alpha = 0.4f), RoundedCornerShape(24.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (selectedText.isNotEmpty()) Color(0xFF2563EB) else Color.White.copy(alpha = 0.1f),
                        modifier = Modifier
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

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .clickable {
                                rangeStart = 0
                                rangeEnd = blocks.lastIndex
                            }
                            .testTag("text_select_all_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Select all text",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "All",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (selectedRange != null) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    rangeStart = null
                                    rangeEnd = null
                                }
                                .testTag("text_select_clear_button")
                        ) {
                            Text(
                                text = "Clear",
                                color = Color(0xFF93C5FD),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
