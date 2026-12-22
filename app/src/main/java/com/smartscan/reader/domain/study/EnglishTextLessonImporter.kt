package com.smartscan.reader.domain.study

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.domain.ocr.SentenceSplitter
import com.smartscan.reader.domain.ocr.TextNormalizer
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PlannedLessonPage(
    val pageIndex: Int,
    val paragraphs: List<String>
)

data class PlannedTextLesson(
    val title: String,
    val folderName: String,
    val pages: List<PlannedLessonPage>
)

data class RenderedLessonParagraph(
    val orderIndex: Int,
    val text: String,
    val bboxLeft: Float,
    val bboxTop: Float,
    val bboxRight: Float,
    val bboxBottom: Float
)

data class RenderedLessonPage(
    val pageIndex: Int,
    val width: Int,
    val height: Int,
    val jpegBytes: ByteArray,
    val paragraphs: List<RenderedLessonParagraph>
)

/**
 * Bộ lập kế hoạch thuần Kotlin cho bài học Tiếng Anh từ văn bản `.txt`, `.md` hoặc dán trực tiếp.
 * Tách riêng khỏi Android Canvas để dễ kiểm thử trên JVM.
 */
object TextLessonPlanner {
    const val DEFAULT_ENGLISH_FOLDER = "Tiếng Anh"
    const val TARGET_PAGE_CHARS = 1800
    const val MAX_PAGE_CHARS = 2200
    const val MAX_INPUT_BYTES = 5 * 1024 * 1024 // 5 MB
    const val MAX_TITLE_LENGTH = 60
    // Thông số ước lượng chiều cao đồng bộ với AndroidLessonPageRenderer (1240×1754, cỡ chữ nhỏ nhất 20px–26px thoải mái đọc)
    internal const val DEFAULT_ESTIMATED_CHARS_PER_LINE = 66
    internal const val FIRST_PAGE_BODY_UNITS = 29f
    internal const val NEXT_PAGE_BODY_UNITS = 34f
    internal const val PARAGRAPH_GAP_UNITS = 0.85f

