package com.smartscan.reader.domain.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.smartscan.reader.domain.scanner.PdfLayoutCalculator
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface BilingualPdfElement {
    val topPt: Float
    val heightPt: Float

    data class DocumentHeader(
        val title: String,
        val subtitle: String,
        override val topPt: Float,
        override val heightPt: Float
    ) : BilingualPdfElement

    data class PageSectionLabel(
        val label: String,
        override val topPt: Float,
        override val heightPt: Float
    ) : BilingualPdfElement

    data class ParagraphPair(
        val number: Int,
        val englishText: String,
        val vietnameseText: String?,
        val englishTopPt: Float,
        val englishHeightPt: Float,
        val translationTopPt: Float,
        val translationHeightPt: Float,
        override val topPt: Float,
        override val heightPt: Float
    ) : BilingualPdfElement
}

data class BilingualPdfPageLayout(
    val pageNumber: Int,
    val elements: List<BilingualPdfElement>
)

/**
 * Bộ dàn trang A4 cho PDF Song ngữ Anh – Việt (thuần Kotlin để unit test trên JVM).
 */
object BilingualPdfLayoutPlanner {
    const val PAGE_WIDTH_PT = PdfLayoutCalculator.A4_SHORT_PT
    const val PAGE_HEIGHT_PT = PdfLayoutCalculator.A4_LONG_PT
    const val MARGIN_HORIZONTAL_PT = 40f
    const val MARGIN_TOP_PT = 40f
    const val MARGIN_BOTTOM_PT = 44f
    const val CONTENT_WIDTH_PT = PAGE_WIDTH_PT - MARGIN_HORIZONTAL_PT * 2f

    const val TITLE_FONT_SIZE_PT = 17f
    const val SUBTITLE_FONT_SIZE_PT = 9.5f
    const val SECTION_FONT_SIZE_PT = 10.5f
    const val ENGLISH_FONT_SIZE_PT = 10.5f
    const val VIETNAMESE_FONT_SIZE_PT = 10f
    const val LABEL_FONT_SIZE_PT = 8f
    const val FOOTER_FONT_SIZE_PT = 8.5f

    const val CARD_PADDING_H_PT = 12f
    const val CARD_PADDING_V_PT = 8f
    const val ACCENT_BAR_WIDTH_PT = 3f
    const val PAIR_GAP_PT = 5f
    const val BLOCK_SPACING_PT = 12f

    const val MISSING_TRANSLATION_PLACEHOLDER = "Chưa có bản dịch tiếng Việt cho khổ này."

