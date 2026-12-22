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
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.PdfLayoutCalculator
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BilingualTextRole {
    TITLE,
    SUBTITLE,
    SECTION,
    ENGLISH,
    VIETNAMESE,
    PLACEHOLDER
}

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
        override val heightPt: Float,
        val isContinuation: Boolean = false,
        val showEnglish: Boolean = true,
        val showTranslation: Boolean = true,
        val headerLabel: String = "KHỔ $number"
    ) : BilingualPdfElement
}

data class BilingualPdfPageLayout(
    val pageNumber: Int,
    val elements: List<BilingualPdfElement>
)

/**
 * Bộ dàn trang A4 cho PDF Song ngữ Anh – Việt (thuần Kotlin để unit test trên JVM).
 * - Tự tách các khổ văn dài vượt 1 trang A4 thành các phần tiếp nối (`isContinuation = true`)
 *   để bản dịch tiếng Việt không bao giờ bị cắt cụt ngoài lề giấy.
 * - Ngăn rớt tiêu đề `"Trang X"` mồ côi cuối trang.
 * - Đồng bộ chính xác `BilingualTextRole` & chiều rộng giữa bước đo và bước vẽ.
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
    const val PLACEHOLDER_FONT_SIZE_PT = 9.5f
    const val LABEL_FONT_SIZE_PT = 8f
    const val FOOTER_FONT_SIZE_PT = 8.5f

    const val TITLE_LINE_MULT = 1.2f
    const val SUBTITLE_LINE_MULT = 1.2f
    const val SECTION_LINE_MULT = 1.15f
    const val BODY_LINE_MULT = 1.32f

    const val CARD_PADDING_H_PT = 12f
    const val CARD_PADDING_V_PT = 8f
    const val ACCENT_BAR_WIDTH_PT = 3f
    const val PAIR_GAP_PT = 5f
    const val BLOCK_SPACING_PT = 12f

    const val ENGLISH_INNER_WIDTH_PT = CONTENT_WIDTH_PT - 2f
    const val SECTION_INNER_WIDTH_PT = CONTENT_WIDTH_PT - 16f
    const val TRANSLATION_INNER_WIDTH_PT = CONTENT_WIDTH_PT - ACCENT_BAR_WIDTH_PT - CARD_PADDING_H_PT * 2f

    const val MISSING_TRANSLATION_PLACEHOLDER = "Chưa có bản dịch tiếng Việt cho khổ này."

    fun plan(
        documentTitle: String,
        subtitle: String,
        pages: List<ExportPageData>,
        measureTextHeight: (text: String, widthPt: Float, fontSizePt: Float, isBold: Boolean) -> Float
    ): List<BilingualPdfPageLayout> {
        return planWithRoles(
            documentTitle = documentTitle,
            subtitle = subtitle,
            pages = pages,
            measureByRole = { text, widthPt, role ->
                val (fontSize, isBold) = when (role) {
                    BilingualTextRole.TITLE -> TITLE_FONT_SIZE_PT to true
                    BilingualTextRole.SUBTITLE -> SUBTITLE_FONT_SIZE_PT to false
                    BilingualTextRole.SECTION -> SECTION_FONT_SIZE_PT to true
                    BilingualTextRole.ENGLISH -> ENGLISH_FONT_SIZE_PT to false
                    BilingualTextRole.VIETNAMESE -> VIETNAMESE_FONT_SIZE_PT to false
                    BilingualTextRole.PLACEHOLDER -> PLACEHOLDER_FONT_SIZE_PT to false
                }
                measureTextHeight(text, widthPt, fontSize, isBold)
            },
            splitTextToFit = null
        )
    }

    fun planWithRoles(
        documentTitle: String,
        subtitle: String,
        pages: List<ExportPageData>,
        measureByRole: (text: String, widthPt: Float, role: BilingualTextRole) -> Float,
        splitTextToFit: ((text: String, widthPt: Float, role: BilingualTextRole, maxHeightPt: Float) -> Pair<String, String>)? = null
    ): List<BilingualPdfPageLayout> {
        val outputPages = mutableListOf<BilingualPdfPageLayout>()
        var currentElements = mutableListOf<BilingualPdfElement>()
        val maxBottomY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT
        val fullPageUsableH = (maxBottomY - MARGIN_TOP_PT).coerceAtLeast(120f)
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

        fun splitChunk(text: String, widthPt: Float, role: BilingualTextRole, maxHeightPt: Float): Pair<String, String> {
            val safeMaxH = maxHeightPt.coerceAtLeast(18f)
            if (splitTextToFit != null) {
                return splitTextToFit(text, widthPt, role, safeMaxH)
            }
            return splitByBinarySearch(text, widthPt, role, safeMaxH, measureByRole)
        }

        // Header tài liệu ở đầu trang 1
        val titleHeight = measureByRole(documentTitle, CONTENT_WIDTH_PT, BilingualTextRole.TITLE)
        val subtitleHeight = measureByRole(subtitle, CONTENT_WIDTH_PT, BilingualTextRole.SUBTITLE)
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

        val headerLabelH = LABEL_FONT_SIZE_PT + 4f
        var globalParagraphNumber = 0

        pages.forEach { exportPage ->
            if (exportPage.paragraphs.isEmpty()) return@forEach

            val sectionLabel = "Trang ${exportPage.page.pageIndex + 1}"
            val sectionHeight = measureByRole(sectionLabel, SECTION_INNER_WIDTH_PT, BilingualTextRole.SECTION) + 10f

            // Bảo đảm nhãn "Trang X" không đứng mồ côi cuối trang mà không có khổ đầu tiên đi kèm.
            val firstItem = exportPage.paragraphs.first()
            val firstEngText = firstItem.paragraph.text.trim()
            val firstViResolved = ExportTranslationHelper.resolveParagraphTranslation(firstItem)
            val firstViRole = if (firstViResolved != null) BilingualTextRole.VIETNAMESE else BilingualTextRole.PLACEHOLDER
            val firstViDisplay = firstViResolved ?: MISSING_TRANSLATION_PLACEHOLDER
            val firstEngH = measureByRole(firstEngText, ENGLISH_INNER_WIDTH_PT, BilingualTextRole.ENGLISH)
            val firstViH = measureByRole(firstViDisplay, TRANSLATION_INNER_WIDTH_PT, firstViRole)
            val firstEstimatedPairH = headerLabelH + firstEngH + PAIR_GAP_PT + (firstViH + CARD_PADDING_V_PT * 2f)

            val minRequiredForFirst = minOf(firstEstimatedPairH, 120f)
            if (cursorY + sectionHeight + 8f + minRequiredForFirst > maxBottomY &&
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
                val viText = ExportTranslationHelper.resolveParagraphTranslation(item)
                val viRole = if (viText != null) BilingualTextRole.VIETNAMESE else BilingualTextRole.PLACEHOLDER
                val displayVi = viText ?: MISSING_TRANSLATION_PLACEHOLDER

                val engH = measureByRole(engText, ENGLISH_INNER_WIDTH_PT, BilingualTextRole.ENGLISH)
                val viTextH = measureByRole(displayVi, TRANSLATION_INNER_WIDTH_PT, viRole)
                val viCardH = viTextH + CARD_PADDING_V_PT * 2f
                val pairTotalH = headerLabelH + engH + PAIR_GAP_PT + viCardH

                // Nếu cả cặp vừa trên 1 trang nhưng không vừa phần còn lại -> sang trang mới.
                if (pairTotalH <= fullPageUsableH) {
                    if (cursorY + pairTotalH > maxBottomY && currentElements.isNotEmpty()) {
                        flushPage()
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
                            heightPt = pairTotalH,
                            isContinuation = false,
                            showEnglish = true,
                            showTranslation = true,
                            headerLabel = "KHỔ $globalParagraphNumber"
                        )
                    )
                    cursorY += pairTotalH + BLOCK_SPACING_PT
                    return@forEach
                }

                // Khổ dài hơn 1 trang A4 -> tách thành các phần tiếp nối an toàn, không bao giờ cắt cụt bản dịch.
                var remainingEng = engText
                var remainingVi = displayVi
                var firstChunkEmitted = false

                // 1. Xả dần toàn bộ phần tiếng Anh
                while (remainingEng.isNotEmpty()) {
                    var availableH = maxBottomY - cursorY - headerLabelH
                    if (availableH < 48f && currentElements.isNotEmpty()) {
                        flushPage()
                        availableH = maxBottomY - cursorY - headerLabelH
                    }
                    val fullEngH = measureByRole(remainingEng, ENGLISH_INNER_WIDTH_PT, BilingualTextRole.ENGLISH)
                    val (engChunk, engRest) = if (fullEngH <= availableH) {
                        remainingEng to ""
                    } else {
                        splitChunk(remainingEng, ENGLISH_INNER_WIDTH_PT, BilingualTextRole.ENGLISH, availableH)
                    }
                    val chunkH = measureByRole(engChunk, ENGLISH_INNER_WIDTH_PT, BilingualTextRole.ENGLISH)

                    // Nếu chỉ còn 1 mẩu ngắn và phần đầu của bản dịch tiếng Việt cũng vừa trang này -> ghép chung
                    val fullRestViH = measureByRole(remainingVi, TRANSLATION_INNER_WIDTH_PT, viRole)
                    val restViCardH = fullRestViH + CARD_PADDING_V_PT * 2f
                    if (engRest.isEmpty() && headerLabelH + chunkH + PAIR_GAP_PT + restViCardH <= maxBottomY - cursorY) {
                        val pairTop = cursorY
                        val engTop = pairTop + headerLabelH
                        val viTop = engTop + chunkH + PAIR_GAP_PT
                        val totalH = headerLabelH + chunkH + PAIR_GAP_PT + restViCardH
                        currentElements.add(
                            BilingualPdfElement.ParagraphPair(
                                number = globalParagraphNumber,
                                englishText = engChunk,
                                vietnameseText = if (viText != null) remainingVi else null,
                                englishTopPt = engTop,
                                englishHeightPt = chunkH,
                                translationTopPt = viTop,
                                translationHeightPt = restViCardH,
                                topPt = pairTop,
                                heightPt = totalH,
                                isContinuation = firstChunkEmitted,
                                showEnglish = true,
                                showTranslation = true,
                                headerLabel = if (firstChunkEmitted) "KHỔ $globalParagraphNumber (tiếp)" else "KHỔ $globalParagraphNumber"
                            )
                        )
                        cursorY += totalH + BLOCK_SPACING_PT
                        remainingEng = ""
                        remainingVi = ""
                        firstChunkEmitted = true
                        break
                    }

                    val pairTop = cursorY
                    val engTop = pairTop + headerLabelH
                    val totalH = headerLabelH + chunkH
                    currentElements.add(
                        BilingualPdfElement.ParagraphPair(
                            number = globalParagraphNumber,
                            englishText = engChunk,
                            vietnameseText = null,
                            englishTopPt = engTop,
                            englishHeightPt = chunkH,
                            translationTopPt = engTop + chunkH,
                            translationHeightPt = 0f,
                            topPt = pairTop,
                            heightPt = totalH,
                            isContinuation = firstChunkEmitted,
                            showEnglish = true,
                            showTranslation = false,
                            headerLabel = if (firstChunkEmitted) "KHỔ $globalParagraphNumber (tiếp)" else "KHỔ $globalParagraphNumber"
                        )
                    )
                    firstChunkEmitted = true
                    remainingEng = engRest
                    if (remainingEng.isNotEmpty()) {
                        flushPage()
                    } else {
                        cursorY += totalH + PAIR_GAP_PT
                    }
                }

                // 2. Xả dần toàn bộ phần bản dịch tiếng Việt
                while (remainingVi.isNotEmpty()) {
                    var availableCardH = maxBottomY - cursorY - headerLabelH
                    if (availableCardH < CARD_PADDING_V_PT * 2f + 28f && currentElements.isNotEmpty()) {
                        flushPage()
                        availableCardH = maxBottomY - cursorY - headerLabelH
                    }
                    val maxViTextH = (availableCardH - CARD_PADDING_V_PT * 2f).coerceAtLeast(18f)
                    val fullViH = measureByRole(remainingVi, TRANSLATION_INNER_WIDTH_PT, viRole)
                    val (viChunk, viRest) = if (fullViH <= maxViTextH) {
                        remainingVi to ""
                    } else {
                        splitChunk(remainingVi, TRANSLATION_INNER_WIDTH_PT, viRole, maxViTextH)
                    }
                    val chunkTextH = measureByRole(viChunk, TRANSLATION_INNER_WIDTH_PT, viRole)
                    val chunkCardH = chunkTextH + CARD_PADDING_V_PT * 2f
                    val pairTop = cursorY
                    val totalH = headerLabelH + chunkCardH
                    currentElements.add(
                        BilingualPdfElement.ParagraphPair(
                            number = globalParagraphNumber,
                            englishText = "",
                            vietnameseText = if (viText != null) viChunk else null,
                            englishTopPt = pairTop + headerLabelH,
                            englishHeightPt = 0f,
                            translationTopPt = pairTop + headerLabelH,
                            translationHeightPt = chunkCardH,
                            topPt = pairTop,
                            heightPt = totalH,
                            isContinuation = true,
                            showEnglish = false,
                            showTranslation = true,
                            headerLabel = "KHỔ $globalParagraphNumber • BẢN DỊCH (tiếp)"
                        )
                    )
                    remainingVi = viRest
                    if (remainingVi.isNotEmpty()) {
                        flushPage()
                    } else {
                        cursorY += totalH + BLOCK_SPACING_PT
                    }
                }
            }
            cursorY += 4f
        }

        flushPage()
        return outputPages
    }

    private fun splitByBinarySearch(
        text: String,
        widthPt: Float,
        role: BilingualTextRole,
        maxHeightPt: Float,
        measureByRole: (text: String, widthPt: Float, role: BilingualTextRole) -> Float
    ): Pair<String, String> {
        val clean = text.trim()
        if (clean.isEmpty()) return "" to ""
        var low = 1
        var high = clean.length
        var best = 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val h = measureByRole(clean.substring(0, mid), widthPt, role)
            if (h <= maxHeightPt) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (best >= clean.length) return clean to ""
        // Ưu tiên cắt ở ranh giới khoảng trắng để không tách đôi từ.
        val slice = clean.substring(0, best)
        val lastSpace = slice.lastIndexOf(' ')
        val cut = if (lastSpace >= best / 2) lastSpace else best
        val head = clean.substring(0, cut).trimEnd()
        val tail = clean.substring(cut).trimStart()
        return if (head.isEmpty()) {
            clean.substring(0, best) to clean.substring(best).trimStart()
        } else {
            head to tail
        }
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
            textSize = BilingualPdfLayoutPlanner.PLACEHOLDER_FONT_SIZE_PT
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

        fun paintAndLineMultFor(role: BilingualTextRole): Pair<TextPaint, Float> = when (role) {
            BilingualTextRole.TITLE -> titlePaint to BilingualPdfLayoutPlanner.TITLE_LINE_MULT
            BilingualTextRole.SUBTITLE -> subtitlePaint to BilingualPdfLayoutPlanner.SUBTITLE_LINE_MULT
            BilingualTextRole.SECTION -> sectionPaint to BilingualPdfLayoutPlanner.SECTION_LINE_MULT
            BilingualTextRole.ENGLISH -> englishPaint to BilingualPdfLayoutPlanner.BODY_LINE_MULT
            BilingualTextRole.VIETNAMESE -> vietnamesePaint to BilingualPdfLayoutPlanner.BODY_LINE_MULT
            BilingualTextRole.PLACEHOLDER -> placeholderPaint to BilingualPdfLayoutPlanner.BODY_LINE_MULT
        }

        fun buildStaticLayout(text: String, paint: TextPaint, widthPt: Float, lineMult: Float): StaticLayout {
            val safeWidth = widthPt.toInt().coerceAtLeast(16)
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, lineMult)
                .setIncludePad(false)
                .build()
        }

        val pageLayouts = BilingualPdfLayoutPlanner.planWithRoles(
            documentTitle = documentTitle,
            subtitle = subtitle,
            pages = pages,
            measureByRole = { text, widthPt, role ->
                val (paint, lineMult) = paintAndLineMultFor(role)
                buildStaticLayout(text, paint, widthPt, lineMult).height.toFloat()
            },
            splitTextToFit = { text, widthPt, role, maxHeightPt ->
                val (paint, lineMult) = paintAndLineMultFor(role)
                val full = buildStaticLayout(text, paint, widthPt, lineMult)
                if (full.height <= maxHeightPt || full.lineCount <= 1) {
                    text to ""
                } else {
                    var lastFittingLine = 0
                    for (line in 0 until full.lineCount) {
                        if (full.getLineBottom(line) <= maxHeightPt) {
                            lastFittingLine = line
                        } else {
                            break
                        }
                    }
                    val cutOffset = full.getLineEnd(lastFittingLine).coerceIn(1, text.length)
                    val head = text.substring(0, cutOffset).trimEnd()
                    val tail = text.substring(cutOffset).trimStart()
                    if (head.isEmpty()) text to "" else head to tail
                }
            }
        )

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
                                val titleLayout = buildStaticLayout(
                                    element.title,
                                    titlePaint,
                                    contentW,
                                    BilingualPdfLayoutPlanner.TITLE_LINE_MULT
                                )
                                drawLayoutAt(canvas, titleLayout, left, element.topPt)
                                val subTop = element.topPt + titleLayout.height + 4f
                                val subLayout = buildStaticLayout(
                                    element.subtitle,
                                    subtitlePaint,
                                    contentW,
                                    BilingualPdfLayoutPlanner.SUBTITLE_LINE_MULT
                                )
                                drawLayoutAt(canvas, subLayout, left, subTop)
                                val ruleY = element.topPt + element.heightPt - 3f
                                accentPaint.alpha = 255
                                canvas.drawRect(left, ruleY, left + contentW, ruleY + 2f, accentPaint)
                            }

                            is BilingualPdfElement.PageSectionLabel -> {
                                val rect = RectF(left, element.topPt, left + contentW, element.topPt + element.heightPt)
                                canvas.drawRoundRect(rect, 4f, 4f, sectionBgPaint)
                                val labelLayout = buildStaticLayout(
                                    element.label,
                                    sectionPaint,
                                    BilingualPdfLayoutPlanner.SECTION_INNER_WIDTH_PT,
                                    BilingualPdfLayoutPlanner.SECTION_LINE_MULT
                                )
                                drawLayoutAt(
                                    canvas,
                                    labelLayout,
                                    left + 8f,
                                    element.topPt + (element.heightPt - labelLayout.height) / 2f
                                )
                            }

                            is BilingualPdfElement.ParagraphPair -> {
                                canvas.drawText(
                                    element.headerLabel,
                                    left,
                                    element.topPt + BilingualPdfLayoutPlanner.LABEL_FONT_SIZE_PT,
                                    numberLabelPaint
                                )
                                if (element.showEnglish && element.englishText.isNotEmpty()) {
                                    val engLayout = buildStaticLayout(
                                        element.englishText,
                                        englishPaint,
                                        BilingualPdfLayoutPlanner.ENGLISH_INNER_WIDTH_PT,
                                        BilingualPdfLayoutPlanner.BODY_LINE_MULT
                                    )
                                    drawLayoutAt(canvas, engLayout, left, element.englishTopPt)
                                }

                                if (element.showTranslation && element.translationHeightPt > 0f) {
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
                                    val viLayout = buildStaticLayout(
                                        viText,
                                        viPaint,
                                        BilingualPdfLayoutPlanner.TRANSLATION_INNER_WIDTH_PT,
                                        BilingualPdfLayoutPlanner.BODY_LINE_MULT
                                    )
                                    drawLayoutAt(
                                        canvas,
                                        viLayout,
                                        left + BilingualPdfLayoutPlanner.ACCENT_BAR_WIDTH_PT + BilingualPdfLayoutPlanner.CARD_PADDING_H_PT,
                                        element.translationTopPt + BilingualPdfLayoutPlanner.CARD_PADDING_V_PT
                                    )
                                }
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
                runCatching { out.fd.sync() }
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
            p.paragraphs.count { ExportTranslationHelper.resolveParagraphTranslation(it) != null }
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
        val tempFile = File.createTempFile("$fileName.", ".tmp", outputDir)

        try {
            val writtenPages = backend.writeBilingualPdf(documentTitle, subtitle, pages, tempFile)
            check(writtenPages > 0) { "Không tạo được trang PDF song ngữ nào." }
            check(tempFile.exists() && tempFile.length() > 0L) {
                "Không tạo được file PDF song ngữ tạm."
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outputFile)
            outputFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
