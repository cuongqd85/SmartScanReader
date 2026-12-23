package com.smartscan.reader.ui.viewer

import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.smartscan.reader.domain.scanner.StampBitmapRenderer
import com.smartscan.reader.domain.scanner.StampLayoutCalculator
import com.smartscan.reader.domain.scanner.StampPlacement
import com.smartscan.reader.domain.scanner.StampPoint
import com.smartscan.reader.domain.scanner.StampStroke
import java.io.File
import kotlin.math.roundToInt

enum class StampSheetTab(val label: String) {
    SIGNATURE("Ký tay"),
    PAPER_SIGNATURE("Chụp từ giấy"),
    DATE_STAMP("Dấu ngày")
}

private val INK_OPTIONS = listOf(
    "Xanh bút" to AndroidColor.rgb(16, 42, 118),
    "Đen" to AndroidColor.rgb(20, 20, 24),
    "Đỏ dấu" to AndroidColor.rgb(186, 26, 26)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureStampSheet(
    savedSignatures: List<File>,
    onSaveNewSignature: (pngBytes: ByteArray) -> Unit,
    onSelectSignatureFile: (File) -> Unit,
    onDeleteSignatureFile: (File) -> Unit,
    onCreateDateStamp: (pngBytes: ByteArray) -> Unit,
    onCapturePaperSignatureCamera: (() -> Unit)? = null,
    onPickPaperSignatureGallery: (() -> Unit)? = null,
    extractedPaperSignaturePng: ByteArray? = null,
    isExtractingPaperSignature: Boolean = false,
    paperSignatureError: String? = null,
    onClearExtractedPaperSignature: () -> Unit = {},
    initialTab: StampSheetTab = StampSheetTab.SIGNATURE,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var selectedInkColor by remember { mutableIntStateOf(INK_OPTIONS.first().second) }
    val strokes = remember { mutableStateListOf<StampStroke>() }
    var activeStrokePoints by remember { mutableStateOf<List<StampPoint>>(emptyList()) }
    var padSize by remember { mutableStateOf(IntSize(720, 300)) }

    var stampDateText by remember { mutableStateOf(StampBitmapRenderer.formatTodayDate()) }
    var stampLabelText by remember { mutableStateOf("ĐÃ KÝ") }
    var stampColor by remember { mutableIntStateOf(INK_OPTIONS.last().second) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Chữ ký tay & Con dấu ngày",
                style = MaterialTheme.typography.titleMedium
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                StampSheetTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        leadingIcon = {
                            Icon(
                                imageVector = when (tab) {
                                    StampSheetTab.SIGNATURE -> Icons.Rounded.Draw
                                    StampSheetTab.PAPER_SIGNATURE -> Icons.Rounded.CameraAlt
                                    StampSheetTab.DATE_STAMP -> Icons.Rounded.EventAvailable
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (activeTab == StampSheetTab.SIGNATURE) {
                if (savedSignatures.isNotEmpty()) {
                    Text(
                        text = "Chữ ký đã lưu (chạm để đặt lên trang):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(savedSignatures, key = { it.absolutePath }) { sigFile ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .width(128.dp)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectSignatureFile(sigFile) }
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    AsyncImage(
                                        model = sigFile,
                                        contentDescription = "Chữ ký đã lưu",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(6.dp)
                                    )
                                    IconButton(
                                        onClick = { onDeleteSignatureFile(sigFile) },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Xóa chữ ký",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = "Vẽ chữ ký mới:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    INK_OPTIONS.forEach { (label, colorArgb) ->
                        val selected = selectedInkColor == colorArgb
                        Surface(
                            shape = CircleShape,
                            color = Color(colorArgb),
                            border = BorderStroke(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray
                            ),
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { selectedInkColor = colorArgb }
                        ) {}
                        Text(text = label, style = MaterialTheme.typography.labelSmall)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .onSizeChanged { padSize = it }
                        .pointerInput(selectedInkColor) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = true)
                                val pts = mutableListOf(StampPoint(down.position.x, down.position.y))
                                activeStrokePoints = pts.toList()
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (pts.isNotEmpty()) {
                                            strokes.add(
                                                StampStroke(
                                                    points = pts.toList(),
                                                    colorArgb = selectedInkColor,
                                                    strokeWidthPx = 9f
                                                )
                                            )
                                        }
                                        activeStrokePoints = emptyList()
                                        change.consume()
                                        break
                                    }
                                    val next = StampPoint(
                                        change.position.x.coerceIn(0f, size.width.toFloat()),
                                        change.position.y.coerceIn(0f, size.height.toFloat())
                                    )
                                    val last = pts.last()
                                    if ((next.x - last.x) * (next.x - last.x) +
                                        (next.y - last.y) * (next.y - last.y) >= 4f
                                    ) {
                                        pts.add(next)
                                        activeStrokePoints = pts.toList()
                                    }
                                    change.consume()
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Đường kẻ mờ gợi ý ký tên
                        val guideY = size.height * 0.72f
                        drawLine(
                            color = Color(0xFFDDE3E6),
                            start = Offset(32f, guideY),
                            end = Offset(size.width - 32f, guideY),
                            strokeWidth = 2f
                        )
                        fun drawStroke(pts: List<StampPoint>, colorArgb: Int, widthPx: Float) {
                            if (pts.isEmpty()) return
                            val path = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                if (pts.size == 1) {
                                    lineTo(pts.first().x + 0.5f, pts.first().y + 0.5f)
                                } else {
                                    for (i in 1 until pts.size) {
                                        val p = pts[i - 1]
                                        val c = pts[i]
                                        quadraticTo(p.x, p.y, (p.x + c.x) / 2f, (p.y + c.y) / 2f)
                                    }
                                    lineTo(pts.last().x, pts.last().y)
                                }
                            }
                            drawPath(
                                path = path,
                                color = Color(colorArgb),
                                style = Stroke(
                                    width = widthPx,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                        strokes.forEach { s -> drawStroke(s.points, s.colorArgb, s.strokeWidthPx) }
                        if (activeStrokePoints.isNotEmpty()) {
                            drawStroke(activeStrokePoints, selectedInkColor, 9f)
                        }
                    }
                    if (strokes.isEmpty() && activeStrokePoints.isEmpty()) {
                        Text(
                            text = "Ký tên trực tiếp tại đây",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9AA5AA),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = strokes.isNotEmpty(),
                        onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Hoàn tác")
                    }
                    TextButton(
                        enabled = strokes.isNotEmpty(),
                        onClick = { strokes.clear() }
                    ) {
                        Text("Xóa hết")
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Button(
                        enabled = strokes.isNotEmpty(),
                        onClick = {
                            val bytes = StampBitmapRenderer.renderSignatureStrokesToPng(
                                strokes = strokes.toList(),
                                padWidthPx = padSize.width.coerceAtLeast(300),
                                padHeightPx = padSize.height.coerceAtLeast(150)
                            )
                            onSaveNewSignature(bytes)
                        }
                    ) {
                        Text("Lưu & Đặt lên trang")
                    }
                }

                if (onCapturePaperSignatureCamera != null || onPickPaperSignatureGallery != null) {
                    OutlinedButton(
                        onClick = { activeTab = StampSheetTab.PAPER_SIGNATURE },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Chụp chữ ký từ giấy (Tự tách nền trong suốt)")
                    }
                }
            } else if (activeTab == StampSheetTab.PAPER_SIGNATURE) {
                val previewBitmap = remember(extractedPaperSignaturePng) {
                    extractedPaperSignaturePng?.let { bytes ->
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                    }
                }

                Text(
                    text = "Ký bằng bút xanh hoặc bút đen trên giấy trắng, sau đó chụp hoặc chọn ảnh — ứng dụng sẽ tự động khử bóng nền và tách thành chữ ký PNG trong suốt sắc nét!",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    onCapturePaperSignatureCamera?.let { capture ->
                        Button(
                            enabled = !isExtractingPaperSignature,
                            onClick = capture,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Quét / Chụp")
                        }
                    }
                    onPickPaperSignatureGallery?.let { pick ->
                        OutlinedButton(
                            enabled = !isExtractingPaperSignature,
                            onClick = pick,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Chọn ảnh")
                        }
                    }
                }

                if (isExtractingPaperSignature) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = "Đang ước lượng nền giấy và tách nét mực trong suốt...",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                paperSignatureError?.let { errMsg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                if (previewBitmap != null && extractedPaperSignaturePng != null) {
                    Text(
                        text = "Xem trước chữ ký đã tách nền trong suốt:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        // Lưới caro nhạt chứng minh nền đã trong suốt 100%
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cell = 12.dp.toPx()
                            val cols = (size.width / cell).toInt() + 1
                            val rows = (size.height / cell).toInt() + 1
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    val bg = if ((r + c) % 2 == 0) Color(0xFFFFFFFF) else Color(0xFFEAEFF4)
                                    drawRect(
                                        color = bg,
                                        topLeft = Offset(c * cell, r * cell),
                                        size = androidx.compose.ui.geometry.Size(cell, cell)
                                    )
                                }
                            }
                        }
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "Chữ ký đã tách nền",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onClearExtractedPaperSignature) {
                            Text("Chọn lại")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { onSaveNewSignature(extractedPaperSignaturePng) }
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Lưu & Đặt lên trang")
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = stampLabelText,
                    onValueChange = { stampLabelText = it.take(24) },
                    label = { Text("Nhãn con dấu (tùy chọn)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf("ĐÃ KÝ", "ĐÃ DUYỆT", "NGÀY NHẬN", "").forEach { preset ->
                        FilterChip(
                            selected = stampLabelText == preset,
                            onClick = { stampLabelText = preset },
                            label = { Text(preset.ifEmpty { "Chỉ ngày" }, maxLines = 1) }
                        )
                    }
                }
                OutlinedTextField(
                    value = stampDateText,
                    onValueChange = { stampDateText = it.take(16) },
                    label = { Text("Ngày đóng dấu (dd/MM/yyyy)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    INK_OPTIONS.forEach { (label, colorArgb) ->
                        val selected = stampColor == colorArgb
                        Surface(
                            shape = CircleShape,
                            color = Color(colorArgb),
                            border = BorderStroke(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray
                            ),
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { stampColor = colorArgb }
                        ) {}
                        Text(text = label, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(onClick = onDismiss) {
                        Text("Hủy")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = stampDateText.isNotBlank(),
                        onClick = {
                            val bytes = StampBitmapRenderer.renderDateStampToPng(
                                dateText = stampDateText,
                                label = stampLabelText,
                                inkColorArgb = stampColor
                            )
                            onCreateDateStamp(bytes)
                        }
                    ) {
                        Text("Đặt con dấu lên trang")
                    }
                }
            }
        }
    }
}

/**
 * Lớp phủ cho phép kéo / phóng to chữ ký hoặc con dấu ngay trên trang ảnh PDF đang xem,
 * sau đó bấm **Áp dụng** để ghi vĩnh viễn vào ảnh hiển thị và tái tạo PDF.
 */
@Composable
fun SignatureStampOverlay(
    stampFile: File,
    pageWidth: Int,
    pageHeight: Int,
    onApply: (StampPlacement) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var normCenterX by remember(stampFile.absolutePath) { mutableFloatStateOf(0.70f) }
    var normCenterY by remember(stampFile.absolutePath) { mutableFloatStateOf(0.78f) }
    var normWidth by remember(stampFile.absolutePath) { mutableFloatStateOf(0.32f) }
    var stampAspect by remember(stampFile.absolutePath) { mutableFloatStateOf(2.4f) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val imgW = pageWidth.coerceAtLeast(1).toFloat()
        val imgH = pageHeight.coerceAtLeast(1).toFloat()
        val fitScale = minOf(boxW / imgW, boxH / imgH)
        val drawnW = (imgW * fitScale).coerceAtLeast(1f)
        val drawnH = (imgH * fitScale).coerceAtLeast(1f)
        val originX = (boxW - drawnW) / 2f
        val originY = (boxH - drawnH) / 2f

        val rect = StampLayoutCalculator.computeStampRectPx(
            placement = StampPlacement(normCenterX, normCenterY, normWidth),
            stampAspectRatio = stampAspect,
            pageWidthPx = drawnW.roundToInt(),
            pageHeightPx = drawnH.roundToInt()
        )
        val rectWidthDp = with(density) { rect.width.toDp() }
        val rectHeightDp = with(density) { rect.height.toDp() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(stampFile.absolutePath) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            if (pan != Offset.Zero || zoom != 1f) {
                                normCenterX = (normCenterX + pan.x / drawnW).coerceIn(0.05f, 0.95f)
                                normCenterY = (normCenterY + pan.y / drawnH).coerceIn(0.05f, 0.95f)
                                normWidth = (normWidth * zoom).coerceIn(
                                    StampLayoutCalculator.MIN_NORM_WIDTH,
                                    StampLayoutCalculator.MAX_NORM_WIDTH
                                )
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (originX + rect.left).roundToInt(),
                            (originY + rect.top).roundToInt()
                        )
                    }
                    .size(width = rectWidthDp, height = rectHeightDp)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(4.dp)
                    )
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
            ) {
                AsyncImage(
                    model = stampFile,
                    contentDescription = "Xem trước chữ ký / con dấu",
                    contentScale = ContentScale.FillBounds,
                    onSuccess = { success ->
                        val intrinsic = success.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f &&
                            intrinsic.width.isFinite() && intrinsic.height.isFinite()
                        ) {
                            stampAspect = intrinsic.width / intrinsic.height
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Kéo để đặt vị trí • Chụm 2 ngón hoặc kéo thanh để chỉnh cỡ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = normWidth,
                        onValueChange = { normWidth = it },
                        valueRange = StampLayoutCalculator.MIN_NORM_WIDTH..StampLayoutCalculator.MAX_NORM_WIDTH
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onCancel) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Hủy")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                onApply(
                                    StampPlacement(
                                        normCenterX = normCenterX,
                                        normCenterY = normCenterY,
                                        normWidth = normWidth
                                    )
                                )
                            }
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Áp dụng")
                        }
                    }
                }
            }
        }
    }
}
