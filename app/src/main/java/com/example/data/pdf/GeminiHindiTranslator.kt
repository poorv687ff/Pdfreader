package com.example.data.pdf

import android.util.Log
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiHindiTranslator"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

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

private const val EN_TO_HI_SYSTEM_PROMPT = """
You are an expert English-to-Hindi literary and everyday translator, like the best version of Google Translate for light novels and casual reading.

Rules (follow strictly):
1. Write natural, accurate, EVERYDAY SPOKEN Hindi ("aam bol chaal ki hindi"). Prefer common words people actually speak (e.g., use जरूरत instead of आवश्यकता, पैसा/रुपये instead of धनराशि, जल्दी instead of शीघ्र, रुको instead of प्रतीक्षा करें, मतलब instead of अभिप्राय, सच में instead of वास्तव में, लेकिन instead of परंतु).
2. Always pick the exact meaning based on SENTENCE CONTEXT, never translate words literally out of context (for example: "money in that safe" -> तिजोरी, NOT सुरक्षित; "in the blink of an eye" -> पलक झपकते ही; "old man" in casual dialogue -> पिता/पापा; "far be it from me to..." -> मैं ऐसा कभी नहीं करूँगा; "deadbeat shopkeep" -> निकम्मा दुकानदार; "placate" -> शांत कराना).
3. Accuracy is critical: NEVER drop the first line, middle sentences, or ending lines. NEVER flip negations or meaning (e.g., "I have so much money I don't even need to work" must mean मेरे पास इतना पैसा है कि मुझे काम करने की भी जरूरत नहीं है).
4. Repair obvious glued PDF words or OCR typos naturally from context (e.g., "Wheredid" -> "Where did", "l'd" -> "I'd", "safehouse" vs "safe").
5. Keep character names, classes/ranks, and monster terms in their original English spelling naturally inside Hindi sentences (with normal Hindi grammar like ने/को/का/की/के): e.g., Megumin, Kazuma, Darkness, Chomusuke, Emperor Zel, Wiz, Vanir, Zesta, YunYun, Chris, Aqua, Eris, Mitsurugi, Adventurer, Crusader, Arc-Wizard, ArcPriest, Lich, Devil, Demon, Devil King, slime, goblin, orc, dragon, toad, Giant Toad, manatite, etc.
6. Formatting:
   - Keep single line breaks (\n) ONLY where the input has intentional separate lines or dialogues. Do NOT add extra blank lines between lines that were part of the same sentence or list.
   - Keep blank-line gaps (\n\n) ONLY between distinct paragraphs.
   - Output ONLY the final Hindi translation — no notes, no explanations, no markdown, no extra wrapper quotes.
"""

private const val HI_TO_EN_SYSTEM_PROMPT = """
You are an expert Hindi-to-English translator. Translate accurately into natural, clear, everyday English while preserving line breaks, paragraph breaks, tone, negations, and proper nouns. Output ONLY the English translation with no notes or explanations.
"""

private const val BATCH_EN_TO_HI_SYSTEM_PROMPT = """
You are an expert English-to-Hindi translator translating blocks of text from a book/PDF page.
Return a JSON object with a single key "translations" containing an array of strings with the EXACT SAME LENGTH and ORDER as the input array.

Rules:
1. Natural, accurate, everyday spoken Hindi ("aam bol chaal ki hindi") — use जरूरत not आवश्यकता, लेकिन not परंतु, जल्दी not शीघ्र.
2. Context-aware meanings (e.g., "money in that safe" -> तिजोरी, NOT सुरक्षित).
3. NEVER drop any sentence, word, or negation; NEVER flip positive/negative meaning.
4. Repair glued PDF words or minor OCR typos (e.g., "l'd" -> "I'd", "Wheredid" -> "Where did").
5. Keep story character names, ranks/classes, and monsters in original English spelling naturally inside Hindi grammar (e.g., Megumin, Kazuma, Darkness, Chomusuke, Emperor Zel, Wiz, Vanir, Zesta, YunYun, Chris, Aqua, Eris, Mitsurugi, Adventurer, Crusader, Arc-Wizard, ArcPriest, Lich, Devil, Demon, Devil King, slime, goblin, orc, dragon, toad, Giant Toad).
6. Output pure JSON matching the schema.
"""