    private val SUPPORTED_EXTENSIONS = setOf("txt", "md", "markdown")
    private val MARKDOWN_HEADING_REGEX = Regex("""^\s{0,3}#{1,6}\s+""")
    private val MARKDOWN_RULE_REGEX = Regex("""^\s*([-*_])\s*(\1\s*){2,}$""")
    private val MARKDOWN_FENCE_REGEX = Regex("""^\s*```.*$""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val MARKDOWN_BOLD_STAR_REGEX = Regex("""\*\*([^*]+)\*\*""")
    private val MARKDOWN_BOLD_UNDER_REGEX = Regex("""__([^_]+)__""")
    private val MARKDOWN_BLOCKQUOTE_REGEX = Regex("""^\s*>\s?""")
    private val UTF8_BOM_CHAR = '\uFEFF'

    fun isSupportedTextFileName(fileName: String?): Boolean {
        val clean = fileName?.trim().orEmpty()
        val ext = clean.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_EXTENSIONS
    }

    fun stripUtf8Bom(raw: String): String {
        return if (raw.startsWith(UTF8_BOM_CHAR)) raw.substring(1) else raw
    }

    fun readUtf8StreamSafely(
        inputStream: InputStream,
        maxBytes: Int = MAX_INPUT_BYTES
    ): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val read = inputStream.read(chunk)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException(
                    "File văn bản quá lớn (tối đa ${maxBytes / (1024 * 1024)} MB)."
                )
            }
            buffer.write(chunk, 0, read)
        }
        val bytes = buffer.toByteArray()
        return stripUtf8Bom(String(bytes, StandardCharsets.UTF_8))
    }

    fun cleanMarkdownLightly(raw: String): String {
        val normalizedNewlines = stripUtf8Bom(raw)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val cleanedLines = normalizedNewlines.lines().mapNotNull { line ->
            when {
                MARKDOWN_RULE_REGEX.matches(line) -> ""
                MARKDOWN_FENCE_REGEX.matches(line) -> ""
                else -> {
                    var value = MARKDOWN_HEADING_REGEX.replace(line, "")
                    value = MARKDOWN_BLOCKQUOTE_REGEX.replace(value, "")
                    value = MARKDOWN_LINK_REGEX.replace(value, "$1")
                    value = MARKDOWN_BOLD_STAR_REGEX.replace(value, "$1")
                    value = MARKDOWN_BOLD_UNDER_REGEX.replace(value, "$1")
                    value
                }
            }
        }
        return cleanedLines.joinToString("\n")
    }

    fun deriveTitle(
        explicitTitle: String?,
        sourceFileName: String?,
        firstParagraph: String?,
        fallbackDateLabel: String
    ): String {
        val fromExplicit = explicitTitle
            ?.let { TextNormalizer.normalizeParagraph(cleanMarkdownLightly(it)) }
            ?.takeIf { it.isNotBlank() }
        if (fromExplicit != null) {
            return truncateTitleAtWordBoundary(fromExplicit, MAX_TITLE_LENGTH)
        }

        val fromFile = sourceFileName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { name ->
                val dotIdx = name.lastIndexOf('.')
                if (dotIdx > 0) name.substring(0, dotIdx) else name
            }
            ?.replace('_', ' ')
            ?.let { TextNormalizer.normalizeParagraph(it) }
            ?.takeIf { it.isNotBlank() }
        if (fromFile != null) {
            return truncateTitleAtWordBoundary(fromFile, MAX_TITLE_LENGTH)
        }

        val fromContent = firstParagraph
            ?.let { SentenceSplitter.split(it).firstOrNull() ?: it }
            ?.let { TextNormalizer.normalizeParagraph(it) }
            ?.trimEnd('.', ',', ';', ':')
            ?.takeIf { it.isNotBlank() }
        if (fromContent != null) {
            return truncateTitleAtWordBoundary(fromContent, MAX_TITLE_LENGTH)
        }

        return fallbackDateLabel.ifBlank { "English Lesson" }
    }

    internal fun estimateParagraphHeightUnits(
        paragraph: String,
        charsPerLine: Int = DEFAULT_ESTIMATED_CHARS_PER_LINE
    ): Float {
        val safeWidth = charsPerLine.coerceAtLeast(20)
        val lines = paragraph.split('\n').sumOf { segment ->
            val trimmedLen = segment.trim().length
            if (trimmedLen == 0) 1 else ((trimmedLen + safeWidth - 1) / safeWidth).coerceAtLeast(1)
        }.coerceAtLeast(1)
        return lines.toFloat() + PARAGRAPH_GAP_UNITS
    }

    fun paginateParagraphs(
        paragraphs: List<String>,
        maxCharsPerPage: Int = MAX_PAGE_CHARS,
        charsPerLine: Int = DEFAULT_ESTIMATED_CHARS_PER_LINE
    ): List<PlannedLessonPage> {
        val safeMax = maxCharsPerPage.coerceAtLeast(300)
        val expanded = mutableListOf<String>()
        for (raw in paragraphs) {
            val normalized = TextNormalizer.normalizeParagraph(raw)
            if (normalized.isEmpty()) continue
            if (normalized.length <= safeMax) {
                expanded.add(normalized)
            } else {
                expanded.addAll(splitOversizedParagraph(normalized, safeMax))
            }
        }
        if (expanded.isEmpty()) return emptyList()

        val pages = mutableListOf<PlannedLessonPage>()
        val currentParagraphs = mutableListOf<String>()
        var currentChars = 0
        var currentHeightUnits = 0f

        for (para in expanded) {
            val pageMaxHeight = if (pages.isEmpty()) FIRST_PAGE_BODY_UNITS else NEXT_PAGE_BODY_UNITS
            val separatorCost = if (currentParagraphs.isEmpty()) 0 else 2
            val projectedChars = currentChars + separatorCost + para.length
            val paraUnits = estimateParagraphHeightUnits(para, charsPerLine)
            val projectedHeight = currentHeightUnits + paraUnits

            if (currentParagraphs.isNotEmpty() && (projectedChars > safeMax || projectedHeight > pageMaxHeight)) {
                pages.add(
                    PlannedLessonPage(
                        pageIndex = pages.size,
                        paragraphs = currentParagraphs.toList()
                    )
                )
                currentParagraphs.clear()
                currentChars = 0
                currentHeightUnits = 0f
            }
            currentParagraphs.add(para)
            currentChars += (if (currentParagraphs.size == 1) 0 else 2) + para.length
            currentHeightUnits += paraUnits
        }

        if (currentParagraphs.isNotEmpty()) {
            pages.add(
                PlannedLessonPage(
                    pageIndex = pages.size,
                    paragraphs = currentParagraphs.toList()
                )
            )
        }
        return pages
    }

    fun planLesson(
        rawContent: String,
        explicitTitle: String? = null,
        sourceFileName: String? = null,
        folderName: String = DEFAULT_ENGLISH_FOLDER,
        fallbackDateLabel: String = "English Lesson",
        maxCharsPerPage: Int = MAX_PAGE_CHARS
    ): Result<PlannedTextLesson> = runCatching {
        val cleaned = cleanMarkdownLightly(rawContent)
        val paragraphs = TextNormalizer.normalizeLinesToParagraphs(cleaned)
        require(paragraphs.isNotEmpty()) {
            "Nội dung bài học trống. Vui lòng nhập hoặc chọn file văn bản có chữ."
        }
        val pages = paginateParagraphs(paragraphs, maxCharsPerPage = maxCharsPerPage)
        require(pages.isNotEmpty()) {
            "Không thể tách đoạn văn cho bài học."
        }
        val title = deriveTitle(
            explicitTitle = explicitTitle,
            sourceFileName = sourceFileName,
            firstParagraph = paragraphs.firstOrNull(),
            fallbackDateLabel = fallbackDateLabel
        )
        PlannedTextLesson(
            title = title,
            folderName = folderName.trim().ifEmpty { DEFAULT_ENGLISH_FOLDER },
            pages = pages
        )
    }

    private fun splitOversizedParagraph(paragraph: String, maxChars: Int): List<String> {
        val sentences = SentenceSplitter.split(paragraph)
        if (sentences.isEmpty()) return splitHardAtWhitespace(paragraph, maxChars)

        val chunks = mutableListOf<String>()
        val builder = StringBuilder()

        fun flush() {
            val built = builder.toString().trim()
            if (built.isNotEmpty()) chunks.add(built)
            builder.setLength(0)
        }

        for (sentence in sentences) {
            if (sentence.length > maxChars) {
                flush()
                chunks.addAll(splitHardAtWhitespace(sentence, maxChars))
                continue
            }
            val projected = if (builder.isEmpty()) sentence.length else builder.length + 1 + sentence.length
            if (builder.isNotEmpty() && projected > maxChars) {
                flush()
            }
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(sentence)
        }
        flush()
        return chunks
    }

    private fun splitHardAtWhitespace(text: String, maxChars: Int): List<String> {
        val result = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.length > maxChars) {
            val slice = remaining.substring(0, maxChars)
            val breakIdx = slice.lastIndexOf(' ').takeIf { it >= maxChars / 2 } ?: maxChars
            result.add(remaining.substring(0, breakIdx).trim())
            remaining = remaining.substring(breakIdx).trim()
        }
        if (remaining.isNotEmpty()) {
            result.add(remaining)
        }
        return result
    }

    private fun truncateTitleAtWordBoundary(text: String, maxLength: Int): String {
        val clean = text.trim()
        if (clean.length <= maxLength) return clean
        val slice = clean.substring(0, maxLength)
        val lastSpace = slice.lastIndexOf(' ')
        return if (lastSpace >= maxLength / 2) {
            slice.substring(0, lastSpace).trimEnd(' ', ',', ';', ':', '-', '–', '—')
        } else {
            slice.trimEnd()
        }
    }
}

interface LessonPageRenderer {
    fun renderPage(
        lessonTitle: String,
        page: PlannedLessonPage,
        totalPages: Int
    ): RenderedLessonPage
}

/**
 * Vẽ từng trang bài học Tiếng Anh sạch đẹp bằng Android Canvas + StaticLayout
 * (kích thước A4 1240×1754) và trả về tọa độ `bbox` chuẩn hóa chính xác cho từng khổ văn
 * để Overlay & Read-Along hoạt động mượt mà ngay lập tức không cần OCR.
 */
class AndroidLessonPageRenderer : LessonPageRenderer {

    override fun renderPage(
        lessonTitle: String,
        page: PlannedLessonPage,
        totalPages: Int
    ): RenderedLessonPage {
        val bitmap = Bitmap.createBitmap(PAGE_WIDTH_PX, PAGE_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)

            val marginX = MARGIN_X
            val contentWidth = (PAGE_WIDTH_PX - marginX * 2f).toInt()
            var cursorY = 98f

            // Header mảnh sạch trên đầu mỗi trang
            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(70, 90, 92)
                textSize = 24f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                letterSpacing = 0.06f
            }
            val headerLabel = if (page.pageIndex == 0) {
                "ENGLISH LESSON  •  SMARTSCAN STUDY HUB"
            } else {
                lessonTitle.take(44).uppercase(Locale.ROOT)
            }
            canvas.drawText(headerLabel, marginX, cursorY, headerPaint)
            cursorY += 22f

            val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(15, 107, 102)
                strokeWidth = 3.5f
            }
            canvas.drawLine(marginX, cursorY, PAGE_WIDTH_PX - marginX, cursorY, rulePaint)
            cursorY += if (page.pageIndex == 0) 64f else 48f

            // Tiêu đề bài học trên trang 1
            if (page.pageIndex == 0) {
                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(18, 24, 24)
                    textSize = 52f
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                }
                val titleLayout = StaticLayout.Builder.obtain(
                    lessonTitle,
                    0,
                    lessonTitle.length,
                    titlePaint,
                    contentWidth
                )
                    .setLineSpacing(2f, 1.12f)
                    .setIncludePad(false)
                    .build()
                canvas.save()
                canvas.translate(marginX, cursorY)
                titleLayout.draw(canvas)
                canvas.restore()
                cursorY += titleLayout.height + 50f
            }

            // Tự động chọn cỡ chữ lớn nhất vừa khít chiều cao khả dụng để không bao giờ cắt chữ.
            val maxBottomY = PAGE_HEIGHT_PX - 118f
            val availableHeight = (maxBottomY - cursorY).coerceAtLeast(200f)
            val chosenFontSpec = chooseBestFontSpec(
                paragraphs = page.paragraphs,
                contentWidth = contentWidth,
                availableHeight = availableHeight
            )

            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(24, 28, 28)
                textSize = chosenFontSpec.textSize
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            }

            val renderedParagraphs = mutableListOf<RenderedLessonParagraph>()
            page.paragraphs.forEachIndexed { idx, paragraphText ->
                val layout = StaticLayout.Builder.obtain(
                    paragraphText,
                    0,
                    paragraphText.length,
                    bodyPaint,
                    contentWidth
                )
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(chosenFontSpec.lineSpacingExtra, chosenFontSpec.lineSpacingMult)
                    .setIncludePad(false)
                    .build()

                val topPx = cursorY.coerceAtMost(maxBottomY - 18f)
                val bottomPx = (topPx + layout.height).coerceIn(topPx + 14f, maxBottomY)
                canvas.save()
                canvas.translate(marginX, topPx)
                layout.draw(canvas)
                canvas.restore()

                val leftNorm = (marginX / PAGE_WIDTH_PX).coerceIn(0f, 0.96f)
                val topNorm = (topPx / PAGE_HEIGHT_PX).coerceIn(0f, 0.97f)
                val rightNorm = ((marginX + contentWidth) / PAGE_WIDTH_PX).coerceIn(leftNorm + 0.02f, 1f)
                val bottomNorm = (bottomPx / PAGE_HEIGHT_PX).coerceIn(topNorm + 0.01f, 1f)

                renderedParagraphs.add(
                    RenderedLessonParagraph(
                        orderIndex = idx,
                        text = paragraphText,
                        bboxLeft = leftNorm,
                        bboxTop = topNorm,
                        bboxRight = rightNorm,
                        bboxBottom = bottomNorm
                    )
                )
                cursorY = topPx + layout.height + chosenFontSpec.paragraphGap
            }

            // Footer nhẹ cuối trang
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(120, 130, 132)
                textSize = 22f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val footerText = "SmartScan English Study Hub — Page ${page.pageIndex + 1} of $totalPages"
            canvas.drawText(footerText, marginX, PAGE_HEIGHT_PX - 68f, footerPaint)

            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            return RenderedLessonPage(
                pageIndex = page.pageIndex,
                width = PAGE_WIDTH_PX,
                height = PAGE_HEIGHT_PX,
                jpegBytes = output.toByteArray(),
                paragraphs = renderedParagraphs
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun chooseBestFontSpec(
        paragraphs: List<String>,
        contentWidth: Int,
        availableHeight: Float
    ): BodyFontSpec {
        for (spec in FONT_CANDIDATES) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = spec.textSize
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            }
            var totalHeight = 0f
            paragraphs.forEachIndexed { idx, text ->
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(spec.lineSpacingExtra, spec.lineSpacingMult)
                    .setIncludePad(false)
                    .build()
                totalHeight += layout.height
                if (idx < paragraphs.lastIndex) totalHeight += spec.paragraphGap
            }
            if (totalHeight <= availableHeight) {
                return spec
            }
        }
        return FONT_CANDIDATES.last()
    }

    private data class BodyFontSpec(
        val textSize: Float,
        val lineSpacingExtra: Float,
        val lineSpacingMult: Float,
        val paragraphGap: Float
    )

    companion object {
        const val PAGE_WIDTH_PX = 1240
        const val PAGE_HEIGHT_PX = 1754
        private const val MARGIN_X = 96f
        private const val JPEG_QUALITY = 92

        private val FONT_CANDIDATES = listOf(
            BodyFontSpec(textSize = 36f, lineSpacingExtra = 8f, lineSpacingMult = 1.25f, paragraphGap = 44f),
            BodyFontSpec(textSize = 32f, lineSpacingExtra = 6f, lineSpacingMult = 1.22f, paragraphGap = 36f),
            BodyFontSpec(textSize = 29f, lineSpacingExtra = 5f, lineSpacingMult = 1.20f, paragraphGap = 30f),
            BodyFontSpec(textSize = 26f, lineSpacingExtra = 4f, lineSpacingMult = 1.18f, paragraphGap = 24f),
            BodyFontSpec(textSize = 23f, lineSpacingExtra = 3f, lineSpacingMult = 1.15f, paragraphGap = 20f),
            BodyFontSpec(textSize = 20f, lineSpacingExtra = 2f, lineSpacingMult = 1.12f, paragraphGap = 16f)
        )
    }
}

/**
 * Nhập bài học Tiếng Anh tức thì từ văn bản (`.txt` / `.md` hoặc dán trực tiếp):
 * - Chuẩn hóa đoạn văn & tách câu bằng [TextNormalizer] + [SentenceSplitter].
 * - Chia trang sạch (~1.800–2.200 ký tự/trang), vẽ ảnh `pages/page_001.jpg`, ... và ghép `document.pdf`.
 * - Ghi thẳng `PageEntity` (`ocrStatus = DONE`, `ocrSource = TEXT_IMPORT`),
 *   `ParagraphEntity` (kèm `bbox` ước lượng theo dòng vẽ) và `SentenceEntity` vào Room ngay lập tức.
 */
class EnglishTextLessonImporter(
    private val documentDao: DocumentDao,
    private val ocrDao: OcrDao,
    private val documentsRootDir: File,
    private val pdfBuilder: PdfBuilder = PdfBuilder(),
    private val pageRenderer: LessonPageRenderer = AndroidLessonPageRenderer(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() }
) {

    suspend fun importFromStream(
        inputStream: InputStream,
        explicitTitle: String? = null,
        sourceFileName: String? = null,
        folderName: String = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        inputStream.use { stream ->
            runCatching {
                if (!sourceFileName.isNullOrBlank() && !TextLessonPlanner.isSupportedTextFileName(sourceFileName)) {
                    error("Chỉ hỗ trợ file văn bản .txt hoặc .md.")
                }
                val rawText = TextLessonPlanner.readUtf8StreamSafely(stream)
                importFromTextInternal(
                    rawContent = rawText,
                    explicitTitle = explicitTitle,
                    sourceFileName = sourceFileName,
                    folderName = folderName,
                    onProgress = onProgress
                )
            }
        }
    }

    suspend fun importFromText(
        rawContent: String,
        explicitTitle: String? = null,
        sourceFileName: String? = null,
        folderName: String = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            importFromTextInternal(
                rawContent = rawContent,
                explicitTitle = explicitTitle,
                sourceFileName = sourceFileName,
                folderName = folderName,
                onProgress = onProgress
            )
        }
    }

    private suspend fun importFromTextInternal(
        rawContent: String,
        explicitTitle: String?,
        sourceFileName: String?,
        folderName: String,
        onProgress: (current: Int, total: Int) -> Unit
    ): DocumentEntity {
        val now = clock()
        val fallbackLabel = SimpleDateFormat("'English Lesson' dd-MM-yyyy", Locale.ENGLISH)
            .format(Date(now))
        val planned = TextLessonPlanner.planLesson(
            rawContent = rawContent,
            explicitTitle = explicitTitle,
            sourceFileName = sourceFileName,
            folderName = folderName,
            fallbackDateLabel = fallbackLabel
        ).getOrThrow()

        val documentId = idGenerator()
        val docDir = File(documentsRootDir, documentId)
        val pagesDir = File(docDir, "pages").apply { mkdirs() }
        val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
        val pdfFile = File(docDir, "document.pdf")

        try {
            val totalPages = planned.pages.size
            val pageEntities = mutableListOf<PageEntity>()
            val imageFiles = mutableListOf<File>()
            val allParagraphs = mutableListOf<ParagraphEntity>()
            val allSentences = mutableListOf<SentenceEntity>()

            planned.pages.forEachIndexed { idx, plannedPage ->
                onProgress(idx + 1, totalPages)
                val rendered = pageRenderer.renderPage(
                    lessonTitle = planned.title,
                    page = plannedPage,
                    totalPages = totalPages
                )

                val fileName = formatPageFileName(idx)
                val displayFile = File(pagesDir, fileName)
                val originalFile = File(originalsDir, fileName)
                displayFile.writeBytes(rendered.jpegBytes)
                originalFile.writeBytes(rendered.jpegBytes)
                imageFiles.add(displayFile)

                val pageId = idGenerator()
                pageEntities.add(
                    PageEntity(
                        id = pageId,
                        documentId = documentId,
                        pageIndex = idx,
                        imagePath = displayFile.absolutePath,
                        originalImagePath = originalFile.absolutePath,
                        filterType = PageFilter.ORIGINAL.name,
                        rotationDegrees = 0,
                        ocrStatus = OcrStatus.DONE,
                        ocrSource = OcrSource.TEXT_IMPORT,
                        imageWidth = rendered.width,
                        imageHeight = rendered.height
                    )
                )

                rendered.paragraphs.forEachIndexed { pIdx, renderedPara ->
                    val normalizedPara = TextNormalizer.normalizeParagraph(renderedPara.text)
                    if (normalizedPara.isEmpty()) return@forEachIndexed
                    val paragraphId = idGenerator()
                    allParagraphs.add(
                        ParagraphEntity(
                            id = paragraphId,
                            pageId = pageId,
                            orderIndex = pIdx,
                            text = normalizedPara,
                            translatedText = null,
                            bboxLeft = renderedPara.bboxLeft.coerceIn(0f, 1f),
                            bboxTop = renderedPara.bboxTop.coerceIn(0f, 1f),
                            bboxRight = renderedPara.bboxRight.coerceIn(0f, 1f),
                            bboxBottom = renderedPara.bboxBottom.coerceIn(0f, 1f)
                        )
                    )
                    val splitSentences = SentenceSplitter.split(normalizedPara)
                    splitSentences.forEachIndexed { sIdx, sentenceText ->
                        allSentences.add(
                            SentenceEntity(
                                id = idGenerator(),
                                paragraphId = paragraphId,
                                orderIndex = sIdx,
                                text = sentenceText,
                                translatedText = null,
                                explanationJson = null
                            )
                        )
                    }
                }
            }

            pdfBuilder.buildPdf(
                imageFiles = imageFiles,
                outputFile = pdfFile,
                qualityPreset = PdfQualityPreset.HIGH
            ).getOrThrow()

            val document = DocumentEntity(
                id = documentId,
                title = planned.title,
                pdfPath = pdfFile.absolutePath,
                coverImagePath = imageFiles.first().absolutePath,
                pageCount = pageEntities.size,
                sourceType = SourceType.IMPORT,
                folderName = planned.folderName,
                createdAt = now,
                updatedAt = now
            )

            runInTransaction {
                documentDao.insertDocumentWithPages(document, pageEntities)
                if (allParagraphs.isNotEmpty()) {
                    ocrDao.upsertParagraphsWithFts(allParagraphs)
                }
                if (allSentences.isNotEmpty()) {
                    ocrDao.upsertSentences(allSentences)
                }
            }
            return document
        } catch (e: Throwable) {
            docDir.deleteRecursively()
            throw e
        }
    }

    companion object {
        const val DEFAULT_ENGLISH_FOLDER = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER

        fun formatPageFileName(pageIndex: Int): String {
            return String.format(Locale.US, "page_%03d.jpg", pageIndex + 1)
        }
    }
}
