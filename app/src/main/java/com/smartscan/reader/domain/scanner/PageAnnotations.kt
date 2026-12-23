package com.smartscan.reader.domain.scanner

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@Serializable
enum class TextBoxAlignment(val label: String) {
    LEFT("Trái"),
    CENTER("Giữa"),
    RIGHT("Phải")
}

@Serializable
enum class RedactStyle(val label: String, val description: String) {
    MOSAIC_PIXELATE("Mosaic", "Làm nhòe ô vuông bảo mật (che số CCCD / STK)"),
    SOLID_BLACK("Bôi đen", "Che đen kín tuyệt đối"),
    SOLID_WHITE("Xóa trắng", "Che nền trắng kiểu bút xóa")
}

/**
 * Kiến trúc lớp chú thích không phá hủy (`PageEntity.annotationsJson`) lưu tọa độ chuẩn hóa `[0f..1f]`
 * theo chiều rộng & chiều cao trang hiện tại. Khi đổi bộ lọc hoặc xoay trang 90°, toàn bộ đối tượng
 * được bảo toàn và tự động quy đổi tọa độ chính xác.
 */
@Serializable
sealed interface PageAnnotation {
    val id: String
    val normCenterX: Float
    val normCenterY: Float
    val rotationDeg: Float

    fun withPosition(newCenterX: Float, newCenterY: Float): PageAnnotation
    fun withScaleFactor(scaleMultiplier: Float): PageAnnotation
    fun withRotation(newRotationDeg: Float): PageAnnotation

    /**
     * Chữ ký tay PNG trong suốt (vẽ trực tiếp hoặc tách nền từ giấy) hoặc con dấu ngày.
     */
    @Serializable
    @SerialName("image_stamp")
    data class ImageStamp(
        override val id: String = newAnnotationId("stamp"),
        val imagePath: String,
        override val normCenterX: Float = 0.72f,
        override val normCenterY: Float = 0.80f,
        val normWidth: Float = 0.30f,
        val aspectRatio: Float = 2.4f,
        override val rotationDeg: Float = 0f,
        val opacity: Float = 1.0f
    ) : PageAnnotation {
        override fun withPosition(newCenterX: Float, newCenterY: Float): ImageStamp = copy(
            normCenterX = newCenterX.coerceIn(0.02f, 0.98f),
            normCenterY = newCenterY.coerceIn(0.02f, 0.98f)
        )

        override fun withScaleFactor(scaleMultiplier: Float): ImageStamp = copy(
            normWidth = (normWidth * scaleMultiplier).coerceIn(
                StampLayoutCalculator.MIN_NORM_WIDTH,
                StampLayoutCalculator.MAX_NORM_WIDTH
            )
        )

        override fun withRotation(newRotationDeg: Float): ImageStamp = copy(
            rotationDeg = PageAnnotationTransformer.normalizeDegrees(newRotationDeg)
        )
    }

    /**
     * Hộp văn bản chèn chữ điền biểu mẫu PDF (họ tên, ngày tháng, ghi chú...).
     */
    @Serializable
    @SerialName("text_box")
    data class TextBox(
        override val id: String = newAnnotationId("text"),
        val text: String,
        override val normCenterX: Float = 0.50f,
        override val normCenterY: Float = 0.50f,
        val normWidth: Float = 0.42f,
        /** Tỉ lệ cỡ chữ so với `min(pageWidth, pageHeight)` — bất biến khi xoay trang 90°. */
        val fontSizeRatio: Float = 0.026f,
        val colorArgb: Int = DEFAULT_INK_BLUE_ARGB,
        val alignment: TextBoxAlignment = TextBoxAlignment.LEFT,
        val bold: Boolean = false,
        override val rotationDeg: Float = 0f,
        val opacity: Float = 1.0f
    ) : PageAnnotation {
        override fun withPosition(newCenterX: Float, newCenterY: Float): TextBox = copy(
            normCenterX = newCenterX.coerceIn(0.02f, 0.98f),
            normCenterY = newCenterY.coerceIn(0.02f, 0.98f)
        )

        override fun withScaleFactor(scaleMultiplier: Float): TextBox = copy(
            fontSizeRatio = (fontSizeRatio * scaleMultiplier).coerceIn(MIN_FONT_RATIO, MAX_FONT_RATIO),
            normWidth = (normWidth * scaleMultiplier).coerceIn(0.10f, 0.95f)
        )

        override fun withRotation(newRotationDeg: Float): TextBox = copy(
            rotationDeg = PageAnnotationTransformer.normalizeDegrees(newRotationDeg)
        )
    }

