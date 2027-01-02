package com.example.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.pdf.HindiPdfTranslator
import com.example.data.pdf.WordMeaningGroup
import com.example.data.pdf.isSingleWordQuery
import com.example.ui.components.DraggableScrollStatePillScrollbar
import kotlinx.coroutines.delay

/**
 * Full-screen Google Translate–style overlay inside the PDF reader:
 *  - Pre-filled with the selected PDF text (user can also clear/edit/type freely).
 *  - Top-left Back arrow returns directly to the current PDF page.
 *  - Swap button switches English <-> Hindi live.
 *  - Shows large Hindi output + Hinglish pronunciation line (for EN -> HI) + Copy button.
 */
@Composable
fun QuickTranslatePage(
    initialText: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val translator = remember(context) { HindiPdfTranslator(context.applicationContext) }

    var sourceText by remember(initialText) { mutableStateOf(initialText) }
    var englishToHindi by remember { mutableStateOf(true) }
    var translatedText by remember { mutableStateOf("") }
    var usedCloudAi by remember { mutableStateOf<Boolean?>(null) }
    var fallbackReason by remember { mutableStateOf<String?>(null) }
    var isTranslating by remember { mutableStateOf(false) }
    var meaningGroups by remember { mutableStateOf<List<WordMeaningGroup>>(emptyList()) }
    var isLoadingMeanings by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var copiedOutput by remember { mutableStateOf(false) }
    var copiedSource by remember { mutableStateOf(false) }
    // Read-mode renders lightweight Text so a single swipe glides smoothly across both
    // English and Hindi without BasicTextField stealing drags or opening the keyboard.
    var isEditingSource by remember(initialText) { mutableStateOf(initialText.isBlank()) }
    val sourceFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val isSingleWord = remember(sourceText) { isSingleWordQuery(sourceText) }

    LaunchedEffect(isEditingSource) {
        if (isEditingSource) {
            delay(40L)
            runCatching { sourceFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    BackHandler(
        onBack = {
            if (isEditingSource && sourceText.isNotBlank()) {
                isEditingSource = false
                keyboardController?.hide()
            } else {
                onBack()
            }
        }
    )

    LaunchedEffect(copiedOutput) {
        if (copiedOutput) {
            delay(1600L)
            copiedOutput = false
        }
    }

    LaunchedEffect(copiedSource) {
        if (copiedSource) {
            delay(1400L)
            copiedSource = false
        }
    }

    // Live auto-translation with short debounce when typing, instant on initial load.
    LaunchedEffect(sourceText, englishToHindi, retryToken) {
        val trimmed = sourceText.trim()
        if (trimmed.isEmpty()) {
            translatedText = ""
            usedCloudAi = null
            fallbackReason = null
            meaningGroups = emptyList()
            isLoadingMeanings = false
            errorMsg = null
            isTranslating = false
            return@LaunchedEffect
        }
        if (trimmed != initialText.trim() || retryToken > 0) {
            delay(320L)
        }
        isTranslating = true
        meaningGroups = emptyList()
        isLoadingMeanings = false
        errorMsg = null
        val result = translator.translateBidirectionalWithMeta(trimmed, englishToHindi)
        val outcome = result.getOrNull()
        result.onSuccess { res ->
            translatedText = res.text
            usedCloudAi = res.usedCloudAi
            fallbackReason = res.fallbackReason
            errorMsg = null
        }.onFailure { err ->
            errorMsg = err.message ?: "Translation failed."
        }
        isTranslating = false

        if (outcome != null && outcome.text.isNotBlank() && isSingleWordQuery(trimmed)) {
            isLoadingMeanings = true
            val alternates = translator.lookupAlternateMeanings(trimmed, outcome.text, englishToHindi)
            meaningGroups = alternates
            isLoadingMeanings = false
        }
    }

    fun copyToClipboard(label: String, text: String, isOutput: Boolean) {
        if (text.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        if (isOutput) copiedOutput = true else copiedSource = true
    }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        if (!clipText.isNullOrEmpty()) {
            sourceText = clipText
        }
    }

    val romanizedHint = remember(translatedText, englishToHindi) {
        if (englishToHindi && translatedText.isNotBlank()) {
            devanagariToHinglish(translatedText)
        } else ""
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF181A20))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top bar: Back arrow on top-left + clean language selector/swapper
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1F222A))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("quick_translate_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to PDF page",
                    tint = Color(0xFFE8EAED),
                    modifier = Modifier.size(24.dp)
                )
            }

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (englishToHindi) "English" else "Hindi",
                    color = Color(0xFF8AB4F8),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = {
                        val prevTranslated = translatedText
                        englishToHindi = !englishToHindi
                        if (prevTranslated.isNotBlank()) {
                            sourceText = prevTranslated
                        }
                    },
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .testTag("quick_translate_swap_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = "Swap languages",
                        tint = Color(0xFFBDC1C6),
                        modifier = Modifier.size(22.dp)
                    )
                }

                Text(
                    text = if (englishToHindi) "Hindi" else "English",
                    color = Color(0xFF8AB4F8),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f)
                )
            }

            // Spacer matching back button width to keep header centered
            Spacer(modifier = Modifier.width(48.dp))
        }

        // Unified Google Translate–style full-screen scroll:
        //  - Scrolling the upper source area glides effortlessly without fighting the text field.
        //  - Scrolling the lower Hindi output smoothly scrolls the whole screen down so the
        //    translation fills the viewport while all text stays completely intact!
        val pageScrollState = rememberScrollState()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(pageScrollState)
            ) {
                // Upper source text panel: lightweight Text in reading mode for silky single-swipe
                // scrolling; tap anywhere (or Edit icon) to open BasicTextField and edit freely.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1F222A))
                        .padding(
                            start = 18.dp,
                            end = 26.dp,
                            top = 8.dp,
                            bottom = 6.dp
                        )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 112.dp)
                                .padding(top = 6.dp, end = 4.dp)
                        ) {
                            if (isEditingSource || sourceText.isEmpty()) {
                                if (sourceText.isEmpty()) {
                                    Text(
                                        text = if (englishToHindi) "Type or paste English text..." else "Hindi text type ya paste karein...",
                                        color = Color(0xFF80868B),
                                        fontSize = 21.sp,
                                        lineHeight = 29.sp
                                    )
                                }
                                BasicTextField(
                                    value = sourceText,
                                    onValueChange = { sourceText = it },
                                    textStyle = TextStyle(
                                        color = Color(0xFFE8EAED),
                                        fontSize = 21.sp,
                                        lineHeight = 29.sp,
                                        fontWeight = FontWeight.Normal
                                    ),
                                    cursorBrush = SolidColor(Color(0xFF8AB4F8)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 112.dp)
                                        .focusRequester(sourceFocusRequester)
                                        .testTag("quick_translate_input_field")
                                )
                            } else {
                                Text(
                                    text = sourceText,
                                    color = Color(0xFFE8EAED),
                                    fontSize = 21.sp,
                                    lineHeight = 29.sp,
                                    fontWeight = FontWeight.Normal,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            isEditingSource = true
                                        }
                                        .testTag("quick_translate_input_text")
                                )
                            }
                        }

                        if (sourceText.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    sourceText = ""
                                    isEditingSource = true
                                },
                                modifier = Modifier.testTag("quick_translate_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear text",
                                    tint = Color(0xFF9AA0A6),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 2.dp, top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (sourceText.isEmpty()) {
                            IconButton(
                                onClick = {
                                    pasteFromClipboard()
                                    isEditingSource = false
                                    keyboardController?.hide()
                                },
                                modifier = Modifier.testTag("quick_translate_paste_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = "Paste text",
                                    tint = Color(0xFFBDC1C6),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            if (isEditingSource) {
                                IconButton(
                                    onClick = {
                                        isEditingSource = false
                                        keyboardController?.hide()
                                    },
                                    modifier = Modifier.testTag("quick_translate_done_edit_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Done editing text",
                                        tint = Color(0xFF8AB4F8),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { isEditingSource = true },
                                    modifier = Modifier.testTag("quick_translate_edit_source_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit source text",
                                        tint = Color(0xFFBDC1C6),
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { copyToClipboard("Source Text", sourceText, isOutput = false) },
                                modifier = Modifier.testTag("quick_translate_copy_source_button")
                            ) {
                                Icon(
                                    imageVector = if (copiedSource) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy source text",
                                    tint = if (copiedSource) Color(0xFF4ADE80) else Color(0xFFBDC1C6),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF343844), thickness = 1.dp)

                // Lower translated output panel (expands freely and scrolls the whole page smoothly!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 260.dp)
                        .background(Color(0xFF181A20))
                        .padding(
                            start = 18.dp,
                            end = 28.dp,
                            top = 16.dp,
                            bottom = 16.dp
                        )
                ) {
                when {
                    isTranslating && translatedText.isBlank() -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color(0xFF8AB4F8),
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Translating...",
                                color = Color(0xFFBDC1C6),
                                fontSize = 18.sp
                            )
                        }
                    }
                    errorMsg != null -> {
                        Text(
                            text = errorMsg ?: "",
                            color = Color(0xFFFFB4AB),
                            fontSize = 15.sp,
                            lineHeight = 22.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF2563EB),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { retryToken++ }
                                .testTag("quick_translate_retry_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry translation",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Retry",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    translatedText.isNotBlank() -> {
                        if (isTranslating) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(bottom = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = Color(0xFF8AB4F8),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Updating...",
                                    color = Color(0xFF9AA0A6),
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (usedCloudAi != null) {
                            val badgeLabel = when {
                                usedCloudAi == true -> "Cloud AI"
                                !fallbackReason.isNullOrBlank() -> "Offline • $fallbackReason"
                                else -> "Offline"
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (usedCloudAi == true) Color(0xFF1D3B66) else Color(0xFF3B2F22),
                                modifier = Modifier
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = usedCloudAi == false && !isTranslating) {
                                        retryToken++
                                        val toastText = if (fallbackReason == "Firebase config missing") {
                                            "APK needs app/google-services.json in GitHub build"
                                        } else {
                                            "Retrying Cloud AI..."
                                        }
                                        Toast.makeText(
                                            context,
                                            toastText,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    .testTag("quick_translate_engine_badge")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = if (usedCloudAi == false) "$badgeLabel  ↻" else badgeLabel,
                                        color = if (usedCloudAi == true) Color(0xFF93C5FD) else Color(0xFFFCD34D),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        Text(
                            text = translatedText,
                            color = Color(0xFFF1F3F4),
                            fontSize = 24.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Normal,
                            modifier = Modifier.testTag("quick_translate_output_text")
                        )

                        if (romanizedHint.isNotBlank()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = romanizedHint,
                                color = Color(0xFF9AA0A6),
                                fontSize = 16.sp,
                                lineHeight = 23.sp
                            )
                        }

                        if (isSingleWord && (isLoadingMeanings || meaningGroups.isNotEmpty())) {
                            Spacer(modifier = Modifier.height(20.dp))
                            WordAlternateMeaningsCard(
                                word = sourceText.trim(),
                                groups = meaningGroups,
                                isLoading = isLoadingMeanings,
                                onMeaningClick = { meaning ->
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Alternate Meaning", meaning))
                                    Toast.makeText(context, "Copied: $meaning", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { copyToClipboard("Translated Text", translatedText, isOutput = true) },
                                modifier = Modifier.testTag("quick_translate_copy_output_button")
                            ) {
                                Icon(
                                    imageVector = if (copiedOutput) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy translated text",
                                    tint = if (copiedOutput) Color(0xFF4ADE80) else Color(0xFFBDC1C6),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            if (copiedOutput) {
                                Text(
                                    text = "Copied!",
                                    color = Color(0xFF4ADE80),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = "Translation will appear here",
                            color = Color(0xFF5F6368),
                            fontSize = 18.sp,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(64.dp))
            }
        }

            // Reorder-style chunky draggable sidebar scrollbar (48dp touch strip + systemGestureExclusion)
            DraggableScrollStatePillScrollbar(
                scrollState = pageScrollState,
                thumbColor = Color(0xFF8AB4F8),
                trackColor = Color(0xFF4B5563),
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordAlternateMeaningsCard(
    word: String,
    groups: List<WordMeaningGroup>,
    isLoading: Boolean,
    onMeaningClick: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1F222A),
        border = BorderStroke(1.dp, Color(0xFF343844)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_translate_other_meanings_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Other meanings of \"$word\"",
                    color = Color(0xFF8AB4F8),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (isLoading) {
                    CircularProgressIndicator(
                        color = Color(0xFF8AB4F8),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (isLoading && groups.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Finding more meanings...",
                    color = Color(0xFF9AA0A6),
                    fontSize = 13.sp
                )
            } else {
                groups.forEachIndexed { idx, group ->
                    if (idx > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = Color(0xFF2C303C), thickness = 1.dp)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = group.label,
                        color = Color(0xFF9AA0A6),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        group.meanings.forEach { meaning ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF282C37),
                                border = BorderStroke(1.dp, Color(0xFF3A4050)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onMeaningClick(meaning) }
                                    .testTag("quick_translate_meaning_chip")
                            ) {
                                Text(
                                    text = meaning,
                                    color = Color(0xFFE8EAED),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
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
 * Lightweight offline Devanagari -> Romanized Hinglish helper so the Translate page shows
 * a readable pronunciation hint right below the Hindi translation, just like Google Translate.
 */
private fun devanagariToHinglish(input: String): String {
    val consonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
        'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l"
    )
    val nuktaConsonants = mapOf(
        'ड' to "r", 'ढ' to "rh", 'क' to "q", 'ख' to "kh",
        'ग' to "gh", 'ज' to "z", 'फ' to "f"
    )
    val vowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au"
    )
    val matras = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "oo",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au"
    )

    val out = StringBuilder(input.length + 16)
    val len = input.length
    var i = 0
    var hasDevanagari = false

    while (i < len) {
        val ch = input[i]
        when {
            ch in consonants -> {
                hasDevanagari = true
                val next = if (i + 1 < len) input[i + 1] else '\u0000'
                if (next == '़') {
                    out.append(nuktaConsonants[ch] ?: consonants[ch])
                    val afterNukta = if (i + 2 < len) input[i + 2] else '\u0000'
                    if (afterNukta == '्') {
                        i += 2
                    } else if (afterNukta in matras) {
                        out.append(matras[afterNukta])
                        i += 2
                    } else {
                        if (afterNukta.isLetter() && afterNukta in '\u0900'..'\u097F') out.append('a')
                        i += 1
                    }
                } else {
                    out.append(consonants[ch])
                    if (next == '्') {
                        i += 1
                    } else if (next in matras) {
                        out.append(matras[next])
                        i += 1
                    } else if (next == 'ं' || next == 'ँ') {
                        out.append("an")
                        i += 1
                    } else {
                        // Add inherent 'a' only inside a word (schwa deletion at word end)
                        val nextIsDevanagari = next in '\u0900'..'\u097F' && next != '।'
                        if (nextIsDevanagari) out.append('a')
                    }
                }
            }
            ch in vowels -> {
                hasDevanagari = true
                out.append(vowels[ch])
            }
            ch in matras -> {
                hasDevanagari = true
                out.append(matras[ch])
            }
            ch == 'ं' || ch == 'ँ' -> out.append("n")
            ch == 'ः' -> out.append("h")
            ch == '्' || ch == '़' -> Unit
            ch == '।' -> out.append('.')
            else -> out.append(ch)
        }
        i++
    }

    return if (hasDevanagari) out.toString() else ""
}
