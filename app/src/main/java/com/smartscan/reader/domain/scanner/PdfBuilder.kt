package com.smartscan.reader.domain.scanner

import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Mức chất lượng & nén dung lượng khi dựng file PDF từ ảnh trang.
 */
enum class PdfQualityPreset(
    val maxBitmapDimension: Int,
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    COMPACT(
        maxBitmapDimension = 1400,
        displayName = "Nhẹ (Cloud/Zalo)",
        shortLabel = "Nhẹ",
        description = "Tối đa 1400 px — dung lượng gọn nhẹ, tối ưu tải lên Cloud và gửi Zalo."
    ),
    STANDARD(
        maxBitmapDimension = 1800,
        displayName = "Cân bằng",
        shortLabel = "Cân bằng",
        description = "Tối đa 1800 px — cân bằng giữa độ rõ chữ và dung lượng tệp."
    ),
    HIGH(
        maxBitmapDimension = 2480,
        displayName = "Sắc nét in ấn",
        shortLabel = "Sắc nét",
        description = "Tối đa 2480 px — chất lượng cao nhất cho in ấn và lưu trữ lâu dài."
    );

    companion object {
        fun fromName(name: String?): PdfQualityPreset {
            return entries.firstOrNull { it.name == name } ?: STANDARD
        }
    }
}

data class PdfPagePlacement(
    val pageWidth: Int,
    val pageHeight: Int,
    val drawLeft: Float,
    val drawTop: Float,
    val drawRight: Float,
    val drawBottom: Float
)

/**
 * Tính toán khổ giấy A4 (72 dpi) và vị trí đặt ảnh giữ đúng tỉ lệ khung hình.
 * Tách riêng thuần Kotlin để dễ dàng kiểm thử bằng JVM unit test.
 */
object PdfLayoutCalculator {
    const val A4_SHORT_PT = 595
    const val A4_LONG_PT = 842

    fun calculatePlacement(
        imageWidth: Int,
        imageHeight: Int,
        marginPt: Float = 0f
    ): PdfPagePlacement {
        require(imageWidth > 0 && imageHeight > 0) {
            "Kích thước ảnh không hợp lệ: ${imageWidth}x$imageHeight"
        }
        val safeMargin = marginPt.coerceAtLeast(0f)
        val isLandscape = imageWidth > imageHeight
        val pageWidth = if (isLandscape) A4_LONG_PT else A4_SHORT_PT
        val pageHeight = if (isLandscape) A4_SHORT_PT else A4_LONG_PT

        val availW = (pageWidth - safeMargin * 2f).coerceAtLeast(1f)
        val availH = (pageHeight - safeMargin * 2f).coerceAtLeast(1f)
        val scale = min(availW / imageWidth.toFloat(), availH / imageHeight.toFloat())
        val drawW = imageWidth * scale
        val drawH = imageHeight * scale
        val left = (pageWidth - drawW) / 2f
        val top = (pageHeight - drawH) / 2f

        return PdfPagePlacement(
            pageWidth = pageWidth,
            pageHeight = pageHeight,
            drawLeft = left,
            drawTop = top,
            drawRight = left + drawW,
            drawBottom = top + drawH
        )
    }
}

interface PdfWriterBackend {
    fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float
    ): Int

    fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int
    ): Int = writePdf(imageFiles, outputTempFile, marginPt)
}

class AndroidPdfWriterBackend(
    private val defaultMaxBitmapDimension: Int = PdfQualityPreset.HIGH.maxBitmapDimension
) : PdfWriterBackend {
    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float
    ): Int = writePdf(imageFiles, outputTempFile, marginPt, defaultMaxBitmapDimension)

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int
    ): Int {
        val safeMaxDim = maxBitmapDimension.coerceIn(600, 4096)
        val pdfDocument = PdfDocument()
        var writtenPages = 0
        try {
            imageFiles.forEachIndexed { index, imageFile ->
                val bitmap = ImageFilterProcessor.decodeSampledBitmap(
                    file = imageFile,
                    maxDimension = safeMaxDim
                )
                try {
                    val placement = PdfLayoutCalculator.calculatePlacement(
                        imageWidth = bitmap.width,
                        imageHeight = bitmap.height,
                        marginPt = marginPt
                    )
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        placement.pageWidth,
                        placement.pageHeight,
                        index + 1
                    ).create()
                    val page = pdfDocument.startPage(pageInfo)
                    try {
                        page.canvas.drawColor(Color.WHITE)
                        val dstRect = RectF(
                            placement.drawLeft,
                            placement.drawTop,
                            placement.drawRight,
                            placement.drawBottom
                        )
                        page.canvas.drawBitmap(bitmap, null, dstRect, null)
                        writtenPages++
                    } finally {
                        pdfDocument.finishPage(page)
                    }
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
            FileOutputStream(outputTempFile).use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
        } finally {
            pdfDocument.close()
        }
        return writtenPages
    }
}

class PdfBuilder(
    private val backend: PdfWriterBackend = AndroidPdfWriterBackend()
) {
    /**
     * Tái tạo file PDF nhiều trang từ danh sách file ảnh theo đúng thứ tự.
     * Ghi ra file tạm rồi đổi tên nguyên tử để tránh làm hỏng PDF cũ khi gặp lỗi.
     */
    fun buildPdf(
        imageFiles: List<File>,
        outputFile: File,
        marginPt: Float = 0f,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.HIGH
    ): Result<File> = runCatching {
        require(imageFiles.isNotEmpty()) { "Cần ít nhất 1 trang ảnh để tạo file PDF" }
        imageFiles.forEach { file ->
            require(file.exists() && file.length() > 0L) {
                "Thiếu hoặc rỗng file ảnh trang: ${file.name}"
            }
        }

        outputFile.parentFile?.mkdirs()
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        try {
            val pages = backend.writePdf(
                imageFiles = imageFiles,
                outputTempFile = tempFile,
                marginPt = marginPt,
                maxBitmapDimension = qualityPreset.maxBitmapDimension
            )
            check(pages == imageFiles.size) {
                "Số trang PDF tạo ra ($pages) không khớp danh sách ảnh (${imageFiles.size})"
            }
            check(tempFile.exists() && tempFile.length() > 0L) {
                "File PDF tạm không được tạo thành công"
            }
            if (outputFile.exists()) {
                outputFile.delete()
            }
            check(tempFile.renameTo(outputFile)) {
                "Không thể lưu file PDF tại ${outputFile.absolutePath}"
            }
            outputFile
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }
}
