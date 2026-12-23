package com.smartscan.reader.domain.export

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.domain.ocr.OcrLine
import com.smartscan.reader.domain.ocr.OcrLinesCodec
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.PdfCanvasDecorationDrawer
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfLayoutCalculator
import com.smartscan.reader.domain.scanner.PdfPagePlacement
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import java.io.File
import java.io.FileOutputStream

/**
 * Một dòng text ẩn được đặt đúng vị trí trong trang Searchable PDF.
 */
data class HiddenTextLine(
    val text: String,
    val xPt: Float,
    val baselineYPt: Float,
    val fontSizePt: Float,
    val boxWidthPt: Float,
    val horizontalScaleX: Float
)

/**
 * Bộ lập bố cục lớp text ẩn cho Searchable PDF (thuần Kotlin để kiểm thử trên JVM).
 */
object SearchablePdfLayoutPlanner {
    private const val MIN_FONT_SIZE_PT = 4f
    private const val MIN_LINE_FONT_SIZE_PT = 2.5f
    private const val MAX_FONT_SIZE_PT = 36f
    private const val LINE_HEIGHT_RATIO = 1.18f
    private const val ASCENT_RATIO = 0.82f
    private const val LINE_ASCENT_RATIO = 0.80f
    private const val LINE_FONT_HEIGHT_RATIO = 0.88f
    private const val MIN_SCALE_X = 0.5f
    private const val MAX_SCALE_X = 1.6f
    private const val MIN_LINE_SCALE_X = 0.35f
    private const val MAX_LINE_SCALE_X = 2.2f

    /**
     * Tạo bbox dự phòng theo thứ tự khổ khi nguồn OCR không có tọa độ hợp lệ.
     */
    fun fallbackNormalizedBox(index: Int, totalCount: Int): FloatArray {
        val safeTotal = totalCount.coerceAtLeast(1)
        val safeIdx = index.coerceIn(0, safeTotal - 1)
        val usableHeight = 0.90f
        val slice = usableHeight / safeTotal.toFloat()
        val top = 0.05f + safeIdx * slice
        val bottom = (top + slice * 0.92f).coerceAtMost(0.97f)
        return floatArrayOf(0.05f, top, 0.95f, bottom)
    }

