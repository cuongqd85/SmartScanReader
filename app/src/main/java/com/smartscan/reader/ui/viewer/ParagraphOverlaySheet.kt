package com.smartscan.reader.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.tts.TtsPlaybackState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParagraphOverlaySheet(
    paragraphIndex: Int,
    item: ParagraphWithSentences,
    isTranslating: Boolean,
    ttsState: TtsPlaybackState,
    englishStudyAddonEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onTranslateParagraph: (forceRefresh: Boolean) -> Unit,
    onToggleSpeakParagraph: () -> Unit,
    onSpeakSentence: (SentenceEntity) -> Unit,
    onStopTts: () -> Unit,
    onCopyText: (label: String, text: String, successMessage: String) -> Unit,
    onOpenSentenceAnalysis: (SentenceEntity, autoExplain: Boolean) -> Unit
) {
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedSentenceId by remember(item.paragraph.id) {
        mutableStateOf(item.sentences.firstOrNull()?.id)
    }

    val selectedSentence = item.sentences.firstOrNull { it.id == selectedSentenceId }
        ?: item.sentences.firstOrNull()
    val translatedText = item.paragraph.translatedText?.takeIf { it.isNotBlank() }
    val isSpeakingThisParagraph = ttsState.isSpeaking &&
        ttsState.activeParagraphId == item.paragraph.id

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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (item.sentences.isNotEmpty()) {
                            "Khổ ${paragraphIndex + 1} • ${item.sentences.size} câu"
                        } else {
                            "Khổ ${paragraphIndex + 1}"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (englishStudyAddonEnabled) {
                            "Chạm vào từng câu để chọn, nghe hoặc phân tích ngữ pháp"
                        } else {
                            "Chạm vào từng câu để chọn, copy hoặc dịch nhanh"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                }
            }

            // Văn bản gốc tiếng Anh (cho phép chọn từng câu)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (item.sentences.isEmpty()) {
                        Text(
                            text = item.paragraph.text,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontFamily = FontFamily.Serif
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        item.sentences.forEachIndexed { idx, sentence ->
                            val isSelected = sentence.id == selectedSentence?.id
                            val isSpeakingThisSentence = ttsState.isSpeaking &&
                                ttsState.activeSentenceId == sentence.id
                            val containerColor = when {
                                isSpeakingThisSentence -> MaterialTheme.colorScheme.tertiaryContainer
                                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                else -> MaterialTheme.colorScheme.surface
                            }
                            val border = if (isSelected || isSpeakingThisSentence) {
                                BorderStroke(
                                    width = 1.dp,
                                    color = if (isSpeakingThisSentence) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                            } else {
                                null
                            }

                            Surface(
                                color = containerColor,
                                shape = RoundedCornerShape(10.dp),
                                border = border,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedSentenceId = sentence.id }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = sentence.text,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = FontFamily.Serif
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Hàng nút TTS nhanh
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isSpeakingThisParagraph) {
                    FilledTonalButton(onClick = onStopTts) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Dừng đọc")
                    }
                } else {
                    FilledTonalButton(onClick = onToggleSpeakParagraph) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Nghe cả khổ")
                    }
                }

                if (selectedSentence != null) {
                    OutlinedButton(onClick = { onSpeakSentence(selectedSentence) }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Nghe câu đang chọn")
                    }
                    OutlinedButton(
                        onClick = {
                            onCopyText(
                                "Câu tiếng Anh",
                                selectedSentence.text,
                                "Đã copy câu đang chọn"
                            )
                        }
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy câu")
                    }
                }
            }

            // Bản dịch tiếng Việt của khổ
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
                        Text(
                            text = "Bản dịch tiếng Việt",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        IconButton(
                            onClick = { onTranslateParagraph(translatedText != null) },
                            enabled = !isTranslating,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (translatedText != null) {
                                    Icons.Rounded.Refresh
                                } else {
                                    Icons.Rounded.Translate
                                },
                                contentDescription = if (translatedText != null) "Dịch lại khổ" else "Dịch khổ",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    when {
                        isTranslating && translatedText == null -> {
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
                                    text = "Đang dịch khổ văn...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        translatedText != null -> {
                            Text(
                                text = translatedText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        else -> {
                            Text(
                                text = "Khổ này chưa có bản dịch. Nhấn nút bên dưới để dịch nhanh (Gemini / Offline).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(
                                onClick = { onTranslateParagraph(false) },
                                enabled = !isTranslating
                            ) {
                                Icon(
                                    Icons.Rounded.Translate,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Dịch khổ này")
                            }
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
                            onClick = {
                                onCopyText(
                                    "Khổ ${paragraphIndex + 1}",
                                    item.paragraph.text,
                                    "Đã copy khổ tiếng Anh"
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy gốc", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                translatedText?.let {
                                    onCopyText(
                                        "Bản dịch khổ ${paragraphIndex + 1}",
                                        it,
                                        "Đã copy bản dịch tiếng Việt"
                                    )
                                }
                            },
                            enabled = translatedText != null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy dịch", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                translatedText?.let { vi ->
                                    onCopyText(
                                        "Song ngữ Anh - Việt",
                                        "${item.paragraph.text}\n$vi",
                                        "Đã copy song ngữ Anh – Việt"
                                    )
                                }
                            },
                            enabled = translatedText != null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy song ngữ", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Nút mở phân tích sâu câu đang chọn (hoặc dịch nhanh khi tắt Add-on Học Tiếng Anh)
            if (selectedSentence != null) {
                Button(
                    onClick = { onOpenSentenceAnalysis(selectedSentence, englishStudyAddonEnabled) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (englishStudyAddonEnabled) {
                            Icons.Rounded.AutoAwesome
                        } else {
                            Icons.Rounded.Translate
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (englishStudyAddonEnabled) {
                            "Phân tích câu & tra từ vựng"
                        } else {
                            "Dịch nhanh & copy câu"
                        }
                    )
                }
            }
        }
    }
}
