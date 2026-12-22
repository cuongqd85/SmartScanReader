package com.smartscan.reader.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.smartscan.reader.domain.scanner.BookReadingDirection
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Hộp thoại Tách đôi trang sách mở ngang (dùng chung cho cả tách 1 trang trong `DocumentDetailScreen`
 * và tách hàng loạt 1..N tờ đôi từ `LibraryScreen`).
 * - Đường chia dọc màu nổi kéo chỉnh vị trí gáy (`0.25f..0.75f`).
 * - Chọn hướng đọc (Trái → Phải / Phải → Trái), biên gáy (`gutterMargin`), và bật Auto-Deskew từng nửa.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookSplitDialog(
    previewImageFile: File,
    spreadCount: Int = 1,
    initialOptions: BookSplitOptions = BookSplitOptions(),
    onConfirm: (BookSplitOptions) -> Unit,
    onDismiss: () -> Unit
) {
    val density = LocalDensity.current

    var previewBitmap by remember(previewImageFile.absolutePath) { mutableStateOf<Bitmap?>(null) }
    var imageBitmap by remember(previewImageFile.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
    var isLoading by remember(previewImageFile.absolutePath) { mutableStateOf(true) }
    var loadError by remember(previewImageFile.absolutePath) { mutableStateOf<String?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    var splitRatio by remember {
        mutableFloatStateOf(initialOptions.clamped().splitRatio)
    }
    var readingDirection by remember {
        mutableStateOf(initialOptions.readingDirection)
    }
    var gutterMarginRatio by remember {
        mutableFloatStateOf(initialOptions.clamped().gutterMarginRatio)
    }
    var autoDeskewEachHalf by remember {
        mutableStateOf(initialOptions.autoDeskewEachHalf)
    }

    LaunchedEffect(previewImageFile.absolutePath, previewImageFile.lastModified()) {
        isLoading = true
        loadError = null
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                ImageFilterProcessor.decodeSampledBitmap(previewImageFile, maxDimension = 1280)
            }
        }
        loaded.onSuccess { bmp ->
            val old = previewBitmap
            previewBitmap = bmp
            imageBitmap = bmp.asImageBitmap()
            if (old != null && !old.isRecycled && old !== bmp) old.recycle()
        }.onFailure { err ->
            loadError = err.message ?: "Không thể tải ảnh trang đôi."
        }
        isLoading = false
    }

    DisposableEffect(previewImageFile.absolutePath) {
        onDispose {
            val bmp = previewBitmap
            previewBitmap = null
            imageBitmap = null
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
        }
    }

    val safeSpreadCount = spreadCount.coerceAtLeast(1)
    val confirmLabel = if (safeSpreadCount > 1) {
        "Tách $safeSpreadCount tờ → ${safeSpreadCount * 2} trang"
    } else {
        "Tách thành 2 trang"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Hủy")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Tách đôi trang sách",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (safeSpreadCount > 1) {
                                    "Kéo đường chia gáy • Áp dụng cho $safeSpreadCount tờ đôi"
                                } else {
                                    "Kéo đường chia màu nổi đúng giữa gáy sách"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(
                        onClick = { splitRatio = BookSplitOptions.DEFAULT_SPLIT_RATIO },
                        enabled = abs(splitRatio - 0.5f) > 0.005f,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("50%")
                    }
                }

                // Khung xem trước ảnh đôi & kéo đường chia dọc
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0E1117))
                        .onSizeChanged { canvasSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isLoading -> CircularProgressIndicator()
                        loadError != null || imageBitmap == null -> {
                            Text(
                                text = loadError ?: "Không thể hiển thị ảnh.",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                        else -> {
                            val bmp = imageBitmap!!
                            val padPx = with(density) { 16.dp.toPx() }
                            val imageRect = remember(canvasSize, bmp.width, bmp.height, padPx) {
                                computeBookPreviewRect(
                                    containerWidth = canvasSize.width.toFloat(),
                                    containerHeight = canvasSize.height.toFloat(),
                                    imageWidth = bmp.width.toFloat(),
                                    imageHeight = bmp.height.toFloat(),
                                    paddingPx = padPx
                                )
                            }
                            val latestRect by rememberUpdatedState(imageRect)
                            val dividerColor = Color(0xFFFF6D00)
                            val trimBandColor = Color(0xFFEF4444).copy(alpha = 0.28f)
                            val overlapLineColor = Color(0xFF38BDF8)

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp) {
                                        detectHorizontalDragGestures { change, dragAmount ->
                                            val rect = latestRect
                                            if (rect.width <= 1f) return@detectHorizontalDragGestures
                                            change.consume()
                                            splitRatio = (splitRatio + dragAmount / rect.width)
                                                .coerceIn(
                                                    BookSplitOptions.MIN_SPLIT_RATIO,
                                                    BookSplitOptions.MAX_SPLIT_RATIO
                                                )
                                        }
                                    }
                            ) {
                                if (imageRect.width <= 1f || imageRect.height <= 1f) return@Canvas

                                drawImage(
                                    image = bmp,
                                    dstOffset = IntOffset(
                                        imageRect.left.roundToInt(),
                                        imageRect.top.roundToInt()
                                    ),
                                    dstSize = IntSize(
                                        imageRect.width.roundToInt().coerceAtLeast(1),
                                        imageRect.height.roundToInt().coerceAtLeast(1)
                                    )
                                )

                                val splitX = imageRect.left + imageRect.width * splitRatio
                                val gutterPx = imageRect.width * gutterMarginRatio

                                // Hiển thị vùng cắt bỏ bóng gáy (dương) hoặc vùng chừa dư overlap (âm).
                                if (gutterPx > 1f) {
                                    val bandLeft = (splitX - gutterPx).coerceAtLeast(imageRect.left)
                                    val bandRight = (splitX + gutterPx).coerceAtMost(imageRect.right)
                                    drawRect(
                                        color = trimBandColor,
                                        topLeft = Offset(bandLeft, imageRect.top),
                                        size = Size((bandRight - bandLeft).coerceAtLeast(1f), imageRect.height)
                                    )
                                } else if (gutterPx < -1f) {
                                    val dashed = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                                    val leftExt = (splitX - gutterPx).coerceAtMost(imageRect.right)
                                    val rightExt = (splitX + gutterPx).coerceAtLeast(imageRect.left)
                                    drawLine(
                                        color = overlapLineColor,
                                        start = Offset(leftExt, imageRect.top),
                                        end = Offset(leftExt, imageRect.bottom),
                                        strokeWidth = 1.6.dp.toPx(),
                                        pathEffect = dashed
                                    )
                                    drawLine(
                                        color = overlapLineColor,
                                        start = Offset(rightExt, imageRect.top),
                                        end = Offset(rightExt, imageRect.bottom),
                                        strokeWidth = 1.6.dp.toPx(),
                                        pathEffect = dashed
                                    )
                                }

                                // Đường chia dọc nổi bật giữa gáy
                                drawLine(
                                    color = dividerColor,
                                    start = Offset(splitX, imageRect.top),
                                    end = Offset(splitX, imageRect.bottom),
                                    strokeWidth = 3.dp.toPx()
                                )

                                // Tay nắm kéo ở giữa đường chia
                                val pillW = 28.dp.toPx()
                                val pillH = 44.dp.toPx()
                                val midY = (imageRect.top + imageRect.bottom) * 0.5f
                                drawRoundRect(
                                    color = dividerColor,
                                    topLeft = Offset(splitX - pillW * 0.5f, midY - pillH * 0.5f),
                                    size = Size(pillW, pillH),
                                    cornerRadius = CornerRadius(pillW * 0.5f, pillW * 0.5f)
                                )
                                drawRoundRect(
                                    color = Color.White,
                                    topLeft = Offset(splitX - pillW * 0.5f, midY - pillH * 0.5f),
                                    size = Size(pillW, pillH),
                                    cornerRadius = CornerRadius(pillW * 0.5f, pillW * 0.5f),
                                    style = Stroke(width = 2.dp.toPx())
                                )
                                // 2 vạch kéo dọc nhỏ trong tay nắm
                                val gripOffset = 3.5.dp.toPx()
                                val gripHalfH = 8.dp.toPx()
                                drawLine(
                                    color = Color.White,
                                    start = Offset(splitX - gripOffset, midY - gripHalfH),
                                    end = Offset(splitX - gripOffset, midY + gripHalfH),
                                    strokeWidth = 1.8.dp.toPx()
                                )
                                drawLine(
                                    color = Color.White,
                                    start = Offset(splitX + gripOffset, midY - gripHalfH),
                                    end = Offset(splitX + gripOffset, midY + gripHalfH),
                                    strokeWidth = 1.8.dp.toPx()
                                )
                            }

                            // Nhãn thứ tự trang Trái / Phải theo hướng đọc
                            val leftPageLabel = if (readingDirection == BookReadingDirection.LEFT_TO_RIGHT) {
                                "Trang 1 (Trái)"
                            } else {
                                "Trang 2 (Trái)"
                            }
                            val rightPageLabel = if (readingDirection == BookReadingDirection.LEFT_TO_RIGHT) {
                                "Trang 2 (Phải)"
                            } else {
                                "Trang 1 (Phải)"
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SplitOrderBadge(label = leftPageLabel)
                                SplitOrderBadge(label = "Gáy ${(splitRatio * 100f).roundToInt()}%")
                                SplitOrderBadge(label = rightPageLabel)
                            }
                        }
                    }
                }

                // Bảng tùy chỉnh phía dưới
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Hướng đọc
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Hướng đọc",
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BookReadingDirection.entries.forEach { dir ->
                                    FilterChip(
                                        selected = readingDirection == dir,
                                        onClick = { readingDirection = dir },
                                        label = { Text(dir.shortLabel, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }

                        // Chừa / cắt biên gáy
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val gutterPct = (gutterMarginRatio * 100f).roundToInt()
                            val gutterLabel = when {
                                gutterPct > 0 -> "Cắt bóng gáy +$gutterPct%"
                                gutterPct < 0 -> "Chừa dư biên gáy ${abs(gutterPct)}%"
                                else -> "Sát đường chia (0%)"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Biên gáy sách",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = gutterLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(
                                    "Chừa dư" to -0.02f,
                                    "Sát gáy" to 0f,
                                    "Cắt nhẹ" to 0.02f,
                                    "Cắt sâu" to 0.04f
                                ).forEach { (label, preset) ->
                                    FilterChip(
                                        selected = abs(gutterMarginRatio - preset) < 0.005f,
                                        onClick = { gutterMarginRatio = preset },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            Slider(
                                value = gutterMarginRatio,
                                onValueChange = { gutterMarginRatio = it },
                                valueRange = BookSplitOptions.MIN_GUTTER_MARGIN_RATIO..BookSplitOptions.MAX_GUTTER_MARGIN_RATIO,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                            )
                        }

                        // Auto-Deskew từng nửa trang
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Tự căn thẳng (Auto-Deskew) từng nửa",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Khử nghiêng dòng chữ riêng cho trang trái và trang phải",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = autoDeskewEachHalf,
                                onCheckedChange = { autoDeskewEachHalf = it }
                            )
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Hủy")
                            }
                            Button(
                                onClick = {
                                    onConfirm(
                                        BookSplitOptions(
                                            splitRatio = splitRatio,
                                            readingDirection = readingDirection,
                                            gutterMarginRatio = gutterMarginRatio,
                                            autoDeskewEachHalf = autoDeskewEachHalf
                                        ).clamped()
                                    )
                                },
                                enabled = !isLoading && loadError == null,
                                modifier = Modifier.weight(2f)
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(confirmLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitOrderBadge(label: String) {
    Surface(
        color = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private fun computeBookPreviewRect(
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    paddingPx: Float
): Rect {
    if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return Rect.Zero
    }
    val availW = (containerWidth - paddingPx * 2f).coerceAtLeast(1f)
    val availH = (containerHeight - paddingPx * 2f).coerceAtLeast(1f)
    val scale = min(availW / imageWidth, availH / imageHeight)
    val drawW = imageWidth * scale
    val drawH = imageHeight * scale
    val left = (containerWidth - drawW) * 0.5f
    val top = (containerHeight - drawH) * 0.5f
    return Rect(left, top, left + drawW, top + drawH)
}
