package com.smartscan.reader.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageAnnotationTransformer
import com.smartscan.reader.domain.scanner.RedactStyle
import com.smartscan.reader.domain.scanner.TextBoxAlignment
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val TEXT_INK_PALETTE = listOf(
    "Xanh ký" to PageAnnotation.DEFAULT_INK_BLUE_ARGB,
    "Đen" to PageAnnotation.DEFAULT_INK_BLACK_ARGB,
    "Đỏ" to PageAnnotation.DEFAULT_INK_RED_ARGB
)

private val HIGHLIGHT_PALETTE = listOf(
    "Vàng" to PageAnnotation.HIGHLIGHT_YELLOW_ARGB,
    "Xanh lá" to PageAnnotation.HIGHLIGHT_GREEN_ARGB,
    "Hồng" to PageAnnotation.HIGHLIGHT_PINK_ARGB,
    "Xanh dương" to PageAnnotation.HIGHLIGHT_BLUE_ARGB
)

/**
 * Màn hình chỉnh sửa đa đối tượng chú thích không phá hủy ngay trên trang tài liệu:
 * hỗ trợ đặt nhiều chữ ký / con dấu / chữ điền biểu mẫu / khung che bảo mật (Mosaic / Bôi đen) / tô sáng,
 * chạm để chọn, kéo di chuyển, chụm 2 ngón phóng to/thu nhỏ, xóa từng mục và hoàn tác nhiều bước.
 */
