package com.smartscan.reader.domain.ocr

import android.graphics.Bitmap
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.ai.AiServiceGateway
import com.smartscan.reader.domain.ai.AiTaskType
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

object OcrImageCompressor {
    private const val MAX_VISION_DIMENSION = 1600
    private const val VISION_JPEG_QUALITY = 82

    fun compressForVisionAi(imageFile: File): PreparedOcrImage {
        val bitmap = ImageFilterProcessor.decodeSampledBitmap(imageFile, MAX_VISION_DIMENSION)
        return try {
            val out = ByteArrayOutputStream()
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, VISION_JPEG_QUALITY, out)
            check(ok) { "Không thể nén ảnh JPEG gửi AI Vision OCR." }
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

/**
 * Engine OCR Vision tầng 2 mở rộng chạy qua AiServiceGateway (Gemini, OpenRouter, OpenAI, Claude, Groq, Mistral, Custom).
 * Tự động fallback sang provider dự phòng khi gặp 402/404/429, lỗi JSON hoặc lỗi mạng.
 */
class AiVisionOcrEngine(
    private val aiGateway: AiServiceGateway,
    private val settingsProvider: suspend () -> AppSettings,
    private val imageCompressor: (File) -> PreparedOcrImage = OcrImageCompressor::compressForVisionAi
) : OcrEngine {

    override suspend fun recognize(imageFile: File): Result<OcrPageResult> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || !imageFile.isFile) {
            return@withContext Result.failure(
                IllegalArgumentException("Không tìm thấy file ảnh trang: ${imageFile.name}")
            )
        }

        val settings = settingsProvider()
        if (!settings.hasAnyVisionAiProvider && !aiGateway.hasCandidateFor(AiTaskType.VISION_OCR)) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Chưa cấu hình AI Provider hỗ trợ Vision OCR. Hãy thêm API Key trong Cài đặt hoặc chuyển sang OCR Offline."
                )
            )
        }

        val prepared = runCatching { imageCompressor(imageFile) }.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        aiGateway.extractParagraphsFromImage(prepared.jpegBytes).map { gatewayResult ->
            val blocks = gatewayResult.value.mapNotNull { dto ->
                if (dto.text.isBlank()) return@mapNotNull null
                OcrBlock(
                    text = dto.text,
                    bbox = NormalizedRect.fromGeminiBox2d(dto.box2d)
                )
            }
            OcrPageResult(
                source = gatewayResult.providerType.ocrSourceCode,
                blocks = blocks,
                imageWidth = prepared.width,
                imageHeight = prepared.height
            )
        }
    }
}
