package com.smartscan.reader.domain.scanner

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Mức chất lượng & nén dung lượng khi dựng file PDF từ ảnh trang.
 */
enum class PdfQualityPreset(
    val maxBitmapDimension: Int,
    val jpegQuality: Int,
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    COMPACT(
        maxBitmapDimension = 1400,
        jpegQuality = 72,
        displayName = "Nhẹ (Cloud/Zalo)",
        shortLabel = "Nhẹ",
        description = "Tối đa 1400 px — dung lượng gọn nhẹ, tối ưu tải lên Cloud và gửi Zalo."
    ),
    STANDARD(
        maxBitmapDimension = 1800,
        jpegQuality = 82,
        displayName = "Cân bằng",
        shortLabel = "Cân bằng",
        description = "Tối đa 1800 px — cân bằng giữa độ rõ chữ và dung lượng tệp."
    ),
    HIGH(
        maxBitmapDimension = 2480,
        jpegQuality = 90,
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
 * Tính toán khổ giấy (A4 / Auto-fit / Letter, 72 dpi) và vị trí đặt ảnh giữ đúng tỉ lệ khung hình.
 * Tách riêng thuần Kotlin để dễ dàng kiểm thử bằng JVM unit test.
 */
object PdfLayoutCalculator {
    const val A4_SHORT_PT = 595
    const val A4_LONG_PT = 842
    const val LETTER_SHORT_PT = 612
    const val LETTER_LONG_PT = 792

    fun calculatePlacement(
        imageWidth: Int,
        imageHeight: Int,
        marginPt: Float = 0f
    ): PdfPagePlacement = calculatePlacement(
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        pageSizeMode = PdfPageSizeMode.A4,
        marginPt = marginPt,
        reserveFooterPt = 0f
    )

    fun calculatePlacement(
        imageWidth: Int,
        imageHeight: Int,
        options: PdfExportOptions
    ): PdfPagePlacement = calculatePlacement(
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        pageSizeMode = options.pageSizeMode,
        marginPt = options.marginPreset.marginPt,
        reserveFooterPt = PdfWatermarkLayout.reservedFooterPt(options)
    )

    fun calculatePlacement(
        imageWidth: Int,
        imageHeight: Int,
        pageSizeMode: PdfPageSizeMode,
        marginPt: Float = 0f,
        reserveFooterPt: Float = 0f
    ): PdfPagePlacement {
        require(imageWidth > 0 && imageHeight > 0) {
            "Kích thước ảnh không hợp lệ: ${imageWidth}x$imageHeight"
        }
        val safeMargin = marginPt.coerceAtLeast(0f)
        val safeFooter = reserveFooterPt.coerceAtLeast(0f)
        val isLandscape = imageWidth > imageHeight

        val (pageWidth, pageHeight) = when (pageSizeMode) {
            PdfPageSizeMode.A4 -> {
                if (isLandscape) A4_LONG_PT to A4_SHORT_PT else A4_SHORT_PT to A4_LONG_PT
            }
            PdfPageSizeMode.LETTER -> {
                if (isLandscape) LETTER_LONG_PT to LETTER_SHORT_PT else LETTER_SHORT_PT to LETTER_LONG_PT
            }
            PdfPageSizeMode.AUTO_FIT -> {
                PdfWatermarkLayout.estimateAutoFitPageSize(
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                    marginPt = safeMargin,
                    reserveFooterPt = safeFooter
                )
            }
        }

        val availW = (pageWidth - safeMargin * 2f).coerceAtLeast(1f)
        val availH = (pageHeight - safeMargin * 2f - safeFooter).coerceAtLeast(1f)
        val scale = min(availW / imageWidth.toFloat(), availH / imageHeight.toFloat())
        val drawW = imageWidth * scale
        val drawH = imageHeight * scale
        val left = (pageWidth - drawW) / 2f
        val top = safeMargin + (availH - drawH) / 2f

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

/**
 * Hỗ trợ vẽ Watermark bảo mật chéo và số trang chân trang lên Canvas PDF.
 */
object PdfCanvasDecorationDrawer {
    fun drawDecorations(
        canvas: Canvas,
        pageWidth: Int,
        pageHeight: Int,
        pageNumber: Int,
        totalPages: Int,
        options: PdfExportOptions
    ) {
        if (options.hasWatermark) {
            val points = PdfWatermarkLayout.computeGridPoints(
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                text = options.cleanWatermarkText,
                angleDeg = options.watermarkAngleDeg
            )
            if (points.isNotEmpty()) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(options.watermarkAlpha.coerceIn(14, 96), 88, 96, 112)
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    textSize = points.first().fontSizePt
                }
                points.forEach { pt ->
                    canvas.save()
                    canvas.rotate(pt.angleDeg, pt.xPt, pt.yPt)
                    canvas.drawText(options.cleanWatermarkText, pt.xPt, pt.yPt, paint)
                    canvas.restore()
                }
            }
        }

        if (options.showPageNumbers) {
            val placement = PdfWatermarkLayout.computePageNumberPlacement(
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                pageNumber = pageNumber,
                totalPages = totalPages
            )
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(195, 71, 85, 105)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
                textSize = placement.fontSizePt
            }
            canvas.drawText(
                placement.label,
                placement.centerXPt,
                placement.baselineYPt,
                footerPaint
            )
        }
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

    fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int {
        val effectiveMargin = if (options.marginPreset != PdfMarginPreset.NONE) {
            options.marginPreset.marginPt
        } else {
            marginPt
        }
        return writePdf(imageFiles, outputTempFile, effectiveMargin, maxBitmapDimension)
    }
}

class AndroidPdfWriterBackend(
    private val defaultMaxBitmapDimension: Int = PdfQualityPreset.HIGH.maxBitmapDimension
) : PdfWriterBackend {
    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float
    ): Int = writePdf(imageFiles, outputTempFile, marginPt, defaultMaxBitmapDimension, PdfExportOptions())

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int
    ): Int = writePdf(
        imageFiles = imageFiles,
        outputTempFile = outputTempFile,
        marginPt = marginPt,
        maxBitmapDimension = maxBitmapDimension,
        options = PdfExportOptions()
    )

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int {
        require(!options.hasPassword) {
            "AndroidPdfWriterBackend không hỗ trợ mã hóa mật khẩu PDF trực tiếp. Hãy sử dụng CompactPdfWriter."
        }
        val safeMaxDim = maxBitmapDimension.coerceIn(600, 4096)
        val effectiveMargin = if (options.marginPreset != PdfMarginPreset.NONE) {
            options.marginPreset.marginPt
        } else {
            marginPt
        }
        val reserveFooterPt = if (options.showPageNumbers) {
            (PdfWatermarkLayout.FOOTER_RESERVED_PT - effectiveMargin).coerceAtLeast(0f)
        } else {
            0f
        }
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val pdfDocument = PdfDocument()
        var writtenPages = 0
        val totalPages = imageFiles.size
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
                        pageSizeMode = options.pageSizeMode,
                        marginPt = effectiveMargin,
                        reserveFooterPt = reserveFooterPt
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
                        page.canvas.drawBitmap(bitmap, null, dstRect, bitmapPaint)
                        if (options.hasWatermark || options.showPageNumbers) {
                            PdfCanvasDecorationDrawer.drawDecorations(
                                canvas = page.canvas,
                                pageWidth = placement.pageWidth,
                                pageHeight = placement.pageHeight,
                                pageNumber = index + 1,
                                totalPages = totalPages,
                                options = options
                            )
                        }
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
                runCatching { out.fd.sync() }
            }
        } finally {
            pdfDocument.close()
        }
        return writtenPages
    }
}