    fun plan(
        documentTitle: String,
        subtitle: String,
        pages: List<ExportPageData>,
        measureTextHeight: (text: String, widthPt: Float, fontSizePt: Float, isBold: Boolean) -> Float
    ): List<BilingualPdfPageLayout> {
        val outputPages = mutableListOf<BilingualPdfPageLayout>()
        var currentElements = mutableListOf<BilingualPdfElement>()
        val maxBottomY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT
        var cursorY = MARGIN_TOP_PT

        fun flushPage() {
            if (currentElements.isNotEmpty()) {
                outputPages.add(
                    BilingualPdfPageLayout(
                        pageNumber = outputPages.size + 1,
                        elements = currentElements
                    )
                )
                currentElements = mutableListOf()
                cursorY = MARGIN_TOP_PT
            }
        }

        // Header tài liệu ở đầu trang 1
        val titleHeight = measureTextHeight(documentTitle, CONTENT_WIDTH_PT, TITLE_FONT_SIZE_PT, true)
        val subtitleHeight = measureTextHeight(subtitle, CONTENT_WIDTH_PT, SUBTITLE_FONT_SIZE_PT, false)
        val headerHeight = titleHeight + 4f + subtitleHeight + 12f
        currentElements.add(
            BilingualPdfElement.DocumentHeader(
                title = documentTitle,
                subtitle = subtitle,
                topPt = cursorY,
                heightPt = headerHeight
            )
        )
        cursorY += headerHeight + 12f

        val englishInnerWidth = CONTENT_WIDTH_PT - 2f
        val translationInnerWidth = CONTENT_WIDTH_PT - ACCENT_BAR_WIDTH_PT - CARD_PADDING_H_PT * 2f

        var globalParagraphNumber = 0
        pages.forEach { exportPage ->
            if (exportPage.paragraphs.isEmpty()) return@forEach

            val sectionLabel = "Trang ${exportPage.page.pageIndex + 1}"
            val sectionHeight = measureTextHeight(sectionLabel, CONTENT_WIDTH_PT, SECTION_FONT_SIZE_PT, true) + 10f

            // Bảo đảm nhãn "Trang X" không đứng mồ côi cuối trang mà không có khổ đầu tiên đi kèm.
            val firstParagraph = exportPage.paragraphs.first().paragraph
            val firstEngH = measureTextHeight(firstParagraph.text, englishInnerWidth, ENGLISH_FONT_SIZE_PT, false)
            val firstViText = firstParagraph.translatedText?.takeIf { it.isNotBlank() }
                ?: MISSING_TRANSLATION_PLACEHOLDER
            val firstViH = measureTextHeight(firstViText, translationInnerWidth, VIETNAMESE_FONT_SIZE_PT, false)
            val firstEstimatedPairH = LABEL_FONT_SIZE_PT + 4f + firstEngH + PAIR_GAP_PT +
                (firstViH + CARD_PADDING_V_PT * 2f)

            if (cursorY + sectionHeight + minOf(firstEstimatedPairH, 120f) > maxBottomY &&
                currentElements.any { it !is BilingualPdfElement.DocumentHeader }
            ) {
                flushPage()
            }

            currentElements.add(
                BilingualPdfElement.PageSectionLabel(
                    label = sectionLabel,
                    topPt = cursorY,
                    heightPt = sectionHeight
                )
            )
            cursorY += sectionHeight + 8f

            exportPage.paragraphs.forEach { item ->
                globalParagraphNumber++
                val engText = item.paragraph.text.trim()
                val viText = item.paragraph.translatedText?.trim()?.takeIf { it.isNotEmpty() }

                val displayVi = viText ?: MISSING_TRANSLATION_PLACEHOLDER
                val headerLabelH = LABEL_FONT_SIZE_PT + 4f
                val engH = measureTextHeight(engText, englishInnerWidth, ENGLISH_FONT_SIZE_PT, false)
                val viTextH = measureTextHeight(displayVi, translationInnerWidth, VIETNAMESE_FONT_SIZE_PT, false)
                val viCardH = viTextH + CARD_PADDING_V_PT * 2f
                val pairTotalH = headerLabelH + engH + PAIR_GAP_PT + viCardH

                if (cursorY + pairTotalH > maxBottomY && currentElements.isNotEmpty()) {
                    // Chỉ ngắt trang khi có nội dung trước đó (tránh tạo trang trắng cho 1 khổ siêu dài).
                    val onlyHeader = currentElements.size == 1 && currentElements.first() is BilingualPdfElement.DocumentHeader
                    if (!onlyHeader) {
                        flushPage()
                    }
                }

                val pairTop = cursorY
                val engTop = pairTop + headerLabelH
                val viTop = engTop + engH + PAIR_GAP_PT
                currentElements.add(
                    BilingualPdfElement.ParagraphPair(
                        number = globalParagraphNumber,
                        englishText = engText,
                        vietnameseText = viText,
                        englishTopPt = engTop,
                        englishHeightPt = engH,
                        translationTopPt = viTop,
                        translationHeightPt = viCardH,
                        topPt = pairTop,
                        heightPt = pairTotalH
                    )
                )
                cursorY += pairTotalH + BLOCK_SPACING_PT
            }
            cursorY += 4f
        }

        flushPage()
        return outputPages
    }
}

interface BilingualPdfBackend {
    fun writeBilingualPdf(
        documentTitle: String,
        subtitle: String,
        pages: List<ExportPageData>,
        outputTempFile: File
    ): Int
}