    /**
     * Quy đổi bounding box của một [ParagraphEntity] sang danh sách dòng text ẩn trong tọa độ PDF (pt).
     * Ưu tiên dùng danh sách `OcrLine(text, bbox)` cấp dòng trong [ParagraphEntity.linesJson] nếu có
     * để vùng bôi đen copy chữ khớp sát từng dòng thực tế; tự động fallback về thuật toán wrap cấp đoạn
     * khi `linesJson` rỗng (ví dụ tài liệu OCR cũ, AI Vision không có line bbox hoặc đoạn đã sửa tay).
     */
    fun planHiddenTextLines(
        paragraph: ParagraphEntity,
        paragraphIndex: Int,
        totalParagraphs: Int,
        placement: PdfPagePlacement,
        measureTextWidth: (text: String, fontSizePt: Float) -> Float
    ): List<HiddenTextLine> {
        val imageW = (placement.drawRight - placement.drawLeft).coerceAtLeast(1f)
        val imageH = (placement.drawBottom - placement.drawTop).coerceAtLeast(1f)

        val ocrLines = OcrLinesCodec.decode(paragraph.linesJson)
        if (ocrLines.isNotEmpty()) {
            val plannedFromLines = planExactOcrLines(
                ocrLines = ocrLines,
                placement = placement,
                imageW = imageW,
                imageH = imageH,
                measureTextWidth = measureTextWidth
            )
            if (plannedFromLines.isNotEmpty()) {
                return plannedFromLines
            }
        }

        val cleanText = paragraph.text.replace(Regex("""\s+"""), " ").trim()
        if (cleanText.isEmpty()) return emptyList()

        val (nLeft, nTop, nRight, nBottom) = if (OverlayCoordinateCalculator.hasValidBbox(paragraph)) {
            val l = paragraph.bboxLeft.coerceIn(0f, 1f)
            val t = paragraph.bboxTop.coerceIn(0f, 1f)
            val r = paragraph.bboxRight.coerceIn(l, 1f)
            val b = paragraph.bboxBottom.coerceIn(t, 1f)
            listOf(l, t, r, b)
        } else {
            fallbackNormalizedBox(paragraphIndex, totalParagraphs).toList()
        }

        val boxLeft = placement.drawLeft + imageW * nLeft
        val boxTop = placement.drawTop + imageH * nTop
        val boxWidth = (imageW * (nRight - nLeft)).coerceAtLeast(8f)
        val boxHeight = (imageH * (nBottom - nTop)).coerceAtLeast(8f)

        val words = cleanText.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        // Tìm cỡ chữ lớn nhất bằng binary search để toàn bộ dòng wrap vừa khít chiều cao bbox.
        val maxCandidate = boxHeight.coerceAtMost(MAX_FONT_SIZE_PT).coerceAtLeast(MIN_FONT_SIZE_PT)
        var low = MIN_FONT_SIZE_PT
        var high = maxCandidate
        var chosenFontSize = MIN_FONT_SIZE_PT
        var chosenLines: List<String> = wrapWords(words, boxWidth, MIN_FONT_SIZE_PT, measureTextWidth)

        if (chosenLines.size * MIN_FONT_SIZE_PT * LINE_HEIGHT_RATIO <= boxHeight * 1.05f) {
            repeat(10) {
                val mid = (low + high) / 2f
                val wrapped = wrapWords(words, boxWidth, mid, measureTextWidth)
                val totalHeight = wrapped.size * mid * LINE_HEIGHT_RATIO
                if (totalHeight <= boxHeight * 1.05f) {
                    chosenFontSize = mid
                    chosenLines = wrapped
                    low = mid
                } else {
                    high = mid
                }
            }
        }

        // Phân bổ đều chiều cao dòng bên trong bbox, đảm bảo baseline không chồng chéo khi văn bản dày.
        val lineCount = chosenLines.size.coerceAtLeast(1)
        val lineHeight = boxHeight / lineCount.toFloat()
        val effectiveFontSize = minOf(chosenFontSize, lineHeight / 1.05f).coerceAtLeast(1.5f)
        val effectiveAscent = effectiveFontSize * ASCENT_RATIO
        return chosenLines.mapIndexed { idx, line ->
            val measuredW = measureTextWidth(line, effectiveFontSize).coerceAtLeast(1f)
            val scaleX = if (chosenLines.size > 1 && idx < chosenLines.lastIndex) {
                (boxWidth / measuredW).coerceIn(MIN_SCALE_X, MAX_SCALE_X)
            } else {
                // Dòng cuối hoặc khổ chỉ có 1 dòng: chỉ thu nhỏ nếu vượt bbox, tránh kéo giãn quá mức.
                if (measuredW > boxWidth) (boxWidth / measuredW).coerceIn(MIN_SCALE_X, 1f) else 1f
            }
            val baselineY = (boxTop + idx * lineHeight + effectiveAscent)
                .coerceAtMost(boxTop + boxHeight - (lineCount - 1 - idx) * lineHeight * 0.05f)
            HiddenTextLine(
                text = line,
                xPt = boxLeft,
                baselineYPt = baselineY,
                fontSizePt = effectiveFontSize,
                boxWidthPt = boxWidth,
                horizontalScaleX = scaleX
            )
        }
    }