    /**
     * Khung che bảo mật (Mosaic pixelate / Bôi đen / Xóa trắng) để che số CCCD, số tài khoản, SĐT.
     */
    @Serializable
    @SerialName("redact_box")
    data class RedactBox(
        override val id: String = newAnnotationId("redact"),
        override val normCenterX: Float = 0.50f,
        override val normCenterY: Float = 0.50f,
        val normWidth: Float = 0.36f,
        val normHeight: Float = 0.055f,
        val style: RedactStyle = RedactStyle.MOSAIC_PIXELATE,
        val colorArgb: Int = DEFAULT_REDACT_BLACK_ARGB,
        val mosaicBlockRatio: Float = 0.018f,
        override val rotationDeg: Float = 0f
    ) : PageAnnotation {
        override fun withPosition(newCenterX: Float, newCenterY: Float): RedactBox = copy(
            normCenterX = newCenterX.coerceIn(0.01f, 0.99f),
            normCenterY = newCenterY.coerceIn(0.01f, 0.99f)
        )

        override fun withScaleFactor(scaleMultiplier: Float): RedactBox = copy(
            normWidth = (normWidth * scaleMultiplier).coerceIn(MIN_RECT_SIZE, MAX_RECT_SIZE),
            normHeight = (normHeight * scaleMultiplier).coerceIn(MIN_RECT_HEIGHT, MAX_RECT_SIZE)
        )

        override fun withRotation(newRotationDeg: Float): RedactBox = copy(
            rotationDeg = PageAnnotationTransformer.normalizeDegrees(newRotationDeg)
        )
    }

    /**
     * Khung tô sáng bán trong suốt (Highlight vàng / xanh / hồng).
     */
    @Serializable
    @SerialName("highlight_rect")
    data class HighlightRect(
        override val id: String = newAnnotationId("hl"),
        override val normCenterX: Float = 0.50f,
        override val normCenterY: Float = 0.50f,
        val normWidth: Float = 0.45f,
        val normHeight: Float = 0.045f,
        val colorArgb: Int = HIGHLIGHT_YELLOW_ARGB,
        val opacity: Float = 0.38f,
        override val rotationDeg: Float = 0f
    ) : PageAnnotation {
        override fun withPosition(newCenterX: Float, newCenterY: Float): HighlightRect = copy(
            normCenterX = newCenterX.coerceIn(0.01f, 0.99f),
            normCenterY = newCenterY.coerceIn(0.01f, 0.99f)
        )

        override fun withScaleFactor(scaleMultiplier: Float): HighlightRect = copy(
            normWidth = (normWidth * scaleMultiplier).coerceIn(MIN_RECT_SIZE, MAX_RECT_SIZE),
            normHeight = (normHeight * scaleMultiplier).coerceIn(MIN_RECT_HEIGHT, MAX_RECT_SIZE)
        )

        override fun withRotation(newRotationDeg: Float): HighlightRect = copy(
            rotationDeg = PageAnnotationTransformer.normalizeDegrees(newRotationDeg)
        )
    }

    companion object {
        const val MIN_FONT_RATIO = 0.012f
        const val MAX_FONT_RATIO = 0.085f
        const val MIN_RECT_SIZE = 0.04f
        const val MIN_RECT_HEIGHT = 0.018f
        const val MAX_RECT_SIZE = 0.96f

        const val DEFAULT_INK_BLUE_ARGB: Int = 0xFF102A76.toInt()
        const val DEFAULT_INK_BLACK_ARGB: Int = 0xFF141418.toInt()
        const val DEFAULT_INK_RED_ARGB: Int = 0xFFBA1A1A.toInt()
        const val DEFAULT_REDACT_BLACK_ARGB: Int = 0xFF111315.toInt()

        const val HIGHLIGHT_YELLOW_ARGB: Int = 0xFFFACC15.toInt()
        const val HIGHLIGHT_GREEN_ARGB: Int = 0xFF4ADE80.toInt()
        const val HIGHLIGHT_PINK_ARGB: Int = 0xFFF472B6.toInt()
        const val HIGHLIGHT_BLUE_ARGB: Int = 0xFF38BDF8.toInt()

        fun newAnnotationId(prefix: String = "ann"): String {
            return "${prefix}_${UUID.randomUUID().toString().take(8)}"
        }
    }
}

/**
 * Bộ mã hóa/giải mã JSON gọn nhẹ, an toàn lỗi cho `PageEntity.annotationsJson` & `PageEntity.adjustmentsJson`.
 */
object PageAnnotationsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    fun encodeAnnotations(annotations: List<PageAnnotation>): String {
        if (annotations.isEmpty()) return ""
        return json.encodeToString(annotations)
    }

    fun decodeAnnotations(rawJson: String?): List<PageAnnotation> {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            json.decodeFromString<List<PageAnnotation>>(trimmed)
        }.getOrDefault(emptyList())
    }

    fun encodeAdjustments(adjustments: ImageAdjustments): String {
        val clamped = adjustments.clamped()
        if (clamped.isNeutral) return ""
        return json.encodeToString(clamped)
    }

    fun decodeAdjustments(rawJson: String?): ImageAdjustments {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return ImageAdjustments()
        return runCatching {
            json.decodeFromString<ImageAdjustments>(trimmed).clamped()
        }.getOrDefault(ImageAdjustments())
    }
}

/**
 * Phép biến đổi hình học 90° CW/CCW và tính khung chọn (hit-test / bounding box) thuần Kotlin cho [PageAnnotation].
 */
object PageAnnotationTransformer {

    fun normalizeDegrees(deg: Float): Float {
        if (!deg.isFinite()) return 0f
        val mod = deg % 360f
        return if (mod < 0f) mod + 360f else mod
    }

    /**
     * Xoay tọa độ chuẩn hóa `(x, y) in [0..1]^2` theo góc xoay 90° của trang:
     * - Thuận chiều kim đồng hồ (`clockwise = true`): `(x', y') = (1 - y, x)`
     * - Ngược chiều kim đồng hồ (`clockwise = false`): `(x', y') = (y, 1 - x)`
     */
    fun rotatePoint90(normX: Float, normY: Float, clockwise: Boolean): Pair<Float, Float> {
        val cx = normX.coerceIn(0f, 1f)
        val cy = normY.coerceIn(0f, 1f)
        return if (clockwise) {
            (1f - cy).coerceIn(0f, 1f) to cx
        } else {
            cy to (1f - cx).coerceIn(0f, 1f)
        }
    }

    /**
     * Chuyển đổi một [PageAnnotation] khi trang ảnh xoay 90° CW hoặc CCW.
     * - Bảo toàn chính xác vị trí vật lý `(normCenterX, normCenterY)` trên mặt giấy.
     * - Với `RedactBox` / `HighlightRect`: hoán đổi `normWidth <-> normHeight` để vùng che/tô phủ khớp 100% vùng chữ sau khi `W <-> H`.
     * - Với `ImageStamp` / `TextBox`: cộng góc xoay `±90°` và quy đổi `normWidth` theo tỉ lệ `oldPageWidth / oldPageHeight`
     *   để kích thước chữ ký trên tờ giấy giữ nguyên tuyệt đối (xoay 4 lần hoặc CW rồi CCW khôi phục y hệt 100%).
     */
    fun rotate90(
        annotation: PageAnnotation,
        clockwise: Boolean,
        oldPageWidth: Int = 0,
        oldPageHeight: Int = 0
    ): PageAnnotation {
        val (newCx, newCy) = rotatePoint90(annotation.normCenterX, annotation.normCenterY, clockwise)
        val deltaDeg = if (clockwise) 90f else -90f
        val aspectScale = if (oldPageWidth > 0 && oldPageHeight > 0) {
            oldPageWidth.toFloat() / oldPageHeight.toFloat()
        } else {
            1f
        }

        return when (annotation) {
            is PageAnnotation.ImageStamp -> annotation.copy(
                normCenterX = newCx,
                normCenterY = newCy,
                normWidth = (annotation.normWidth * aspectScale).coerceIn(0.04f, 0.96f),
                rotationDeg = normalizeDegrees(annotation.rotationDeg + deltaDeg)
            )

            is PageAnnotation.TextBox -> annotation.copy(
                normCenterX = newCx,
                normCenterY = newCy,
                normWidth = (annotation.normWidth * aspectScale).coerceIn(0.06f, 0.96f),
                rotationDeg = normalizeDegrees(annotation.rotationDeg + deltaDeg)
            )

            is PageAnnotation.RedactBox -> annotation.copy(
                normCenterX = newCx,
                normCenterY = newCy,
                normWidth = annotation.normHeight.coerceIn(0.01f, 0.98f),
                normHeight = annotation.normWidth.coerceIn(0.01f, 0.98f)
            )

            is PageAnnotation.HighlightRect -> annotation.copy(
                normCenterX = newCx,
                normCenterY = newCy,
                normWidth = annotation.normHeight.coerceIn(0.01f, 0.98f),
                normHeight = annotation.normWidth.coerceIn(0.01f, 0.98f)
            )
        }
    }