class AndroidBilingualPdfBackend : BilingualPdfBackend {
    override fun writeBilingualPdf(
        documentTitle: String,
        subtitle: String,
        pages: List<ExportPageData>,
        outputTempFile: File
    ): Int {
        val serifTypeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        val sansTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val sansItalic = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = BilingualPdfLayoutPlanner.TITLE_FONT_SIZE_PT
            typeface = sansBold
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = BilingualPdfLayoutPlanner.SUBTITLE_FONT_SIZE_PT
            typeface = sansTypeface
        }
        val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = BilingualPdfLayoutPlanner.SECTION_FONT_SIZE_PT
            typeface = sansBold
        }
        val numberLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = BilingualPdfLayoutPlanner.LABEL_FONT_SIZE_PT
            typeface = sansBold
        }
        val englishPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = BilingualPdfLayoutPlanner.ENGLISH_FONT_SIZE_PT
            typeface = serifTypeface
        }
        val vietnamesePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_VI_TEXT
            textSize = BilingualPdfLayoutPlanner.VIETNAMESE_FONT_SIZE_PT
            typeface = sansTypeface
        }
        val placeholderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = BilingualPdfLayoutPlanner.VIETNAMESE_FONT_SIZE_PT - 0.5f
            typeface = sansItalic
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = BilingualPdfLayoutPlanner.FOOTER_FONT_SIZE_PT
            typeface = sansTypeface
        }
        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_VI_BG
            style = Paint.Style.FILL
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            style = Paint.Style.FILL
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_DIVIDER
            strokeWidth = 0.8f
        }
        val sectionBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SECTION_BG
            style = Paint.Style.FILL
        }

        fun buildStaticLayout(text: String, paint: TextPaint, widthPt: Float, lineMult: Float = 1.32f): StaticLayout {
            val safeWidth = widthPt.toInt().coerceAtLeast(16)
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, lineMult)
                .setIncludePad(false)
                .build()
        }

        val pageLayouts = BilingualPdfLayoutPlanner.plan(
            documentTitle = documentTitle,
            subtitle = subtitle,
            pages = pages
        ) { text, widthPt, fontSizePt, isBold ->
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = fontSizePt
                typeface = if (isBold) sansBold else if (fontSizePt == BilingualPdfLayoutPlanner.ENGLISH_FONT_SIZE_PT) serifTypeface else sansTypeface
            }
            buildStaticLayout(text, paint, widthPt).height.toFloat()
        }

        val pdfDocument = PdfDocument()
        try {
            val totalPdfPages = pageLayouts.size
            pageLayouts.forEach { pageLayout ->
                val pageInfo = PdfDocument.PageInfo.Builder(
                    BilingualPdfLayoutPlanner.PAGE_WIDTH_PT,
                    BilingualPdfLayoutPlanner.PAGE_HEIGHT_PT,
                    pageLayout.pageNumber
                ).create()
                val pdfPage = pdfDocument.startPage(pageInfo)
                try {
                    val canvas = pdfPage.canvas
                    canvas.drawColor(Color.WHITE)
                    val left = BilingualPdfLayoutPlanner.MARGIN_HORIZONTAL_PT
                    val contentW = BilingualPdfLayoutPlanner.CONTENT_WIDTH_PT

                    pageLayout.elements.forEach { element ->
                        when (element) {
                            is BilingualPdfElement.DocumentHeader -> {
                                val titleLayout = buildStaticLayout(element.title, titlePaint, contentW, 1.2f)
                                drawLayoutAt(canvas, titleLayout, left, element.topPt)
                                val subTop = element.topPt + titleLayout.height + 4f
                                val subLayout = buildStaticLayout(element.subtitle, subtitlePaint, contentW, 1.2f)
                                drawLayoutAt(canvas, subLayout, left, subTop)
                                val ruleY = element.topPt + element.heightPt - 3f
                                accentPaint.alpha = 255
                                canvas.drawRect(left, ruleY, left + contentW, ruleY + 2f, accentPaint)
                            }

                            is BilingualPdfElement.PageSectionLabel -> {
                                val rect = RectF(left, element.topPt, left + contentW, element.topPt + element.heightPt)
                                canvas.drawRoundRect(rect, 4f, 4f, sectionBgPaint)
                                val labelLayout = buildStaticLayout(element.label, sectionPaint, contentW - 16f, 1.15f)
                                drawLayoutAt(canvas, labelLayout, left + 8f, element.topPt + (element.heightPt - labelLayout.height) / 2f)
                            }

                            is BilingualPdfElement.ParagraphPair -> {
                                canvas.drawText(
                                    "KHỔ ${element.number}",
                                    left,
                                    element.topPt + BilingualPdfLayoutPlanner.LABEL_FONT_SIZE_PT,
                                    numberLabelPaint
                                )
                                val engLayout = buildStaticLayout(element.englishText, englishPaint, contentW - 2f, 1.32f)
                                drawLayoutAt(canvas, engLayout, left, element.englishTopPt)

                                val cardRect = RectF(
                                    left,
                                    element.translationTopPt,
                                    left + contentW,
                                    element.translationTopPt + element.translationHeightPt
                                )
                                canvas.drawRoundRect(cardRect, 5f, 5f, cardBgPaint)
                                val barRect = RectF(
                                    left,
                                    element.translationTopPt,
                                    left + BilingualPdfLayoutPlanner.ACCENT_BAR_WIDTH_PT,
                                    element.translationTopPt + element.translationHeightPt
                                )
                                canvas.drawRoundRect(barRect, 2f, 2f, accentPaint)

                                val viPaint = if (element.vietnameseText != null) vietnamesePaint else placeholderPaint
                                val viText = element.vietnameseText ?: BilingualPdfLayoutPlanner.MISSING_TRANSLATION_PLACEHOLDER
                                val viWidth = contentW - BilingualPdfLayoutPlanner.ACCENT_BAR_WIDTH_PT -
                                    BilingualPdfLayoutPlanner.CARD_PADDING_H_PT * 2f
                                val viLayout = buildStaticLayout(viText, viPaint, viWidth, 1.32f)
                                drawLayoutAt(
                                    canvas,
                                    viLayout,
                                    left + BilingualPdfLayoutPlanner.ACCENT_BAR_WIDTH_PT + BilingualPdfLayoutPlanner.CARD_PADDING_H_PT,
                                    element.translationTopPt + BilingualPdfLayoutPlanner.CARD_PADDING_V_PT
                                )
                            }
                        }
                    }

                    // Footer
                    val footerLineY = BilingualPdfLayoutPlanner.PAGE_HEIGHT_PT - 28f
                    canvas.drawLine(left, footerLineY, left + contentW, footerLineY, dividerPaint)
                    val footerY = BilingualPdfLayoutPlanner.PAGE_HEIGHT_PT - 14f
                    canvas.drawText("SmartScan Reader • Song ngữ Anh – Việt", left, footerY, footerPaint)
                    val pageNumberText = "Trang ${pageLayout.pageNumber} / $totalPdfPages"
                    val numWidth = footerPaint.measureText(pageNumberText)
                    canvas.drawText(pageNumberText, left + contentW - numWidth, footerY, footerPaint)
                } finally {
                    pdfDocument.finishPage(pdfPage)
                }
            }

            FileOutputStream(outputTempFile).use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
            return pageLayouts.size
        } finally {
            pdfDocument.close()
        }
    }

    private fun drawLayoutAt(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    companion object {
        private val COLOR_PRIMARY = Color.rgb(15, 107, 102)
        private val COLOR_INK = Color.rgb(23, 29, 28)
        private val COLOR_MUTED = Color.rgb(92, 106, 104)
        private val COLOR_VI_BG = Color.rgb(237, 246, 245)
        private val COLOR_VI_TEXT = Color.rgb(16, 48, 46)
        private val COLOR_SECTION_BG = Color.rgb(225, 239, 237)
        private val COLOR_DIVIDER = Color.rgb(205, 214, 212)
    }
}

