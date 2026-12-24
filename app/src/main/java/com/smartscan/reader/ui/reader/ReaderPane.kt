package com.smartscan.reader.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.GTranslate
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.ocr.DocumentLanguage
import com.smartscan.reader.domain.tts.RepeatCount
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.ui.theme.SepiaReaderColors
import com.smartscan.reader.ui.viewer.ReaderLearningState
import kotlin.math.roundToInt

@Composable
fun ReaderPane(
    page: PageEntity,
    pageIndex: Int,
    totalPages: Int,
    paragraphs: List<ParagraphWithSentences>,
    fontSizeSp: Float,
    readerTheme: ReaderTheme = ReaderTheme.DEFAULT,
    defaultOcrMode: OcrMode,
    hasGeminiApiKey: Boolean,
    hasTextAiProvider: Boolean = hasGeminiApiKey,
    isOcrBusy: Boolean,
    englishStudyAddonEnabled: Boolean = true,
    ttsState: TtsPlaybackState,
    learningState: ReaderLearningState,
    detectedLanguage: DocumentLanguage = DocumentLanguage.UNKNOWN,
    aiSummary: String = "",
    isSummarizing: Boolean = false,
    summaryError: String? = null,
    onSummarizeDocument: () -> Unit = {},
    onDismissSummaryError: () -> Unit = {},
    onOpenExportSheet: () -> Unit = {},
    onSwitchToOriginalPage: (() -> Unit)? = null,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onToggleReaderTheme: () -> Unit = {},
    onRunPageOcr: (OcrMode) -> Unit,
    onRunAllPagesOcr: (OcrMode) -> Unit,
    onEditParagraph: (paragraphId: String, newText: String) -> Unit,
    onToggleBilingualMode: () -> Unit,
    onTranslateParagraph: (paragraphId: String, text: String) -> Unit,
    onTranslatePage: () -> Unit,
    onOpenSentenceSheet: (SentenceEntity, ParagraphWithSentences) -> Unit,
    onToggleSpeakParagraph: (ParagraphWithSentences) -> Unit,
    onStopTts: () -> Unit,
    onCycleShadowingRepeat: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var editingTarget by remember { mutableStateOf<Pair<Int, ParagraphWithSentences>?>(null) }
    var selectedModeForRun by remember(defaultOcrMode) { mutableStateOf(defaultOcrMode) }
    var ocrMenuExpanded by remember { mutableStateOf(false) }
    var showParagraphCards by rememberSaveable { mutableStateOf(false) }

    val fullPageText = remember(paragraphs) { OcrRepository.buildPageText(paragraphs) }
    val activeSheet = learningState.sentenceSheet
    val isSepia = readerTheme == ReaderTheme.SEPIA
    val isVietnameseDoc = detectedLanguage == DocumentLanguage.VI
    val baseColorScheme = MaterialTheme.colorScheme
    val activeColorScheme = if (isSepia) SepiaReaderColors else baseColorScheme

    MaterialTheme(colorScheme = activeColorScheme) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        // Thanh điều khiển Reader: chuyển trang, song ngữ, dịch trang, Sepia, cỡ chữ, copy, OCR
        Surface(
            color = if (isSepia) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (onSwitchToOriginalPage != null) {
                    FilterChip(
                        selected = false,
                        onClick = onSwitchToOriginalPage,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text("Trang gốc", style = MaterialTheme.typography.labelSmall) }
                    )
                    FilterChip(
                        selected = true,
                        onClick = {},
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Article,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text("Văn bản", style = MaterialTheme.typography.labelSmall) }
                    )
                }

                IconButton(
                    onClick = onPreviousPage,
                    enabled = pageIndex > 0,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.NavigateBefore,
                        contentDescription = "Trang trước"
                    )
                }
                Text(
                    text = "Tr.${pageIndex + 1}/$totalPages",
                    style = MaterialTheme.typography.labelLarge
                )
                IconButton(
                    onClick = onNextPage,
                    enabled = pageIndex < totalPages - 1,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.NavigateNext,
                        contentDescription = "Trang sau"
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                if (isVietnameseDoc) {
                    // Hồ sơ Tiếng Việt: ưu tiên Tóm tắt AI 1 chạm, Copy, Xuất Searchable PDF / Cloud
                    FilterChip(
                        selected = aiSummary.isNotBlank() || isSummarizing,
                        onClick = onSummarizeDocument,
                        enabled = !isSummarizing && (paragraphs.isNotEmpty() || aiSummary.isNotBlank()),
                        leadingIcon = {
                            if (isSummarizing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        },
                        label = { Text(if (isSummarizing) "Đang tóm tắt..." else "Tóm tắt AI") }
                    )
                    TextButton(
                        onClick = {
                            copyTextToClipboard(context, "Trang ${pageIndex + 1}", fullPageText)
                            onNotify("Đã copy toàn bộ trang ${pageIndex + 1}")
                        },
                        enabled = fullPageText.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy trang")
                    }
                    TextButton(
                        onClick = onOpenExportSheet,
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("PDF / Cloud")
                    }
                }

                FilterChip(
                    selected = learningState.bilingualMode,
                    onClick = onToggleBilingualMode,
                    enabled = paragraphs.isNotEmpty(),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.GTranslate,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Song ngữ") }
                )

                TextButton(
                    onClick = onTranslatePage,
                    enabled = paragraphs.isNotEmpty() && !learningState.isTranslatingPage,
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    if (learningState.isTranslatingPage) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Đang dịch...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Dịch trang")
                    }
                }

                if (!isVietnameseDoc) {
                    // Hồ sơ Tiếng Anh / mặc định: giữ trọn trải nghiệm học tiếng Anh + thêm nút Tóm tắt tiện tra cứu
                    TextButton(
                        onClick = onSummarizeDocument,
                        enabled = !isSummarizing && paragraphs.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        if (isSummarizing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Đang tóm tắt...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tóm tắt")
                        }
                    }
                }

                if (ttsState.isSpeaking) {
                    TextButton(
                        onClick = onStopTts,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Dừng đọc", color = MaterialTheme.colorScheme.tertiary)
                    }
                }

                if (englishStudyAddonEnabled) {
                    FilterChip(
                        selected = ttsState.shadowingRepeat != RepeatCount.ONCE,
                        onClick = onCycleShadowingRepeat,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text("Lặp ${ttsState.shadowingRepeat.label}") }
                    )
                }

                FilterChip(
                    selected = showParagraphCards,
                    onClick = { showParagraphCards = !showParagraphCards },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.ViewAgenda,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    label = { Text(if (showParagraphCards) "Thẻ khổ" else "Liền mạch") }
                )

                FilterChip(
                    selected = isSepia,
                    onClick = onToggleReaderTheme,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    label = { Text("Sepia") }
                )

                TextButton(
                    onClick = { onFontSizeChange(fontSizeSp - 1f) },
                    enabled = fontSizeSp > SettingsDataStore.MIN_READER_FONT_SIZE_SP,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("A-")
                }
                Text(
                    text = "${fontSizeSp.roundToInt()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onFontSizeChange(fontSizeSp + 1f) },
                    enabled = fontSizeSp < SettingsDataStore.MAX_READER_FONT_SIZE_SP,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("A+")
                }

                if (!isVietnameseDoc) {
                    TextButton(
                        onClick = {
                            copyTextToClipboard(context, "Trang ${pageIndex + 1}", fullPageText)
                            onNotify("Đã copy toàn bộ trang ${pageIndex + 1}")
                        },
                        enabled = fullPageText.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy trang")
                    }
                }

                Box {
                    TextButton(
                        onClick = { ocrMenuExpanded = true },
                        enabled = !isOcrBusy,
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("OCR")
                    }
                    DropdownMenu(
                        expanded = ocrMenuExpanded,
                        onDismissRequest = { ocrMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Quét lại trang (Offline)") },
                            leadingIcon = { Icon(Icons.Rounded.DocumentScanner, contentDescription = null) },
                            onClick = {
                                ocrMenuExpanded = false
                                onRunPageOcr(OcrMode.MLKIT_OFFLINE)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Quét lại trang (AI Pro)") },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                            onClick = {
                                ocrMenuExpanded = false
                                onRunPageOcr(OcrMode.GEMINI_PRO)
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("OCR tất cả ($totalPages trang) • Offline") },
                            onClick = {
                                ocrMenuExpanded = false
                                onRunAllPagesOcr(OcrMode.MLKIT_OFFLINE)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("OCR tất cả ($totalPages trang) • AI Pro") },
                            onClick = {
                                ocrMenuExpanded = false
                                onRunAllPagesOcr(OcrMode.GEMINI_PRO)
                            }
                        )
                    }
                }
            }
        }

        // Thanh trạng thái lặp Shadowing khi đang đọc khổ trong Reader
        if (englishStudyAddonEnabled) {
            ttsState.shadowingStatusLabel?.takeIf { ttsState.isSpeaking }?.let { statusLabel ->
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Shadowing: $statusLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = "Nghỉ ${ttsState.shadowingPause.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        // Nội dung chính
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                page.ocrStatus == OcrStatus.PENDING && paragraphs.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Đang nhận dạng văn bản...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                paragraphs.isEmpty() -> {
                    ReaderEmptyState(
                        pageIndex = pageIndex,
                        totalPages = totalPages,
                        ocrStatus = page.ocrStatus,
                        selectedMode = selectedModeForRun,
                        hasGeminiApiKey = hasGeminiApiKey,
                        isOcrBusy = isOcrBusy,
                        englishStudyAddonEnabled = englishStudyAddonEnabled,
                        onModeChange = { selectedModeForRun = it },
                        onRunPageOcr = { onRunPageOcr(selectedModeForRun) },
                        onRunAllPagesOcr = { onRunAllPagesOcr(selectedModeForRun) }
                    )
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = 12.dp,
                            bottom = 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item(key = "ocr_source_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val sourceLabel = OcrSource.displayLabel(page.ocrSource)
                                val langTag = when (detectedLanguage) {
                                    DocumentLanguage.VI -> " • VI"
                                    DocumentLanguage.EN -> " • EN"
                                    DocumentLanguage.UNKNOWN -> ""
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Text(
                                        text = "$sourceLabel$langTag • ${paragraphs.size} khổ",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = when {
                                        isVietnameseDoc -> "Hồ sơ Tiếng Việt • Chạm khổ để copy"
                                        !englishStudyAddonEnabled -> "Chạm câu để dịch nhanh hoặc copy"
                                        else -> "Chạm câu để dịch, nghe & học từ"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (aiSummary.isNotBlank() || isSummarizing || !summaryError.isNullOrBlank() || isVietnameseDoc) {
                            item(key = "ai_summary_card") {
                                AiSummaryHeaderCard(
                                    detectedLanguage = detectedLanguage,
                                    summary = aiSummary,
                                    isSummarizing = isSummarizing,
                                    errorMessage = summaryError,
                                    hasAiProvider = hasTextAiProvider,
                                    onSummarize = onSummarizeDocument,
                                    onCopySummary = {
                                        copyTextToClipboard(context, "Tóm tắt AI", aiSummary)
                                        onNotify("Đã copy bản tóm tắt AI")
                                    },
                                    onDismissError = onDismissSummaryError
                                )
                            }
                        }

                        if (showParagraphCards) {
                            itemsIndexed(
                                items = paragraphs,
                                key = { _, item -> item.paragraph.id }
                            ) { idx, item ->
                                val isSpeakingThisParagraph = ttsState.isSpeaking &&
                                    ttsState.activeParagraphId == item.paragraph.id
                                ParagraphCard(
                                    paragraphIndex = idx,
                                    item = item,
                                    fontSizeSp = fontSizeSp,
                                    selectedSentenceId = activeSheet?.sentence?.id,
                                    speakingSentenceId = if (ttsState.isSpeaking) ttsState.activeSentenceId else null,
                                    isSpeakingParagraph = isSpeakingThisParagraph,
                                    bilingualMode = learningState.bilingualMode,
                                    isTranslating = learningState.translatingParagraphIds.contains(item.paragraph.id),
                                    onSentenceClick = { sentence ->
                                        onOpenSentenceSheet(sentence, item)
                                    },
                                    onCopyParagraph = { text ->
                                        copyTextToClipboard(context, "Khổ ${idx + 1}", text)
                                        onNotify("Đã copy khổ ${idx + 1}")
                                    },
                                    onCopyTranslation = { viText ->
                                        copyTextToClipboard(context, "Bản dịch khổ ${idx + 1}", viText)
                                        onNotify("Đã copy bản dịch khổ ${idx + 1}")
                                    },
                                    onTranslateParagraph = {
                                        onTranslateParagraph(item.paragraph.id, item.paragraph.text)
                                    },
                                    onToggleSpeakParagraph = {
                                        onToggleSpeakParagraph(item)
                                    },
                                    onEditParagraph = { target ->
                                        editingTarget = idx to target
                                    }
                                )
                            }
                        } else {
                            item(key = "continuous_page_sheet") {
                                ContinuousPageTextSheet(
                                    paragraphs = paragraphs,
                                    fontSizeSp = fontSizeSp,
                                    selectedSentenceId = activeSheet?.sentence?.id,
                                    speakingSentenceId = if (ttsState.isSpeaking) ttsState.activeSentenceId else null,
                                    bilingualMode = learningState.bilingualMode,
                                    onSentenceClick = onOpenSentenceSheet
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingTarget?.let { (idx, target) ->
        EditParagraphDialog(
            paragraphNumber = idx + 1,
            initialText = target.paragraph.text,
            onConfirm = { newText ->
                editingTarget = null
                onEditParagraph(target.paragraph.id, newText)
            },
            onDismiss = { editingTarget = null }
        )
    }
    }
}

@Composable
private fun ReaderEmptyState(
    pageIndex: Int,
    totalPages: Int,
    ocrStatus: String,
    selectedMode: OcrMode,
    hasGeminiApiKey: Boolean,
    hasTextAiProvider: Boolean = hasGeminiApiKey,
    isOcrBusy: Boolean,
    englishStudyAddonEnabled: Boolean = true,
    onModeChange: (OcrMode) -> Unit,
    onRunPageOcr: () -> Unit,
    onRunAllPagesOcr: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = when (ocrStatus) {
                        OcrStatus.DONE -> "Không phát hiện chữ trên trang ${pageIndex + 1}"
                        OcrStatus.ERROR -> "Lần OCR trước gặp lỗi"
                        else -> "Trang ${pageIndex + 1} chưa được tách văn bản"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (englishStudyAddonEnabled) {
                        "Chạy OCR để đọc mượt dạng sách, dịch song ngữ từng câu/khổ, nghe phát âm TTS và lưu từ vựng."
                    } else {
                        "Chạy OCR để đọc văn bản sạch, copy từng câu/khổ, tóm tắt AI, dịch nhanh và xuất Searchable PDF."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OcrMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { onModeChange(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }

                if (selectedMode == OcrMode.GEMINI_PRO && !hasGeminiApiKey) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Cần cấu hình AI Provider hỗ trợ Vision trong Cài đặt để dùng AI Pro.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onRunPageOcr,
                    enabled = !isOcrBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Chạy OCR trang này")
                }

                if (totalPages > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRunAllPagesOcr,
                        enabled = !isOcrBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("OCR toàn bộ ($totalPages trang)")
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSummaryHeaderCard(
    detectedLanguage: DocumentLanguage,
    summary: String,
    isSummarizing: Boolean,
    errorMessage: String?,
    hasAiProvider: Boolean,
    onSummarize: () -> Unit,
    onCopySummary: () -> Unit,
    onDismissError: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (detectedLanguage == DocumentLanguage.VI) {
                            "Tóm tắt nhanh hồ sơ Tiếng Việt"
                        } else {
                            "Tóm tắt tài liệu bằng AI"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                if (summary.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(onClick = onCopySummary, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy tóm tắt",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onSummarize,
                            enabled = !isSummarizing,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Tóm tắt lại",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            when {
                isSummarizing -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "AI đang đọc và tóm tắt nội dung tài liệu...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                !errorMessage.isNullOrBlank() -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissError, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Đóng lỗi",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onSummarize,
                        enabled = !isSummarizing,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("Thử lại", style = MaterialTheme.typography.labelMedium)
                    }
                }

                summary.isNotBlank() -> {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                else -> {
                    Text(
                        text = if (hasAiProvider) {
                            "Nhấn 1 chạm để AI rút gọn ý chính, số hiệu và mốc thời gian quan trọng."
                        } else {
                            "Thêm API Key trong Cài đặt để bật tóm tắt nhanh bằng AI (Gemini / OpenRouter / Groq...)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onSummarize,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Tóm tắt nhanh bằng AI")
                    }
                }
            }
        }
    }
}

private data class ContinuousSentenceSpan(
    val sentence: SentenceEntity,
    val paragraph: ParagraphWithSentences,
    val start: Int,
    val end: Int
)

/**
 * Hiển thị toàn trang văn bản liền mạch như 1 trang sách (không tách vụn từng thẻ 1 câu).
 * Chạm vào bất kỳ câu nào trên trang đều bôi sáng và mở bảng dịch, phân tích & lưu Flashcard.
 */
@Composable
private fun ContinuousPageTextSheet(
    paragraphs: List<ParagraphWithSentences>,
    fontSizeSp: Float,
    selectedSentenceId: String?,
    speakingSentenceId: String?,
    bilingualMode: Boolean,
    onSentenceClick: (SentenceEntity, ParagraphWithSentences) -> Unit
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val speakingBg = MaterialTheme.colorScheme.tertiaryContainer
    val speakingFg = MaterialTheme.colorScheme.onTertiaryContainer
    val bodyColor = MaterialTheme.colorScheme.onSurface

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            paragraphs.forEach { item ->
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
                    val ranges = mutableListOf<ContinuousSentenceSpan>()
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
                                    isSpeaking -> withStyle(
                                        SpanStyle(
                                            background = speakingBg,
                                            color = speakingFg,
                                            fontWeight = FontWeight.Medium
                                        )
                                    ) { append(sentence.text) }
                                    isSelected -> withStyle(
                                        SpanStyle(
                                            background = highlightBg,
                                            color = highlightFg,
                                            fontWeight = FontWeight.Medium
                                        )
                                    ) { append(sentence.text) }
                                    else -> withStyle(SpanStyle(color = bodyColor)) {
                                        append(sentence.text)
                                    }
                                }
                                ranges += ContinuousSentenceSpan(sentence, item, start, length)
                            }
                        }
                    }
                    built to ranges
                }

                var layoutResult by remember(annotatedText) { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    text = annotatedText,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = FontFamily.Serif,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.6f).sp
                    ),
                    onTextLayout = { layoutResult = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(spanRanges) {
                            detectTapGestures { tapOffset ->
                                val layout = layoutResult ?: return@detectTapGestures
                                val line = layout.getLineForVerticalPosition(tapOffset.y)
                                if (tapOffset.x < layout.getLineLeft(line) || tapOffset.x > layout.getLineRight(line)) {
                                    return@detectTapGestures
                                }
                                val charIndex = layout.getOffsetForPosition(tapOffset)
                                val hit = spanRanges.firstOrNull { charIndex in it.start until it.end }
                                    ?: return@detectTapGestures
                                onSentenceClick(hit.sentence, hit.paragraph)
                            }
                        }
                )

                val translated = item.paragraph.translatedText?.takeIf { it.isNotBlank() }
                if (bilingualMode && translated != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = translated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = (fontSizeSp - 1f).coerceAtLeast(13f).sp,
                                lineHeight = ((fontSizeSp - 1f).coerceAtLeast(13f) * 1.5f).sp
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
