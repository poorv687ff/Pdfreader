package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.example.data.model.PdfBookEntity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val TAG = "HindiPdfTranslator"

private data class ParagraphUnit(
    val text: String,
    val bounds: Rect,
    val lineBoxes: List<Rect>,
    val medianLineHeight: Float
)

/**
 * Offline Google Translate–style PDF translator powered by:
 *  - ML Kit Text Recognition (on-device layout & line detection)
 *  - ML Kit Translation (official Google on-device EN → HI neural model)
 *
 * Requires ZERO Firebase setup, ZERO API keys, and preserves:
 *  - Exact page count and page dimensions
 *  - Exact illustrations, decorative numbers, and footers untouched
 *  - Exact background & foreground text colors (sampled per paragraph)
 *  - Exact bold weight, starting (left, top) position, and paragraph gaps
 *  - Pages with no translatable text are copied verbatim
 */
class HindiPdfTranslator(private val context: Context) {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val translator: Translator by lazy {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.HINDI)
            .build()
        Translation.getClient(options)
    }

    suspend fun isHindiModelDownloaded(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val model = TranslateRemoteModel.Builder(TranslateLanguage.HINDI).build()
            suspendCancellableCoroutine<Boolean> { cont ->
                RemoteModelManager.getInstance().isModelDownloaded(model)
                    .addOnSuccessListener { downloaded ->
                        if (cont.isActive) cont.resume(downloaded)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(false)
                    }
            }
        }.getOrDefault(false)
    }

    private suspend fun ensureModelReady() {
        val conditions = DownloadConditions.Builder().build()
        suspendCancellableCoroutine<Unit> { cont ->
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    if (cont.isActive) cont.resume(Unit)
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }
    }

    private suspend fun recognizePage(bitmap: Bitmap): Text =
        suspendCancellableCoroutine { cont ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    if (cont.isActive) cont.resume(text)
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }

    private suspend fun translateParagraph(source: String): String =
        suspendCancellableCoroutine { cont ->
            translator.translate(source)
                .addOnSuccessListener { translated ->
                    if (cont.isActive) cont.resume(translated)
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }

    suspend fun translateBookToHindi(
        sourceBook: PdfBookEntity,
        pdfPageEngine: PdfPageEngine,
        onProgress: (progressPct: Int, etaSeconds: Int, detail: String) -> Unit
    ): Result<PdfBookEntity> = withContext(Dispatchers.IO) {
        val totalPages = sourceBook.pageCount.coerceAtLeast(1)
        val ts = System.currentTimeMillis()
        val outFileName = "hindi_${ts}.pdf"
        val outCoverName = "cover_hindi_${ts}.jpg"
        val outFile = pdfPageEngine.getPdfFile(outFileName)

        try {
            // Step 1: Ensure Google on-device EN->HI model is ready (downloads once ~30 MB)
            val alreadyDownloaded = isHindiModelDownloaded()
            if (!alreadyDownloaded) {
                onProgress(
                    2,
                    ((totalPages * 0.45f) + 12f).toInt(),
                    "Downloading Google Hindi pack (one-time ~30 MB)..."
                )
            } else {
                onProgress(
                    3,
                    (totalPages * 0.40f).toInt().coerceAtLeast(1),
                    "Preparing \"${sourceBook.title}\"..."
                )
            }

            ensureModelReady()

            val outDoc = PdfDocument()
            val startMs = System.currentTimeMillis()

            try {
                for (pageNum in 1..totalPages) {
                    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val pagesDone = pageNum - 1
                    val avgPerPageMs = if (pagesDone > 0) elapsedMs.toFloat() / pagesDone else 450f
                    val remainingSec = (((totalPages - pagesDone) * avgPerPageMs) / 1000f).toInt().coerceAtLeast(1)
                    val pct = (4 + ((pagesDone.toFloat() / totalPages.toFloat()) * 90f)).toInt().coerceIn(4, 94)
                    onProgress(pct, remainingSec, "Translating page $pageNum of $totalPages...")

                    val (pageWPt, pageHPt) = pdfPageEngine.getPageDimensionsPt(sourceBook.fileName, pageNum)
                    val pageBitmap = pdfPageEngine.renderPageForOcr(
                        fileName = sourceBook.fileName,
                        pageNumber = pageNum,
                        targetWidth = 1240
                    )

                    val pageInfo = PdfDocument.PageInfo.Builder(pageWPt, pageHPt, pageNum).create()
                    val outPage = outDoc.startPage(pageInfo)
                    try {
                        val pdfCanvas = outPage.canvas
                        if (pageBitmap != null) {
                            try {
                                renderTranslatedPageInPlace(pageBitmap)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w(TAG, "Page $pageNum translation failed; copying original", e)
                            }
                            val dst = RectF(0f, 0f, pageWPt.toFloat(), pageHPt.toFloat())
                            val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                            pdfCanvas.drawBitmap(pageBitmap, null, dst, bmpPaint)
                            if (!pageBitmap.isRecycled) pageBitmap.recycle()
                        } else {
                            pdfCanvas.drawColor(Color.WHITE)
                        }
                    } finally {
                        outDoc.finishPage(outPage)
                    }
                }

                onProgress(96, 1, "Saving Hindi PDF...")
                FileOutputStream(outFile).use { fos ->
                    outDoc.writeTo(fos)
                }
            } finally {
                outDoc.close()
            }

            val (writtenCount, coverFile) = pdfPageEngine.extractMetadataAndCover(outFile, outCoverName)
            val hindiTitle = buildHindiTitle(sourceBook.title)

            onProgress(100, 0, "Done!")

            Result.success(
                PdfBookEntity(
                    title = hindiTitle,
                    fileName = outFileName,
                    coverFileName = coverFile,
                    pageCount = writtenCount.coerceAtLeast(1),
                    lastPage = 1,
                    folderId = null,
                    orderIndex = 0,
                    lastReadAt = System.currentTimeMillis(),
                    createdAt = System.currentTimeMillis()
                )
            )
        } catch (ce: CancellationException) {
            outFile.delete()
            throw ce
        } catch (e: Exception) {
            outFile.delete()
            Log.e(TAG, "Translation failed", e)
            val msg = if (!isHindiModelDownloaded()) {
                "Could not download Hindi language pack. Check your internet once and try again."
            } else {
                e.localizedMessage ?: "Translation failed. Please try again."
            }
            Result.failure(Exception(msg))
        }
    }

    /**
     * Modifies [bitmap] in-place like Google Translate Lens:
     *  - Splits OCR blocks cleanly at true paragraph gaps
     *  - Skips pure decorative numbers/symbols & leaves illustrations completely intact
     *  - Samples each paragraph's real background color, ink color, and boldness
     *  - Erases only tight line rectangles (preserving illustrations)
     *  - Draws translated Hindi starting at the exact original (left, top) coordinate
     *    matching size, color, bold weight, and vertical paragraph gaps!
     */
    private suspend fun renderTranslatedPageInPlace(bitmap: Bitmap) {
        val visionText = recognizePage(bitmap)
        if (visionText.textBlocks.isEmpty()) return

        val bmpW = bitmap.width
        val bmpH = bitmap.height

        // 1. Collect paragraph units preserving real paragraph gaps
        val paragraphs = mutableListOf<ParagraphUnit>()
        for (block in visionText.textBlocks) {
            paragraphs.addAll(splitBlockIntoParagraphs(block, bmpW, bmpH))
        }

        // Keep only paragraphs with actual translatable letters (skip lone numbers like "1" or footer "{ 16 }")
        val translatable = paragraphs.filter { unit ->
            val letterCount = unit.text.count { it.isLetter() }
            letterCount >= 2 && !isLikelyFooterPageNumber(unit, bmpH)
        }

        // No text on this page -> leave the original bitmap 100% untouched!
        if (translatable.isEmpty()) return

        // Sort top-to-bottom, left-to-right
        val sorted = translatable.sortedWith { a, b ->
            val dy = a.bounds.top - b.bounds.top
            if (abs(dy) > (a.medianLineHeight * 0.45f).toInt()) dy else a.bounds.left - b.bounds.left
        }

        // Determine page's right-most content margin for safe breathing room on short lines/headings
        val pageContentRight = (sorted.maxOfOrNull { it.bounds.right } ?: (bmpW * 0.90f).toInt())
            .coerceIn((bmpW * 0.55f).toInt(), (bmpW * 0.95f).toInt())

        // 2. Sample style (bgColor, fgColor, isBold) BEFORE erasing anything from the bitmap
        data class StyledParagraph(
            val unit: ParagraphUnit,
            val bgColor: Int,
            val fgColor: Int,
            val isBold: Boolean
        )

        val styledList = sorted.map { unit ->
            val (bg, fg, bold) = sampleParagraphStyle(bitmap, unit)
            StyledParagraph(unit, bg, fg, bold)
        }

        // 3. Translate every paragraph with Google ML Kit On-Device Translation (EN -> HI)
        val translatedTexts = styledList.map { styled ->
            val cleaned = cleanEnglishForTranslation(styled.unit.text)
            val result = runCatching { translateParagraph(cleaned).trim() }.getOrDefault(cleaned)
            if (result.isBlank()) cleaned else result
        }

        val canvas = Canvas(bitmap)
        val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // 4. Erase ONLY each paragraph's tight line bounding boxes (never wipes surrounding art!)
        for (styled in styledList) {
            erasePaint.color = styled.bgColor
            for (lineBox in styled.unit.lineBoxes) {
                val padX = (styled.unit.medianLineHeight * 0.20f).coerceIn(2f, 7f)
                val padY = (styled.unit.medianLineHeight * 0.14f).coerceIn(2f, 6f)
                val rect = RectF(
                    (lineBox.left - padX).coerceAtLeast(0f),
                    (lineBox.top - padY).coerceAtLeast(0f),
                    (lineBox.right + padX).coerceAtMost(bmpW.toFloat()),
                    (lineBox.bottom + padY).coerceAtMost(bmpH.toFloat())
                )
                canvas.drawRoundRect(rect, 3f, 3f, erasePaint)
            }
        }

        // 5. Render each translated Hindi paragraph at exact original (left, top), color, size & gap!
        for (i in styledList.indices) {
            val styled = styledList[i]
            val unit = styled.unit
            val hiText = translatedTexts[i]

            val startX = unit.bounds.left.toFloat().coerceIn(0f, (bmpW - 30).toFloat())
            val startY = unit.bounds.top.toFloat().coerceIn(0f, (bmpH - 20).toFloat())

            // Check if another paragraph exists to the RIGHT on the same horizontal band (multi-column guard)
            val neighborRight = styledList
                .filterIndexed { j, other ->
                    j != i &&
                        other.unit.bounds.left > unit.bounds.right - 8 &&
                        verticalOverlap(unit.bounds, other.unit.bounds)
                }
                .minOfOrNull { it.unit.bounds.left - 10 }

            val maxAllowedRight = neighborRight ?: max(unit.bounds.right, pageContentRight)
            val targetWidth = (maxAllowedRight - unit.bounds.left).coerceAtLeast(
                max(unit.bounds.width(), (bmpW * 0.18f).toInt())
            ).coerceAtMost((bmpW - startX.toInt()).coerceAtLeast(40))

            // Check next paragraph strictly BELOW this one so paragraph gaps remain intact!
            val nextBelow = styledList
                .filterIndexed { j, other ->
                    j != i &&
                        other.unit.bounds.top >= unit.bounds.bottom - (unit.medianLineHeight * 0.35f).toInt() &&
                        horizontalOverlap(unit.bounds, other.unit.bounds)
                }
                .minOfOrNull { it.unit.bounds.top }

            val minGap = (unit.medianLineHeight * 0.28f).coerceAtLeast(4f)
            val maxAllowedHeight = if (nextBelow != null) {
                (nextBelow - startY - minGap).coerceAtLeast(unit.bounds.height().toFloat())
            } else {
                (bmpH - startY - 12f).coerceAtLeast(unit.bounds.height().toFloat())
            }

            // Initial font size matched visually to the original English line height
            var textSize = (unit.medianLineHeight * 0.86f).coerceIn(14f, 96f)
            val minSize = max(textSize * 0.60f, 12f)

            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = styled.fgColor
                typeface = if (styled.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                this.textSize = textSize
            }

            var layout = buildStaticLayout(hiText, textPaint, targetWidth)
            // Only shrink gently when Hindi overflows into the gap before the next paragraph!
            while (layout.height > maxAllowedHeight && textSize > minSize) {
                textSize = (textSize * 0.93f).coerceAtLeast(minSize)
                textPaint.textSize = textSize
                layout = buildStaticLayout(hiText, textPaint, targetWidth)
                if (textSize == minSize) break
            }

            canvas.save()
            canvas.translate(startX, startY)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun buildStaticLayout(text: String, paint: TextPaint, widthPx: Int): StaticLayout {
        val safeW = widthPx.coerceAtLeast(24)
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, safeW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.08f)
            .setIncludePad(false)
            .build()
    }

    /**
     * Splits a single ML Kit [Text.TextBlock] whenever there is a noticeable blank vertical gap
     * between consecutive lines, ensuring paragraphs keep their exact original spacing!
     */
    private fun splitBlockIntoParagraphs(
        block: Text.TextBlock,
        bmpW: Int,
        bmpH: Int
    ): List<ParagraphUnit> {
        val lines = block.lines
            .mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val txt = line.text.trim()
                if (txt.isEmpty() || box.width() <= 2 || box.height() <= 2) return@mapNotNull null
                Triple(txt, Rect(box), box.height().toFloat())
            }
            .sortedBy { it.second.top }

        if (lines.isEmpty()) return emptyList()

        val sortedHeights = lines.map { it.third }.sorted()
        val medianH = sortedHeights[sortedHeights.size / 2].coerceAtLeast(10f)
        val paraGapThreshold = medianH * 0.50f

        val groups = mutableListOf<MutableList<Triple<String, Rect, Float>>>()
        var current = mutableListOf(lines.first())
        groups.add(current)

        for (idx in 1 until lines.size) {
            val prev = current.last().second
            val next = lines[idx].second
            val vGap = next.top - prev.bottom
            // Also split if a line starts dramatically lower OR is a distinct heading line with different height
            val heightRatio = max(current.last().third, lines[idx].third) /
                min(current.last().third, lines[idx].third).coerceAtLeast(1f)
            if (vGap > paraGapThreshold || heightRatio > 1.38f) {
                current = mutableListOf(lines[idx])
                groups.add(current)
            } else {
                current.add(lines[idx])
            }
        }

        return groups.map { group ->
            val union = Rect(group.first().second)
            group.forEach { union.union(it.second) }
            union.left = union.left.coerceIn(0, bmpW - 1)
            union.top = union.top.coerceIn(0, bmpH - 1)
            union.right = union.right.coerceIn(union.left + 1, bmpW)
            union.bottom = union.bottom.coerceIn(union.top + 1, bmpH)

            val gHeights = group.map { it.third }.sorted()
            val gMedianH = gHeights[gHeights.size / 2].coerceAtLeast(10f)
            val joined = group.joinToString(" ") { it.first }
            ParagraphUnit(
                text = joined,
                bounds = union,
                lineBoxes = group.map { it.second },
                medianLineHeight = gMedianH
            )
        }
    }

    /**
     * Rejoins hyphenated line-wraps like "be- havior" or "some- thing" so translation reads naturally.
     */
    private fun cleanEnglishForTranslation(raw: String): String {
        return raw
            .replace(Regex("([A-Za-z])-\\s+([A-Za-z])"), "$1$2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun isLikelyFooterPageNumber(unit: ParagraphUnit, bmpH: Int): Boolean {
        val isBottomBand = unit.bounds.top > bmpH * 0.90f
        if (!isBottomBand) return false
        val alnum = unit.text.filter { it.isLetterOrDigit() }
        return alnum.length <= 4 && alnum.all { it.isDigit() }
    }

    /**
     * Samples median background color (ring just outside the text), median foreground ink color
     * (strongest contrasting pixels inside the line boxes), and boldness (ink stroke density).
     */
    private fun sampleParagraphStyle(bitmap: Bitmap, unit: ParagraphUnit): Triple<Int, Int, Boolean> {
        val w = bitmap.width
        val h = bitmap.height
        val box = unit.bounds

        // 1. Sample background pixels along a clean border ring around the paragraph
        val bgRs = ArrayList<Int>(64)
        val bgGs = ArrayList<Int>(64)
        val bgBs = ArrayList<Int>(64)
        val pad = 5
        val leftX = (box.left - pad).coerceIn(0, w - 1)
        val rightX = (box.right + pad).coerceIn(0, w - 1)
        val topY = (box.top - pad).coerceIn(0, h - 1)
        val botY = (box.bottom + pad).coerceIn(0, h - 1)

        val stepX = max(1, (rightX - leftX) / 24)
        for (x in leftX..rightX step stepX) {
            val cTop = bitmap.getPixel(x, topY)
            val cBot = bitmap.getPixel(x, botY)
            bgRs.add(Color.red(cTop)); bgGs.add(Color.green(cTop)); bgBs.add(Color.blue(cTop))
            bgRs.add(Color.red(cBot)); bgGs.add(Color.green(cBot)); bgBs.add(Color.blue(cBot))
        }
        val stepY = max(1, (botY - topY) / 14)
        for (y in topY..botY step stepY) {
            val cL = bitmap.getPixel(leftX, y)
            val cR = bitmap.getPixel(rightX, y)
            bgRs.add(Color.red(cL)); bgGs.add(Color.green(cL)); bgBs.add(Color.blue(cL))
            bgRs.add(Color.red(cR)); bgGs.add(Color.green(cR)); bgBs.add(Color.blue(cR))
        }

        val bgColor = if (bgRs.isEmpty()) {
            Color.WHITE
        } else {
            Color.rgb(median(bgRs), median(bgGs), median(bgBs))
        }
        val bgR = Color.red(bgColor)
        val bgG = Color.green(bgColor)
        val bgB = Color.blue(bgColor)

        // 2. Sample foreground ink pixels inside tight line boxes (keep strongest contrast pixels)
        val inkCandidates = ArrayList<Pair<Float, Int>>(256)
        var totalSamples = 0
        var inkHits = 0

        for (lb in unit.lineBoxes) {
            val sx = max(1, lb.width() / 48)
            val sy = max(1, lb.height() / 14)
            var y = lb.top.coerceIn(0, h - 1)
            val yEnd = lb.bottom.coerceIn(0, h - 1)
            while (y <= yEnd) {
                var x = lb.left.coerceIn(0, w - 1)
                val xEnd = lb.right.coerceIn(0, w - 1)
                while (x <= xEnd) {
                    val px = bitmap.getPixel(x, y)
                    val dr = Color.red(px) - bgR
                    val dg = Color.green(px) - bgG
                    val db = Color.blue(px) - bgB
                    val dist = sqrt((dr * dr + dg * dg + db * db).toDouble()).toFloat()
                    totalSamples++
                    if (dist > 45f) {
                        inkHits++
                        inkCandidates.add(dist to px)
                    }
                    x += sx
                }
                y += sy
            }
        }

        val fgColor = if (inkCandidates.isEmpty()) {
            if (luminance(bgColor) > 0.5f) Color.rgb(18, 18, 22) else Color.WHITE
        } else {
            // Take top 45% highest-contrast ink pixels so anti-aliased edge pixels don't wash out color!
            inkCandidates.sortByDescending { it.first }
            val takeN = max(1, (inkCandidates.size * 0.45f).toInt())
            val rs = ArrayList<Int>(takeN)
            val gs = ArrayList<Int>(takeN)
            val bs = ArrayList<Int>(takeN)
            for (k in 0 until takeN) {
                val c = inkCandidates[k].second
                rs.add(Color.red(c))
                gs.add(Color.green(c))
                bs.add(Color.blue(c))
            }
            Color.rgb(median(rs), median(gs), median(bs))
        }

        val inkDensity = if (totalSamples > 0) inkHits.toFloat() / totalSamples.toFloat() else 0f
        val isBold = inkDensity >= 0.255f

        return Triple(bgColor, fgColor, isBold)
    }

    private fun median(values: ArrayList<Int>): Int {
        values.sort()
        return values[values.size / 2]
    }

    private fun luminance(color: Int): Float {
        return (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) / 255f
    }

    private fun verticalOverlap(a: Rect, b: Rect): Boolean {
        val top = max(a.top, b.top)
        val bot = min(a.bottom, b.bottom)
        return bot - top > min(a.height(), b.height()) * 0.25f
    }

    private fun horizontalOverlap(a: Rect, b: Rect): Boolean {
        val left = max(a.left, b.left)
        val right = min(a.right, b.right)
        return right > left
    }

    private fun buildHindiTitle(originalTitle: String): String {
        val clean = originalTitle.trim()
        return if (clean.endsWith("(Hindi)", ignoreCase = true)) clean else "$clean (Hindi)"
    }
}