class BilingualPdfExporter(
    private val backend: BilingualPdfBackend = AndroidBilingualPdfBackend()
) {
    fun export(
        documentTitle: String,
        pages: List<ExportPageData>,
        outputDir: File,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): Result<File> = runCatching {
        require(pages.isNotEmpty()) { "Tài liệu chưa có trang nào để xuất PDF song ngữ." }
        val totalParagraphs = pages.sumOf { it.paragraphs.size }
        require(totalParagraphs > 0) {
            "Chưa có văn bản OCR nào. Hãy chạy OCR trước khi xuất PDF Song ngữ."
        }
        val translatedCount = pages.sumOf { p ->
            p.paragraphs.count { !it.paragraph.translatedText.isNullOrBlank() }
        }
        val dateText = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(exportedAtMillis))
        val subtitle = "Tài liệu song ngữ Anh – Việt • ${pages.size} trang • $totalParagraphs khổ ($translatedCount đã dịch) • $dateText"

        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = documentTitle,
            suffix = ExportFormat.BILINGUAL_PDF.fileSuffix,
            extension = ExportFormat.BILINGUAL_PDF.extension
        )
        val outputFile = File(outputDir, fileName)
        val tempFile = File(outputDir, "$fileName.tmp")

        try {
            val writtenPages = backend.writeBilingualPdf(documentTitle, subtitle, pages, tempFile)
            check(writtenPages > 0) { "Không tạo được trang PDF song ngữ nào." }
            check(tempFile.exists() && tempFile.length() > 0L) {
                "Không tạo được file PDF song ngữ tạm."
            }
            if (outputFile.exists()) {
                outputFile.delete()
            }
            check(tempFile.renameTo(outputFile)) {
                "Không thể lưu file PDF song ngữ tại ${outputFile.absolutePath}"
            }
            outputFile
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }
}
