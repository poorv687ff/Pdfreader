package com.example.data.pdf

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.example.data.model.PdfBookEntity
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
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs

private const val TAG = "PdfTranslation"
private const val PRIMARY_TIMEOUT_MS = 28_000L
private const val FALLBACK_TIMEOUT_MS = 38_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val TRANSLATION_LAYOUT_SYSTEM_PROMPT =
    "You are an expert literary translator and document layout analyzer. " +
        "Read ALL visible text blocks on the provided PDF page image (English, Japanese, or any language) " +
        "and return each distinct block (title, heading, paragraph, caption, footer, label) translated into " +
        "simple, natural, conversational everyday Hindi written in Devanagari script — easy spoken words, " +
        "no stiff textbook Hindi. " +
        "Preserve the EXACT original position (top, left, bottom, right on a 0..1000 scale), " +
        "estimate the original fontSize in PDF points (roughly 10 for small notes, 12-16 for body text, " +
        "18-26 for subheadings, 28-44 for large titles), " +
        "set isBold=true whenever the original text is bold, heavy, or a title/heading, " +
        "and set align to LEFT, CENTER, or RIGHT matching the EXACT horizontal alignment on the original page. " +
        "CRITICAL: Do NOT push left-aligned or centered text to the RIGHT side. " +
        "Output ONLY the translated text from the page itself — NEVER add explanations, markdown, " +
        "\"(Hindi)\" suffixes, or mentions of AI/Gemini/Firebase. If the page has no text, return an empty blocks array."

private data class TranslatedLayoutBlock(
    val text: String,
    val topNorm: Float,
    val leftNorm: Float,
    val bottomNorm: Float,
    val rightNorm: Float,
    val fontSizePt: Float,
    val isBold: Boolean,
    val align: String // LEFT, CENTER, RIGHT
)

/**
 * Abstraction for translating a PDF's pages into simple, conversational Hindi
 * preserving exact layout, size, alignment, and bold weight without adding extra labels.
 */
interface TranslationRepository {
    val isLiveAiEnabled: Boolean
    val statusNotice: String

    suspend fun translateBookToHindi(
        sourceBook: PdfBookEntity,
        pdfPageEngine: PdfPageEngine,
        onProgress: (percent: Int, etaSeconds: Int, detail: String) -> Unit
    ): Result<PdfBookEntity>
}

/**
 * Live Gemini layout-preserving PDF-to-Hindi translator powered by Firebase AI Logic
 * (`gemini-4-hydrogen` LOW with automatic failover to `gemini-3.5-flash-lite` MINIMAL).
 */
