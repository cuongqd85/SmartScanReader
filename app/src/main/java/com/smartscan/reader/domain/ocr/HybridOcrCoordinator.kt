package com.smartscan.reader.domain.ocr

import com.smartscan.reader.data.local.OcrMode
import java.io.File

/**
 * Điều phối giữa ML Kit OCR Offline và Gemini AI OCR Pro theo lựa chọn người dùng.
 */
class HybridOcrCoordinator(
    private val mlKitEngine: OcrEngine,
    private val geminiEngine: OcrEngine
) : OcrRunner {

    override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
        return when (mode) {
            OcrMode.MLKIT_OFFLINE -> mlKitEngine.recognize(imageFile)
            OcrMode.GEMINI_PRO -> geminiEngine.recognize(imageFile)
        }
    }
}
