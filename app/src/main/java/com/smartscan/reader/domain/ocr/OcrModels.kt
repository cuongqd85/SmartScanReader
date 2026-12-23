package com.smartscan.reader.domain.ocr

import com.smartscan.reader.data.local.OcrMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.roundToInt

/**
 * Bounding box chuẩn hóa theo tỉ lệ [0f..1f] so với kích thước ảnh trang.
 */
@Serializable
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

@Serializable
data class OcrLine(
    val text: String,
    val bbox: NormalizedRect = NormalizedRect.EMPTY
)

data class OcrBlock(
    val text: String,
    val bbox: NormalizedRect = NormalizedRect.EMPTY,
    val lines: List<OcrLine> = emptyList()
)

/**
 * Bộ tuần tự hóa JSON gọn nhẹ cho danh sách dòng OCR (`ParagraphEntity.linesJson`)
 * phục vụ xuất Searchable PDF chính xác tới từng dòng.
 */
object OcrLinesCodec {
    @Serializable
    private data class CompactLineDto(
        @SerialName("t") val text: String,
        @SerialName("l") val left: Float,
        @SerialName("tp") val top: Float,
        @SerialName("r") val right: Float,
        @SerialName("b") val bottom: Float
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private fun round4(value: Float): Float {
        if (!value.isFinite()) return 0f
        return (value * 10_000f).roundToInt() / 10_000f
    }

    fun encode(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val valid = lines.mapNotNull { line ->
            val clean = line.text.replace(Regex("""\s+"""), " ").trim()
            val box = line.bbox.clamped()
            if (clean.isEmpty() || !box.isValid) {
                null
            } else {
                CompactLineDto(
                    text = clean,
                    left = round4(box.left),
                    top = round4(box.top),
                    right = round4(box.right),
                    bottom = round4(box.bottom)
                )
            }
        }
        if (valid.isEmpty()) return ""
        return json.encodeToString(valid)
    }

    fun decode(rawJson: String?): List<OcrLine> {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return emptyList()
        runCatching {
            val dtos = json.decodeFromString<List<CompactLineDto>>(trimmed)
            return dtos.mapNotNull { dto ->
                val clean = dto.text.replace(Regex("""\s+"""), " ").trim()
                val box = NormalizedRect(dto.left, dto.top, dto.right, dto.bottom).clamped()
                if (clean.isEmpty() || !box.isValid) null else OcrLine(text = clean, bbox = box)
            }
        }
        return runCatching {
            json.decodeFromString<List<OcrLine>>(trimmed).mapNotNull { line ->
                val clean = line.text.replace(Regex("""\s+"""), " ").trim()
                val box = line.bbox.clamped()
                if (clean.isEmpty() || !box.isValid) null else OcrLine(text = clean, bbox = box)
            }
        }.getOrDefault(emptyList())
    }
}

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