class FirebaseTranslationRepository(
    private val context: Context
) : TranslationRepository {

    override val isLiveAiEnabled: Boolean
        get() = isFirebaseConfigured(context)

    override val statusNotice: String
        get() = if (isLiveAiEnabled) {
            "Powered by live AI translation preserving original positions, sizes, alignment, and bold text."
        } else {
            "Firebase config (google-services.json) is not present in this build. Add your Firebase config to enable live Hindi translation."
        }

    private val layoutSchema = Schema.obj(
        properties = mapOf(
            "blocks" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "text" to Schema.string(description = "Translated conversational Hindi text in Devanagari (no markdown, no extra labels)"),
                        "top" to Schema.integer(description = "Top edge 0..1000"),
                        "left" to Schema.integer(description = "Left edge 0..1000"),
                        "bottom" to Schema.integer(description = "Bottom edge 0..1000"),
                        "right" to Schema.integer(description = "Right edge 0..1000"),
                        "fontSize" to Schema.double(description = "Estimated original font size in PDF points (9..48)"),
                        "isBold" to Schema.boolean(description = "True if original text is bold or a bold heading/title"),
                        "align" to Schema.enumeration(
                            values = listOf("LEFT", "CENTER", "RIGHT"),
                            description = "Exact horizontal alignment of this text block on the original page"
                        )
                    )
                ),
                description = "All translated text blocks on the page preserving exact layout"
            )
        )
    )

    private val sharedSystemInstruction by lazy {
        content { text(TRANSLATION_LAYOUT_SYSTEM_PROMPT) }
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = layoutSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = sharedSystemInstruction
        )

    private val primaryModel by lazy {
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    override suspend fun translateBookToHindi(
        sourceBook: PdfBookEntity,
        pdfPageEngine: PdfPageEngine,
        onProgress: (percent: Int, etaSeconds: Int, detail: String) -> Unit
    ): Result<PdfBookEntity> = withContext(Dispatchers.IO) {
        if (!isLiveAiEnabled) {
            return@withContext Result.failure(
                IllegalStateException("Firebase is not configured in this build (google-services.json missing).")
            )
        }

        val doc = PdfDocument()
        try {
            val totalPages = sourceBook.pageCount.coerceAtLeast(1)
            val uid = UUID.randomUUID().toString().replace("-", "").take(10)
            val outFileName = "hindi_${uid}.pdf"
            val coverFileName = "cover_hindi_${uid}.jpg"
            val outFile = pdfPageEngine.getPdfFile(outFileName)

            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6B7280")
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                textSize = 11f
                textAlign = Paint.Align.CENTER
            }

            val regularTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            val boldTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val startedAtMs = System.currentTimeMillis()

            for (p in 1..totalPages) {
                currentCoroutineContext().ensureActive()

                val pctBefore = (((p - 1).toFloat() / totalPages.toFloat()) * 90f).toInt().coerceIn(3, 92)
                val avgPerPageMs = if (p > 1) {
                    (System.currentTimeMillis() - startedAtMs) / (p - 1)
                } else {
                    5_000L
                }
                val etaSec = (((totalPages - (p - 1)) * avgPerPageMs) / 1000L).toInt().coerceAtLeast(1)
                onProgress(pctBefore, etaSec, "Translating page $p of $totalPages...")

                val (pageW, pageH) = pdfPageEngine.getPageDimensionsPt(sourceBook.fileName, p)
                val pageBitmap = pdfPageEngine.renderPageForOcr(sourceBook.fileName, p, targetWidth = 1024)
                    ?: throw IllegalStateException("Could not read page $p of \"${sourceBook.title}\".")

                val blocks = try {
                    val jsonStr = runWithFallback { model ->
                        val promptContent = content {
                            image(pageBitmap)
                            text(
                                "Translate every visible text block on this page into simple conversational Hindi, " +
                                    "keeping exact bounding boxes (0..1000), relative font sizes (PDF points for a ${pageW}x${pageH} page), " +
                                    "isBold styling, and exact LEFT/CENTER/RIGHT alignment."
                            )
                        }
                        val buffer = StringBuilder()
                        model.generateContentStream(promptContent).collect { chunk ->
                            buffer.append(chunk.text.orEmpty())
                        }
                        buffer.toString()
                    }
                    parseBlocks(jsonStr)
                } finally {
                    if (!pageBitmap.isRecycled) pageBitmap.recycle()
                }

                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, p).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val minSideMargin = (pageW * 0.04f).coerceAtLeast(16f)
                var hasBottomBlock = false

                blocks.sortedWith(compareBy({ it.topNorm }, { it.leftNorm })).forEach { block ->
                    if (block.bottomNorm > 0.91f) hasBottomBlock = true

                    val rawLeft = block.leftNorm * pageW
                    val rawRight = block.rightNorm * pageW
                    val rawTop = block.topNorm * pageH
                    val rawBottom = block.bottomNorm * pageH

                    // Guard centered headings so they stay truly centered instead of shoved to one side
                    val centerNorm = (block.leftNorm + block.rightNorm) / 2f
                    val (bxLeft, bxRight) = if (block.align == "CENTER" && abs(centerNorm - 0.5f) < 0.14f) {
                        val halfSpan = maxOf(
                            ((rawRight - rawLeft) / 2f) * 1.15f,
                            pageW * 0.34f
                        ).coerceAtMost((pageW - minSideMargin * 2f) / 2f)
                        (pageW / 2f - halfSpan) to (pageW / 2f + halfSpan)
                    } else if (block.align == "LEFT" && block.leftNorm < 0.65f) {
                        val safeL = rawLeft.coerceIn(minSideMargin, pageW - 90f)
                        val expandedW = maxOf(rawRight - rawLeft, pageW * 0.25f)
                        safeL to (safeL + expandedW).coerceAtMost(pageW - minSideMargin)
                    } else {
                        val safeL = rawLeft.coerceIn(minSideMargin, pageW - 70f)
                        val safeR = maxOf(rawRight, safeL + maxOf(64f, pageW * 0.12f))
                            .coerceAtMost(pageW - minSideMargin)
                        safeL to safeR
                    }

                    val boxW = (bxRight - bxLeft).toInt().coerceAtLeast(48)
                    val boxH = (rawBottom - rawTop).coerceAtLeast(block.fontSizePt * 1.25f)
                    val safeTop = rawTop.coerceIn(14f, (pageH - 28f).toFloat())

                    val alignment = when (block.align.uppercase()) {
                        "CENTER" -> Layout.Alignment.ALIGN_CENTER
                        "RIGHT" -> Layout.Alignment.ALIGN_OPPOSITE
                        else -> Layout.Alignment.ALIGN_NORMAL
                    }

                    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#181C24")
                        typeface = if (block.isBold) boldTypeface else regularTypeface
                        textSize = block.fontSizePt.coerceIn(9f, 52f)
                    }

                    // Auto-fit ONLY downward if translated Devanagari overflows its target box height
                    var chosenLayout = StaticLayout.Builder.obtain(
                        block.text, 0, block.text.length, paint, boxW
                    )
                        .setAlignment(alignment)
                        .setLineSpacing(2f, 1.18f)
                        .build()

                    val allowedH = (boxH * 1.24f).coerceAtLeast(paint.textSize * 1.35f)
                    val maxAllowedBottomY = (pageH - 18f) - safeTop
                    val effectiveMaxH = minOf(allowedH, maxAllowedBottomY.coerceAtLeast(24f))

                    var attempts = 0
                    while (chosenLayout.height > effectiveMaxH && paint.textSize > 8.5f && attempts < 16) {
                        paint.textSize = (paint.textSize * 0.90f).coerceAtLeast(8.5f)
                        chosenLayout = StaticLayout.Builder.obtain(
                            block.text, 0, block.text.length, paint, boxW
                        )
                            .setAlignment(alignment)
                            .setLineSpacing(1.5f, 1.15f)
                            .build()
                        attempts++
                    }

                    val drawY = if (block.align == "CENTER" && boxH > chosenLayout.height) {
                        safeTop + (boxH - chosenLayout.height) / 2f
                    } else {
                        safeTop
                    }.coerceIn(12f, (pageH - chosenLayout.height - 12f).coerceAtLeast(12f))

                    canvas.save()
                    canvas.translate(bxLeft, drawY)
                    chosenLayout.draw(canvas)
                    canvas.restore()
                }

                // Only add a tiny page number footer if the page has no translated footer text already
                if (!hasBottomBlock && blocks.isEmpty()) {
                    canvas.drawText("— $p —", pageW / 2f, pageH - 32f, footerPaint)
                }

                doc.finishPage(page)
            }

            onProgress(95, 1, "Saving Hindi PDF...")
            FileOutputStream(outFile).use { out -> doc.writeTo(out) }
            doc.close()

            onProgress(98, 0, "Generating cover preview...")
            val (actualPages, savedCover) = pdfPageEngine.extractMetadataAndCover(outFile, coverFileName)

            val libraryTitle = if (sourceBook.title.endsWith("(Hindi)", ignoreCase = true)) {
                sourceBook.title
            } else {
                "${sourceBook.title} (Hindi)"
            }

            onProgress(100, 0, "Done!")
            Result.success(
                PdfBookEntity(
                    title = libraryTitle,
                    fileName = outFileName,
                    coverFileName = savedCover,
                    pageCount = actualPages,
                    lastPage = 1,
                    folderId = null,
                    orderIndex = 0,
                    lastReadAt = 0L
                )
            )
        } catch (e: TimeoutCancellationException) {
            runCatching { doc.close() }
            Log.e(TAG, "Translation timed out after fallback attempt", e)
            Result.failure(Exception("Translation timed out. Please check your internet connection and try again."))
        } catch (e: CancellationException) {
            runCatching { doc.close() }
            throw e
        } catch (e: Exception) {
            runCatching { doc.close() }
            Log.e(TAG, "PDF translation failed", e)
            Result.failure(Exception(e.localizedMessage ?: "Translation failed. Please try again."))
        }
    }

    private fun parseBlocks(jsonStr: String): List<TranslatedLayoutBlock> {
        if (jsonStr.isBlank()) return emptyList()
        val root = JSONObject(jsonStr)
        val arr = root.optJSONArray("blocks") ?: return emptyList()
        val out = mutableListOf<TranslatedLayoutBlock>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val txt = obj.optString("text", "").trim()
            if (txt.isEmpty()) continue
            val top = (obj.optInt("top", 80) / 1000f).coerceIn(0.01f, 0.96f)
            val left = (obj.optInt("left", 60) / 1000f).coerceIn(0.01f, 0.92f)
            val bottom = (obj.optInt("bottom", ((top * 1000f) + 60f).toInt()) / 1000f).coerceIn(top + 0.02f, 0.99f)
            val right = (obj.optInt("right", 940) / 1000f).coerceIn(left + 0.05f, 0.99f)
            val fontSize = obj.optDouble("fontSize", 14.0).toFloat().coerceIn(9f, 52f)
            val isBold = obj.optBoolean("isBold", false)
            val align = obj.optString("align", "LEFT").uppercase().let {
                if (it == "CENTER" || it == "RIGHT") it else "LEFT"
            }
            out.add(
                TranslatedLayoutBlock(
                    text = txt,
                    topNorm = top,
                    leftNorm = left,
                    bottomNorm = bottom,
                    rightNorm = right,
                    fontSizePt = fontSize,
                    isBold = isBold,
                    align = align
                )
            )
        }
        return out
    }
}