class PdfBuilder(
    private val backend: PdfWriterBackend = CompactPdfWriter()
) {
    /**
     * Tái tạo file PDF nhiều trang từ danh sách file ảnh theo đúng thứ tự.
     * Ghi ra file tạm rồi đổi tên nguyên tử để tránh làm hỏng PDF cũ khi gặp lỗi.
     */
    fun buildPdf(
        imageFiles: List<File>,
        outputFile: File,
        marginPt: Float = 0f,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.HIGH,
        options: PdfExportOptions = PdfExportOptions()
    ): Result<File> = runCatching {
        require(imageFiles.isNotEmpty()) { "Cần ít nhất 1 trang ảnh để tạo file PDF" }
        imageFiles.forEach { file ->
            require(file.exists() && file.length() > 0L) {
                "Thiếu hoặc rỗng file ảnh trang: ${file.name}"
            }
        }

        val parentDir = outputFile.parentFile?.apply { mkdirs() }
        val tempFile = File.createTempFile("${outputFile.name}.", ".tmp", parentDir)
        try {
            val pages = backend.writePdf(
                imageFiles = imageFiles,
                outputTempFile = tempFile,
                marginPt = marginPt,
                maxBitmapDimension = qualityPreset.maxBitmapDimension,
                options = options
            )
            check(pages == imageFiles.size) {
                "Số trang PDF tạo ra ($pages) không khớp danh sách ảnh (${imageFiles.size})"
            }
            check(tempFile.exists() && tempFile.length() > 0L) {
                "File PDF tạm không được tạo thành công"
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outputFile)
            outputFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
