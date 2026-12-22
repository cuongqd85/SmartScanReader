package com.smartscan.reader.ui.viewer

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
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
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.NormalizedPoint
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PerspectiveCropEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private sealed interface ActiveCropHandle {
    data class Corner(val index: Int) : ActiveCropHandle
    data class Edge(val index: Int) : ActiveCropHandle
}

/**
 * Hộp thoại toàn màn hình cắt 4 góc phối cảnh (`Matrix.setPolyToPoly`):
 * - 4 điểm kéo góc + 4 điểm kéo trung điểm cạnh, tự ngăn tạo tứ giác lõm / chồng chéo.
 * - Kính lúp phóng đại góc (`Corner Loupe` 2.5×) ở góc trên đối diện kèm tâm chữ thập khi đang kéo.
 * - Hỗ trợ Tự dò góc, Toàn ảnh (Reset), Xoay 90°, Hủy và Áp dụng.
 */
@Composable
fun PerspectiveCropDialog(
    sourceFile: File,
    title: String = "Cắt 4 góc phối cảnh",
    subtitle: String? = null,
    autoDetectOnOpen: Boolean = true,
    onConfirm: (quad: NormalizedQuad, rotationQuarterTurns: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var previewBitmap by remember(sourceFile.absolutePath) { mutableStateOf<Bitmap?>(null) }
    var imageBitmap by remember(sourceFile.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
    var quad by remember(sourceFile.absolutePath) { mutableStateOf(NormalizedQuad.SAFE_DEFAULT) }
    var rotationTurns by remember(sourceFile.absolutePath) { mutableIntStateOf(0) }
    var isLoading by remember(sourceFile.absolutePath) { mutableStateOf(true) }
    var isDetecting by remember(sourceFile.absolutePath) { mutableStateOf(false) }
    var loadError by remember(sourceFile.absolutePath) { mutableStateOf<String?>(null) }
    var activeHandle by remember { mutableStateOf<ActiveCropHandle?>(null) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(sourceFile.absolutePath, sourceFile.lastModified()) {
        isLoading = true
        loadError = null
        rotationTurns = 0
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = ImageFilterProcessor.decodeSampledBitmap(sourceFile, maxDimension = 1440)
                val initialQuad = if (autoDetectOnOpen) {
                    detectQuadFromBitmap(bmp)
                } else {
                    NormalizedQuad.SAFE_DEFAULT
                }
                bmp to initialQuad
            }
        }
        loaded.onSuccess { (bmp, initialQuad) ->
            val old = previewBitmap
            previewBitmap = bmp
            imageBitmap = bmp.asImageBitmap()
            quad = initialQuad
            if (old != null && !old.isRecycled && old !== bmp) old.recycle()
        }.onFailure { err ->
            loadError = err.message ?: "Không thể tải ảnh để cắt góc."
        }
        isLoading = false
    }

    DisposableEffect(sourceFile.absolutePath) {
        onDispose {
            val bmp = previewBitmap
            previewBitmap = null
            imageBitmap = null
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
        }
    }

    val runAutoDetect: () -> Unit = {
        val currentBmp = previewBitmap
        if (currentBmp != null && !currentBmp.isRecycled && !isDetecting) {
            isDetecting = true
            scope.launch {
                val detected = withContext(Dispatchers.Default) {
                    if (currentBmp.isRecycled) NormalizedQuad.SAFE_DEFAULT
                    else detectQuadFromBitmap(currentBmp)
                }
                quad = detected
                isDetecting = false
            }
        }
    }

    val rotatePreview90: () -> Unit = {
        val currentBmp = previewBitmap
        if (currentBmp != null && !currentBmp.isRecycled && !isDetecting) {
            isDetecting = true
            scope.launch {
                val rotated = withContext(Dispatchers.Default) {
                    if (currentBmp.isRecycled) null
                    else {
                        val m = Matrix().apply { postRotate(90f) }
                        Bitmap.createBitmap(currentBmp, 0, 0, currentBmp.width, currentBmp.height, m, true)
                    }
                }
                if (rotated != null) {
                    val old = previewBitmap
                    previewBitmap = rotated
                    imageBitmap = rotated.asImageBitmap()
                    rotationTurns = (rotationTurns + 1) % 4
                    quad = quad.rotated90(clockwise = true)
                    if (old != null && !old.isRecycled && old !== rotated) old.recycle()
                }
                isDetecting = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = Color(0xFF0E1117),
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Thanh tiêu đề trên cùng
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Hủy",
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle ?: "Kéo 4 góc hoặc trung điểm cạnh để căn thẳng tài liệu",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { onConfirm(quad, rotationTurns) },
                        enabled = !isLoading && !isDetecting && loadError == null && PerspectiveCropEngine.isConvex(quad),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Áp dụng")
                    }
                }

                // Vùng tương tác cắt 4 góc + Kính lúp phóng đại góc
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onSizeChanged { containerSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isLoading -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "Đang tải ảnh & dò 4 góc...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                        }

                        loadError != null || imageBitmap == null -> {
                            Text(
                                text = loadError ?: "Không thể hiển thị ảnh.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(24.dp)
                            )
                        }

                        else -> {
                            val bmp = imageBitmap!!
                            val paddingPx = with(density) { 24.dp.toPx() }
                            val hitRadiusPx = with(density) { 30.dp.toPx() }
                            val primaryColor = MaterialTheme.colorScheme.primary
                            val accentColor = Color(0xFF38BDF8)

                            val imageRect = remember(containerSize, bmp.width, bmp.height, paddingPx) {
                                computeFittedImageRect(
                                    containerWidth = containerSize.width.toFloat(),
                                    containerHeight = containerSize.height.toFloat(),
                                    imageWidth = bmp.width.toFloat(),
                                    imageHeight = bmp.height.toFloat(),
                                    paddingPx = paddingPx
                                )
                            }

                            val latestQuad by rememberUpdatedState(quad)
                            val latestImageRect by rememberUpdatedState(imageRect)

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            val rect = latestImageRect
                                            if (rect.width <= 1f || rect.height <= 1f) return@awaitEachGesture

                                            val handle = findNearestHandle(
                                                touchPos = down.position,
                                                quad = latestQuad,
                                                imageRect = rect,
                                                hitRadiusPx = hitRadiusPx
                                            ) ?: return@awaitEachGesture

                                            activeHandle = handle
                                            down.consume()
                                            var prevPos = down.position

                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.firstOrNull() ?: break
                                                if (!change.pressed) break
                                                val currPos = change.position
                                                val dxNorm = (currPos.x - prevPos.x) / rect.width
                                                val dyNorm = (currPos.y - prevPos.y) / rect.height
                                                prevPos = currPos

                                                quad = when (handle) {
                                                    is ActiveCropHandle.Corner -> {
                                                        val target = NormalizedPoint(
                                                            x = ((currPos.x - rect.left) / rect.width).coerceIn(0f, 1f),
                                                            y = ((currPos.y - rect.top) / rect.height).coerceIn(0f, 1f)
                                                        )
                                                        PerspectiveCropEngine.tryMoveCorner(
                                                            quad = latestQuad,
                                                            cornerIndex = handle.index,
                                                            target = target
                                                        )
                                                    }
                                                    is ActiveCropHandle.Edge -> {
                                                        PerspectiveCropEngine.tryMoveEdge(
                                                            quad = latestQuad,
                                                            edgeIndex = handle.index,
                                                            deltaX = dxNorm,
                                                            deltaY = dyNorm
                                                        )
                                                    }
                                                }
                                                change.consume()
                                            }
                                            activeHandle = null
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

                                val pts = quad.points.map { p ->
                                    Offset(
                                        x = imageRect.left + p.x * imageRect.width,
                                        y = imageRect.top + p.y * imageRect.height
                                    )
                                }

                                // Phủ lớp tối ngoài tứ giác để nổi bật vùng tài liệu được giữ lại.
                                val scrimPath = Path().apply {
                                    fillType = PathFillType.EvenOdd
                                    addRect(imageRect)
                                    moveTo(pts[0].x, pts[0].y)
                                    lineTo(pts[1].x, pts[1].y)
                                    lineTo(pts[2].x, pts[2].y)
                                    lineTo(pts[3].x, pts[3].y)
                                    close()
                                }
                                drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.52f))

                                // Lưới căn dòng 3x3 mảnh bên trong tứ giác giúp căn thẳng mép chữ.
                                val gridStroke = 1.dp.toPx()
                                val gridColor = Color.White.copy(alpha = if (activeHandle != null) 0.42f else 0.20f)
                                for (k in 1..2) {
                                    val t = k / 3f
                                    val topPt = lerpOffset(pts[0], pts[1], t)
                                    val botPt = lerpOffset(pts[3], pts[2], t)
                                    drawLine(gridColor, topPt, botPt, strokeWidth = gridStroke)
                                    val leftPt = lerpOffset(pts[0], pts[3], t)
                                    val rightPt = lerpOffset(pts[1], pts[2], t)
                                    drawLine(gridColor, leftPt, rightPt, strokeWidth = gridStroke)
                                }

                                // Viền tứ giác chính
                                val borderPath = Path().apply {
                                    moveTo(pts[0].x, pts[0].y)
                                    lineTo(pts[1].x, pts[1].y)
                                    lineTo(pts[2].x, pts[2].y)
                                    lineTo(pts[3].x, pts[3].y)
                                    close()
                                }
                                drawPath(
                                    path = borderPath,
                                    color = accentColor,
                                    style = Stroke(width = 2.4.dp.toPx())
                                )

                                // 4 điểm kéo trung điểm cạnh
                                val edgeHandleRadius = 6.dp.toPx()
                                for (edgeIdx in 0 until 4) {
                                    val mid = quad.edgeMidpoint(edgeIdx)
                                    val center = Offset(
                                        x = imageRect.left + mid.x * imageRect.width,
                                        y = imageRect.top + mid.y * imageRect.height
                                    )
                                    val isSelected = (activeHandle as? ActiveCropHandle.Edge)?.index == edgeIdx
                                    val r = if (isSelected) edgeHandleRadius * 1.35f else edgeHandleRadius
                                    drawCircle(color = Color.White, radius = r, center = center)
                                    drawCircle(
                                        color = if (isSelected) primaryColor else accentColor,
                                        radius = r,
                                        center = center,
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }

                                // 4 điểm kéo góc lớn rõ ràng
                                val cornerRadius = 11.dp.toPx()
                                pts.forEachIndexed { idx, center ->
                                    val isSelected = (activeHandle as? ActiveCropHandle.Corner)?.index == idx
                                    val r = if (isSelected) cornerRadius * 1.25f else cornerRadius
                                    drawCircle(
                                        color = accentColor.copy(alpha = if (isSelected) 0.40f else 0.22f),
                                        radius = r * 1.65f,
                                        center = center
                                    )
                                    drawCircle(color = Color.White, radius = r, center = center)
                                    drawCircle(
                                        color = if (isSelected) primaryColor else accentColor,
                                        radius = r,
                                        center = center,
                                        style = Stroke(width = 2.6.dp.toPx())
                                    )
                                }
                            }

                            // Kính lúp phóng đại góc 2.5x ở góc trên đối diện kèm tâm chữ thập
                            val activeFocusPoint = when (val h = activeHandle) {
                                is ActiveCropHandle.Corner -> quad.points[h.index]
                                is ActiveCropHandle.Edge -> quad.edgeMidpoint(h.index)
                                null -> null
                            }
                            if (activeFocusPoint != null && imageRect.width > 1f) {
                                val placeOnRight = activeFocusPoint.x < 0.5f
                                val loupeAlignment = if (placeOnRight) Alignment.TopEnd else Alignment.TopStart
                                val displayFitScale = imageRect.width / bmp.width.coerceAtLeast(1).toFloat()
                                CornerLoupeOverlay(
                                    imageBitmap = bmp,
                                    quad = quad,
                                    focusPoint = activeFocusPoint,
                                    magnificationScale = (displayFitScale * 2.5f).coerceAtLeast(1.25f),
                                    accentColor = accentColor,
                                    modifier = Modifier
                                        .align(loupeAlignment)
                                        .padding(14.dp)
                                )
                            }
                        }
                    }
                }

                // Thanh công cụ phía dưới: Tự dò góc | Toàn ảnh | Xoay 90° | Hủy
                Surface(
                    color = Color(0xFF161B22),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CropToolbarAction(
                            icon = Icons.Rounded.AutoFixHigh,
                            label = "Tự dò góc",
                            enabled = !isLoading && !isDetecting && previewBitmap != null,
                            onClick = runAutoDetect
                        )
                        CropToolbarAction(
                            icon = Icons.Rounded.CropFree,
                            label = "Toàn ảnh",
                            enabled = !isLoading && !isDetecting,
                            onClick = { quad = NormalizedQuad.FULL }
                        )
                        CropToolbarAction(
                            icon = Icons.AutoMirrored.Rounded.RotateRight,
                            label = "Xoay 90°",
                            enabled = !isLoading && !isDetecting && previewBitmap != null,
                            onClick = rotatePreview90
                        )
                        CropToolbarAction(
                            icon = Icons.Rounded.Close,
                            label = "Hủy",
                            enabled = true,
                            onClick = onDismiss
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CornerLoupeOverlay(
    imageBitmap: ImageBitmap,
    quad: NormalizedQuad,
    focusPoint: NormalizedPoint,
    magnificationScale: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(116.dp)
            .shadow(8.dp, CircleShape)
            .clip(CircleShape)
            .background(Color(0xFF0B0F14))
            .border(BorderStroke(2.5.dp, Color.White), CircleShape)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val focusBmpX = focusPoint.x * imageBitmap.width
            val focusBmpY = focusPoint.y * imageBitmap.height

            withTransform({
                translate(
                    left = cx - focusBmpX * magnificationScale,
                    top = cy - focusBmpY * magnificationScale
                )
                scale(
                    scaleX = magnificationScale,
                    scaleY = magnificationScale,
                    pivot = Offset.Zero
                )
            }) {
                drawImage(image = imageBitmap)
                val pts = quad.points.map {
                    Offset(it.x * imageBitmap.width, it.y * imageBitmap.height)
                }
                val poly = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    lineTo(pts[1].x, pts[1].y)
                    lineTo(pts[2].x, pts[2].y)
                    lineTo(pts[3].x, pts[3].y)
                    close()
                }
                drawPath(
                    path = poly,
                    color = accentColor,
                    style = Stroke(width = (2.2.dp.toPx() / magnificationScale).coerceAtLeast(0.8f))
                )
            }

            // Tâm chữ thập sắc nét ở chính giữa kính lúp
            val crossArm = 14.dp.toPx()
            val crossStroke = 1.6.dp.toPx()
            drawLine(
                color = Color.Black.copy(alpha = 0.6f),
                start = Offset(cx - crossArm, cy),
                end = Offset(cx + crossArm, cy),
                strokeWidth = crossStroke + 1.5f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.Black.copy(alpha = 0.6f),
                start = Offset(cx, cy - crossArm),
                end = Offset(cx, cy + crossArm),
                strokeWidth = crossStroke + 1.5f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = accentColor,
                start = Offset(cx - crossArm, cy),
                end = Offset(cx + crossArm, cy),
                strokeWidth = crossStroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = accentColor,
                start = Offset(cx, cy - crossArm),
                end = Offset(cx, cy + crossArm),
                strokeWidth = crossStroke,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = Color.White,
                radius = 2.5.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
    }
}

@Composable
private fun CropToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) Color.White else Color(0xFF64748B),
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) Color(0xFFE2E8F0) else Color(0xFF64748B),
                maxLines = 1
            )
        }
    }
}

