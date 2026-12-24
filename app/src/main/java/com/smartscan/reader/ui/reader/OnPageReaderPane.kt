package com.smartscan.reader.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BorderAll
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.ocr.DocumentLanguage
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import com.smartscan.reader.domain.viewer.SentenceOverlayMapper
import com.smartscan.reader.domain.viewer.ZoomTransform
import com.smartscan.reader.ui.theme.SepiaReaderColors
import com.smartscan.reader.ui.viewer.ReaderLearningState
import java.io.File
import kotlin.math.abs

/**
 * Trình đọc giữ nguyên trang scan gốc (On-Page Interactive Sentence Reader):
 * - Hiển thị trọn vẹn trang ảnh vừa quét (hỗ trợ pinch-to-zoom, pan, double-tap).
 * - Chạm trực tiếp vào bất kỳ câu nào trên trang → bôi nổi đúng câu đó và mở ngay bảng dịch,
 *   phân tích ngữ pháp/từ vựng & thêm từ mới vào Flashcard.
 * - Có nút chuyển nhanh sang chế độ Văn bản (reflow) khi muốn đọc chữ lớn hoặc sửa nội dung OCR.
 */
@Composable
fun OnPageReaderPane(
    page: PageEntity,
    pageIndex: Int,
    totalPages: Int,
    paragraphs: List<ParagraphWithSentences>,
    readerTheme: ReaderTheme,
    defaultOcrMode: OcrMode,
    isOcrBusy: Boolean,
    ttsState: TtsPlaybackState,
    learningState: ReaderLearningState,
    detectedLanguage: DocumentLanguage,
    isSummarizing: Boolean,
    onSwitchToReflowText: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onToggleReaderTheme: () -> Unit,
    onRunPageOcr: (OcrMode) -> Unit,
    onRunAllPagesOcr: (OcrMode) -> Unit,
    onSummarizeDocument: () -> Unit,
    onSentenceTap: (SentenceEntity, ParagraphWithSentences) -> Unit,
    onStartReadPage: () -> Unit,
    onStopTts: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var showSentenceOutlines by rememberSaveable { mutableStateOf(false) }
    var ocrMenuExpanded by remember { mutableStateOf(false) }

    val sentenceHits = remember(paragraphs) {
        SentenceOverlayMapper.mapSentencesToNormalizedRects(paragraphs)
    }
    val hasInteractiveSentences = sentenceHits.isNotEmpty()
    val activeSentenceId = learningState.sentenceSheet?.sentence?.id
    val speakingSentenceId = if (ttsState.isSpeaking) ttsState.activeSentenceId else null

    val isSepia = readerTheme == ReaderTheme.SEPIA
    val activeColorScheme = if (isSepia) SepiaReaderColors else MaterialTheme.colorScheme

    MaterialTheme(colorScheme = activeColorScheme) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainer)
        ) {
            // Thanh công cụ gọn trên đầu Reader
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Chuyển Trang gốc | Văn bản
                    FilterChip(
                        selected = true,
                        onClick = {},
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
                        selected = false,
                        onClick = onSwitchToReflowText,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Article,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text("Văn bản", style = MaterialTheme.typography.labelSmall) }
                    )

                    IconButton(
                        onClick = onPreviousPage,
                        enabled = pageIndex > 0,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.NavigateBefore, contentDescription = "Trang trước")
                    }
                    Text(
                        text = "Tr.${pageIndex + 1}/$totalPages",
                        style = MaterialTheme.typography.labelMedium
                    )
                    IconButton(
                        onClick = onNextPage,
                        enabled = pageIndex < totalPages - 1,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.NavigateNext, contentDescription = "Trang sau")
                    }

                    if (hasInteractiveSentences) {
                        FilterChip(
                            selected = showSentenceOutlines,
                            onClick = { showSentenceOutlines = !showSentenceOutlines },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.BorderAll,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text("Khung câu", style = MaterialTheme.typography.labelSmall) }
                        )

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
                        } else if (detectedLanguage != DocumentLanguage.VI) {
                            TextButton(
                                onClick = onStartReadPage,
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Nghe trang")
                            }
                        }
                    }

                    TextButton(
                        onClick = onSummarizeDocument,
                        enabled = !isSummarizing && paragraphs.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        if (isSummarizing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tóm tắt...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tóm tắt AI")
                        }
                    }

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
                        label = { Text("Sepia", style = MaterialTheme.typography.labelSmall) }
                    )

                    Box {
                        TextButton(
                            onClick = { ocrMenuExpanded = true },
                            enabled = !isOcrBusy,
                            contentPadding = PaddingValues(horizontal = 8.dp)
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

            // Vùng trang scan gốc tương tác từng câu
            val paddingDp = 8.dp
            val paddingPx = with(density) { paddingDp.toPx() }
            val hitSlopPx = with(density) { 10.dp.toPx() }

            var scale by remember(page.id) { mutableFloatStateOf(1f) }
            var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
            var containerSize by remember { mutableStateOf(IntSize.Zero) }
            var loadedImageWidth by remember(page.imagePath) {
                mutableFloatStateOf(page.imageWidth.coerceAtLeast(1).toFloat())
            }
            var loadedImageHeight by remember(page.imagePath) {
                mutableFloatStateOf(page.imageHeight.coerceAtLeast(1).toFloat())
            }

            LaunchedEffect(page.id) {
                scale = 1f
                offset = Offset.Zero
            }

            val latestHits by rememberUpdatedState(sentenceHits)
            val latestImgW by rememberUpdatedState(loadedImageWidth)
            val latestImgH by rememberUpdatedState(loadedImageHeight)
            val latestOnSentenceTap by rememberUpdatedState(onSentenceTap)
            val latestHasParagraphs by rememberUpdatedState(paragraphs.isNotEmpty())
            val latestOnNotify by rememberUpdatedState(onNotify)

            val outlineFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            val outlineBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            val studiedFill = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
            val studiedUnderline = MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
            val activeFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            val activeBorder = MaterialTheme.colorScheme.primary
            val speakingFill = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.34f)
            val speakingBorder = MaterialTheme.colorScheme.tertiary

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { containerSize = it }
                        .pointerInput(page.id) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.4f
                                    }
                                },
                                onTap = { tapOffset ->
                                    if (containerSize.width <= 0 || containerSize.height <= 0) return@detectTapGestures
                                    if (latestHits.isEmpty()) {
                                        if (!latestHasParagraphs) {
                                            latestOnNotify("Trang này chưa có OCR. Hãy bấm \"Chạy OCR\" bên dưới để chạm dịch từng câu.")
                                        } else {
                                            latestOnNotify("Trang này chưa có tọa độ chữ. Bấm \"Văn bản\" hoặc chạy lại OCR Offline.")
                                        }
                                        return@detectTapGestures
                                    }
                                    val hitRegion = SentenceOverlayMapper.hitTestSentence(
                                        screenX = tapOffset.x,
                                        screenY = tapOffset.y,
                                        containerWidth = containerSize.width.toFloat(),
                                        containerHeight = containerSize.height.toFloat(),
                                        imageWidth = latestImgW,
                                        imageHeight = latestImgH,
                                        hits = latestHits,
                                        transform = ZoomTransform(
                                            scale = scale,
                                            offsetX = offset.x,
                                            offsetY = offset.y
                                        ),
                                        paddingPx = paddingPx,
                                        hitSlopPx = hitSlopPx
                                    )
                                    if (hitRegion != null) {
                                        latestOnSentenceTap(hitRegion.hit.sentence, hitRegion.hit.paragraph)
                                    }
                                }
                            )
                        }
                        .pointerInput(page.id) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var totalDrag = 0f
                                var isTransforming = false
                                do {
                                    val event = awaitPointerEvent()
                                    val pointerCount = event.changes.size
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    totalDrag += panChange.getDistance()

                                    if (pointerCount >= 2 || (scale > 1.01f && (totalDrag > touchSlop || abs(zoomChange - 1f) > 0.01f))) {
                                        isTransforming = true
                                    }
                                    if (isTransforming && (pointerCount >= 2 || scale > 1.01f)) {
                                        val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                        val (clampedX, clampedY) = OverlayCoordinateCalculator.clampOffset(
                                            offsetX = offset.x + panChange.x,
                                            offsetY = offset.y + panChange.y,
                                            containerWidth = containerSize.width.toFloat(),
                                            containerHeight = containerSize.height.toFloat(),
                                            scale = newScale
                                        )
                                        scale = newScale
                                        offset = Offset(clampedX, clampedY)
                                        event.changes.forEach { it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingDp)
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    ) {
                        val imageFile = remember(page.imagePath) { File(page.imagePath) }
                        val imageCacheKey = "${page.imagePath}_r${page.rotationDegrees}_${imageFile.lastModified()}"
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(imageFile)
                                .memoryCacheKey(imageCacheKey)
                                .diskCacheKey(imageCacheKey)
                                .crossfade(true)
                                .build(),
                            contentDescription = "Trang scan ${pageIndex + 1}",
                            contentScale = ContentScale.Fit,
                            onSuccess = { success ->
                                val intrinsic = success.painter.intrinsicSize
                                if (intrinsic.width > 0f && intrinsic.height > 0f &&
                                    intrinsic.width.isFinite() && intrinsic.height.isFinite()
                                ) {
                                    loadedImageWidth = intrinsic.width
                                    loadedImageHeight = intrinsic.height
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        if (sentenceHits.isNotEmpty()) {
                            val cornerPx = with(density) { 3.dp.toPx() }
                            val strokeNormalPx = with(density) { 1.dp.toPx() }
                            val strokeHighlightPx = with(density) { 1.8.dp.toPx() }

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val regions = SentenceOverlayMapper.computeSentenceRegions(
                                    containerWidth = size.width,
                                    containerHeight = size.height,
                                    imageWidth = loadedImageWidth,
                                    imageHeight = loadedImageHeight,
                                    hits = sentenceHits,
                                    paddingPx = 0f
                                )
                                val safeScale = scale.coerceAtLeast(1f)
                                val radius = CornerRadius(cornerPx / safeScale)
                                regions.forEach { region ->
                                    val sid = region.hit.sentence.id
                                    val isSpeaking = sid == speakingSentenceId
                                    val isSelected = sid == activeSentenceId
                                    val isStudied = region.hit.hasTranslation || region.hit.hasAnalysis

                                    if (!isSpeaking && !isSelected && !isStudied && !showSentenceOutlines) {
                                        return@forEach
                                    }

                                    region.rects.forEach { rect ->
                                        val topLeft = Offset(rect.left, rect.top)
                                        val boxSize = Size(rect.width, rect.height)
                                        when {
                                            isSpeaking -> {
                                                drawRoundRect(
                                                    color = speakingFill,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius
                                                )
                                                drawRoundRect(
                                                    color = speakingBorder,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius,
                                                    style = Stroke(width = strokeHighlightPx / safeScale)
                                                )
                                            }
                                            isSelected -> {
                                                drawRoundRect(
                                                    color = activeFill,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius
                                                )
                                                drawRoundRect(
                                                    color = activeBorder,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius,
                                                    style = Stroke(width = strokeHighlightPx / safeScale)
                                                )
                                            }
                                            isStudied -> {
                                                drawRoundRect(
                                                    color = studiedFill,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius
                                                )
                                                drawLine(
                                                    color = studiedUnderline,
                                                    start = Offset(rect.left, rect.bottom),
                                                    end = Offset(rect.right, rect.bottom),
                                                    strokeWidth = (1.5f / safeScale)
                                                )
                                            }
                                            showSentenceOutlines -> {
                                                drawRoundRect(
                                                    color = outlineFill,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius
                                                )
                                                drawRoundRect(
                                                    color = outlineBorder,
                                                    topLeft = topLeft,
                                                    size = boxSize,
                                                    cornerRadius = radius,
                                                    style = Stroke(width = strokeNormalPx / safeScale)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Nếu trang chưa có OCR, giữ nguyên ảnh trang scan và hiện thẻ hành động gọn phía dưới
                if (paragraphs.isEmpty() && page.ocrStatus != OcrStatus.PENDING) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Chạy OCR để chạm dịch từng câu trên trang",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Trang scan gốc được giữ nguyên. Sau khi OCR, bạn chỉ cần chạm trực tiếp vào câu bất kỳ để dịch, phân tích & lưu Flashcard.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onRunPageOcr(defaultOcrMode) },
                                    enabled = !isOcrBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DocumentScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("OCR trang này")
                                }
                                if (totalPages > 1) {
                                    OutlinedButton(
                                        onClick = { onRunAllPagesOcr(defaultOcrMode) },
                                        enabled = !isOcrBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("OCR $totalPages trang")
                                    }
                                }
                            }
                        }
                    }
                } else if (paragraphs.isNotEmpty() && !hasInteractiveSentences) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                        ),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Trang này chưa có tọa độ chữ. Chạy OCR Offline hoặc xem dạng Văn bản.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onSwitchToReflowText) {
                                Text("Mở Văn bản")
                            }
                        }
                    }
                }
            }

            // Thanh hướng dẫn gọn ở đáy khi sẵn sàng tương tác
            if (hasInteractiveSentences) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Chạm trực tiếp vào câu bất kỳ trên trang để dịch, phân tích & lưu Flashcard",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "${sentenceHits.size} câu",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
