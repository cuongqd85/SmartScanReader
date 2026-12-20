package com.smartscan.reader.domain.ocr

/**
 * Chuẩn hóa văn bản sau OCR:
 * - Nối từ bị gạch nối cuối dòng (exam-\nple -> example).
 * - Gỡ bỏ soft-hyphen / ký tự vô hình / khoảng trắng thừa.
 * - Nối các ngắt dòng giả trong cùng một khổ văn thành khoảng trắng chuẩn.
 */
object TextNormalizer {

    // Khớp chữ cái + dấu gạch nối + xuống dòng + chữ cái thường (ví dụ: exam-\nple, phương-\npháp).
    private val HYPHENATED_WRAP_REGEX = Regex("""(\p{L})[-‐]\s*\n\s*(\p{Ll})""")

    // Khớp soft hyphen U+00AD cuối dòng.
    private val SOFT_HYPHEN_WRAP_REGEX = Regex("""\u00AD\s*\n\s*""")

    // Ký tự vô hình thường lẫn trong PDF/OCR.
    private val ZERO_WIDTH_REGEX = Regex("""[\u200B\u200C\u200D\uFEFF\u00AD]""")

    // Dòng trống tách khổ văn.
    private val BLANK_LINE_SPLIT_REGEX = Regex("""\n[ \t]*\n+""")

    // Khoảng trắng ngang dư thừa (bao gồm NBSP).
    private val HORIZONTAL_WHITESPACE_REGEX = Regex("""[ \t\u00A0]+""")

    fun normalizeParagraph(rawText: String): String {
        if (rawText.isBlank()) return ""

        var text = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace('\u00A0', ' ')

        // 1. Nối soft hyphen cuối dòng trước khi xóa toàn bộ soft hyphen còn sót.
        text = SOFT_HYPHEN_WRAP_REGEX.replace(text, "")
        text = ZERO_WIDTH_REGEX.replace(text, "")

        // 2. Nối từ bị ngắt dòng bằng dấu gạch nối (giữ nguyên gạch nối thật như "COVID-\n19" hay "hello -\nworld").
        text = HYPHENATED_WRAP_REGEX.replace(text, "$1$2")

        // 3. Nối các ngắt dòng giả do chiều rộng cột giấy thành khoảng trắng.
        text = text.replace('\n', ' ')

        // 4. Dọn khoảng trắng dư thừa.
        return HORIZONTAL_WHITESPACE_REGEX.replace(text, " ").trim()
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
