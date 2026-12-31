package com.example.data.pdf

import android.content.Context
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
 */
object PageTextExtractor {

    private val cache = ConcurrentHashMap<String, List<SelectableTextBlock>>()
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun getCached(fileName: String, pageNumber: Int): List<SelectableTextBlock>? =
        cache["${fileName}_$pageNumber"]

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

    suspend fun extractLines(
        context: Context,
        fileName: String,
        pageNumber: Int,
        pdfPageEngine: PdfPageEngine
    ): Result<List<SelectableTextBlock>> = withContext(Dispatchers.IO) {
        val key = "${fileName}_$pageNumber"
        cache[key]?.let { return@withContext Result.success(it) }

        val bitmap = pdfPageEngine.renderPageForOcr(fileName, pageNumber, targetWidth = 1280)
            ?: return@withContext Result.failure(IllegalStateException("Could not render page $pageNumber."))

        try {
            val bmpW = bitmap.width.toFloat().coerceAtLeast(1f)
            val bmpH = bitmap.height.toFloat().coerceAtLeast(1f)
            val visionText = recognizeOffline(InputImage.fromBitmap(bitmap, 0))

            data class RawLine(
                val text: String,
                val topNorm: Float,
                val leftNorm: Float,
                val bottomNorm: Float,
                val rightNorm: Float
            )

            val rawLines = mutableListOf<RawLine>()
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    val txt = line.text.trim()
                    if (txt.isEmpty()) continue
                    val box = line.boundingBox ?: continue
                    val t = (box.top / bmpH).coerceIn(0f, 0.99f)
                    val l = (box.left / bmpW).coerceIn(0f, 0.99f)
                    val b = (box.bottom / bmpH).coerceIn(t + 0.008f, 1f)
                    val r = (box.right / bmpW).coerceIn(l + 0.015f, 1f)
                    rawLines.add(RawLine(txt, t, l, b, r))
                }
            }

            // Sort in natural reading order: top-to-bottom, grouping lines within 1.5% vertical tolerance left-to-right.
            rawLines.sortWith { a, b ->
                val yDiff = a.topNorm - b.topNorm
                if (kotlin.math.abs(yDiff) > 0.015f) {
                    yDiff.compareTo(0f)
                } else {
                    a.leftNorm.compareTo(b.leftNorm)
                }
            }

            val blocks = rawLines.mapIndexed { idx, line ->
                SelectableTextBlock(
                    index = idx,
                    text = line.text,
                    topNorm = line.topNorm,
                    leftNorm = line.leftNorm,
                    bottomNorm = line.bottomNorm,
                    rightNorm = line.rightNorm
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
}