private const val WORD_MEANINGS_SYSTEM_PROMPT = """
You are a dictionary assistant like Google Translate.
Given a single English or Hindi word and the target language, return its alternate common everyday meanings grouped by part of speech (for example: Verb, Noun, Adjective, Adverb, Expression).
Return up to 3–4 short, natural meanings per group, avoiding duplicates of the primary meaning provided.
For English-to-Hindi, give simple everyday Hindi words/phrases (not overly stiff Sanskritized terms) that actually match real uses of the word.
If the word only has one clear meaning and no useful alternates, return an empty "groups" array.
Output pure JSON matching the schema.
"""

/**
 * Cloud AI Hindi/English translation service powered by Firebase AI Logic (`Firebase.ai`)
 * with App Check attestation and automatic split-timeout failover from `gemini-4-hydrogen`
 * (`ThinkingLevel.LOW`) to `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`).
 */
object GeminiHindiTranslator {

    private val batchResponseSchema = Schema.obj(
        properties = mapOf(
            "translations" to Schema.array(
                items = Schema.string(),
                description = "Hindi translations matching input order and length"
            )
        )
    )

    private val meaningsResponseSchema = Schema.obj(
        properties = mapOf(
            "groups" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "partOfSpeech" to Schema.string(description = "e.g., Verb, Noun, Adjective, Adverb"),
                        "meanings" to Schema.array(
                            items = Schema.string(),
                            description = "Short everyday alternate meanings"
                        )
                    )
                ),
                description = "Alternate meanings grouped by part of speech"
            )
        )
    )

    private fun createTextModel(
        modelName: String,
        level: ThinkingLevel,
        systemPrompt: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            temperature = 0.2f
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemPrompt) }
    )

    private fun createJsonModel(
        modelName: String,
        level: ThinkingLevel,
        systemPrompt: String,
        schema: Schema,
        maxTokens: Int
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            temperature = 0.2f
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = maxTokens
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemPrompt) }
    )

    // Lazy initialization avoids evaluating Firebase.ai before App Check is configured in onCreate.
    private val primaryEnToHi by lazy {
        createTextModel(PRIMARY_MODEL, ThinkingLevel.LOW, EN_TO_HI_SYSTEM_PROMPT)
    }
    private val fallbackEnToHi by lazy {
        createTextModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, EN_TO_HI_SYSTEM_PROMPT)
    }

    private val primaryHiToEn by lazy {
        createTextModel(PRIMARY_MODEL, ThinkingLevel.LOW, HI_TO_EN_SYSTEM_PROMPT)
    }
    private val fallbackHiToEn by lazy {
        createTextModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, HI_TO_EN_SYSTEM_PROMPT)
    }

    private val primaryBatchEnToHi by lazy {
        createJsonModel(
            PRIMARY_MODEL,
            ThinkingLevel.LOW,
            BATCH_EN_TO_HI_SYSTEM_PROMPT,
            batchResponseSchema,
            maxTokens = 8192
        )
    }
    private val fallbackBatchEnToHi by lazy {
        createJsonModel(
            FALLBACK_MODEL,
            ThinkingLevel.MINIMAL,
            BATCH_EN_TO_HI_SYSTEM_PROMPT,
            batchResponseSchema,
            maxTokens = 8192
        )
    }

    private val primaryMeanings by lazy {
        createJsonModel(
            PRIMARY_MODEL,
            ThinkingLevel.LOW,
            WORD_MEANINGS_SYSTEM_PROMPT,
            meaningsResponseSchema,
            maxTokens = 4096
        )
    }
    private val fallbackMeanings by lazy {
        createJsonModel(
            FALLBACK_MODEL,
            ThinkingLevel.MINIMAL,
            WORD_MEANINGS_SYSTEM_PROMPT,
            meaningsResponseSchema,
            maxTokens = 4096
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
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

    /**
     * Returns true when an error indicates a configuration, authorization, or App Check issue
     * that must be surfaced to the user rather than hidden silently behind offline fallback.
     */
    fun isConfigurationOrAuthError(e: Throwable): Boolean {
        val message = e.message.orEmpty().lowercase()
        return "app check" in message ||
            "permission" in message ||
            "unauthorized" in message ||
            "forbidden" in message ||
            "api key" in message ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private suspend fun streamText(model: GenerativeModel, prompt: String): String {
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString().trim()
    }

    /**
     * Translates text in either EN->HI or HI->EN direction using streaming Gemini AI Logic.
     */
    suspend fun translate(
        source: String,
        englishToHindi: Boolean
    ): Result<String> {
        val input = source.trim()
        if (input.isEmpty()) return Result.success("")
        return try {
            val primary = if (englishToHindi) primaryEnToHi else primaryHiToEn
            val fallback = if (englishToHindi) fallbackEnToHi else fallbackHiToEn
            val label = if (englishToHindi) "Hindi" else "English"
            val prompt = "Translate this text to $label, preserving intentional line and paragraph breaks:\n\n$input"
            val translated = runWithFallback(primary, fallback) { model ->
                streamText(model, prompt)
            }
            if (translated.isBlank()) {
                Result.failure(Exception("Cloud AI returned an empty translation."))
            } else {
                Result.success(translated)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cloud AI translation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Translates multiple paragraphs/blocks in one coherent structured-JSON cloud request
     * so every paragraph shares full page context and finishes quickly.
     */
    suspend fun translateBatchEnToHi(sources: List<String>): Result<List<String>> {
        if (sources.isEmpty()) return Result.success(emptyList())
        return try {
            val inputJson = org.json.JSONArray()
            sources.forEach { inputJson.put(it) }
            val prompt = "Translate each string in this JSON array into natural everyday Hindi:\n$inputJson"
            val jsonString = runWithFallback(primaryBatchEnToHi, fallbackBatchEnToHi) { model ->
                streamText(model, prompt)
            }
            if (jsonString.isBlank()) {
                return Result.failure(Exception("Cloud AI returned an empty batch response."))
            }
            val parsed = JSONObject(jsonString)
            val arr = parsed.getJSONArray("translations")
            if (arr.length() != sources.size) {
                return Result.failure(
                    Exception("Cloud AI returned ${arr.length()} items for ${sources.size} inputs.")
                )
            }
            val list = (0 until arr.length()).map { idx -> arr.getString(idx).trim() }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cloud AI batch translation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Looks up rich Google Translate–style alternate meanings grouped by part of speech
     * using Gemini structured JSON output.
     */
    suspend fun lookupAlternateMeanings(
        word: String,
        primaryTranslation: String,
        englishToHindi: Boolean
    ): Result<List<WordMeaningGroup>> {
        val clean = word.trim()
        if (clean.isEmpty()) return Result.success(emptyList())
        return try {
            val srcLang = if (englishToHindi) "English" else "Hindi"
            val dstLang = if (englishToHindi) "Hindi" else "English"
            val prompt = "Word ($srcLang): \"$clean\"\nPrimary $dstLang meaning already shown: \"$primaryTranslation\"\nList other common everyday $dstLang meanings grouped by part of speech."
            val jsonString = runWithFallback(primaryMeanings, fallbackMeanings) { model ->
                streamText(model, prompt)
            }
            if (jsonString.isBlank()) return Result.success(emptyList())
            val parsed = JSONObject(jsonString)
            val groupsArr = parsed.optJSONArray("groups") ?: return Result.success(emptyList())
            val groups = mutableListOf<WordMeaningGroup>()
            for (i in 0 until groupsArr.length()) {
                val obj = groupsArr.optJSONObject(i) ?: continue
                val label = obj.optString("partOfSpeech").trim()
                val meaningsArr = obj.optJSONArray("meanings") ?: continue
                val items = (0 until meaningsArr.length())
                    .map { meaningsArr.optString(it).trim() }
                    .filter { it.isNotEmpty() }
                if (label.isNotEmpty() && items.isNotEmpty()) {
                    groups.add(WordMeaningGroup(label = label, meanings = items))
                }
            }
            Result.success(groups)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cloud AI alternate meanings lookup failed", e)
            Result.failure(e)
        }
    }
}
