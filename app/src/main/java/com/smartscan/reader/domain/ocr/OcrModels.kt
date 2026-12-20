package com.smartscan.reader.domain.ocr

import com.smartscan.reader.data.local.OcrMode
import java.io.File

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
         * Chuyển đổi tọa độ box_2d [ymin, xmin, ymax, xmax] theo thang 0..1000 của Gemini.
         */
        fun fromGeminiBox2d(box2d: List<Int>?): NormalizedRect {
            if (box2d == null || box2d.size != 4) return EMPTY
            val yMin = box2d[0] / 1000f
            val xMin = box2d[1] / 1000f
            val yMax = box2d[2] / 1000f
            val xMax = box2d[3] / 1000f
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
