package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val TAG = "PageTextExtractor"

data class SelectableTextBlock(
    val index: Int,
    val text: String,
    val topNorm: Float,     // 0f..1f
    val leftNorm: Float,    // 0f..1f
    val bottomNorm: Float,  // 0f..1f
    val rightNorm: Float    // 0f..1f
)

/**
 * 100% offline, on-device OCR text line extractor powered by ML Kit Text Recognition.
 * Requires no internet, no API key, and no Firebase setup — works identically in every APK build.
 *
 * Includes:
 *  - Higher OCR render resolution (1600px) so thin serif "I" and "l" strokes stay crisp.
 *  - Same-row horizontal fragment merging (catches isolated "I"/"l" emitted as separate boxes).
 *  - Conservative bitmap vertical-stem scan immediately left/right of each line to recover missed
 *    leading or trailing "I" and "l" characters.
 */
object PageTextExtractor {

    private val cache = ConcurrentHashMap<String, List<SelectableTextBlock>>()
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun cacheKey(fileName: String, pageNumber: Int): String = "${fileName}_${pageNumber}_v2"

    fun getCached(fileName: String, pageNumber: Int): List<SelectableTextBlock>? =
        cache[cacheKey(fileName, pageNumber)]

    private suspend fun recognizeOffline(image: InputImage): Text =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) {
                        continuation.resumeWithException(error)
                    }
                }
        }

    private data class RawLinePx(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    private data class StemCandidate(
        val blobLeft: Int,
        val blobRight: Int,
        val blobTop: Int,
        val blobBottom: Int,
        val gapToLinePx: Int,
        val isSerifed: Boolean
    )

    suspend fun extractLines(
        context: Context,
        fileName: String,
        pageNumber: Int,
        pdfPageEngine: PdfPageEngine
    ): Result<List<SelectableTextBlock>> = withContext(Dispatchers.IO) {
        val key = cacheKey(fileName, pageNumber)
        cache[key]?.let { return@withContext Result.success(it) }

        val bitmap = pdfPageEngine.renderPageForOcr(fileName, pageNumber, targetWidth = 1600)
            ?: return@withContext Result.failure(IllegalStateException("Could not render page $pageNumber."))

        try {
            val bmpW = bitmap.width
            val bmpH = bitmap.height
            val bmpWf = bmpW.toFloat().coerceAtLeast(1f)
            val bmpHf = bmpH.toFloat().coerceAtLeast(1f)
            val visionText = recognizeOffline(InputImage.fromBitmap(bitmap, 0))

            val rawPx = mutableListOf<RawLinePx>()
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    val txt = line.text.trim()
                    if (txt.isEmpty()) continue
                    val box = line.boundingBox ?: continue
                    val l = box.left.coerceIn(0, bmpW - 1)
                    val t = box.top.coerceIn(0, bmpH - 1)
                    val r = box.right.coerceIn(l + 1, bmpW)
                    val b = box.bottom.coerceIn(t + 1, bmpH)
                    rawPx.add(RawLinePx(txt, l, t, r, b))
                }
            }

            // 1) Merge isolated same-row horizontal fragments (e.g., standalone "I" or "l" block)
            val merged = mergeSameRowFragments(rawPx, bmpW)

            // 2) Recover missed narrow leading & trailing "I" / "l" stems on the rendered bitmap
            val recovered = merged.map { line ->
                recoverEdgeStems(bitmap, line)
            }

            // 3) Sort in natural reading order: top-to-bottom, grouping lines within 1.5% vertical tolerance
            val sorted = recovered.sortedWith { a, b ->
                val yDiff = (a.top - b.top) / bmpHf
                if (abs(yDiff) > 0.015f) {
                    yDiff.compareTo(0f)
                } else {
                    a.left.compareTo(b.left)
                }
            }

            val blocks = sorted.mapIndexed { idx, line ->
                val t = (line.top / bmpHf).coerceIn(0f, 0.99f)
                val l = (line.left / bmpWf).coerceIn(0f, 0.99f)
                val b = (line.bottom / bmpHf).coerceIn(t + 0.008f, 1f)
                val r = (line.right / bmpWf).coerceIn(l + 0.012f, 1f)
                SelectableTextBlock(
                    index = idx,
                    text = line.text,
                    topNorm = t,
                    leftNorm = l,
                    bottomNorm = b,
                    rightNorm = r
                )
            }

            cache[key] = blocks
            Result.success(blocks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Offline OCR failed", e)
            Result.failure(Exception(e.localizedMessage ?: "Could not detect text on this page."))
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun mergeSameRowFragments(lines: List<RawLinePx>, bmpW: Int): List<RawLinePx> {
        if (lines.size <= 1) return lines
        val ordered = lines.sortedWith { a, b ->
            val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
            val minH = min(a.height, b.height).coerceAtLeast(1)
            if (overlap > minH * 0.45f) {
                a.left.compareTo(b.left)
            } else {
                a.top.compareTo(b.top)
            }
        }

        val result = mutableListOf<RawLinePx>()
        for (next in ordered) {
            val prevIdx = result.indexOfLast { prev ->
                val overlap = min(prev.bottom, next.bottom) - max(prev.top, next.top)
                val minH = min(prev.height, next.height).coerceAtLeast(1)
                val maxH = max(prev.height, next.height).coerceAtLeast(1)
                val gap = next.left - prev.right
                val maxGap = max((bmpW * 0.030f).toInt(), (maxH * 1.15f).toInt())
                // Merge when vertically aligned and very close — especially when one fragment is tiny (like "I" or "l")
                val oneIsTiny = prev.text.length <= 2 || next.text.length <= 2
                overlap > minH * 0.50f &&
                    gap >= -(maxH * 0.4f).toInt() &&
                    gap <= if (oneIsTiny) maxGap else (maxH * 0.90f).toInt()
            }

            if (prevIdx >= 0) {
                val prev = result[prevIdx]
                val refH = max(prev.height, next.height).toFloat()
                val gap = next.left - prev.right
                val needsSpace = gap > refH * 0.16f &&
                    !prev.text.endsWith("-") &&
                    !next.text.startsWith(",") &&
                    !next.text.startsWith(".") &&
                    !next.text.startsWith("!") &&
                    !next.text.startsWith("?") &&
                    !next.text.startsWith(":") &&
                    !next.text.startsWith(";")
                val combinedText = if (needsSpace) "${prev.text} ${next.text}" else "${prev.text}${next.text}"
                result[prevIdx] = RawLinePx(
                    text = combinedText,
                    left = min(prev.left, next.left),
                    top = min(prev.top, next.top),
                    right = max(prev.right, next.right),
                    bottom = max(prev.bottom, next.bottom)
                )
            } else {
                result.add(next)
            }
        }
        return result
    }

    private fun recoverEdgeStems(bitmap: Bitmap, line: RawLinePx): RawLinePx {
        var text = line.text
        var left = line.left
        var top = line.top
        var right = line.right
        var bottom = line.bottom

        val lineH = line.height.coerceAtLeast(10)
        val bgColor = sampleLocalBackground(bitmap, line)
        val bgR = Color.red(bgColor)
        val bgG = Color.green(bgColor)
        val bgB = Color.blue(bgColor)

        fun isInk(x: Int, y: Int): Boolean {
            if (x < 0 || x >= bitmap.width || y < 0 || y >= bitmap.height) return false
            val px = bitmap.getPixel(x, y)
            val dr = Color.red(px) - bgR
            val dg = Color.green(px) - bgG
            val db = Color.blue(px) - bgB
            return sqrt((dr * dr + dg * dg + db * db).toDouble()) > 42.0
        }

        // Check leading edge for missed "I" or "l"
        val firstChar = text.firstOrNull()
        val canCheckLeft = firstChar != null &&
            firstChar !in setOf('I', 'l', '1', '|', '[', '(', '{', '"', '\'', '“', '‘', '«', '—', '–', '-')
        if (canCheckLeft) {
            val leftStem = detectEdgeStem(
                bmpW = bitmap.width,
                bmpH = bitmap.height,
                line = line,
                isLeft = true,
                lineH = lineH,
                isInk = ::isInk
            )
            if (leftStem != null) {
                val isWordSeparated = leftStem.gapToLinePx > (lineH * 0.21f)
                val prefix = when {
                    isWordSeparated -> "I "
                    leftStem.isSerifed -> "I"
                    firstChar.isLowerCase() -> "l"
                    else -> "I"
                }
                text = "$prefix$text"
                left = min(left, leftStem.blobLeft)
                top = min(top, leftStem.blobTop)
                bottom = max(bottom, leftStem.blobBottom)
            }
        }

        // Check trailing edge for missed "I" or "l"
        val lastChar = text.lastOrNull()
        val canCheckRight = lastChar != null &&
            lastChar !in setOf('I', 'l', '1', '|', ']', ')', '}', '"', '\'', '”', '’', '»', '!', '?', '.', ',', ':', ';', '—', '–', '-')
        if (canCheckRight) {
            val rightStem = detectEdgeStem(
                bmpW = bitmap.width,
                bmpH = bitmap.height,
                line = line,
                isLeft = false,
                lineH = lineH,
                isInk = ::isInk
            )
            if (rightStem != null) {
                val isWordSeparated = rightStem.gapToLinePx > (lineH * 0.21f)
                val suffix = when {
                    isWordSeparated -> " I"
                    rightStem.isSerifed -> "I"
                    lastChar.isUpperCase() -> "I"
                    else -> "l"
                }
                text = "$text$suffix"
                right = max(right, rightStem.blobRight)
                top = min(top, rightStem.blobTop)
                bottom = max(bottom, rightStem.blobBottom)
            }
        }

        return RawLinePx(text, left, top, right, bottom)
    }

    private fun detectEdgeStem(
        bmpW: Int,
        bmpH: Int,
        line: RawLinePx,
        isLeft: Boolean,
        lineH: Int,
        isInk: (Int, Int) -> Boolean
    ): StemCandidate? {
        val scanTop = (line.top - (lineH * 0.35f).toInt()).coerceAtLeast(0)
        val scanBot = (line.bottom + (lineH * 0.20f).toInt()).coerceAtMost(bmpH - 1)
        if (scanBot - scanTop < 6) return null

        // Locate the actual first/last ink column inside the detected line box so gap width is accurate
        val innerScanLimit = min(line.width, max(12, lineH))
        val anchorInkX: Int = if (isLeft) {
            var found = line.left
            for (x in line.left until (line.left + innerScanLimit).coerceAtMost(bmpW)) {
                var hits = 0
                for (y in scanTop..scanBot) {
                    if (isInk(x, y)) {
                        hits++
                        if (hits >= 2) break
                    }
                }
                if (hits >= 2) {
                    found = x
                    break
                }
            }
            found
        } else {
            var found = line.right - 1
            for (x in (line.right - 1) downTo (line.right - innerScanLimit).coerceAtLeast(0)) {
                var hits = 0
                for (y in scanTop..scanBot) {
                    if (isInk(x, y)) {
                        hits++
                        if (hits >= 2) break
                    }
                }
                if (hits >= 2) {
                    found = x
                    break
                }
            }
            found
        }

        val step = if (isLeft) -1 else 1
        val maxSearch = (lineH * 1.35f).toInt().coerceIn(12, 56)

        fun colInkCount(x: Int): Int {
            if (x < 0 || x >= bmpW) return 0
            var c = 0
            for (y in scanTop..scanBot) {
                if (isInk(x, y)) c++
            }
            return c
        }

        // Start just outside the detected box (also guard against starting inside the anchor glyph)
        var x = if (isLeft) line.left - 1 else line.right
        var searched = 0
        while (searched < maxSearch && x in 0 until bmpW && colInkCount(x) > 0) {
            x += step
            searched++
        }
        // Require at least 1 empty pixel separating the missed stem from the existing edge
        if (x !in 0 until bmpW) return null

        // Now skip whitespace until we hit the nearest glyph outside the line
        var hitX = -1
        while (searched < maxSearch && x in 0 until bmpW) {
            val count = colInkCount(x)
            if (count >= 2) {
                hitX = x
                break
            }
            x += step
            searched++
        }
        if (hitX == -1) return null

        // Expand across contiguous ink columns belonging to this candidate glyph
        val maxAllowedW = max(6, (lineH * 0.56f).toInt())
        var c1 = hitX
        var c2 = hitX
        var cur = hitX + step
        var widthSoFar = 1
        while (cur in 0 until bmpW && widthSoFar <= maxAllowedW + 2) {
            if (colInkCount(cur) >= 1) {
                c2 = cur
                widthSoFar++
                cur += step
            } else {
                break
            }
        }

        val blobLeft = min(c1, c2)
        val blobRight = max(c1, c2)
        val blobW = blobRight - blobLeft + 1
        if (blobW < 2 || blobW > maxAllowedW) return null

        // Ensure clean whitespace outside the stem so we don't clip the edge of a wide letter or border
        val outsideStart = if (isLeft) blobLeft - 1 else blobRight + 1
        var clearCols = 0
        for (i in 0 until 3) {
            val ox = outsideStart + step * i
            if (ox !in 0 until bmpW || colInkCount(ox) <= 1) {
                clearCols++
            }
        }
        if (clearCols < 2) return null

        // Measure vertical bounds & per-row ink widths inside the candidate blob
        var blobTop = -1
        var blobBottom = -1
        val rowWidths = ArrayList<Int>(lineH + 8)
        for (y in scanTop..scanBot) {
            var rowHits = 0
            for (bx in blobLeft..blobRight) {
                if (isInk(bx, y)) rowHits++
            }
            if (rowHits > 0) {
                if (blobTop == -1) blobTop = y
                blobBottom = y
            }
            rowWidths.add(rowHits)
        }
        if (blobTop == -1 || blobBottom == -1) return null

        val blobH = blobBottom - blobTop + 1
        if (blobH < lineH * 0.55f || blobH > lineH * 1.42f) return null

        val topIdx = blobTop - scanTop
        val botIdx = blobBottom - scanTop
        val midStart = topIdx + (blobH * 0.18f).toInt()
        val midEnd = botIdx - (blobH * 0.18f).toInt()
        if (midEnd <= midStart) return null

        // Check vertical continuity in the core shaft (rejects '!', '?', ':', ';')
        var midTotal = 0
        var midFilled = 0
        val waistWidths = ArrayList<Int>()
        for (i in midStart..midEnd) {
            midTotal++
            val w = rowWidths[i]
            if (w > 0) {
                midFilled++
                waistWidths.add(w)
            }
        }
        if (midTotal == 0 || midFilled.toFloat() / midTotal.toFloat() < 0.82f) return null
        if (waistWidths.isEmpty()) return null

        waistWidths.sort()
        val medianWaistW = waistWidths[waistWidths.size / 2]
        val maxWaistW = max(4, (lineH * 0.28f).toInt())
        if (medianWaistW > maxWaistW) return null

        // Check top & bottom rows for serif flares characteristic of capital "I"
        val topSliceEnd = min(botIdx, topIdx + max(1, (blobH * 0.14f).toInt()))
        val botSliceStart = max(topIdx, botIdx - max(1, (blobH * 0.14f).toInt()))
        val topMaxW = (topIdx..topSliceEnd).maxOfOrNull { rowWidths[it] } ?: medianWaistW
        val botMaxW = (botSliceStart..botIdx).maxOfOrNull { rowWidths[it] } ?: medianWaistW
        val isSerifed = topMaxW >= medianWaistW * 1.4f && botMaxW >= medianWaistW * 1.4f

        val gapPx = if (isLeft) {
            (anchorInkX - blobRight - 1).coerceAtLeast(0)
        } else {
            (blobLeft - anchorInkX - 1).coerceAtLeast(0)
        }

        // Ignore far-away margin artifacts or page rules
        if (gapPx > (lineH * 0.95f).toInt()) return null

        return StemCandidate(
            blobLeft = blobLeft,
            blobRight = blobRight,
            blobTop = blobTop,
            blobBottom = blobBottom,
            gapToLinePx = gapPx,
            isSerifed = isSerifed
        )
    }

    private fun sampleLocalBackground(bitmap: Bitmap, line: RawLinePx): Int {
        val w = bitmap.width
        val h = bitmap.height
        val pad = 4
        val topY = (line.top - pad).coerceIn(0, h - 1)
        val botY = (line.bottom + pad).coerceIn(0, h - 1)
        val leftX = (line.left - pad).coerceIn(0, w - 1)
        val rightX = (line.right + pad).coerceIn(0, w - 1)

        val rs = ArrayList<Int>(32)
        val gs = ArrayList<Int>(32)
        val bs = ArrayList<Int>(32)
        val stepX = max(1, (rightX - leftX) / 14)
        for (x in leftX..rightX step stepX) {
            val c1 = bitmap.getPixel(x, topY)
            val c2 = bitmap.getPixel(x, botY)
            rs.add(Color.red(c1)); gs.add(Color.green(c1)); bs.add(Color.blue(c1))
            rs.add(Color.red(c2)); gs.add(Color.green(c2)); bs.add(Color.blue(c2))
        }
        if (rs.isEmpty()) return Color.WHITE
        rs.sort(); gs.sort(); bs.sort()
        return Color.rgb(rs[rs.size / 2], gs[gs.size / 2], bs[bs.size / 2])
    }
}