    private fun planExactOcrLines(
        ocrLines: List<OcrLine>,
        placement: PdfPagePlacement,
        imageW: Float,
        imageH: Float,
        measureTextWidth: (text: String, fontSizePt: Float) -> Float
    ): List<HiddenTextLine> {
        return ocrLines.mapNotNull { ocrLine ->
            val cleanLine = ocrLine.text.replace(Regex("""\s+"""), " ").trim()
            val box = ocrLine.bbox.clamped()
            if (cleanLine.isEmpty() || !box.isValid) return@mapNotNull null

            val lineLeft = placement.drawLeft + imageW * box.left
            val lineTop = placement.drawTop + imageH * box.top
            val lineWidth = (imageW * box.width).coerceAtLeast(4f)
            val lineHeight = (imageH * box.height).coerceAtLeast(2f)

            val fontSize = (lineHeight * LINE_FONT_HEIGHT_RATIO)
                .coerceIn(MIN_LINE_FONT_SIZE_PT, MAX_FONT_SIZE_PT)
            val baselineY = lineTop + lineHeight * LINE_ASCENT_RATIO
            val measuredW = measureTextWidth(cleanLine, fontSize).coerceAtLeast(0.5f)
            val scaleX = (lineWidth / measuredW).coerceIn(MIN_LINE_SCALE_X, MAX_LINE_SCALE_X)

            HiddenTextLine(
                text = cleanLine,
                xPt = lineLeft,
                baselineYPt = baselineY,
                fontSizePt = fontSize,
                boxWidthPt = lineWidth,
                horizontalScaleX = scaleX
            )
        }
    }

    internal fun wrapWords(
        words: List<String>,
        maxWidthPt: Float,
        fontSizePt: Float,
        measureTextWidth: (text: String, fontSizePt: Float) -> Float
    ): List<String> {
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        var current = StringBuilder()

        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (current.isEmpty() || measureTextWidth(candidate, fontSizePt) <= maxWidthPt) {
                if (current.isNotEmpty()) current.append(' ')
                current.append(word)
            } else {
                lines.add(current.toString())
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) {
            lines.add(current.toString())
        }
        return lines
    }
}

interface SearchablePdfBackend {
    fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File
    ): Int

    fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File,
        maxBitmapDimension: Int
    ): Int = writeSearchablePdf(pages, outputTempFile)

    fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int = writeSearchablePdf(pages, outputTempFile, maxBitmapDimension)
}

/**
 * Triển khai Android PdfDocument cho Searchable PDF.
 * Ghi ảnh trang scan sắc nét rồi vẽ lớp văn bản Unicode gần như vô hình (alpha = 1/255)
 * đúng tọa độ bounding box. Lý do dùng alpha = 1 thay vì 0 là Skia PDF backend bỏ qua
 * thao tác vẽ khi paint.alpha == 0 (`nothingToDraw()`), còn alpha = 1 vô hình với mắt thường
 * (<0.4% độ đục) nhưng vẫn tạo đầy đủ text stream & ToUnicode CMap để tìm kiếm/copy.
 */
