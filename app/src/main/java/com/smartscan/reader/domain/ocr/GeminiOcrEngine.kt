package com.smartscan.reader.domain.ocr

import android.graphics.Bitmap
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.remote.GeminiOcrApi
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class PreparedOcrImage(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int
)

/**
 * Engine OCR tầng 2: Nén ảnh JPEG tối ưu và gửi tới Gemini Vision API (structured JSON output).
 * Phù hợp cho sách 2 cột phức tạp, chữ mờ, tiêu đề xen kẽ và tiếng Việt có dấu.
 */
class GeminiOcrEngine(
    private val geminiApi: GeminiOcrApi,
    private val settingsProvider: suspend () -> AppSettings,
    private val imageCompressor: (File) -> PreparedOcrImage = ::compressImageForGemini
) : OcrEngine {

    override suspend fun recognize(imageFile: File): Result<OcrPageResult> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || !imageFile.isFile) {
            return@withContext Result.failure(
                IllegalArgumentException("Không tìm thấy file ảnh trang: ${imageFile.name}")
            )
        }

        val settings = settingsProvider()
        if (!settings.hasGeminiApiKey) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Chưa nhập Gemini API Key. Hãy cấu hình trong mục Cài đặt hoặc chuyển sang OCR Offline."
                )
            )
        }

        val prepared = runCatching { imageCompressor(imageFile) }.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        geminiApi.extractParagraphsFromImage(
            apiKey = settings.geminiApiKey,
            model = settings.geminiModel,
            jpegBytes = prepared.jpegBytes
        ).map { paragraphs ->
            val blocks = paragraphs.mapNotNull { dto ->
                if (dto.text.isBlank()) return@mapNotNull null
                OcrBlock(
                    text = dto.text,
                    bbox = NormalizedRect.fromGeminiBox2d(dto.box2d)
                )
            }
            OcrPageResult(
                source = OcrSource.GEMINI,
                blocks = blocks,
                imageWidth = prepared.width,
                imageHeight = prepared.height
            )
        }
    }

    companion object {
        private const val MAX_GEMINI_DIMENSION = 1600
        private const val GEMINI_JPEG_QUALITY = 82

        fun compressImageForGemini(imageFile: File): PreparedOcrImage {
            val bitmap = ImageFilterProcessor.decodeSampledBitmap(imageFile, MAX_GEMINI_DIMENSION)
            return try {
                val out = ByteArrayOutputStream()
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, GEMINI_JPEG_QUALITY, out)
                check(ok) { "Không thể nén ảnh JPEG gửi Gemini OCR." }
                PreparedOcrImage(
                    jpegBytes = out.toByteArray(),
                    width = bitmap.width,
                    height = bitmap.height
                )
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }
}
