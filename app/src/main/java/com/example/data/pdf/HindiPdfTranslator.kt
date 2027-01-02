package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

sealed interface TranslationCheckpointResult {
    data class Completed(val book: PdfBookEntity) : TranslationCheckpointResult
    data class Paused(val completedPages: Int) : TranslationCheckpointResult
    data class Failed(val errorMessage: String, val completedPages: Int) : TranslationCheckpointResult
}

data class WordMeaningGroup(
    val label: String,
    val meanings: List<String>
)

data class TranslationOutcome(
    val text: String,
    val usedCloudAi: Boolean,
    val fallbackReason: String? = null
)

fun cleanSingleWordInput(raw: String): String {
    return raw.trim().trim('"', '\'', '“', '”', '‘', '’', '.', ',', '!', '?', ';', ':', '(', ')', '[', ']', '{', '}', '।', '-', '—')
}

fun isSingleWordQuery(raw: String): Boolean {
    val w = cleanSingleWordInput(raw)
    if (w.length !in 2..28) return false
    if (w.any { it.isWhitespace() }) return false
    val letterCount = w.count { it.isLetter() }
    if (letterCount < 2) return false
    return w.all { it.isLetter() || it == '-' || it == '\'' || it in '\u0900'..'\u097F' }
}

/**
 * Offline Google Translate–style PDF translator powered by:
 *  - ML Kit Text Recognition (on-device layout & line detection)
 *  - ML Kit Translation (official Google on-device EN -> HI neural model)
 *  - [HindiGlossaryAndStyle] (protects story names/ranks/monsters & softens Hindi into everyday speech)
 *
 * Supports atomic per-page disk checkpoints so translation can continue cleanly even if the app
 * is swiped away, killed by Android, or the phone switches off mid-book.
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

    private fun isOnline(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        }.getOrDefault(false)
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

    /**
     * Reusable on-device EN -> HI snippet translator for in-place reader selection translation.
     * Uses the exact same ML Kit model, [HindiGlossaryAndStyle] name/rank/monster protection,
     * and conversational Hindi smoothing as full-PDF translation.
     */
    suspend fun translateTexts(sources: List<String>): Result<List<String>> = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext Result.success(emptyList())
        if (isOnline()) {
            val cloudResult = GeminiHindiTranslator.translateBatchEnToHi(sources)
            if (cloudResult.isSuccess) {
                return@withContext cloudResult.map { list ->
                    list.map { HindiGlossaryAndStyle.restoreProtectedNamesOnly(it) }
                }
            }
            val cloudErr = cloudResult.exceptionOrNull()
            Log.w(
                TAG,
                "Cloud AI batch unavailable (${GeminiHindiTranslator.summarizeFailureReason(cloudErr)}); falling back to offline ML Kit",
                cloudErr
            )
        }
        try {
            ensureModelReady()
            val results = sources.map { raw ->
                translateParagraphAccurately(raw)
            }
            Result.success(results)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Snippet translation failed", e)
            val msg = if (!isHindiModelDownloaded()) {
                "Connect to internet once to download Hindi pack (~30 MB)."
            } else {
                e.localizedMessage ?: "Translation failed. Please try again."
            }
            Result.failure(Exception(msg))
        }
    }

    private val hiToEnTranslator: Translator by lazy {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.HINDI)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
        Translation.getClient(options)
    }

    /**
     * Bidirectional offline EN <-> HI text translator for the reader's dedicated Translate page.
     * - Preserves single line breaks (`\n`) without inserting blank lines.
     * - Preserves blank-line gaps (`\n\n`) only for true paragraph breaks.
     * - For EN -> HI, preserves story names/ranks/monsters and uses natural everyday Hindi.
     */
    suspend fun translateBidirectional(
        source: String,
        englishToHindi: Boolean
    ): Result<String> = translateBidirectionalWithMeta(source, englishToHindi).map { it.text }

    suspend fun translateBidirectionalWithMeta(
        source: String,
        englishToHindi: Boolean
    ): Result<TranslationOutcome> = withContext(Dispatchers.IO) {
        val cleaned = source.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (cleaned.isEmpty()) return@withContext Result.success(TranslationOutcome("", usedCloudAi = false))

        val onlineNow = isOnline()
        var cloudFallbackReason: String? = null
        if (onlineNow) {
            val cloudResult = GeminiHindiTranslator.translate(cleaned, englishToHindi)
            val cloudText = cloudResult.getOrNull()
            if (!cloudText.isNullOrBlank()) {
                val safeText = if (englishToHindi) {
                    HindiGlossaryAndStyle.restoreProtectedNamesOnly(cloudText)
                } else cloudText
                return@withContext Result.success(
                    TranslationOutcome(safeText, usedCloudAi = true, fallbackReason = null)
                )
            }
            val cloudErr = cloudResult.exceptionOrNull()
            cloudFallbackReason = GeminiHindiTranslator.summarizeFailureReason(cloudErr)
            Log.w(TAG, "Cloud AI unavailable ($cloudFallbackReason); falling back to offline ML Kit", cloudErr)
        } else {
            cloudFallbackReason = "No internet detected"
        }

        try {
            val activeTranslator = if (englishToHindi) translator else hiToEnTranslator
            val conditions = DownloadConditions.Builder().build()
            suspendCancellableCoroutine<Unit> { cont ->
                activeTranslator.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(Unit) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }

            val rawParagraphs = cleaned.split(Regex("\\n\\s*\\n+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val paragraphs = mergeBrokenParagraphSplits(rawParagraphs)

            val outParas = paragraphs.map { para ->
                val rawLines = para.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                val logicalChunks = groupWrappedLinesIntoFullSentences(rawLines)
                if (englishToHindi) {
                    logicalChunks.map { chunk ->
                        translateParagraphAccurately(chunk)
                    }.joinToString("\n")
                } else {
                    logicalChunks.map { chunk ->
                        suspendCancellableCoroutine<String> { cont ->
                            activeTranslator.translate(chunk)
                                .addOnSuccessListener { t -> if (cont.isActive) cont.resume(t) }
                                .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
                        }.trim()
                    }.joinToString("\n")
                }
            }
            Result.success(
                TranslationOutcome(
                    text = outParas.joinToString("\n\n"),
                    usedCloudAi = false,
                    fallbackReason = cloudFallbackReason
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Bidirectional translation failed", e)
            val msg = if (!isHindiModelDownloaded()) {
                "Connect to internet once to download Hindi pack (~30 MB)."
            } else {
                e.localizedMessage ?: "Translation failed. Tap Retry to try again."
            }
            Result.failure(Exception(msg))
        }
    }

    /**
     * Looks up alternate meanings grouped by part of speech using Gemini Cloud AI when online,
     * falling back to offline ML Kit contextual probes when offline.
     */
    suspend fun lookupAlternateMeanings(
        rawWord: String,
        primaryTranslation: String,
        englishToHindi: Boolean
    ): List<WordMeaningGroup> = withContext(Dispatchers.IO) {
        val word = cleanSingleWordInput(rawWord)
        if (!isSingleWordQuery(word)) return@withContext emptyList()

        if (isOnline()) {
            val cloudMeanings = GeminiHindiTranslator.lookupAlternateMeanings(
                word = word,
                primaryTranslation = primaryTranslation,
                englishToHindi = englishToHindi
            )
            if (cloudMeanings.isSuccess) {
                return@withContext cloudMeanings.getOrDefault(emptyList())
            }
            val err = cloudMeanings.exceptionOrNull()
            if (err != null && GeminiHindiTranslator.isConfigurationOrAuthError(err)) {
                Log.e(TAG, "Cloud AI alternate meanings failed with auth/config error", err)
                return@withContext emptyList()
            }
        }

        val activeTranslator = if (englishToHindi) translator else hiToEnTranslator
        suspend fun rawTranslate(text: String): String = runCatching {
            suspendCancellableCoroutine<String> { cont ->
                activeTranslator.translate(text)
                    .addOnSuccessListener { t -> if (cont.isActive) cont.resume(t) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
        }.getOrDefault("")

        fun normalizeKey(s: String): String {
            return s.lowercase()
                .replace("़", "")
                .replace(Regex("[।.,!?;:'\"“”‘’()\\[\\]{}\\s]+"), "")
        }

        val seenKeys = mutableSetOf<String>()
        seenKeys.add(normalizeKey(word))
        primaryTranslation.split(Regex("[,;/\\n]+")).forEach { part ->
            val k = normalizeKey(part)
            if (k.isNotEmpty()) seenKeys.add(k)
        }
        seenKeys.add(normalizeKey(primaryTranslation))

        fun cleanCandidate(
            raw: String,
            kind: String,
            isEnToHi: Boolean
        ): String? {
            var s = raw.trim()
                .trim('"', '\'', '“', '”', '‘', '’', '.', ',', '!', '?', ';', ':', '।', '-', '—')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (s.isEmpty()) return null

            if (isEnToHi) {
                when (kind) {
                    "Verb" -> {
                        if (s.endsWith("ने के लिए")) s = s.removeSuffix("ने के लिए") + "ना"
                        s = s.removeSuffix(" के लिए")
                            .removeSuffix(" हेतु")
                            .removeSuffix(" को")
                            .removePrefix("कृपया ")
                            .removePrefix("मत ")
                            .trim()
                    }
                    "Noun" -> {
                        s = s.removePrefix("एक ")
                            .removePrefix("वह ")
                            .removePrefix("उस ")
                            .removePrefix("मेरा ")
                            .removePrefix("मेरी ")
                            .removePrefix("मेरे ")
                            .trim()
                    }
                    "Adjective" -> {
                        s = s.removePrefix("बहुत ")
                            .removePrefix("अत्यधिक ")
                            .removePrefix("काफी ")
                            .removePrefix("काफ़ी ")
                            .removePrefix("इतना ")
                            .removePrefix("इतनी ")
                            .removePrefix("इतने ")
                            .trim()
                    }
                    "Other" -> {
                        s = s.removeSuffix(" के लिए")
                            .removeSuffix(" हेतु")
                            .removeSuffix(" के अंदर")
                            .removeSuffix(" में")
                            .trim()
                    }
                }
                s = HindiGlossaryAndStyle.restoreAndNaturalize(s, emptyMap())
                    .trim('"', '\'', '.', ',', '!', '?', ';', ':', '।', '-', '—')
                    .trim()
                // Reject leaked untranslated English words or long phrases
                if (s.isEmpty() || s.any { it in 'a'..'z' || it in 'A'..'Z' }) return null
            } else {
                when (kind) {
                    "Verb" -> {
                        s = s.lowercase()
                            .removePrefix("to be ")
                            .removePrefix("to become ")
                            .removePrefix("to ")
                            .trim()
                    }
                    "Noun" -> {
                        s = s.lowercase()
                            .removePrefix("a ")
                            .removePrefix("an ")
                            .removePrefix("the ")
                            .removePrefix("my ")
                            .trim()
                    }
                    "Adjective" -> {
                        s = s.lowercase()
                            .removePrefix("very ")
                            .removePrefix("so ")
                            .removePrefix("too ")
                            .trim()
                    }
                    "Other" -> {
                        s = s.lowercase()
                            .removePrefix("this is a ")
                            .removePrefix("this is an ")
                            .removePrefix("this is ")
                            .removePrefix("it is a ")
                            .removePrefix("it is an ")
                            .removePrefix("it is ")
                            .removePrefix("that is a ")
                            .removePrefix("that is ")
                            .removePrefix("in the ")
                            .removePrefix("in a ")
                            .removePrefix("in ")
                            .trim()
                    }
                }
                if (s.isEmpty() || s.any { it in '\u0900'..'\u097F' }) return null
            }

            val wordCount = s.split(' ').count { it.isNotBlank() }
            if (wordCount == 0 || wordCount > 3) return null
            if (s.none { it.isLetter() }) return null
            val key = normalizeKey(s)
            if (key.isEmpty() || key in seenKeys) return null
            seenKeys.add(key)
            return s
        }

        val probes: List<Pair<String, List<String>>> = if (englishToHindi) {
            val lw = word.lowercase()
            val tw = lw.replaceFirstChar { it.uppercase() }
            listOf(
                "Verb" to listOf("to $lw", "don't $lw"),
                "Noun" to listOf("a $lw", "the $lw", "my $lw", "that $lw"),
                "Adjective" to listOf("very $lw", "so $lw"),
                "Other" to listOf(tw, "in $lw", "for $lw")
            )
        } else {
            listOf(
                "Verb" to listOf("$word करना", "$word होना"),
                "Noun" to listOf("एक $word", "मेरा $word"),
                "Adjective" to listOf("बहुत $word"),
                "Other" to listOf("यह $word है", "$word में")
            )
        }

        val groups = mutableListOf<WordMeaningGroup>()
        for ((label, templates) in probes) {
            val found = mutableListOf<String>()
            for (tpl in templates) {
                val out = rawTranslate(tpl)
                val cleaned = cleanCandidate(out, label, englishToHindi)
                if (cleaned != null) {
                    found.add(cleaned)
                }
            }
            if (found.isNotEmpty()) {
                groups.add(WordMeaningGroup(label = label, meanings = found))
            }
        }
        groups
    }

    /**
     * Samples background color, ink foreground color, and approximate boldness from [bitmap]
     * for a group of normalized line rectangles (0f..1f).
     */
    fun sampleStyleForNormLines(
        bitmap: Bitmap?,
        lineNormRects: List<RectF>
    ): Triple<Int, Int, Boolean> {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 4 || bitmap.height <= 4 || lineNormRects.isEmpty()) {
            return Triple(Color.rgb(245, 240, 230), Color.rgb(22, 22, 26), false)
        }
        val w = bitmap.width
        val h = bitmap.height
        val lineBoxes = lineNormRects.map { r ->
            val l = (r.left * w).toInt().coerceIn(0, w - 2)
            val t = (r.top * h).toInt().coerceIn(0, h - 2)
            val ri = (r.right * w).toInt().coerceIn(l + 1, w - 1)
            val b = (r.bottom * h).toInt().coerceIn(t + 1, h - 1)
            Rect(l, t, ri, b)
        }
        val union = Rect(lineBoxes.first())
        lineBoxes.forEach { union.union(it) }
        val heights = lineBoxes.map { it.height().toFloat() }.sorted()
        val medianH = heights[heights.size / 2].coerceAtLeast(8f)
        val unit = ParagraphUnit(text = "", bounds = union, lineBoxes = lineBoxes, medianLineHeight = medianH)
        return sampleParagraphStyle(bitmap, unit)
    }

    /**
     * Translates [sourceTitle]/[sourceFileName] with per-page checkpointing inside [jobDir].
     * Already-saved pages are skipped automatically on resume after app close or phone restart.
     */
    suspend fun translateBookWithCheckpoints(
        jobDir: File,
        sourceTitle: String,
        sourceFileName: String,
        totalPagesRaw: Int,
        pdfPageEngine: PdfPageEngine,
        shouldStop: () -> Boolean,
        onProgress: (completedPages: Int, progressPct: Int, etaSeconds: Int, detail: String) -> Unit
    ): TranslationCheckpointResult = withContext(Dispatchers.IO) {
        jobDir.mkdirs()
        val totalPages = totalPagesRaw.coerceAtLeast(1)
        val dimsFile = File(jobDir, "dims.json")
        val dimsJson = loadDimsJson(dimsFile)
        var completedPages = countCheckpointedPages(jobDir, totalPages, dimsJson)

        fun pageImageFile(pageNum: Int): File =
            File(jobDir, "page_${pageNum.toString().padStart(4, '0')}.jpg")

        try {
            if (!pdfPageEngine.getPdfFile(sourceFileName).exists()) {
                return@withContext TranslationCheckpointResult.Failed(
                    errorMessage = "Original PDF file was removed from My Books.",
                    completedPages = completedPages
                )
            }

            if (shouldStop()) {
                return@withContext TranslationCheckpointResult.Paused(completedPages)
            }

            val onlineNow = isOnline()
            val alreadyDownloaded = isHindiModelDownloaded()
            if (!onlineNow && !alreadyDownloaded) {
                val initPct = ((completedPages.toFloat() / totalPages.toFloat()) * 90f).toInt().coerceIn(2, 92)
                onProgress(
                    completedPages,
                    initPct,
                    (((totalPages - completedPages) * 0.45f) + 12f).toInt(),
                    "Downloading Hindi pack (one-time ~30 MB)..."
                )
            } else {
                val initPct = (4 + (completedPages.toFloat() / totalPages.toFloat()) * 90f).toInt().coerceIn(4, 94)
                val msg = if (completedPages > 0) {
                    "Resuming from page ${completedPages + 1} of $totalPages..."
                } else if (onlineNow) {
                    "Translating \"$sourceTitle\" with Cloud AI..."
                } else {
                    "Preparing \"$sourceTitle\"..."
                }
                onProgress(
                    completedPages,
                    initPct,
                    ((totalPages - completedPages) * 0.42f).toInt().coerceAtLeast(1),
                    msg
                )
            }

            if (!onlineNow) {
                ensureModelReady()
            }

            val sessionStartMs = System.currentTimeMillis()
            var sessionPagesDone = 0
            var cloudFallbackReasonForJob: String? = null

            for (pageNum in 1..totalPages) {
                if (shouldStop()) {
                    return@withContext TranslationCheckpointResult.Paused(completedPages)
                }

                val outImg = pageImageFile(pageNum)
                val key = pageNum.toString()
                if (outImg.exists() && outImg.length() > 100L && dimsJson.has(key)) {
                    // Already checkpointed safely before interruption — skip!
                    continue
                }

                val elapsedMs = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(1L)
                val avgPerPageMs = if (sessionPagesDone > 0) elapsedMs.toFloat() / sessionPagesDone else 480f
                val remainingPages = (totalPages - completedPages).coerceAtLeast(1)
                val etaSec = ((remainingPages * avgPerPageMs) / 1000f).toInt().coerceAtLeast(1)
                val pct = (4 + ((completedPages.toFloat() / totalPages.toFloat()) * 90f)).toInt().coerceIn(4, 94)
                val progressLabel = if (cloudFallbackReasonForJob != null) {
                    "Offline ($cloudFallbackReasonForJob) • page $pageNum of $totalPages..."
                } else {
                    "Translating page $pageNum of $totalPages..."
                }
                onProgress(completedPages, pct, etaSec, progressLabel)

                val (pageWPt, pageHPt) = pdfPageEngine.getPageDimensionsPt(sourceFileName, pageNum)
                val pageBitmap = pdfPageEngine.renderPageForOcr(
                    fileName = sourceFileName,
                    pageNumber = pageNum,
                    targetWidth = 1500
                )

                val bitmapToSave: Bitmap = if (pageBitmap != null) {
                    try {
                        renderTranslatedPageInPlace(
                            bitmap = pageBitmap,
                            tryCloudAi = onlineNow && cloudFallbackReasonForJob == null,
                            onCloudFallback = { reason ->
                                if (cloudFallbackReasonForJob == null) {
                                    cloudFallbackReasonForJob = reason
                                }
                            }
                        )
                    } catch (ce: CancellationException) {
                        if (!pageBitmap.isRecycled) pageBitmap.recycle()
                        throw ce
                    } catch (e: Exception) {
                        Log.w(TAG, "Page $pageNum translation failed; keeping original page", e)
                    }
                    pageBitmap
                } else {
                    Bitmap.createBitmap(800, 1130, Bitmap.Config.ARGB_8888).apply {
                        Canvas(this).drawColor(Color.WHITE)
                    }
                }

                // Atomic save: write temp -> rename so power-off never corrupts a saved page
                val tmpImg = File(jobDir, "${outImg.name}.tmp")
                try {
                    FileOutputStream(tmpImg).use { fos ->
                        bitmapToSave.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                        fos.fd.sync()
                    }
                    if (!tmpImg.renameTo(outImg)) {
                        tmpImg.copyTo(outImg, overwrite = true)
                        tmpImg.delete()
                    }
                } finally {
                    if (!bitmapToSave.isRecycled) bitmapToSave.recycle()
                }

                val arr = JSONArray().put(pageWPt).put(pageHPt)
                dimsJson.put(key, arr)
                saveDimsJsonAtomic(dimsFile, dimsJson)

                completedPages = max(completedPages + 1, countCheckpointedPages(jobDir, totalPages, dimsJson))
                sessionPagesDone++
            }

            if (shouldStop()) {
                return@withContext TranslationCheckpointResult.Paused(completedPages)
            }

            // All pages checkpointed! Stitch into the final Hindi PDF atomically.
            onProgress(totalPages, 96, 2, "Saving Hindi PDF...")
            val ts = System.currentTimeMillis()
            val outFileName = "hindi_${ts}.pdf"
            val outCoverName = "cover_hindi_${ts}.jpg"
            val outFile = pdfPageEngine.getPdfFile(outFileName)
            val tmpPdf = File(outFile.parentFile, "${outFile.name}.tmp")

            val outDoc = PdfDocument()
            try {
                for (pageNum in 1..totalPages) {
                    val imgFile = pageImageFile(pageNum)
                    val dimArr = dimsJson.optJSONArray(pageNum.toString())
                    val pageWPt = (dimArr?.optInt(0, 595) ?: 595).coerceAtLeast(100)
                    val pageHPt = (dimArr?.optInt(1, 842) ?: 842).coerceAtLeast(100)

                    val pageInfo = PdfDocument.PageInfo.Builder(pageWPt, pageHPt, pageNum).create()
                    val outPage = outDoc.startPage(pageInfo)
                    try {
                        val canvas = outPage.canvas
                        val bmp = if (imgFile.exists()) {
                            runCatching { BitmapFactory.decodeFile(imgFile.absolutePath) }.getOrNull()
                        } else null
                        if (bmp != null) {
                            val dst = RectF(0f, 0f, pageWPt.toFloat(), pageHPt.toFloat())
                            val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                            canvas.drawBitmap(bmp, null, dst, bmpPaint)
                            if (!bmp.isRecycled) bmp.recycle()
                        } else {
                            canvas.drawColor(Color.WHITE)
                        }
                    } finally {
                        outDoc.finishPage(outPage)
                    }
                }

                FileOutputStream(tmpPdf).use { fos ->
                    outDoc.writeTo(fos)
                    fos.fd.sync()
                }
            } finally {
                outDoc.close()
            }

            if (!tmpPdf.renameTo(outFile)) {
                tmpPdf.copyTo(outFile, overwrite = true)
                tmpPdf.delete()
            }

            val (writtenCount, coverFile) = pdfPageEngine.extractMetadataAndCover(outFile, outCoverName)
            val hindiTitle = buildHindiTitle(sourceTitle)

            // Clean up checkpoint cache once final PDF is safely stored
            runCatching { jobDir.deleteRecursively() }

            onProgress(totalPages, 100, 0, "Saved in My Books!")

            TranslationCheckpointResult.Completed(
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
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Checkpointed translation failed", e)
            val msg = if (!isHindiModelDownloaded()) {
                "Could not download Hindi language pack. Turn on internet once and tap Resume."
            } else {
                e.localizedMessage ?: "Translation paused. Tap Resume to continue."
            }
            TranslationCheckpointResult.Failed(msg, completedPages)
        }
    }

    private fun countCheckpointedPages(jobDir: File, totalPages: Int, dimsJson: JSONObject): Int {
        var count = 0
        for (p in 1..totalPages) {
            val f = File(jobDir, "page_${p.toString().padStart(4, '0')}.jpg")
            if (f.exists() && f.length() > 100L && dimsJson.has(p.toString())) {
                count++
            }
        }
        return count
    }

    private fun loadDimsJson(file: File): JSONObject {
        if (!file.exists()) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    }

    private fun saveDimsJsonAtomic(file: File, json: JSONObject) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    /**
     * Modifies [bitmap] in-place like Google Translate Lens:
     *  - Splits OCR blocks cleanly at true paragraph gaps
     *  - Skips pure decorative numbers/symbols & leaves illustrations intact
     *  - Samples real background color, ink color, and boldness per paragraph
     *  - Protects character names, ranks, and monsters via [HindiGlossaryAndStyle]
     *  - Converts stiff textbook Hindi into natural everyday conversational Hindi
     */
    private suspend fun renderTranslatedPageInPlace(
        bitmap: Bitmap,
        tryCloudAi: Boolean = true,
        onCloudFallback: (String) -> Unit = {}
    ) {
        val visionText = recognizePage(bitmap)
        if (visionText.textBlocks.isEmpty()) return

        val bmpW = bitmap.width
        val bmpH = bitmap.height

        val paragraphs = buildParagraphsFromAllLines(visionText, bmpW, bmpH)

        val translatable = paragraphs.filter { unit ->
            val letterCount = unit.text.count { it.isLetter() }
            letterCount >= 2 && !isLikelyFooterPageNumber(unit, bmpH)
        }

        if (translatable.isEmpty()) return

        val sorted = translatable.sortedWith { a, b ->
            val dy = a.bounds.top - b.bounds.top
            if (abs(dy) > (a.medianLineHeight * 0.45f).toInt()) dy else a.bounds.left - b.bounds.left
        }

        val pageContentRight = (sorted.maxOfOrNull { it.bounds.right } ?: (bmpW * 0.90f).toInt())
            .coerceIn((bmpW * 0.55f).toInt(), (bmpW * 0.95f).toInt())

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

        // Prefer coherent batch Cloud AI translation for the whole page when online;
        // fall back seamlessly to offline ML Kit (with protected names) when offline or
        // when App Check / auth rejects an ephemeral Release APK signing certificate.
        val sourceList = styledList.map { it.unit.text }
        val translatedTexts: List<String> = if (tryCloudAi && isOnline()) {
            val cloudBatch = GeminiHindiTranslator.translateBatchEnToHi(sourceList)
            if (cloudBatch.isSuccess) {
                cloudBatch.getOrThrow().map { HindiGlossaryAndStyle.restoreProtectedNamesOnly(it) }
            } else {
                val err = cloudBatch.exceptionOrNull()
                val reason = GeminiHindiTranslator.summarizeFailureReason(err)
                Log.w(TAG, "Cloud AI page batch failed ($reason); falling back to offline ML Kit", err)
                if (err != null && GeminiHindiTranslator.isConfigurationOrAuthError(err)) {
                    onCloudFallback(reason)
                }
                ensureModelReady()
                sourceList.map { translateParagraphAccurately(it) }
            }
        } else {
            ensureModelReady()
            sourceList.map { translateParagraphAccurately(it) }
        }

        val canvas = Canvas(bitmap)
        val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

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

        for (i in styledList.indices) {
            val styled = styledList[i]
            val unit = styled.unit
            val hiText = translatedTexts[i]

            val startX = unit.bounds.left.toFloat().coerceIn(0f, (bmpW - 30).toFloat())
            val startY = unit.bounds.top.toFloat().coerceIn(0f, (bmpH - 20).toFloat())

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

            var textSize = (unit.medianLineHeight * 0.86f).coerceIn(14f, 96f)
            val minSize = max(textSize * 0.60f, 12f)

            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = styled.fgColor
                typeface = if (styled.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                this.textSize = textSize
            }

            var layout = buildStaticLayout(hiText, textPaint, targetWidth)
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
     * Merges adjacent paragraph blocks ONLY when the previous block clearly ended mid-sentence
     * (no terminal punctuation, or trailing hanging pronoun/article/preposition) and the next
     * block continues with a lowercase letter — fixing stray PDF/OCR blank lines like "He\n\nsays".
     */
    private fun mergeBrokenParagraphSplits(raw: List<String>): List<String> {
        if (raw.size <= 1) return raw
        val merged = mutableListOf(raw.first())
        val danglingWordRx = Regex(
            "\\b(the|a|an|in|on|at|to|of|for|with|from|into|by|as|that|this|these|those|he|she|they|we|i|it|you|my|your|his|her|our|their|and|but|or|so|because|if|when|while|who|which|had|have|has|was|were|is|are|be|been|will|would|could|should|can|did|do|does|not|very|quite|too)\\s*$",
            RegexOption.IGNORE_CASE
        )
        for (i in 1 until raw.size) {
            val prev = merged.last()
            val next = raw[i]
            val prevTrim = prev.trimEnd()
            val nextFirst = next.firstOrNull() ?: '\u0000'
            val prevEndsHardStop = prevTrim.endsWith('.') || prevTrim.endsWith('!') ||
                prevTrim.endsWith('?') || prevTrim.endsWith('।') ||
                prevTrim.endsWith('”') || prevTrim.endsWith('"')
            val shouldJoin = nextFirst.isLowerCase() && (
                !prevEndsHardStop ||
                    danglingWordRx.containsMatchIn(prevTrim) ||
                    prevTrim.endsWith(',') ||
                    prevTrim.endsWith('-') ||
                    prevTrim.endsWith('—')
                )
            if (shouldJoin) {
                merged[merged.lastIndex] = if (prevTrim.endsWith("-")) {
                    prevTrim.dropLast(1) + next
                } else {
                    "$prevTrim $next"
                }
            } else {
                merged.add(next)
            }
        }
        return merged
    }

    /**
     * Rejoins wrapped lines inside a single paragraph into full sentences before ML Kit runs,
     * so words like "safe" stay inside "the money I put in that safe" instead of being isolated.
     * Short standalone word lists (e.g. "Apple\nMango") remain on separate lines with single "\n".
     */
    private fun groupWrappedLinesIntoFullSentences(lines: List<String>): List<String> {
        if (lines.size <= 1) return lines
        val looksLikeWordList = lines.all { line ->
            val words = line.split(Regex("\\s+")).count { it.isNotBlank() }
            words in 1..2 && line.none { it in setOf('.', '!', '?', ',', ';', ':', '"', '“', '”') }
        }
        if (looksLikeWordList) return lines

        val chunks = mutableListOf<String>()
        val buf = StringBuilder(lines.first())
        for (i in 1 until lines.size) {
            val prev = buf.toString().trimEnd()
            val next = lines[i]
            val prevEndsQuoteSentence = (prev.endsWith(".\"") || prev.endsWith("!\"") || prev.endsWith("?\"") ||
                prev.endsWith(".”") || prev.endsWith("!”") || prev.endsWith("?”"))
            val nextStartsQuote = next.startsWith("\"") || next.startsWith("“")
            // Keep separate dialogue lines separated by a single "\n", otherwise rejoin wrapped sentence lines!
            if (prevEndsQuoteSentence && nextStartsQuote) {
                chunks.add(prev)
                buf.clear()
                buf.append(next)
            } else if (prev.endsWith("-") && next.firstOrNull()?.isLetter() == true) {
                buf.deleteCharAt(buf.length - 1)
                buf.append(next)
            } else {
                buf.append(' ').append(next)
            }
        }
        if (buf.isNotEmpty()) chunks.add(buf.toString().trim())
        return chunks
    }

    /**
     * Translates a paragraph sentence-by-sentence through ML Kit EN->HI so the offline neural
     * model never flips negations on long clauses or drops middle/leading sentences.
     */
    private suspend fun translateParagraphAccurately(raw: String): String {
        val cleaned = cleanEnglishForTranslation(raw)
        if (cleaned.isBlank()) return ""
        val sentences = splitIntoSentences(cleaned)
        if (sentences.isEmpty()) return ""

        val translatedParts = sentences.map { sentence ->
            val s = sentence.trim()
            if (s.isEmpty() || s.none { it.isLetter() }) {
                s
            } else {
                val (masked, tokenMap) = HindiGlossaryAndStyle.maskProtectedTerms(s)
                val rawResult = runCatching { translateParagraph(masked).trim() }.getOrDefault("")
                if (rawResult.isBlank()) {
                    // Never drop a sentence or first line on transient error — preserve original!
                    s
                } else {
                    HindiGlossaryAndStyle.restoreAndNaturalize(rawResult, tokenMap)
                }
            }
        }
        return translatedParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Splits English text into clean sentence chunks while preserving closing quotes,
     * ellipsis ("..."), and common abbreviations ("Mr.", "Mrs.", "Dr.", "St.", "vs.", "etc.").
     */
    private fun splitIntoSentences(text: String): List<String> {
        if (text.length < 70) return listOf(text)
        val out = mutableListOf<String>()
        val abbrevs = setOf("mr.", "mrs.", "ms.", "dr.", "prof.", "st.", "jr.", "sr.", "vs.", "etc.", "no.", "fig.")
        val len = text.length
        var start = 0
        var i = 0
        while (i < len) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                // Skip ellipsis ("..." or "..") as a mid-sentence pause unless followed by quote + new sentence
                if (ch == '.' && i + 1 < len && text[i + 1] == '.') {
                    var endDots = i
                    while (endDots < len && text[endDots] == '.') endDots++
                    i = endDots
                    continue
                }
                // Check abbreviation before period
                if (ch == '.') {
                    val wordStart = text.lastIndexOf(' ', i - 1).let { if (it < 0) 0 else it + 1 }
                    val word = text.substring(wordStart, i + 1).lowercase()
                    if (word in abbrevs) {
                        i++
                        continue
                    }
                }
                // Include trailing closing quotes/brackets with the sentence
                var end = i + 1
                while (end < len && text[end] in setOf('"', '”', '\'', '’', ')', ']')) {
                    end++
                }
                if (end < len && text[end] == ' ') {
                    var nextNonSpace = end
                    while (nextNonSpace < len && text[nextNonSpace] == ' ') nextNonSpace++
                    val nextChar = if (nextNonSpace < len) text[nextNonSpace] else '\u0000'
                    // Split when followed by uppercase letter or opening quote
                    if (nextChar.isUpperCase() || nextChar in setOf('"', '“', '\'', '‘', '(')) {
                        val part = text.substring(start, end).trim()
                        if (part.isNotEmpty()) out.add(part)
                        start = nextNonSpace
                        i = nextNonSpace
                        continue
                    }
                }
                i = end
                continue
            }
            i++
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    /**
     * Flattens ALL ML Kit detected lines across the page, merges split same-row fragments,
     * and groups them into true paragraphs using adaptive vertical line-spacing so paragraphs
     * aren't arbitrarily broken into alternating bold/normal chunks or lost mid-sentence.
     */
    private fun buildParagraphsFromAllLines(
        visionText: Text,
        bmpW: Int,
        bmpH: Int
    ): List<ParagraphUnit> {
        data class LineRec(val text: String, val box: Rect, val h: Float)

        val rawLines = mutableListOf<LineRec>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val txt = line.text.trim()
                if (txt.isEmpty() || box.width() <= 2 || box.height() <= 2) continue
                rawLines.add(LineRec(txt, Rect(box), box.height().toFloat()))
            }
        }
        if (rawLines.isEmpty()) return emptyList()

        // 1) Sort roughly top-to-bottom, left-to-right on same baseline
        rawLines.sortWith { a, b ->
            val overlap = min(a.box.bottom, b.box.bottom) - max(a.box.top, b.box.top)
            val minH = min(a.h, b.h).coerceAtLeast(1f)
            if (overlap > minH * 0.45f) {
                a.box.left.compareTo(b.box.left)
            } else {
                a.box.top.compareTo(b.box.top)
            }
        }

        // 2) Merge adjacent horizontal fragments sitting on the exact same row
        val mergedLines = mutableListOf<LineRec>()
        for (next in rawLines) {
            val prevIdx = mergedLines.indexOfLast { prev ->
                val overlap = min(prev.box.bottom, next.box.bottom) - max(prev.box.top, next.box.top)
                val minH = min(prev.h, next.h).coerceAtLeast(1f)
                val maxH = max(prev.h, next.h).coerceAtLeast(1f)
                val gap = next.box.left - prev.box.right
                overlap > minH * 0.48f &&
                    gap >= -(maxH * 0.40f).toInt() &&
                    gap <= (maxH * 1.15f).toInt()
            }
            if (prevIdx >= 0) {
                val prev = mergedLines[prevIdx]
                val refH = max(prev.h, next.h)
                val gap = next.box.left - prev.box.right
                val needsSpace = gap > refH * 0.14f && !prev.text.endsWith("-")
                val joined = if (needsSpace) "${prev.text} ${next.text}" else "${prev.text}${next.text}"
                val u = Rect(prev.box).apply { union(next.box) }
                mergedLines[prevIdx] = LineRec(joined, u, max(prev.h, next.h))
            } else {
                mergedLines.add(next)
            }
        }

        if (mergedLines.isEmpty()) return emptyList()

        // 3) Sort merged lines cleanly in reading order
        mergedLines.sortWith { a, b ->
            val dy = a.box.top - b.box.top
            if (abs(dy) > (min(a.h, b.h) * 0.45f).toInt()) dy else a.box.left - b.box.left
        }

        // 4) Compute page-wide median line height and adaptive intra-paragraph vertical gap
        val allHeights = mergedLines.map { it.h }.sorted()
        val pageMedianH = allHeights[allHeights.size / 2].coerceAtLeast(10f)

        val smallGaps = mutableListOf<Int>()
        for (i in 1 until mergedLines.size) {
            val prev = mergedLines[i - 1]
            val next = mergedLines[i]
            val gap = next.box.top - prev.box.bottom
            if (gap >= -pageMedianH.toInt() / 2 && gap <= pageMedianH.toInt()) {
                smallGaps.add(gap)
            }
        }
        val paraGapThreshold = if (smallGaps.size >= 3) {
            smallGaps.sort()
            // Use the lower-quartile typical line gap so paragraph blank lines stand out clearly!
            val typicalGap = smallGaps[(smallGaps.size * 0.25f).toInt()].toFloat()
            val adaptive = max(typicalGap + pageMedianH * 0.30f, typicalGap * 1.48f)
            adaptive.coerceIn(pageMedianH * 0.36f, pageMedianH * 0.85f)
        } else {
            pageMedianH * 0.56f
        }

        // 5) Group lines into true paragraphs
        val groups = mutableListOf<MutableList<LineRec>>()
        var current = mutableListOf(mergedLines.first())
        groups.add(current)

        for (i in 1 until mergedLines.size) {
            val prevLine = current.last()
            val nextLine = mergedLines[i]
            val vGap = nextLine.box.top - prevLine.box.bottom
            val heightRatio = max(prevLine.h, nextLine.h) / min(prevLine.h, nextLine.h).coerceAtLeast(1f)
            val prevRightEdge = prevLine.box.right
            val nextLeftEdge = nextLine.box.left
            val sameColumn = max(prevLine.box.left, nextLine.box.left) < min(prevRightEdge, nextLine.box.right) ||
                abs(prevLine.box.left - nextLeftEdge) < bmpW * 0.14f

            // Also split when a line clearly starts a new dialogue quote after a finished quote
            val prevEndsQuote = prevLine.text.endsWith("\"") || prevLine.text.endsWith("”")
            val nextStartsQuote = nextLine.text.startsWith("\"") || nextLine.text.startsWith("“")
            val dialogueBreak = prevEndsQuote && nextStartsQuote && vGap > paraGapThreshold * 0.65f

            if (vGap > paraGapThreshold || heightRatio > 1.38f || !sameColumn || dialogueBreak) {
                current = mutableListOf(nextLine)
                groups.add(current)
            } else {
                current.add(nextLine)
            }
        }

        return groups.map { group ->
            val union = Rect(group.first().box)
            group.forEach { union.union(it.box) }
            union.left = union.left.coerceIn(0, bmpW - 1)
            union.top = union.top.coerceIn(0, bmpH - 1)
            union.right = union.right.coerceIn(union.left + 1, bmpW)
            union.bottom = union.bottom.coerceIn(union.top + 1, bmpH)

            val gHeights = group.map { it.h }.sorted()
            val gMedianH = gHeights[gHeights.size / 2].coerceAtLeast(10f)
            val joined = group.joinToString(" ") { it.text }
            ParagraphUnit(
                text = joined,
                bounds = union,
                lineBoxes = group.map { it.box },
                medianLineHeight = gMedianH
            )
        }
    }

    private fun cleanEnglishForTranslation(raw: String): String {
        var s = raw
            .replace(Regex("([A-Za-z])-\\s+([A-Za-z])"), "$1$2")
            .replace(Regex("[\\u2018\\u2019\\u02BC]"), "'")
            .replace(Regex("[\\u201C\\u201D]"), "\"")

        // Fix OCR lowercase 'l' misread for pronoun 'I'
        s = s.replace(Regex("(?<![A-Za-z])l'd(?![A-Za-z])"), "I'd")
            .replace(Regex("(?<![A-Za-z])l'm(?![A-Za-z])"), "I'm")
            .replace(Regex("(?<![A-Za-z])l'll(?![A-Za-z])"), "I'll")
            .replace(Regex("(?<![A-Za-z])l've(?![A-Za-z])"), "I've")

        // Restore missing spaces after punctuation / closing quotes so splitIntoSentences() works cleanly!
        // Fixes "eye.\"Wiz", "story.I", "manatite!\"Manatite", "things.\"\"That", "right?\"Yes", "with...\"Bwa"
        s = s.replace(Regex("([.!?])\"\"([A-Za-z])"), "$1\" \"$2")
            .replace(Regex("([.!?][\"')\\]])([A-Za-z\"])"), "$1 $2")
            .replace(Regex("([.!?])([A-Z][a-z]|\")"), "$1 $2")
            .replace(Regex("([a-z0-9])([.!?])([A-Z])(?![A-Z])"), "$1$2 $3")
            .replace(Regex("([,;:])([A-Za-z\"])"), "$1 $2")
            .replace(Regex("(\\.{2,})([A-Za-z])"), "$1 $2")
            .replace(Regex("([A-Za-z])(\\.{2,})([A-Za-z])"), "$1$2 $3")

        // Split common glued PDF line-wrap word pairs safely (without touching real single words)
        s = repairGluedWordPairs(s)

        return s.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Repairs missing spaces between words commonly glued together when copying/OCR-ing PDFs
     * across line breaks (e.g. "Wasthere" -> "Was there", "Whathappened" -> "What happened",
     * "Aquasaid" -> "Aqua said", "Hesays" -> "He says", "purestmanatite" -> "purest manatite").
     */
    private fun repairGluedWordPairs(input: String): String {
        var s = input
        val exactGluedRules: List<Pair<Regex, String>> = listOf(
            // Glued character name + verb/word
            Regex("\\b(Aqua|Wiz|Vanir|Kazuma|Megumin|Darkness|Chris|Eris|Zesta|Mitsurugi)(said|says|looked|sat|was|were|had|has|is|will|would|could|should|did|does|asked|told|laughed|smiled|screamed|shouted|turned|walked|ran|stopped|tried|held|grabbed)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            // Glued question/auxiliary/preposition + next word
            Regex("\\b(Was)(there|that|this|it|he|she|we|they|not|just|really|only|so|very|a|the)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(What)(happened|was|were|is|are|did|do|does|about|kind|sort|the|a|if|else)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(He|She|We|They)(said|says|was|were|had|has|have|is|are|will|would|could|should|did|does|do|looked|walked|ran|went|came|took|made|gave|thought|knew|felt|saw|heard|told|asked|tried|started|stopped|kept)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(amount|money|thing|things|time|way|place|person|reason|curse|story|power|magic|value|demand)(that|which|have|has|had|was|were|is|are|will|would|could|should|can|did|from|with|into|for)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(was|were|is|are|am|been|be)(looking|trying|going|coming|saying|doing|making|taking|giving|getting|holding|sitting|standing|running|walking|waiting|watching|shining|thinking|feeling|talking|asking|telling|having|selling|buying|using|not|another|always|never|really|just|only|very|quite|still|even)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(of|in|on|at|to|for|with|from|by|as|into)(manatite|the|town|this|that|these|those|your|his|her|our|their|him|them|all|some|any|two|half|full)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(a)(consumable|town|big|small|good|bad|old|little|few|lot|bit|short|real|great|demon|devil|curse|second|minute|moment|question|story|man|woman|girl|boy|guy|lady|shop|store|safe)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(the)(only|other|same|first|last|next|best|worst|most|least|whole|entire|real|true|safe|store|shop|money|amount|market|value|crystal|crystals|curse|demon|devil|town|head|hand|hands|eye|eyes|door|room|table|air|way|end|start|time|world|life)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(that)(might|could|would|should|will|can|had|has|have|was|were|is|are|did|does|do|they|we|you|he|she|it|there|this|only|just|not|no)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(deadbeat)(shopkeep|shopkeeper|guy|man|lady|girl|boy|jerk)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(purest|biggest|smallest|best|worst|most|fullest|greatest|strongest|weakest)(manatite|magic|power|crystal|crystals|gold|money|form|kind|sort|part|thing)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(for)(a|an|the|being|me|you|him|her|us|them|this|that|once|all|now|some|any)\\b", RegexOption.IGNORE_CASE) to "$1 $2",
            Regex("\\b(manatite)(crystal|crystals)\\b", RegexOption.IGNORE_CASE) to "$1 $2"
        )
        for ((rx, repl) in exactGluedRules) {
            s = rx.replace(s, repl)
        }
        return s
    }

    private fun isLikelyFooterPageNumber(unit: ParagraphUnit, bmpH: Int): Boolean {
        val isBottomBand = unit.bounds.top > bmpH * 0.90f
        if (!isBottomBand) return false
        val alnum = unit.text.filter { it.isLetterOrDigit() }
        return alnum.length <= 4 && alnum.all { it.isDigit() }
    }

    private fun sampleParagraphStyle(bitmap: Bitmap, unit: ParagraphUnit): Triple<Int, Int, Boolean> {
        val w = bitmap.width
        val h = bitmap.height
        val box = unit.bounds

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
        val isBold = inkDensity >= 0.31f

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