@Composable
fun PageAnnotationStudioOverlay(
    baseBitmap: Bitmap?,
    fallbackImagePath: String,
    pageWidth: Int,
    pageHeight: Int,
    annotations: List<PageAnnotation>,
    selectedAnnotationId: String?,
    canUndo: Boolean,
    onSelectAnnotation: (String?) -> Unit,
    onUpdateAnnotations: (newList: List<PageAnnotation>, pushUndo: Boolean) -> Unit,
    onDeleteSelected: () -> Unit,
    onUndo: () -> Unit,
    onRequestAddStamp: () -> Unit,
    onRequestAddTextBox: () -> Unit,
    onRequestEditTextBox: (PageAnnotation.TextBox) -> Unit,
    onAddRedactBox: () -> Unit,
    onAddHighlightRect: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val hitSlopPx = with(density) { 12.dp.toPx() }
    val selectedAnnotation = remember(annotations, selectedAnnotationId) {
        annotations.firstOrNull { it.id == selectedAnnotationId }
    }

    val latestAnnotations by rememberUpdatedState(annotations)
    val latestSelectedId by rememberUpdatedState(selectedAnnotationId)
    val latestOnSelect by rememberUpdatedState(onSelectAnnotation)
    val latestOnUpdate by rememberUpdatedState(onUpdateAnnotations)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val imgW = (baseBitmap?.width ?: pageWidth).coerceAtLeast(1).toFloat()
            val imgH = (baseBitmap?.height ?: pageHeight).coerceAtLeast(1).toFloat()
            val fitScale = min(boxW / imgW, boxH / imgH)
            val drawnW = (imgW * fitScale).coerceAtLeast(1f)
            val drawnH = (imgH * fitScale).coerceAtLeast(1f)
            val originX = (boxW - drawnW) / 2f
            val originY = (boxH - drawnH) / 2f

            val drawnWidthDp = with(density) { drawnW.toDp() }
            val drawnHeightDp = with(density) { drawnH.toDp() }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(drawnW, drawnH) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val localDownX = down.position.x - originX
                            val localDownY = down.position.y - originY
                            val hit = PageAnnotationTransformer.hitTestTopMost(
                                annotations = latestAnnotations,
                                touchPxX = localDownX,
                                touchPxY = localDownY,
                                pageWidthPx = drawnW.roundToInt(),
                                pageHeightPx = drawnH.roundToInt(),
                                slopPx = hitSlopPx
                            )
                            val activeTargetId = hit?.id ?: latestSelectedId?.takeIf {
                                // Cho phép chụm 2 ngón phóng to mục đang chọn kể cả khi ngón chạm hơi lệch ra ngoài viền
                                false
                            }
                            latestOnSelect(hit?.id)
                            var pushedUndoForGesture = false
                            var totalDragDistance = 0f

                            do {
                                val event = awaitPointerEvent()
                                val targetId = activeTargetId ?: latestSelectedId
                                if (targetId != null && (hit != null || event.changes.count { it.pressed } >= 2)) {
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                    val hasTransform = pan != Offset.Zero || (centroidSize > 0f && abs(zoom - 1f) > 0.004f)
                                    if (hasTransform) {
                                        totalDragDistance += pan.getDistance()
                                        if (totalDragDistance > 2.5f || abs(zoom - 1f) > 0.01f) {
                                            val pushNow = !pushedUndoForGesture
                                            pushedUndoForGesture = true
                                            val updated = latestAnnotations.map { item ->
                                                if (item.id != targetId) {
                                                    item
                                                } else {
                                                    var moved = item.withPosition(
                                                        item.normCenterX + pan.x / drawnW,
                                                        item.normCenterY + pan.y / drawnH
                                                    )
                                                    if (abs(zoom - 1f) > 0.004f) {
                                                        moved = moved.withScaleFactor(zoom)
                                                    }
                                                    moved
                                                }
                                            }
                                            latestOnUpdate(updated, pushNow)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
            ) {
                // Trang nền sạch (không lặp bóng chú thích cũ)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(originX.roundToInt(), originY.roundToInt()) }
                        .size(width = drawnWidthDp, height = drawnHeightDp)
                        .background(Color.White)
                ) {
                    if (baseBitmap != null && !baseBitmap.isRecycled) {
                        Image(
                            bitmap = baseBitmap.asImageBitmap(),
                            contentDescription = "Trang đang chỉnh chú thích",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        AsyncImage(
                            model = File(fallbackImagePath),
                            contentDescription = "Trang đang chỉnh chú thích",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Vẽ trực tiếp toàn bộ danh sách chú thích
                    annotations.forEach { ann ->
                        val isSelected = ann.id == selectedAnnotationId
                        val rect = PageAnnotationTransformer.computeUnrotatedRectPx(
                            annotation = ann,
                            pageWidthPx = drawnW.roundToInt(),
                            pageHeightPx = drawnH.roundToInt()
                        )
                        val wDp = with(density) { rect.width.toDp() }
                        val hDp = with(density) { rect.height.toDp() }

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                                .size(width = wDp, height = hDp)
                                .graphicsLayer { rotationZ = ann.rotationDeg }
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 2.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                    } else {
                                        Modifier.border(
                                            width = 0.75.dp,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                                            shape = RoundedCornerShape(3.dp)
                                        )
                                    }
                                )
                        ) {
                            when (ann) {
                                is PageAnnotation.ImageStamp -> {
                                    AsyncImage(
                                        model = File(ann.imagePath),
                                        contentDescription = "Chữ ký / Con dấu",
                                        contentScale = ContentScale.FillBounds,
                                        alpha = ann.opacity.coerceIn(0.1f, 1f),
                                        onSuccess = { success ->
                                            val intrinsic = success.painter.intrinsicSize
                                            if (intrinsic.width > 0f && intrinsic.height > 0f &&
                                                intrinsic.width.isFinite() && intrinsic.height.isFinite()
                                            ) {
                                                val actualAspect = intrinsic.width / intrinsic.height
                                                if (abs(actualAspect - ann.aspectRatio) > 0.08f) {
                                                    val synced = annotations.map {
                                                        if (it.id == ann.id && it is PageAnnotation.ImageStamp) {
                                                            it.copy(aspectRatio = actualAspect)
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                    onUpdateAnnotations(synced, false)
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }

                                is PageAnnotation.HighlightRect -> {
                                    val rgb = ann.colorArgb and 0x00FFFFFF
                                    val alpha = ann.opacity.coerceIn(0.15f, 0.75f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color((0xFF shl 24) or rgb).copy(alpha = alpha))
                                    )
                                }

                                is PageAnnotation.RedactBox -> {
                                    when (ann.style) {
                                        RedactStyle.SOLID_BLACK -> {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(Color(0xFF111315))
                                            )
                                        }
                                        RedactStyle.SOLID_WHITE -> {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(Color.White)
                                                    .border(0.5.dp, Color.LightGray)
                                            )
                                        }
                                        RedactStyle.MOSAIC_PIXELATE -> {
                                            MosaicPreviewBox(modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                }

                                is PageAnnotation.TextBox -> {
                                    val minDrawn = min(drawnW, drawnH)
                                    val fontSp = with(density) {
                                        (minDrawn * ann.fontSizeRatio).coerceAtLeast(9f).toSp()
                                    }
                                    val composeAlign = when (ann.alignment) {
                                        TextBoxAlignment.LEFT -> TextAlign.Start
                                        TextBoxAlignment.CENTER -> TextAlign.Center
                                        TextBoxAlignment.RIGHT -> TextAlign.End
                                    }
                                    val rgb = ann.colorArgb and 0x00FFFFFF
                                    Text(
                                        text = ann.text,
                                        color = Color((0xFF shl 24) or rgb).copy(alpha = ann.opacity),
                                        fontSize = fontSp,
                                        lineHeight = fontSp * 1.22f,
                                        fontWeight = if (ann.bold) FontWeight.Bold else FontWeight.Normal,
                                        textAlign = composeAlign,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                ) {
                    Text(
                        text = if (annotations.isEmpty()) {
                            "Chọn công cụ bên dưới để thêm chữ ký, điền chữ, che CCCD hoặc tô sáng"
                        } else {
                            "Chạm để chọn (${annotations.size} mục) • Kéo di chuyển • Chụm 2 ngón đổi cỡ"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Bảng công cụ chú thích dưới cùng
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Dòng 1: Thêm đối tượng mới (cho phép nhiều đối tượng trên cùng 1 trang)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = onRequestAddStamp,
                        leadingIcon = {
                            Icon(Icons.Rounded.Draw, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("+ Ký / Dấu", style = MaterialTheme.typography.labelSmall) }
                    )
                    AssistChip(
                        onClick = onRequestAddTextBox,
                        leadingIcon = {
                            Icon(Icons.Rounded.TextFields, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("+ Điền chữ", style = MaterialTheme.typography.labelSmall) }
                    )
                    AssistChip(
                        onClick = onAddRedactBox,
                        leadingIcon = {
                            Icon(Icons.Rounded.BlurOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("+ Che bảo mật", style = MaterialTheme.typography.labelSmall) }
                    )
                    AssistChip(
                        onClick = onAddHighlightRect,
                        leadingIcon = {
                            Icon(Icons.Rounded.Highlight, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("+ Tô sáng", style = MaterialTheme.typography.labelSmall) }
                    )
                }

                // Dòng 2: Tinh chỉnh nhanh đối tượng đang chọn
                selectedAnnotation?.let { active ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SelectedAnnotationInspector(
                        annotation = active,
                        onModify = { updated, pushUndo ->
                            onUpdateAnnotations(
                                annotations.map { if (it.id == active.id) updated else it },
                                pushUndo
                            )
                        },
                        onEditTextBox = { tb -> onRequestEditTextBox(tb) },
                        onDeleteSelected = onDeleteSelected
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // Dòng 3: Hoàn tác | Xóa mục | Hủy | Lưu
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            enabled = canUndo,
                            onClick = onUndo,
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Undo,
                                contentDescription = "Hoàn tác",
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Hoàn tác")
                        }
                        if (selectedAnnotation != null) {
                            TextButton(
                                onClick = onDeleteSelected,
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Xóa mục đang chọn",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Xóa mục", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onCancel) {
                            Text("Hủy")
                        }
                        Button(
                            onClick = onSave,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Lưu (${annotations.size})")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedAnnotationInspector(
    annotation: PageAnnotation,
    onModify: (PageAnnotation, pushUndo: Boolean) -> Unit,
    onEditTextBox: (PageAnnotation.TextBox) -> Unit,
    onDeleteSelected: () -> Unit
) {
    when (annotation) {
        is PageAnnotation.ImageStamp -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Cỡ:", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = annotation.normWidth.coerceIn(0.08f, 0.85f),
                    onValueChange = { onModify(annotation.copy(normWidth = it), false) },
                    valueRange = 0.08f..0.85f,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                )
                IconButton(
                    onClick = { onModify(annotation.withRotation(annotation.rotationDeg + 90f), true) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.RotateRight,
                        contentDescription = "Xoay chữ ký 90°",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDeleteSelected,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Xóa chữ ký này",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        is PageAnnotation.TextBox -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = { onEditTextBox(annotation) },
                        leadingIcon = {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        },
                        label = { Text("Sửa chữ", style = MaterialTheme.typography.labelSmall) }
                    )
                    TEXT_INK_PALETTE.forEach { (_, argb) ->
                        val selected = annotation.colorArgb == argb
                        Surface(
                            shape = CircleShape,
                            color = Color(argb),
                            border = BorderStroke(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray
                            ),
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { onModify(annotation.copy(colorArgb = argb), true) }
                        ) {}
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = { onModify(annotation.withRotation(annotation.rotationDeg + 90f), true) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.RotateRight,
                            contentDescription = "Xoay khung chữ 90°",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Cỡ chữ:", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = annotation.fontSizeRatio.coerceIn(
                            PageAnnotation.MIN_FONT_RATIO,
                            PageAnnotation.MAX_FONT_RATIO
                        ),
                        onValueChange = { onModify(annotation.copy(fontSizeRatio = it), false) },
                        valueRange = PageAnnotation.MIN_FONT_RATIO..PageAnnotation.MAX_FONT_RATIO,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    )
                }
            }
        }

        is PageAnnotation.RedactBox -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RedactStyle.entries.forEach { style ->
                        FilterChip(
                            selected = annotation.style == style,
                            onClick = { onModify(annotation.copy(style = style), true) },
                            label = { Text(style.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Rộng:", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = annotation.normWidth.coerceIn(0.04f, 0.95f),
                        onValueChange = { onModify(annotation.copy(normWidth = it), false) },
                        valueRange = 0.04f..0.95f,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    )
                    Text("Cao:", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = annotation.normHeight.coerceIn(0.018f, 0.60f),
                        onValueChange = { onModify(annotation.copy(normHeight = it), false) },
                        valueRange = 0.018f..0.60f,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    )
                }
            }
        }

        is PageAnnotation.HighlightRect -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Màu tô:", style = MaterialTheme.typography.labelSmall)
                    HIGHLIGHT_PALETTE.forEach { (label, argb) ->
                        val selected = annotation.colorArgb == argb
                        Surface(
                            shape = CircleShape,
                            color = Color(argb),
                            border = BorderStroke(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray
                            ),
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { onModify(annotation.copy(colorArgb = argb), true) }
                        ) {}
                        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 11.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Rộng:", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = annotation.normWidth.coerceIn(0.05f, 0.95f),
                        onValueChange = { onModify(annotation.copy(normWidth = it), false) },
                        valueRange = 0.05f..0.95f,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    )
                    Text("Cao:", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = annotation.normHeight.coerceIn(0.018f, 0.45f),
                        onValueChange = { onModify(annotation.copy(normHeight = it), false) },
                        valueRange = 0.018f..0.45f,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MosaicPreviewBox(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cell = 9.dp.toPx().coerceAtLeast(6f)
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        val c1 = Color(0xCC64748B)
        val c2 = Color(0xCC94A3B8)
        val c3 = Color(0xCC475569)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val left = c * cell
                val top = r * cell
                val w = (size.width - left).coerceAtMost(cell)
                val h = (size.height - top).coerceAtMost(cell)
                if (w > 0f && h > 0f) {
                    val color = when ((r * 3 + c) % 3) {
                        0 -> c1
                        1 -> c2
                        else -> c3
                    }
                    drawRect(color = color, topLeft = Offset(left, top), size = Size(w, h))
                }
            }
        }
    }
}

@Composable
fun TextBoxAnnotationDialog(
    initial: PageAnnotation.TextBox? = null,
    onConfirm: (text: String, colorArgb: Int, alignment: TextBoxAlignment, bold: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initial?.id) { mutableStateOf(initial?.text.orEmpty()) }
    var colorArgb by remember(initial?.id) {
        mutableIntStateOf(initial?.colorArgb ?: PageAnnotation.DEFAULT_INK_BLUE_ARGB)
    }
    var alignment by remember(initial?.id) {
        mutableStateOf(initial?.alignment ?: TextBoxAlignment.LEFT)
    }
    var bold by remember(initial?.id) { mutableStateOf(initial?.bold ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initial == null) "Điền chữ lên trang PDF" else "Chỉnh sửa khung chữ")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(400) },
                    label = { Text("Nội dung văn bản") },
                    placeholder = { Text("VD: Nguyễn Hoàng Cường • 23/12/2026") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Màu mực:", style = MaterialTheme.typography.labelMedium)
                    TEXT_INK_PALETTE.forEach { (label, argb) ->
                        val selected = colorArgb == argb
                        Surface(
                            shape = CircleShape,
                            color = Color(argb),
                            border = BorderStroke(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray
                            ),
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .clickable { colorArgb = argb }
                        ) {}
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextBoxAlignment.entries.forEach { alignOpt ->
                        FilterChip(
                            selected = alignment == alignOpt,
                            onClick = { alignment = alignOpt },
                            label = { Text("Căn ${alignOpt.label.lowercase()}") }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("In đậm (Bold)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = bold, onCheckedChange = { bold = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim(), colorArgb, alignment, bold) }
            ) {
                Text(if (initial == null) "Đặt lên trang" else "Cập nhật")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}
