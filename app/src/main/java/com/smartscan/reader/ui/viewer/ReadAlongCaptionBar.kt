package com.smartscan.reader.ui.viewer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.tts.ReadAlongController
import com.smartscan.reader.domain.tts.RepeatCount
import com.smartscan.reader.domain.tts.ShadowingPause
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.domain.tts.TtsVoiceSource

@Composable
fun ReadAlongCaptionBar(
    paragraphs: List<ParagraphWithSentences>,
    activeParagraph: ParagraphWithSentences?,
    activeParagraphIndex: Int,
    lastSentenceId: String?,
    ttsState: TtsPlaybackState,
    autoNext: Boolean,
    showTranslation: Boolean,
    isTranslating: Boolean,
    currentSpeed: Float,
    onPrevious: () -> Unit,
    onTogglePlayStop: () -> Unit,
    onNext: () -> Unit,
    onToggleAutoNext: () -> Unit,
    onToggleTranslation: () -> Unit,
    onToggleSpeed: () -> Unit,
    onSelectRepeatCount: (RepeatCount) -> Unit,
    onSelectShadowingPause: (ShadowingPause) -> Unit,
    onOpenDetails: () -> Unit,
    onRequestTranslate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isNonDefaultSpeed = kotlin.math.abs(currentSpeed - 1.0f) >= 0.05f
    val speedLabel = ReadAlongController.formatSpeedLabel(currentSpeed)
    val isPlayingCurrent = activeParagraph != null &&
        ttsState.isSpeaking &&
        ttsState.activeParagraphId == activeParagraph.paragraph.id
    val hasPrev = activeParagraphIndex > 0
    val hasNext = activeParagraph != null && activeParagraphIndex in 0 until (paragraphs.size - 1)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (activeParagraph == null) {
                Text(
                    text = "Chế độ Nghe trực tiếp (Read-Along)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Chạm trực tiếp vào bất kỳ khung chữ nào trên trang để nghe phát âm & hiện phụ đề song ngữ, hoặc nhấn Phát để nghe từ khổ đầu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledIconButton(
                        onClick = onTogglePlayStop,
                        enabled = paragraphs.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Bắt đầu đọc")
                    }
                    Text(
                        text = "Bắt đầu từ Khổ 1",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = autoNext,
                        onClick = onToggleAutoNext,
                        label = { Text("Tự tiếp", style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.AutoMode,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    )
                }
            } else {
                val captionText = ReadAlongController.resolveCaptionText(
                    paragraph = activeParagraph,
                    activeSentenceId = if (isPlayingCurrent) ttsState.activeSentenceId else null,
                    fallbackSentenceId = lastSentenceId
                )
                val translated = activeParagraph.paragraph.translatedText?.takeIf { it.isNotBlank() }

                // Header + index + hide/show translation + details button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (isPlayingCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        val badgeText = buildString {
                            if (ttsState.isSynthesizingAi && isPlayingCurrent) {
                                append("Đang tạo giọng AI...")
                            } else if (isPlayingCurrent && ttsState.shadowingStatusLabel != null) {
                                append(ttsState.shadowingStatusLabel)
                            } else if (isPlayingCurrent) {
                                append("Đang đọc • Khổ ${activeParagraphIndex + 1}/${paragraphs.size}")
                            } else {
                                append("Khổ ${activeParagraphIndex + 1}/${paragraphs.size}")
                            }
                            if (isPlayingCurrent && ttsState.activeVoiceSource != TtsVoiceSource.DEVICE) {
                                append(" • ${ttsState.activeVoiceSource.label}")
                            }
                        }
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isPlayingCurrent) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onToggleTranslation,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (showTranslation) {
                                    Icons.Rounded.Visibility
                                } else {
                                    Icons.Rounded.VisibilityOff
                                },
                                contentDescription = if (showTranslation) "Ẩn bản dịch" else "Hiện bản dịch",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenDetails,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Chi tiết", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                // Câu tiếng Anh đang đọc (đồng bộ theo activeSentenceId)
                Text(
                    text = captionText,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                // Bản dịch tiếng Việt (có thể ẩn để luyện nghe chay)
                if (showTranslation) {
                    when {
                        translated != null -> {
                            Text(
                                text = translated,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        isTranslating -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp
                                )
                                Text(
                                    text = "Đang dịch phụ đề tiếng Việt...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Chưa có bản dịch phụ đề.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(8.dp),
                                    onClick = onRequestTranslate
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Translate,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text("Dịch ngay", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Thanh điều khiển nhanh
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = hasPrev,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Khổ trước")
                    }
                    FilledIconButton(
                        onClick = onTogglePlayStop,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlayingCurrent) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlayingCurrent) "Dừng đọc" else "Phát"
                        )
                    }
                    IconButton(
                        onClick = onNext,
                        enabled = hasNext,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Khổ sau")
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    FilterChip(
                        selected = autoNext,
                        onClick = onToggleAutoNext,
                        label = { Text("Tự tiếp", style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.AutoMode,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    )
                    FilterChip(
                        selected = isNonDefaultSpeed,
                        onClick = onToggleSpeed,
                        label = {
                            Text(
                                text = speedLabel,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    )
                }

                // Thanh luyện Shadowing / Lặp câu (A-B Repeat)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Repeat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Lặp:",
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
                    if (ttsState.shadowingRepeat != RepeatCount.ONCE) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Nghỉ:",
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
            }
        }
    }
}
