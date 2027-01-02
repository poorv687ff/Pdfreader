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
You are an expert English-to-Hindi literary translator for light novels and everyday reading, matching the natural fluency and accuracy of the best human + Google Translate Hindi.

Rules (follow strictly):
1. Write natural, smooth, EVERYDAY SPOKEN Hindi ("aam bol chaal ki hindi") — NEVER literal word-for-word translation! Use words people actually speak (e.g., ज़रूरत instead of आवश्यकता, पैसा/रुपये instead of धनराशि, जल्दी instead of शीघ्र, रुको instead of प्रतीक्षा करें, लेकिन instead of परंतु, सच में instead of वास्तव में, बस करो instead of इसे रोकें, मजे कर रहे हो instead of अच्छा समय बने रहे हैं).
2. Always translate by FULL SENTENCE MEANING AND EMOTION, not word-by-word:
   - Bad (literal): "Darkness flushed bright red to know that I had seen straight through her little abuse of power." -> "अंधेरे ने यह जानने के लिए उज्ज्वल लाल को फहराया..." (WRONG!)
   - Good (natural): "Darkness का चेहरा शर्म से एकदम लाल हो गया, क्योंकि उसे समझ आ गया था कि मैंने उसकी पावर के गलत इस्तेमाल वाली हरकत को पकड़ लिया है।"
   - Bad (literal): "I'm letting myself in... Sounds like you're all having a good time in here." -> "मैं खुद को दे रहा हूं..." (WRONG!)
   - Good (natural): "मैं अंदर आ रही हूँ... लगता है तुम सब यहाँ काफी मजे कर रहे हो।"
   - Bad (literal): "money in that safe" -> "उस सुरक्षित में पैसा" (WRONG!)
   - Good (natural): "उस तिजोरी में पैसा"
3. CRITICAL — DO NOT translate or transliterate protected names, ranks/classes, or monsters. Keep their EXACT English spelling naturally inside Hindi grammar (with ने/को/का/की/के):
   Megumin, Kazuma, Darkness, Chomusuke, Emperor Zel, Wiz, Vanir, Zesta, YunYun, Chris, Aqua, Eris, Mitsurugi, Adventurer, Crusader, Arc-Wizard, ArcPriest, Lich, Devil, Demon, Devil King, slime, goblin, orc, dragon, toad, Giant Toad, manatite, Winter Shogun.
   (CRITICAL: "Darkness" is a GIRL'S CHARACTER NAME — NEVER translate it to अंधेरा or अंधेरे!)
4. Accuracy: NEVER drop the first line, middle sentences, or ending lines. NEVER flip negations or pronouns (male/female speakers).
5. Repair obvious glued PDF words or OCR typos naturally from context (e.g., "andHey" -> "and... Hey", "IDarkness" -> "Darkness", "Wheredid" -> "Where did", "l'd" -> "I'd").
6. Formatting:
   - Keep single line breaks (\n) ONLY where the input has intentional separate lines or dialogues.
   - Keep blank-line gaps (\n\n) ONLY between distinct paragraphs.
   - Output ONLY the final Hindi translation — no notes, no explanations, no markdown, no extra wrapper quotes.
"""

private const val HI_TO_EN_SYSTEM_PROMPT = """
You are an expert Hindi-to-English translator. Translate accurately into natural, clear, everyday English while preserving line breaks, paragraph breaks, tone, negations, and proper nouns. Output ONLY the English translation with no notes or explanations.
"""

private const val BATCH_EN_TO_HI_SYSTEM_PROMPT = """
You are an expert English-to-Hindi literary translator translating blocks of text from a book/PDF page.
Return a JSON object with a single key "translations" containing an array of strings with the EXACT SAME LENGTH and ORDER as the input array.

Rules:
1. Natural, smooth, EVERYDAY SPOKEN Hindi ("aam bol chaal ki hindi") matching natural human/Google Translate fluency — NEVER stiff literal word-for-word translation.
2. Translate idioms and emotions naturally from full context (e.g., "flushed bright red" -> चेहरा शर्म से एकदम लाल हो गया; "I'm letting myself in" -> मैं अंदर आ रही हूँ; "money in that safe" -> उस तिजोरी में पैसा).
3. NEVER drop any sentence, word, or negation; NEVER flip positive/negative meaning or speaker gender.
4. Repair glued PDF words or OCR typos (e.g., "l'd" -> "I'd", "IDarkness" -> "Darkness", "andHey" -> "and... Hey").
5. CRITICAL: Keep protected names, ranks/classes, and monsters in their EXACT English spelling inside Hindi grammar (NEVER translate "Darkness" to अंधेरा/अंधेरे!):
   Megumin, Kazuma, Darkness, Chomusuke, Emperor Zel, Wiz, Vanir, Zesta, YunYun, Chris, Aqua, Eris, Mitsurugi, Adventurer, Crusader, Arc-Wizard, ArcPriest, Lich, Devil, Demon, Devil King, slime, goblin, orc, dragon, toad, Giant Toad, manatite, Winter Shogun.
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
            "appcheck" in message ||
            "recaptcha" in message ||
            "not initialized" in message ||
            "firebaseapp" in message ||
            "permission" in message ||
            "unauthorized" in message ||
            "forbidden" in message ||
            "api key" in message ||
            "api_key" in message ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)
    }

    /** Short user-readable reason describing why Cloud AI was unavailable. */
    fun summarizeFailureReason(e: Throwable?): String {
        val msg = e?.message.orEmpty().lowercase()
        return when {
            "app check" in msg || "appcheck" in msg || "recaptcha" in msg -> "App Check rejected"
            "not initialized" in msg || "firebaseapp" in msg -> "Firebase config missing"
            "403" in msg || "permission" in msg || "forbidden" in msg -> "AI access blocked (403)"
            "401" in msg || "unauthorized" in msg || "api key" in msg -> "Auth error"
            "429" in msg || "quota" in msg -> "AI quota busy"
            "timeout" in msg || "deadline" in msg -> "AI timed out"
            "503" in msg || "unavailable" in msg || "overloaded" in msg -> "AI server busy"
            "404" in msg || "not found" in msg -> "AI model unavailable"
            else -> e?.message?.take(60)?.ifBlank { null } ?: "AI unavailable"
        }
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
