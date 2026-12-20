package com.smartscan.reader.ui.reader

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences

private data class SentenceSpanRange(
    val sentence: SentenceEntity,
    val start: Int,
    val end: Int
)

@Composable
fun ParagraphCard(
    paragraphIndex: Int,
    item: ParagraphWithSentences,
    fontSizeSp: Float,
    selectedSentenceId: String?,
    speakingSentenceId: String?,
    isSpeakingParagraph: Boolean,
    bilingualMode: Boolean,
    isTranslating: Boolean,
    onSentenceClick: (SentenceEntity) -> Unit,
    onCopyParagraph: (String) -> Unit,
    onCopyTranslation: (String) -> Unit,
    onTranslateParagraph: () -> Unit,
    onToggleSpeakParagraph: () -> Unit,
    onEditParagraph: (ParagraphWithSentences) -> Unit,
    modifier: Modifier = Modifier
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val speakingBg = MaterialTheme.colorScheme.tertiaryContainer
    val speakingFg = MaterialTheme.colorScheme.onTertiaryContainer
    val bodyColor = MaterialTheme.colorScheme.onSurface

    val sentences = item.sentences
    val (annotatedText, spanRanges) = remember(
        item.paragraph.text,
        sentences,
        selectedSentenceId,
        speakingSentenceId,
        highlightBg,
        highlightFg,
        speakingBg,
        speakingFg,
        bodyColor
    ) {
        val ranges = mutableListOf<SentenceSpanRange>()
        val built = buildAnnotatedString {
            if (sentences.isEmpty()) {
                append(item.paragraph.text)
            } else {
                sentences.forEachIndexed { idx, sentence ->
                    if (idx > 0) append(" ")
                    val start = length
                    val isSpeaking = sentence.id == speakingSentenceId
                    val isSelected = sentence.id == selectedSentenceId
                    when {
                        isSpeaking -> {
                            withStyle(
                                SpanStyle(
                                    background = speakingBg,
                                    color = speakingFg,
                                    fontWeight = FontWeight.Medium
                                )
                            ) {
                                append(sentence.text)
                            }
                        }
                        isSelected -> {
                            withStyle(
                                SpanStyle(
                                    background = highlightBg,
                                    color = highlightFg,
                                    fontWeight = FontWeight.Medium
                                )
                            ) {
                                append(sentence.text)
                            }
                        }
                        else -> {
                            withStyle(SpanStyle(color = bodyColor)) {
                                append(sentence.text)
                            }
                        }
                    }
                    ranges.add(SentenceSpanRange(sentence = sentence, start = start, end = length))
                }
            }
        }
        built to ranges
    }

    var textLayoutResult by remember(annotatedText) { mutableStateOf<TextLayoutResult?>(null) }
    val translatedText = item.paragraph.translatedText

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (sentences.isNotEmpty()) {
                        "Khổ ${paragraphIndex + 1} • ${sentences.size} câu"
                    } else {
                        "Khổ ${paragraphIndex + 1}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleSpeakParagraph,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (isSpeakingParagraph) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = if (isSpeakingParagraph) "Dừng đọc khổ" else "Đọc cả khổ",
                            tint = if (isSpeakingParagraph) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onTranslateParagraph,
                        enabled = !isTranslating,
                        modifier = Modifier.size(34.dp)
                    ) {
                        if (isTranslating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = "Dịch cả khổ ${paragraphIndex + 1}",
                                tint = if (!translatedText.isNullOrBlank()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { onEditParagraph(item) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Chỉnh sửa khổ ${paragraphIndex + 1}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { onCopyParagraph(item.paragraph.text) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy khổ ${paragraphIndex + 1}",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = annotatedText,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = FontFamily.Serif,
                    fontSize = fontSizeSp.sp,
                    lineHeight = (fontSizeSp * 1.55f).sp
                ),
                onTextLayout = { textLayoutResult = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp)
                    .pointerInput(spanRanges) {
                        detectTapGestures { tapOffset ->
                            val layout = textLayoutResult ?: return@detectTapGestures
                            val line = layout.getLineForVerticalPosition(tapOffset.y)
                            val lineLeft = layout.getLineLeft(line)
                            val lineRight = layout.getLineRight(line)
                            if (tapOffset.x < lineLeft || tapOffset.x > lineRight) {
                                return@detectTapGestures
                            }
                            val charIndex = layout.getOffsetForPosition(tapOffset)
                            val hit = spanRanges.firstOrNull { charIndex in it.start until it.end }
                                ?: return@detectTapGestures
                            onSentenceClick(hit.sentence)
                        }
                    }
            )

            // Khối bản dịch tiếng Việt khi bật chế độ Song ngữ
            if (bilingualMode && (!translatedText.isNullOrBlank() || isTranslating)) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        if (isTranslating && translatedText.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Đang dịch khổ văn...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (!translatedText.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = translatedText,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = (fontSizeSp - 1f).coerceAtLeast(13f).sp,
                                        lineHeight = ((fontSizeSp - 1f).coerceAtLeast(13f) * 1.5f).sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onCopyTranslation(translatedText) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy bản dịch khổ",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
