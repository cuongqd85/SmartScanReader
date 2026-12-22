package com.smartscan.reader.domain.ocr

import java.util.Locale

/**
 * Chuẩn hóa văn bản sau OCR:
 * - Nối từ tiếng Anh bị gạch nối cuối dòng (exam-\nple -> example), nhưng giữ dấu gạch nối
 *   cho tiền tố ghép tiếng Anh phổ biến (well-, long-, self-, non-...) và từ ghép tiếng Việt (kinh tế-\nxã hội -> kinh tế-xã hội).
 * - Gỡ bỏ soft-hyphen / ký tự vô hình / khoảng trắng thừa.
 * - Nối các ngắt dòng giả trong cùng một khổ văn thành khoảng trắng chuẩn.
 */
object TextNormalizer {

    // Khớp từ + dấu gạch nối + xuống dòng + chữ cái thường (ví dụ: exam-\nple, well-\nknown, tế-\nxã).
    private val HYPHENATED_WRAP_REGEX = Regex("""(\p{L}+)([-‐])\s*\n\s*(\p{Ll}+)""")

    // Khớp soft hyphen U+00AD cuối dòng.
    private val SOFT_HYPHEN_WRAP_REGEX = Regex("""\u00AD\s*\n\s*""")

    // Ký tự vô hình thường lẫn trong PDF/OCR.
    private val ZERO_WIDTH_REGEX = Regex("""[\u200B\u200C\u200D\uFEFF\u00AD]""")

    // Dòng trống tách khổ văn.
    private val BLANK_LINE_SPLIT_REGEX = Regex("""\n[ \t]*\n+""")

    // Khoảng trắng ngang dư thừa (bao gồm NBSP).
    private val HORIZONTAL_WHITESPACE_REGEX = Regex("""[ \t\u00A0]+""")

    // Tiền tố ghép tiếng Anh phổ biến cần giữ nguyên dấu gạch nối khi xuống dòng.
    private val ENGLISH_HYPHEN_PREFIXES = setOf(
        "well", "long", "self", "non", "short", "high", "low", "full",
        "part", "cross", "mid", "all", "half", "open", "free", "old",
        "fast", "best", "first", "second", "third", "multi", "real"
    )

    fun normalizeParagraph(rawText: String): String {
        if (rawText.isBlank()) return ""

        var text = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace('\u00A0', ' ')

        // 1. Nối soft hyphen cuối dòng trước khi xóa toàn bộ soft hyphen còn sót.
        text = SOFT_HYPHEN_WRAP_REGEX.replace(text, "")
        text = ZERO_WIDTH_REGEX.replace(text, "")

        // 2. Xử lý từ bị ngắt dòng bằng dấu gạch nối.
        val isVietnamese = DocumentLanguageDetector.detect(text) == DocumentLanguage.VI ||
            containsVietnameseDiacritic(text)
        text = HYPHENATED_WRAP_REGEX.replace(text) { match ->
            val leftWord = match.groupValues[1]
            val hyphen = match.groupValues[2]
            val rightWord = match.groupValues[3]
            val leftLower = leftWord.lowercase(Locale.ROOT)
            when {
                // Tiếng Việt không bao giờ gạch nối giữa 1 âm tiết -> giữ nguyên dấu gạch nối của từ ghép.
                isVietnamese || containsVietnameseDiacritic(leftWord) || containsVietnameseDiacritic(rightWord) ->
                    "$leftWord$hyphen$rightWord"
                // Tiền tố ghép tiếng Anh phổ biến -> giữ gạch nối.
                leftLower in ENGLISH_HYPHEN_PREFIXES ->
                    "$leftWord$hyphen$rightWord"
                // Mặc định (từ tiếng Anh bị tách dòng): nối liền.
                else ->
                    "$leftWord$rightWord"
            }
        }

        // 3. Nối các ngắt dòng giả do chiều rộng cột giấy thành khoảng trắng.
        text = text.replace('\n', ' ')

        // 4. Dọn khoảng trắng dư thừa.
        return HORIZONTAL_WHITESPACE_REGEX.replace(text, " ").trim()
    }

    private fun containsVietnameseDiacritic(text: String): Boolean {
        return text.any { ch -> ch.code in 0x00C0..0x1EF9 && ch.isLetter() }
    }

    fun normalizeLinesToParagraphs(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val unified = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        return BLANK_LINE_SPLIT_REGEX.split(unified)
            .map { normalizeParagraph(it) }
            .filter { it.isNotEmpty() }
    }
}
