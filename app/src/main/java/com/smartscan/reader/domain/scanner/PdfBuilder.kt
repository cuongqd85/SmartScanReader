package com.smartscan.reader.domain.scanner

import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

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
}

class AndroidPdfWriterBackend(
    private val maxBitmapDimension: Int = 2480
) : PdfWriterBackend {
    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float
    ): Int {
        val pdfDocument = PdfDocument()
        var writtenPages = 0
        try {
            imageFiles.forEachIndexed { index, imageFile ->
                val bitmap = ImageFilterProcessor.decodeSampledBitmap(
                    file = imageFile,
                    maxDimension = maxBitmapDimension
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
        marginPt: Float = 0f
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
            val pages = backend.writePdf(imageFiles, tempFile, marginPt)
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
