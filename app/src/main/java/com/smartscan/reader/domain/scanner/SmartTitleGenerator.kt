package com.smartscan.reader.domain.scanner

import com.smartscan.reader.domain.ocr.OcrBlock
import com.smartscan.reader.domain.ocr.OcrEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SmartTitleResult(
    val title: String,
    val usedDetectedHeading: Boolean
)

/**
 * Tự động đọc nội dung trang 1 và đề xuất tên file ngắn gọn kèm ngày tháng (dd-MM-yyyy).
 * Tách riêng heuristic thuần Kotlin để dễ kiểm thử đơn vị.
 */
class SmartTitleGenerator(
    private val ocrEngine: OcrEngine? = null
) {

    suspend fun generateTitleFromImage(
        firstPageFile: File,
        timestampMillis: Long = System.currentTimeMillis()
    ): SmartTitleResult {
        val fallback = SmartTitleResult(
            title = formatFallbackTitle(timestampMillis),
            usedDetectedHeading = false
        )
        val engine = ocrEngine ?: return fallback
        if (!firstPageFile.exists() || !firstPageFile.isFile) return fallback

        return runCatching {
            val result = engine.recognize(firstPageFile).getOrNull() ?: return fallback
            extractTitleResult(result.blocks, timestampMillis)
        }.getOrDefault(fallback)
    }

    companion object {
        const val MAX_HEADING_LENGTH = 45
        private const val UPPER_HALF_MAX_TOP = 0.52f
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
        private val EDGE_DECORATION_REGEX = Regex("""^[\s•·▪◦|—–\-=*#~_"'`.,:;!?()\[\]{}]+|[\s•·▪◦|—–\-=*#~_"`.,:;()\[\]{}]+$""")
        private val INVALID_FILE_CHARS_REGEX = Regex("""[/\\:*?"<>|]+""")
        private val PAGE_HEADER_REGEX = Regex(
            """^(?:page|trang|p\.?|pg\.?|ch\.?)\s*\d+(?:\s*(?:of|/|trên)\s*\d+)?$""",
            RegexOption.IGNORE_CASE
        )
        private val PAGE_FRACTION_REGEX = Regex("""^\d+\s*[/\-–—]\s*\d+$""")
        private val DATE_ONLY_REGEX = Regex("""^\d{1,4}[\-/.\s]\d{1,2}[\-/.\s]\d{1,4}$""")
        private val URL_OR_EMAIL_REGEX = Regex("""(?:https?://|www\.|@\w+\.\w+)""", RegexOption.IGNORE_CASE)

        fun formatDateSuffix(timestampMillis: Long): String {
            val formatter = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
            return formatter.format(Date(timestampMillis))
        }

        fun formatFallbackTitle(timestampMillis: Long): String {
            val formatter = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault())
            return "Scan ${formatter.format(Date(timestampMillis))}"
        }

        fun extractTitle(
            blocks: List<OcrBlock>,
            timestampMillis: Long = System.currentTimeMillis()
        ): String {
            return extractTitleResult(blocks, timestampMillis).title
        }

        fun extractTitleResult(
            blocks: List<OcrBlock>,
            timestampMillis: Long = System.currentTimeMillis()
        ): SmartTitleResult {
            val heading = pickHeadingLine(blocks)
            return if (heading != null) {
                SmartTitleResult(
                    title = "$heading (${formatDateSuffix(timestampMillis)})",
                    usedDetectedHeading = true
                )
            } else {
                SmartTitleResult(
                    title = formatFallbackTitle(timestampMillis),
                    usedDetectedHeading = false
                )
            }
        }

        internal fun pickHeadingLine(blocks: List<OcrBlock>): String? {
            if (blocks.isEmpty()) return null

            val hasValidBboxes = blocks.any { it.bbox.isValid }
            val candidates = if (hasValidBboxes) {
                blocks
                    .filter { !it.bbox.isValid || it.bbox.top <= UPPER_HALF_MAX_TOP }
                    .sortedWith(compareBy<OcrBlock>({ it.bbox.top }, { it.bbox.left }))
                    .ifEmpty { blocks.sortedWith(compareBy<OcrBlock>({ it.bbox.top }, { it.bbox.left })).take(4) }
            } else {
                blocks.take(5)
            }

            for (block in candidates) {
                val lines = block.text.lines()
                for (rawLine in lines) {
                    if (URL_OR_EMAIL_REGEX.containsMatchIn(rawLine)) continue
                    val cleaned = cleanCandidateLine(rawLine)
                    if (isMeaningfulHeading(cleaned)) {
                        return truncateAtWordBoundary(cleaned, MAX_HEADING_LENGTH)
                    }
                }
            }
            return null
        }

        internal fun cleanCandidateLine(raw: String): String {
            val collapsed = raw
                .replace('\u00A0', ' ')
                .replace(INVALID_FILE_CHARS_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            return EDGE_DECORATION_REGEX.replace(collapsed, "").trim()
        }

        internal fun isMeaningfulHeading(line: String): Boolean {
            if (line.length < 3) return false
            if (PAGE_HEADER_REGEX.matches(line)) return false
            if (PAGE_FRACTION_REGEX.matches(line)) return false
            if (DATE_ONLY_REGEX.matches(line)) return false
            if (URL_OR_EMAIL_REGEX.containsMatchIn(line)) return false

            val nonSpaceChars = line.filterNot { it.isWhitespace() }
            if (nonSpaceChars.isEmpty()) return false
            val letterCount = nonSpaceChars.count { it.isLetter() }
            if (letterCount < 2) return false
            val letterRatio = letterCount.toFloat() / nonSpaceChars.length.toFloat()
            return letterRatio >= 0.45f
        }

        internal fun truncateAtWordBoundary(text: String, maxLength: Int): String {
            val clean = text.trim()
            if (clean.length <= maxLength) return clean

            val slice = clean.substring(0, maxLength)
            val lastSpace = slice.lastIndexOf(' ')
            val truncated = if (lastSpace >= maxLength / 3) {
                slice.substring(0, lastSpace)
            } else {
                slice
            }
            return truncated.trimEnd { ch ->
                ch.isWhitespace() || ch in charArrayOf(',', ':', ';', '-', '–', '—', '(', '[', '{', '.', '•')
            }.ifBlank { slice.trim() }
        }
    }
}
