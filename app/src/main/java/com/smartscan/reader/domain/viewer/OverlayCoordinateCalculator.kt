package com.smartscan.reader.domain.viewer

import com.smartscan.reader.data.local.entity.ParagraphEntity
import kotlin.math.min

/**
 * Hình chữ nhật tọa độ pixel trong hệ tọa độ khung chứa (container) chưa transform zoom/pan.
 */
data class OverlayRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float, slopPx: Float = 0f): Boolean {
        val safeSlop = slopPx.coerceAtLeast(0f)
        return x >= left - safeSlop &&
            x <= right + safeSlop &&
            y >= top - safeSlop &&
            y <= bottom + safeSlop
    }
}

/**
 * Trạng thái zoom/pan của trang ảnh, transform tâm (TransformOrigin.Center) khớp với Compose graphicsLayer.
 */
data class ZoomTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
)

/**
 * Vùng chọn tương ứng 1 khổ văn đã quy đổi sang tọa độ khung chứa.
 */
data class OverlayRegion(
    val paragraph: ParagraphEntity,
    val paragraphIndex: Int,
    val rect: OverlayRect,
    val hasTranslation: Boolean
)

/**
 * Bộ tính toán tọa độ thuần Kotlin cho Interactive PDF Overlay.
 * Đảm bảo đồng bộ chính xác vùng chọn và hit-test khi zoom/pan hoặc scale Fit.
 */
object OverlayCoordinateCalculator {
    private const val MIN_NORMALIZED_SPAN = 0.002f
    private const val MIN_SCALE = 1f

    fun hasValidBbox(paragraph: ParagraphEntity): Boolean {
        val l = paragraph.bboxLeft
        val t = paragraph.bboxTop
        val r = paragraph.bboxRight
        val b = paragraph.bboxBottom
        if (!l.isFinite() || !t.isFinite() || !r.isFinite() || !b.isFinite()) return false
        val cLeft = l.coerceIn(0f, 1f)
        val cTop = t.coerceIn(0f, 1f)
        val cRight = r.coerceIn(0f, 1f)
        val cBottom = b.coerceIn(0f, 1f)
        return (cRight - cLeft) >= MIN_NORMALIZED_SPAN && (cBottom - cTop) >= MIN_NORMALIZED_SPAN
    }

    fun hasAnyValidBbox(paragraphs: List<ParagraphEntity>): Boolean {
        return paragraphs.any { hasValidBbox(it) }
    }

