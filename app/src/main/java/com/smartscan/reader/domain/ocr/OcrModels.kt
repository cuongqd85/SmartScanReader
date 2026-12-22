package com.smartscan.reader.domain.ocr

import com.smartscan.reader.data.local.OcrMode
import java.io.File
import kotlin.math.roundToInt

/**
 * Bounding box chuẩn hóa theo tỉ lệ [0f..1f] so với kích thước ảnh trang.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isValid: Boolean get() = right > left && bottom > top

    fun clamped(): NormalizedRect {
        val cLeft = left.coerceIn(0f, 1f)
        val cTop = top.coerceIn(0f, 1f)
        val cRight = right.coerceIn(cLeft, 1f)
        val cBottom = bottom.coerceIn(cTop, 1f)
        return NormalizedRect(cLeft, cTop, cRight, cBottom)
    }

    companion object {
        val EMPTY = NormalizedRect(0f, 0f, 0f, 0f)

        fun fromPixels(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            imageWidth: Int,
            imageHeight: Int
        ): NormalizedRect {
            if (imageWidth <= 0 || imageHeight <= 0) return EMPTY
            val w = imageWidth.toFloat()
            val h = imageHeight.toFloat()
            return NormalizedRect(
                left = left / w,
                top = top / h,
                right = right / w,
                bottom = bottom / h
            ).clamped()
        }

        /**
         * Quy đổi `box_2d` `[ymin, xmin, ymax, xmax]` dạng `List<Double>?` sang thang `0..1000` (Int).
         * Nếu toàn bộ tọa độ nằm trong `[0.0..1.0]` (GPT-4o / Claude / Qwen-VL / Pixtral),
         * tự nhân 1000 trước khi làm tròn về `Int`.
         */
        fun normalizeBox2dTo1000(box2d: List<Double>?): List<Int>? {
            if (box2d == null || box2d.size != 4) return null
            if (box2d.any { !it.isFinite() }) return null
            val minVal = box2d.minOrNull() ?: return null
            val maxVal = box2d.maxOrNull() ?: return null
            val isUnitScale = minVal >= 0.0 && maxVal <= 1.0 && maxVal > 0.0
            val factor = if (isUnitScale) 1000.0 else 1.0
            return box2d.map { (it * factor).roundToInt() }
        }

        /**
         * Chuyển đổi tọa độ box_2d [ymin, xmin, ymax, xmax] (tự hỗ trợ cả 0..1 và 0..1000, số thực hoặc số nguyên).
         */
        fun fromGeminiBox2d(box2d: List<Double>?): NormalizedRect {
            val scaled = normalizeBox2dTo1000(box2d) ?: return EMPTY
            val yMin = scaled[0] / 1000f
            val xMin = scaled[1] / 1000f
            val yMax = scaled[2] / 1000f
            val xMax = scaled[3] / 1000f
            return NormalizedRect(xMin, yMin, xMax, yMax).clamped()
        }
    }
}

data class OcrBlock(
    val text: String,
    val bbox: NormalizedRect = NormalizedRect.EMPTY
)

data class OcrPageResult(
    val source: String,
    val blocks: List<OcrBlock>,
    val imageWidth: Int,
    val imageHeight: Int
)

interface OcrEngine {
    suspend fun recognize(imageFile: File): Result<OcrPageResult>
}

interface OcrRunner {
    suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult>
}
