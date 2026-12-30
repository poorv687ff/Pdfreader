package com.example.data.pdf

import android.content.Context
import android.util.Log
import com.example.isFirebaseConfigured
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "PageTextExtractor"
private const val OCR_PRIMARY_TIMEOUT_MS = 25_000L
private const val OCR_FALLBACK_TIMEOUT_MS = 35_000L

private val OCR_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val OCR_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val OCR_TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand",
    "resource exhausted", "resource_exhausted",
    "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class SelectableTextBlock(
    val index: Int,
    val text: String,
    val topNorm: Float,     // 0f..1f
    val leftNorm: Float,    // 0f..1f
    val bottomNorm: Float,  // 0f..1f
    val rightNorm: Float    // 0f..1f
)

/**
 * Extracts selectable line/phrase blocks with normalized bounding boxes for any PDF page
 * (works on English, Hindi, Japanese, and scanned PDFs) and caches results in memory.
 */
object PageTextExtractor {

    private val cache = ConcurrentHashMap<String, List<SelectableTextBlock>>()

    private val schema = Schema.obj(
        properties = mapOf(
            "lines" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "text" to Schema.string(description = "Exact text of this line in the original language"),
                        "top" to Schema.integer(description = "Top edge 0..1000"),
                        "left" to Schema.integer(description = "Left edge 0..1000"),
                        "bottom" to Schema.integer(description = "Bottom edge 0..1000"),
                        "right" to Schema.integer(description = "Right edge 0..1000")
                    )
                ),
                description = "All readable text lines ordered top-to-bottom, left-to-right"
            )
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    fun getCached(fileName: String, pageNumber: Int): List<SelectableTextBlock>? =
        cache["${fileName}_$pageNumber"]

    private fun isTransient(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || OCR_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return OCR_TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                OCR_TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(OCR_PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary OCR timed out; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransient(e)) throw e
            Log.w(TAG, "Primary OCR transient error; falling back", e)
        }
        return withTimeout(OCR_FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun extractLines(
        context: Context,
        fileName: String,
        pageNumber: Int,
        pdfPageEngine: PdfPageEngine
    ): Result<List<SelectableTextBlock>> = withContext(Dispatchers.IO) {
        val key = "${fileName}_$pageNumber"
        cache[key]?.let { return@withContext Result.success(it) }

        if (!isFirebaseConfigured(context)) {
            return@withContext Result.failure(
                IllegalStateException("Text selection needs Firebase AI Logic enabled in this build.")
            )
        }

        val bitmap = pdfPageEngine.renderPageForOcr(fileName, pageNumber, targetWidth = 1024)
            ?: return@withContext Result.failure(IllegalStateException("Could not render page $pageNumber."))

        try {
            val jsonStr = runWithFallback { model ->
                val prompt = content {
                    image(bitmap)
                    text(
                        "Detect every readable text line on this page accurately in its original language. " +
                            "Return tight bounding boxes (0..1000) in reading order (top to bottom, left to right)."
                    )
                }
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonStr.isBlank()) {
                return@withContext Result.success(emptyList())
            }

            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("lines") ?: return@withContext Result.success(emptyList())
            val blocks = mutableListOf<SelectableTextBlock>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val txt = obj.optString("text", "").trim()
                if (txt.isEmpty()) continue
                val t = (obj.optInt("top", 0) / 1000f).coerceIn(0f, 0.98f)
                val l = (obj.optInt("left", 0) / 1000f).coerceIn(0f, 0.98f)
                val b = (obj.optInt("bottom", ((t * 1000f) + 32f).toInt()) / 1000f).coerceIn(t + 0.012f, 1f)
                val r = (obj.optInt("right", 1000) / 1000f).coerceIn(l + 0.02f, 1f)
                blocks.add(
                    SelectableTextBlock(
                        index = blocks.size,
                        text = txt,
                        topNorm = t,
                        leftNorm = l,
                        bottomNorm = b,
                        rightNorm = r
                    )
                )
            }
            cache[key] = blocks
            Result.success(blocks)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OCR timed out", e)
            Result.failure(Exception("Text detection timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OCR failed", e)
            Result.failure(Exception(e.localizedMessage ?: "Could not extract text from this page."))
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