    /**
     * Tính hình chữ nhật hiển thị thực tế của ảnh khi đặt theo ContentScale.Fit bên trong container.
     */
    fun calculateFitRect(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        paddingPx: Float = 0f
    ): OverlayRect {
        if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return OverlayRect(0f, 0f, 0f, 0f)
        }
        val safePadding = paddingPx.coerceAtLeast(0f)
        val availW = (containerWidth - safePadding * 2f).coerceAtLeast(1f)
        val availH = (containerHeight - safePadding * 2f).coerceAtLeast(1f)
        val scale = min(availW / imageWidth, availH / imageHeight)
        val drawW = imageWidth * scale
        val drawH = imageHeight * scale
        val left = (containerWidth - drawW) / 2f
        val top = (containerHeight - drawH) / 2f
        return OverlayRect(
            left = left,
            top = top,
            right = left + drawW,
            bottom = top + drawH
        )
    }

    fun mapNormalizedBbox(
        imageRect: OverlayRect,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): OverlayRect {
        val cLeft = left.coerceIn(0f, 1f)
        val cTop = top.coerceIn(0f, 1f)
        val cRight = right.coerceIn(cLeft, 1f)
        val cBottom = bottom.coerceIn(cTop, 1f)
        return OverlayRect(
            left = imageRect.left + imageRect.width * cLeft,
            top = imageRect.top + imageRect.height * cTop,
            right = imageRect.left + imageRect.width * cRight,
            bottom = imageRect.top + imageRect.height * cBottom
        )
    }

    fun computeRegions(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        paragraphs: List<ParagraphEntity>,
        paddingPx: Float = 0f
    ): List<OverlayRegion> {
        val imageRect = calculateFitRect(
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            paddingPx = paddingPx
        )
        if (imageRect.width <= 0f || imageRect.height <= 0f) return emptyList()

        return paragraphs.mapIndexedNotNull { index, paragraph ->
            if (!hasValidBbox(paragraph)) return@mapIndexedNotNull null
            val rect = mapNormalizedBbox(
                imageRect = imageRect,
                left = paragraph.bboxLeft,
                top = paragraph.bboxTop,
                right = paragraph.bboxRight,
                bottom = paragraph.bboxBottom
            )
            if (rect.width <= 0f || rect.height <= 0f) return@mapIndexedNotNull null
            OverlayRegion(
                paragraph = paragraph,
                paragraphIndex = index,
                rect = rect,
                hasTranslation = !paragraph.translatedText.isNullOrBlank()
            )
        }
    }

    /**
     * Đổi tọa độ điểm chạm trên màn hình ngược về tọa độ container trước khi zoom/pan.
     * Khớp hoàn toàn với Compose graphicsLayer (TransformOrigin.Center).
     */
    fun inverseTransformPoint(
        screenX: Float,
        screenY: Float,
        containerWidth: Float,
        containerHeight: Float,
        transform: ZoomTransform
    ): Pair<Float, Float> {
        val safeScale = transform.scale.coerceAtLeast(MIN_SCALE)
        val cx = containerWidth / 2f
        val cy = containerHeight / 2f
        val untransformedX = (screenX - cx - transform.offsetX) / safeScale + cx
        val untransformedY = (screenY - cy - transform.offsetY) / safeScale + cy
        return untransformedX to untransformedY
    }

    /**
     * Biến đổi ngược lại từ tọa độ container sang tọa độ hiển thị trên màn hình (phục vụ kiểm thử/debug).
     */
    fun forwardTransformPoint(
        pointX: Float,
        pointY: Float,
        containerWidth: Float,
        containerHeight: Float,
        transform: ZoomTransform
    ): Pair<Float, Float> {
        val cx = containerWidth / 2f
        val cy = containerHeight / 2f
        val sx = (pointX - cx) * transform.scale + cx + transform.offsetX
        val sy = (pointY - cy) * transform.scale + cy + transform.offsetY
        return sx to sy
    }

    /**
     * Giới hạn offset pan để ảnh không bị kéo ra ngoài vùng hiển thị.
     */
    fun clampOffset(
        offsetX: Float,
        offsetY: Float,
        containerWidth: Float,
        containerHeight: Float,
        scale: Float
    ): Pair<Float, Float> {
        if (scale <= 1.01f) return 0f to 0f
        val maxOffsetX = ((containerWidth * (scale - 1f)) / 2f).coerceAtLeast(0f)
        val maxOffsetY = ((containerHeight * (scale - 1f)) / 2f).coerceAtLeast(0f)
        return offsetX.coerceIn(-maxOffsetX, maxOffsetX) to
            offsetY.coerceIn(-maxOffsetY, maxOffsetY)
    }

    /**
     * Xác định khổ văn được chạm tại tọa độ màn hình (screenX, screenY).
     * Nếu có nhiều vùng chồng nhau, ưu tiên vùng có diện tích nhỏ nhất để dễ chạm chính xác.
     */
    fun hitTestParagraph(
        screenX: Float,
        screenY: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        paragraphs: List<ParagraphEntity>,
        transform: ZoomTransform = ZoomTransform(),
        paddingPx: Float = 0f,
        hitSlopPx: Float = 0f
    ): OverlayRegion? {
        val regions = computeRegions(
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            paragraphs = paragraphs,
            paddingPx = paddingPx
        )
        if (regions.isEmpty()) return null

        val (ux, uy) = inverseTransformPoint(
            screenX = screenX,
            screenY = screenY,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            transform = transform
        )

        val exactHit = regions
            .filter { it.rect.contains(ux, uy, slopPx = 0f) }
            .minByOrNull { it.rect.area }
        if (exactHit != null) return exactHit

        if (hitSlopPx > 0f) {
            val scaledSlop = hitSlopPx / transform.scale.coerceAtLeast(MIN_SCALE)
            return regions
                .filter { it.rect.contains(ux, uy, slopPx = scaledSlop) }
                .minByOrNull { region ->
                    val dx = ux - region.rect.centerX
                    val dy = uy - region.rect.centerY
                    dx * dx + dy * dy
                }
        }
        return null
    }
}