private fun detectQuadFromBitmap(bitmap: Bitmap): NormalizedQuad {
    val target = ImageFilterProcessor.calculateScaledSize(
        srcW = bitmap.width,
        srcH = bitmap.height,
        maxDimension = PerspectiveCropEngine.AUTO_DETECT_SAMPLE_MAX_DIM
    )
    val sampled = if (target.width < bitmap.width || target.height < bitmap.height) {
        Bitmap.createScaledBitmap(bitmap, target.width, target.height, true)
    } else {
        bitmap
    }
    return try {
        val w = sampled.width
        val h = sampled.height
        val pixels = IntArray(w * h)
        sampled.getPixels(pixels, 0, w, 0, 0, w, h)
        PerspectiveCropEngine.autoDetectDocumentQuad(pixels, w, h)
    } finally {
        if (sampled !== bitmap && !sampled.isRecycled) sampled.recycle()
    }
}

private fun computeFittedImageRect(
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

private fun findNearestHandle(
    touchPos: Offset,
    quad: NormalizedQuad,
    imageRect: Rect,
    hitRadiusPx: Float
): ActiveCropHandle? {
    var bestHandle: ActiveCropHandle? = null
    var bestDist = hitRadiusPx

    // Ưu tiên 4 đỉnh góc trước để tránh trung điểm cạnh tranh điểm chạm khi khung nhỏ.
    quad.points.forEachIndexed { idx, pt ->
        val cx = imageRect.left + pt.x * imageRect.width
        val cy = imageRect.top + pt.y * imageRect.height
        val d = hypot(touchPos.x - cx, touchPos.y - cy)
        if (d <= bestDist) {
            bestDist = d
            bestHandle = ActiveCropHandle.Corner(idx)
        }
    }
    if (bestHandle != null) return bestHandle

    for (edgeIdx in 0 until 4) {
        val mid = quad.edgeMidpoint(edgeIdx)
        val cx = imageRect.left + mid.x * imageRect.width
        val cy = imageRect.top + mid.y * imageRect.height
        val d = hypot(touchPos.x - cx, touchPos.y - cy)
        if (d <= bestDist) {
            bestDist = d
            bestHandle = ActiveCropHandle.Edge(edgeIdx)
        }
    }
    return bestHandle
}

private fun lerpOffset(a: Offset, b: Offset, t: Float): Offset {
    return Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
}
