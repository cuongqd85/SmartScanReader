package com.smartscan.reader.domain.ocr

import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Engine OCR tầng 1: Google ML Kit Text Recognition v2 chạy hoàn toàn offline trên thiết bị.
 * Trích xuất TextBlock kèm bounding box chuẩn hóa [0f..1f] và sắp xếp thứ tự đọc (hỗ trợ 2 cột).
 */
class MlKitOcrEngine(
    private val maxDimension: Int = 2200
) : OcrEngine, Closeable {

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun recognize(imageFile: File): Result<OcrPageResult> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || !imageFile.isFile) {
            return@withContext Result.failure(
                IllegalArgumentException("Không tìm thấy file ảnh trang: ${imageFile.name}")
            )
        }

        runCatching {
            val bitmap = ImageFilterProcessor.decodeSampledBitmap(imageFile, maxDimension)
            try {
                val width = bitmap.width
                val height = bitmap.height
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val visionText = recognizer.process(inputImage).await()

                val rawBlocks = visionText.textBlocks.mapNotNull { block ->
                    val text = block.text
                    if (text.isBlank()) return@mapNotNull null
                    val box = block.boundingBox
                    val normalized = if (box != null) {
                        NormalizedRect.fromPixels(
                            left = box.left,
                            top = box.top,
                            right = box.right,
                            bottom = box.bottom,
                            imageWidth = width,
                            imageHeight = height
                        )
                    } else {
                        NormalizedRect.EMPTY
                    }
                    val rawLines = block.lines.mapNotNull { line ->
                        val lineText = line.text.replace(Regex("""\s+"""), " ").trim()
                        if (lineText.isEmpty()) return@mapNotNull null
                        val lBox = line.boundingBox
                        val lNorm = if (lBox != null) {
                            NormalizedRect.fromPixels(
                                left = lBox.left,
                                top = lBox.top,
                                right = lBox.right,
                                bottom = lBox.bottom,
                                imageWidth = width,
                                imageHeight = height
                            )
                        } else {
                            NormalizedRect.EMPTY
                        }
                        OcrLine(text = lineText, bbox = lNorm)
                    }
                    OcrBlock(
                        text = text,
                        bbox = normalized,
                        lines = sortLinesInBlock(rawLines)
                    )
                }

                OcrPageResult(
                    source = OcrSource.MLKIT,
                    blocks = ReadingOrderSorter.sort(rawBlocks),
                    imageWidth = width,
                    imageHeight = height
                )
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.recoverCatching { err ->
            throw mapOcrError(err)
        }
    }

    override fun close() {
        runCatching { recognizer.close() }
    }

    companion object {
        internal const val MODULE_DOWNLOADING_MESSAGE =
            "Google Play Services đang tải module nhận diện chữ (OCR) lần đầu. Vui lòng giữ kết nối mạng, đợi vài giây rồi thử lại."

        internal fun isModuleUnavailableError(errorCode: Int?, message: String?): Boolean {
            if (errorCode == MlKitException.UNAVAILABLE) return true
            val msg = message.orEmpty().lowercase()
            return msg.contains("waiting for") ||
                msg.contains("optional module") ||
                msg.contains("ocr module") ||
                msg.contains("dynamite") ||
                msg.contains("download") ||
                msg.contains("not yet available") ||
                msg.contains("not installed") ||
                msg.contains("play services")
        }

        internal fun sortLinesInBlock(lines: List<OcrLine>): List<OcrLine> {
            if (lines.size <= 1) return lines
            return lines.sortedWith { a, b ->
                if (!a.bbox.isValid || !b.bbox.isValid) {
                    0
                } else {
                    val avgH = ((a.bbox.height + b.bbox.height) * 0.5f).coerceAtLeast(0.004f)
                    val dy = a.bbox.centerY - b.bbox.centerY
                    if (kotlin.math.abs(dy) <= avgH * 0.45f) {
                        a.bbox.left.compareTo(b.bbox.left)
                    } else {
                        a.bbox.top.compareTo(b.bbox.top)
                    }
                }
            }
        }

        internal fun mapOcrError(error: Throwable): Throwable {
            val errorCode = (error as? MlKitException)?.errorCode
            return if (isModuleUnavailableError(errorCode, error.message)) {
                IllegalStateException(MODULE_DOWNLOADING_MESSAGE, error)
            } else {
                error
            }
        }
    }
}
