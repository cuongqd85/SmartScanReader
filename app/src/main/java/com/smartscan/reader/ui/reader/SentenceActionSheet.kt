package com.smartscan.reader.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.tts.RepeatCount
import com.smartscan.reader.domain.tts.ShadowingPause
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.domain.tts.TtsVoiceSource
import com.smartscan.reader.ui.viewer.SentenceSheetUiState

private data class SentenceWordToken(
    val display: String,
    val lookupWord: String?
)

private val WORD_CLEAN_REGEX = Regex("""^[A-Za-z0-9]+(?:['’-][A-Za-z0-9]+)*$""")

private fun tokenizeSentence(sentence: String): List<SentenceWordToken> {
    return sentence.trim()
        .split(Regex("""\s+"""))
        .filter { it.isNotEmpty() }
        .map { raw ->
            val cleaned = raw.trim { ch -> !ch.isLetterOrDigit() && ch != '\'' && ch != '’' && ch != '-' }
            val lookup = cleaned.takeIf { it.isNotEmpty() && WORD_CLEAN_REGEX.matches(it) }
            SentenceWordToken(display = raw, lookupWord = lookup)
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SentenceActionSheet(
    sheetState: SentenceSheetUiState,
    ttsState: TtsPlaybackState,
    savedWordsLower: Set<String>,
    hasGeminiApiKey: Boolean,
    englishStudyAddonEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onCopyOriginal: (String) -> Unit,
    onCopyTranslation: (String) -> Unit,
    onCopyBilingual: (String, String) -> Unit,
    onRetryTranslate: () -> Unit,
    onExplainSentence: () -> Unit,
    onWordClick: (String) -> Unit,
    onClearWordLookup: () -> Unit,
    onSpeakSentence: (slow: Boolean) -> Unit,
    onSpeakWord: (String) -> Unit,
    onStopTts: () -> Unit,
    onSelectAccent: (TtsAccent) -> Unit,
    onSelectRepeatCount: (RepeatCount) -> Unit,
    onSelectShadowingPause: (ShadowingPause) -> Unit,
    onSaveVocab: (word: String, meaning: String, ipa: String, contextSentence: String) -> Unit,
    onSaveAllVocab: ((List<VocabSuggestion>, contextSentence: String) -> Unit)? = null,
    onPreviousSentence: (() -> Unit)? = null,
    onNextSentence: (() -> Unit)? = null
) {
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = remember(sheetState.sentence.text) { tokenizeSentence(sheetState.sentence.text) }
    val isSpeakingThisSentence = ttsState.isSpeaking && ttsState.activeSentenceId == sheetState.sentence.id

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = modalState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + điều hướng Câu trước / Câu sau
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Dịch, Phân tích & Flashcard",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (sheetState.totalSentences > 1) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "${sheetState.sentenceIndex + 1}/${sheetState.totalSentences}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "Chạm vào bất kỳ từ nào để tra nghĩa & chuyển nhanh sang Flashcard",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (sheetState.totalSentences > 1 && onPreviousSentence != null && onNextSentence != null) {
                        IconButton(
                            onClick = onPreviousSentence,
                            enabled = sheetState.sentenceIndex > 0,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.NavigateBefore,
                                contentDescription = "Câu trước"
                            )
                        }
                        IconButton(
                            onClick = onNextSentence,
                            enabled = sheetState.sentenceIndex < sheetState.totalSentences - 1,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.NavigateNext,
                                contentDescription = "Câu sau"
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                    }
                }
            }

            // Câu tiếng Anh tương tác theo từng từ
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tokens.forEach { token ->
                        val isSelectedWord = token.lookupWord != null &&
                            token.lookupWord.equals(sheetState.selectedWord, ignoreCase = true)
                        val isSavedFlashcard = token.lookupWord != null &&
                            savedWordsLower.contains(token.lookupWord.lowercase())
                        Surface(
                            color = when {
                                isSelectedWord -> MaterialTheme.colorScheme.primaryContainer
                                isSavedFlashcard -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                                else -> MaterialTheme.colorScheme.surface
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = when {
                                isSelectedWord -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                isSavedFlashcard -> BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f))
                                else -> null
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = token.lookupWord != null) {
                                    token.lookupWord?.let(onWordClick)
                                }
                        ) {
                            Text(
                                text = token.display,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = if (isSelectedWord || isSavedFlashcard) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = when {
                                    isSelectedWord -> MaterialTheme.colorScheme.onPrimaryContainer
                                    isSavedFlashcard -> MaterialTheme.colorScheme.onTertiaryContainer
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Thanh điều khiển phát âm TTS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isSpeakingThisSentence) {
                    FilledTonalButton(onClick = onStopTts) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Dừng đọc")
                    }
                } else {
                    FilledTonalButton(onClick = { onSpeakSentence(false) }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Nghe câu")
                    }
                }

                OutlinedButton(onClick = { onSpeakSentence(true) }) {
                    Icon(
                        Icons.Rounded.SlowMotionVideo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Chậm 0.75x")
                }

                TtsAccent.entries.forEach { accent ->
                    FilterChip(
                        selected = ttsState.accent == accent,
                        onClick = { onSelectAccent(accent) },
                        label = { Text(accent.shortLabel) }
                    )
                }
            }

            // Chế độ luyện Shadowing / Lặp câu (A-B Repeat) — chỉ hiển thị khi bật Add-on Học Tiếng Anh
            if (englishStudyAddonEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Lặp Shadowing:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        RepeatCount.entries.forEach { option ->
                            FilterChip(
                                selected = ttsState.shadowingRepeat == option,
                                onClick = { onSelectRepeatCount(option) },
                                label = { Text(option.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    if (ttsState.shadowingRepeat != RepeatCount.ONCE) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Khoảng nghỉ đọc theo:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            ShadowingPause.entries.forEach { pause ->
                                FilterChip(
                                    selected = ttsState.shadowingPause == pause,
                                    onClick = { onSelectShadowingPause(pause) },
                                    label = { Text(pause.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                    val liveStatus = when {
                        isSpeakingThisSentence && ttsState.isSynthesizingAi -> "Đang tổng hợp giọng AI..."
                        isSpeakingThisSentence && ttsState.shadowingStatusLabel != null -> buildString {
                            append(ttsState.shadowingStatusLabel)
                            if (ttsState.activeVoiceSource != TtsVoiceSource.DEVICE) {
                                append(" • ${ttsState.activeVoiceSource.label}")
                            }
                        }
                        isSpeakingThisSentence && ttsState.activeVoiceSource != TtsVoiceSource.DEVICE ->
                            "Đang phát • ${ttsState.activeVoiceSource.label}"
                        else -> null
                    }
                    if (liveStatus != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = liveStatus,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Thẻ tra từ nhanh khi chạm vào 1 từ
            if (sheetState.selectedWord != null) {
                WordLookupCard(
                    selectedWord = sheetState.selectedWord,
                    lookup = sheetState.wordLookup,
                    isLoading = sheetState.isLookingUpWord,
                    error = sheetState.wordLookupError,
                    isSaved = savedWordsLower.contains(
                        (sheetState.wordLookup?.word ?: sheetState.selectedWord).trim().lowercase()
                    ),
                    showSaveButton = true,
                    onSpeak = { word -> onSpeakWord(word) },
                    onSave = { word, meaning, ipa ->
                        onSaveVocab(word, meaning, ipa, sheetState.sentence.text)
                    },
                    onRetry = { onWordClick(sheetState.selectedWord) },
                    onClose = onClearWordLookup
                )
            }

            // Bản dịch tiếng Việt theo ngữ cảnh
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Bản dịch tiếng Việt",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            sheetState.translationProviderLabel?.let { label ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onRetryTranslate,
                            enabled = !sheetState.isTranslating,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Dịch lại",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    when {
                        sheetState.isTranslating -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Đang dịch câu theo ngữ cảnh...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        sheetState.translationError != null -> {
                            Text(
                                text = sheetState.translationError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        !sheetState.translatedText.isNullOrBlank() -> {
                            Text(
                                text = sheetState.translatedText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onCopyOriginal(sheetState.sentence.text) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy câu gốc", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                sheetState.translatedText?.let(onCopyTranslation)
                            },
                            enabled = !sheetState.translatedText.isNullOrBlank(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy bản dịch", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                sheetState.translatedText?.let { vi ->
                                    onCopyBilingual(sheetState.sentence.text, vi)
                                }
                            },
                            enabled = !sheetState.translatedText.isNullOrBlank(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy song ngữ", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Phân tích ngữ pháp & từ mới đề xuất → Flashcard (luôn sẵn sàng khi chạm câu)
            if (sheetState.explanation == null) {
                Button(
                    onClick = onExplainSentence,
                    enabled = !sheetState.isExplaining,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (sheetState.isExplaining) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang phân tích ngữ pháp & gợi ý từ mới...")
                    } else {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Phân tích ngữ pháp & gợi ý từ mới")
                    }
                }

                if (!hasGeminiApiKey && sheetState.explainError == null) {
                    Text(
                        text = "Tính năng phân tích sâu dùng AI API Key (Gemini, OpenRouter, OpenAI, Claude, Groq... trong Cài đặt).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                sheetState.explainError?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            } else {
                val explanation = sheetState.explanation
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Phân tích ngữ pháp & từ mới đề xuất",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }

                        if (explanation.grammarNotes.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "Cấu trúc ngữ pháp",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = explanation.grammarNotes,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }

                        if (explanation.keyVocabulary.isNotEmpty()) {
                            val unsavedCount = explanation.keyVocabulary.count { vocab ->
                                !savedWordsLower.contains(vocab.word.trim().lowercase())
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Từ mới đề xuất → Flashcard (${explanation.keyVocabulary.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (unsavedCount >= 2 && onSaveAllVocab != null) {
                                    FilledTonalButton(
                                        onClick = {
                                            onSaveAllVocab(
                                                explanation.keyVocabulary,
                                                sheetState.sentence.text
                                            )
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.LibraryAdd,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Lưu tất cả ($unsavedCount)",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                            explanation.keyVocabulary.forEach { vocab ->
                                val isSaved = savedWordsLower.contains(vocab.word.trim().lowercase())
                                VocabSuggestionRow(
                                    item = vocab,
                                    isSaved = isSaved,
                                    showSaveButton = true,
                                    onSpeak = { onSpeakWord(vocab.word) },
                                    onSave = {
                                        onSaveVocab(
                                            vocab.word,
                                            vocab.meaning,
                                            vocab.ipa,
                                            sheetState.sentence.text
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WordLookupCard(
    selectedWord: String,
    lookup: com.smartscan.reader.domain.translate.WordLookupResult?,
    isLoading: Boolean,
    error: String?,
    isSaved: Boolean,
    showSaveButton: Boolean = true,
    onSpeak: (String) -> Unit,
    onSave: (word: String, meaning: String, ipa: String) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = lookup?.word ?: selectedWord,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!lookup?.partOfSpeech.isNullOrBlank()) {
                        Text(
                            text = "(${lookup?.partOfSpeech})",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!lookup?.ipa.isNullOrBlank()) {
                        Text(
                            text = lookup!!.ipa,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onSpeak(lookup?.word ?: selectedWord) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Nghe từ",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Đóng tra từ",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            when {
                isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Đang tra nghĩa theo ngữ cảnh...",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                error != null -> {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = onRetry, contentPadding = PaddingValues(0.dp)) {
                        Text("Thử lại")
                    }
                }

                lookup != null -> {
                    Text(
                        text = lookup.meaning,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (lookup.usageNote.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = lookup.usageNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (showSaveButton) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = { onSave(lookup.word, lookup.meaning, lookup.ipa) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSaved) Icons.Rounded.BookmarkAdded else Icons.Rounded.Style,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isSaved) "Đã lưu Flashcard" else "+ Thêm Flashcard")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VocabSuggestionRow(
    item: VocabSuggestion,
    isSaved: Boolean,
    showSaveButton: Boolean = true,
    onSpeak: () -> Unit,
    onSave: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.word,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (item.partOfSpeech.isNotBlank()) {
                            Text(
                                text = "(${item.partOfSpeech})",
                                style = MaterialTheme.typography.labelSmall,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (item.ipa.isNotBlank()) {
                        Text(
                            text = item.ipa,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSpeak, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Nghe ${item.word}",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (showSaveButton) {
                        FilledTonalButton(
                            onClick = onSave,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (isSaved) Icons.Rounded.BookmarkAdded else Icons.Rounded.Style,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isSaved) "Đã lưu" else "+ Flashcard",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )
            Text(
                text = item.meaning,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