    fun rotate90All(
        annotations: List<PageAnnotation>,
        clockwise: Boolean,
        oldPageWidth: Int = 0,
        oldPageHeight: Int = 0
    ): List<PageAnnotation> {
        if (annotations.isEmpty()) return emptyList()
        return annotations.map { rotate90(it, clockwise, oldPageWidth, oldPageHeight) }
    }

    /**
     * Tính hình chữ nhật cơ sở (chưa xoay) theo pixel của một [PageAnnotation] trên trang `(pageWidthPx, pageHeightPx)`.
     */
    fun computeUnrotatedRectPx(
        annotation: PageAnnotation,
        pageWidthPx: Int,
        pageHeightPx: Int
    ): StampRectPx {
        val pageW = pageWidthPx.coerceAtLeast(1).toFloat()
        val pageH = pageHeightPx.coerceAtLeast(1).toFloat()
        val cx = annotation.normCenterX.coerceIn(0f, 1f) * pageW
        val cy = annotation.normCenterY.coerceIn(0f, 1f) * pageH

        val (boxW, boxH) = when (annotation) {
            is PageAnnotation.ImageStamp -> {
                val safeAspect = annotation.aspectRatio.takeIf { it.isFinite() && it > 0.05f } ?: 2.4f
                val w = (annotation.normWidth.coerceIn(0.04f, 0.96f) * pageW).coerceAtLeast(12f)
                val h = (w / safeAspect).coerceAtLeast(12f)
                w to h
            }

            is PageAnnotation.TextBox -> {
                val minDim = min(pageW, pageH)
                val fontPx = (minDim * annotation.fontSizeRatio.coerceIn(
                    PageAnnotation.MIN_FONT_RATIO,
                    PageAnnotation.MAX_FONT_RATIO
                )).coerceAtLeast(8f)
                val w = (annotation.normWidth.coerceIn(0.06f, 0.96f) * pageW).coerceAtLeast(fontPx * 2f)
                val estCharsPerLine = max(1, (w / (fontPx * 0.55f)).toInt())
                val lineCount = annotation.text.lines().sumOf { line ->
                    max(1, (line.length + estCharsPerLine - 1) / estCharsPerLine)
                }.coerceAtLeast(1)
                val h = (lineCount * fontPx * 1.32f + fontPx * 0.45f).coerceAtLeast(fontPx * 1.4f)
                w to h
            }

            is PageAnnotation.RedactBox -> {
                val w = (annotation.normWidth.coerceIn(0.01f, 0.98f) * pageW).coerceAtLeast(10f)
                val h = (annotation.normHeight.coerceIn(0.01f, 0.98f) * pageH).coerceAtLeast(8f)
                w to h
            }

            is PageAnnotation.HighlightRect -> {
                val w = (annotation.normWidth.coerceIn(0.01f, 0.98f) * pageW).coerceAtLeast(10f)
                val h = (annotation.normHeight.coerceIn(0.01f, 0.98f) * pageH).coerceAtLeast(8f)
                w to h
            }
        }

        return StampRectPx(
            left = cx - boxW / 2f,
            top = cy - boxH / 2f,
            right = cx + boxW / 2f,
            bottom = cy + boxH / 2f
        )
    }

    /**
     * Kiểm tra điểm chạm `(touchPxX, touchPxY)` có trúng đối tượng nào không (ưu tiên đối tượng nằm trên cùng).
     */
    fun hitTestTopMost(
        annotations: List<PageAnnotation>,
        touchPxX: Float,
        touchPxY: Float,
        pageWidthPx: Int,
        pageHeightPx: Int,
        slopPx: Float = 14f
    ): PageAnnotation? {
        for (i in annotations.indices.reversed()) {
            val ann = annotations[i]
            val rect = computeUnrotatedRectPx(ann, pageWidthPx, pageHeightPx)
            val cx = (rect.left + rect.right) / 2f
            val cy = (rect.top + rect.bottom) / 2f
            val halfW = rect.width / 2f + slopPx
            val halfH = rect.height / 2f + slopPx

            val dx = touchPxX - cx
            val dy = touchPxY - cy
            val rad = -ann.rotationDeg * (Math.PI / 180.0)
            val localX = (dx * cos(rad) - dy * sin(rad)).toFloat()
            val localY = (dx * sin(rad) + dy * cos(rad)).toFloat()
            if (localX in -halfW..halfW && localY in -halfH..halfH) {
                return ann
            }
        }
        return null
    }
}