class AndroidSearchablePdfBackend(
    private val defaultMaxBitmapDimension: Int = PdfQualityPreset.HIGH.maxBitmapDimension
) : SearchablePdfBackend {

    override fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File
    ): Int = writeSearchablePdf(pages, outputTempFile, defaultMaxBitmapDimension, PdfExportOptions())

    override fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File,
        maxBitmapDimension: Int
    ): Int = writeSearchablePdf(pages, outputTempFile, maxBitmapDimension, PdfExportOptions())

    override fun writeSearchablePdf(
        pages: List<ExportPageData>,
        outputTempFile: File,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int {
        require(!options.hasPassword) {
            "Searchable PDF không hỗ trợ mã hóa mật khẩu AES-128 trực tiếp. Hãy tắt mật khẩu hoặc xuất PDF gốc nén chuẩn."
        }
        val safeMaxDim = maxBitmapDimension.coerceIn(600, 4096)
        val pdfDocument = PdfDocument()
        val hiddenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(HIDDEN_TEXT_ALPHA, 0, 0, 0)
            typeface = Typeface.DEFAULT
        }
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var writtenPages = 0
        val totalPages = pages.size
        try {
            pages.forEachIndexed { pageIdx, exportPage ->
                val imageFile = File(exportPage.page.imagePath)
                require(imageFile.exists() && imageFile.length() > 0L) {
                    "Thiếu ảnh trang ${pageIdx + 1}: ${imageFile.name}"
                }
                val bitmap = ImageFilterProcessor.decodeSampledBitmap(
                    file = imageFile,
                    maxDimension = safeMaxDim
                )
                try {
                    val placement = PdfLayoutCalculator.calculatePlacement(
                        imageWidth = bitmap.width,
                        imageHeight = bitmap.height,
                        options = options
                    )
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        placement.pageWidth,
                        placement.pageHeight,
                        pageIdx + 1
                    ).create()
                    val pdfPage = pdfDocument.startPage(pageInfo)
                    try {
                        val canvas = pdfPage.canvas
                        canvas.drawColor(Color.WHITE)
                        val dstRect = RectF(
                            placement.drawLeft,
                            placement.drawTop,
                            placement.drawRight,
                            placement.drawBottom
                        )
                        canvas.drawBitmap(bitmap, null, dstRect, bitmapPaint)

                        val paragraphs = exportPage.paragraphs.map { it.paragraph }
                        paragraphs.forEachIndexed { pIdx, paragraph ->
                            val lines = SearchablePdfLayoutPlanner.planHiddenTextLines(
                                paragraph = paragraph,
                                paragraphIndex = pIdx,
                                totalParagraphs = paragraphs.size,
                                placement = placement,
                                measureTextWidth = { text, size ->
                                    hiddenPaint.textSize = size
                                    hiddenPaint.textScaleX = 1f
                                    hiddenPaint.measureText(text)
                                }
                            )
                            lines.forEach { line ->
                                hiddenPaint.textSize = line.fontSizePt
                                hiddenPaint.textScaleX = line.horizontalScaleX
                                canvas.drawText(line.text, line.xPt, line.baselineYPt, hiddenPaint)
                            }
                        }
                        if (options.hasWatermark || options.showPageNumbers) {
                            PdfCanvasDecorationDrawer.drawDecorations(
                                canvas = canvas,
                                pageWidth = placement.pageWidth,
                                pageHeight = placement.pageHeight,
                                pageNumber = pageIdx + 1,
                                totalPages = totalPages,
                                options = options
                            )
                        }
                        writtenPages++
                    } finally {
                        pdfDocument.finishPage(pdfPage)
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

    companion object {
        const val HIDDEN_TEXT_ALPHA = 1
    }
}

class SearchablePdfExporter(
    private val backend: SearchablePdfBackend = AndroidSearchablePdfBackend()
) {
    fun export(
        documentTitle: String,
        pages: List<ExportPageData>,
        outputDir: File,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.HIGH,
        options: PdfExportOptions = PdfExportOptions()
    ): Result<File> = runCatching {
        require(pages.isNotEmpty()) { "Tài liệu chưa có trang nào để xuất Searchable PDF." }
        val totalParagraphs = pages.sumOf { it.paragraphs.size }
        require(totalParagraphs > 0) {
            "Chưa có văn bản OCR nào. Hãy chạy OCR trước khi xuất Searchable PDF."
        }
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = documentTitle,
            suffix = ExportFormat.SEARCHABLE_PDF.fileSuffix,
            extension = ExportFormat.SEARCHABLE_PDF.extension
        )
        val outputFile = File(outputDir, fileName)
        val tempFile = File.createTempFile("$fileName.", ".tmp", outputDir)

        try {
            val written = backend.writeSearchablePdf(
                pages = pages,
                outputTempFile = tempFile,
                maxBitmapDimension = qualityPreset.maxBitmapDimension,
                options = options
            )
            check(written == pages.size) {
                "Số trang Searchable PDF tạo ra ($written) không khớp (${pages.size})"
            }
            check(tempFile.exists() && tempFile.length() > 0L) {
                "Không tạo được file Searchable PDF tạm."
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outputFile)
            outputFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
