package com.smartscan.reader.domain.ocr

import java.text.Normalizer

enum class DocumentLanguage(
    val code: String,
    val label: String,
    val profileTitle: String
) {
    VI(code = "VI", label = "Tiếng Việt", profileTitle = "Hồ sơ Tiếng Việt"),
    EN(code = "EN", label = "English", profileTitle = "Học Tiếng Anh"),
    UNKNOWN(code = "UNKNOWN", label = "Chưa rõ", profileTitle = "Tài liệu")
}

data class LanguageDetectionResult(
    val language: DocumentLanguage,
    val vietnameseScore: Float,
    val englishScore: Float,
    val confidence: Float
)

/**
 * Bộ nhận diện ngôn ngữ chính (`VI` / `EN`) thuần Kotlin từ văn bản OCR:
 * - Không phụ thuộc Android / ML Kit để chạy tức thì (< 1ms) và dễ unit test.
 * - Nhận diện chính xác cả văn bản tiếng Việt có dấu lẫn văn bản hành chính/scan mất dấu.
 */
object DocumentLanguageDetector {

    private val VIETNAMESE_DIACRITICS = setOf(
        'ă', 'â', 'đ', 'ê', 'ô', 'ơ', 'ư',
        'à', 'á', 'ả', 'ã', 'ạ',
        'ằ', 'ắ', 'ẳ', 'ẵ', 'ặ',
        'ầ', 'ấ', 'ẩ', 'ẫ', 'ậ',
        'è', 'é', 'ẻ', 'ẽ', 'ẹ',
        'ề', 'ế', 'ể', 'ễ', 'ệ',
        'ì', 'í', 'ỉ', 'ĩ', 'ị',
        'ò', 'ó', 'ỏ', 'õ', 'ọ',
        'ồ', 'ố', 'ổ', 'ỗ', 'ộ',
        'ờ', 'ớ', 'ở', 'ỡ', 'ợ',
        'ù', 'ú', 'ủ', 'ũ', 'ụ',
        'ừ', 'ứ', 'ử', 'ữ', 'ự',
        'ỳ', 'ý', 'ỷ', 'ỹ', 'ỵ'
    )

    private val VIETNAMESE_STRONG_CHARS = setOf(
        'ă', 'ằ', 'ắ', 'ẳ', 'ẵ', 'ặ',
        'ơ', 'ờ', 'ớ', 'ở', 'ỡ', 'ợ',
        'ư', 'ừ', 'ứ', 'ử', 'ữ', 'ự',
        'đ'
    )

    private val VIETNAMESE_WORDS = setOf(
        "cua", "va", "la", "trong", "voi", "duoc", "cac", "cho", "khong", "theo",
        "nay", "ve", "nhung", "nguoi", "tu", "den", "tai", "mot", "nhu", "khi",
        "tren", "duoi", "sau", "truoc", "nhieu", "se", "da", "dang", "co",
        "ngay", "thang", "nam", "viec", "gui", "kinh", "thua", "ong",
        "ba", "anh", "chi", "cong", "van", "quyet", "dinh", "thong", "bao", "cao",
        "hop", "dong", "hoa", "don", "bien", "ban", "trinh", "cu",
        "dieu", "khoan", "phe", "duyet", "du", "giam", "doc", "ubnd",
        "phong", "quan", "nha", "nuoc", "xa", "hoi", "chu", "nghia",
        "viet", "doc", "lap", "hanh", "phuc", "noi", "dung", "thoi", "gian",
        "dia", "ky", "ten", "tong", "tien", "thanh", "toan"
    )

    private val VIETNAMESE_PHRASE_REGEXES = listOf(
        "quyet dinh", "cong van", "thong bao", "bao cao", "hop dong",
        "hoa don", "bien ban", "to trinh", "can cu", "kinh gui",
        "phe duyet", "du an", "cong hoa xa hoi", "doc lap tu do",
        "giam doc", "chu tich", "thoi gian", "so tien",
        "ngay thang nam", "noi dung"
    ).map { phrase ->
        Regex("""(?<![\p{L}\p{N}])$phrase(?![\p{L}\p{N}])""")
    }

    private val ENGLISH_STOP_WORDS = setOf(
        "the", "and", "of", "to", "in", "is", "that", "for", "with", "are",
        "this", "from", "have", "has", "had", "was", "were", "been", "being",
        "will", "would", "could", "should", "can", "may", "might", "not", "but",
        "they", "their", "them", "which", "what", "when", "where", "who", "how",
        "about", "into", "more", "also", "some", "such", "than", "then", "there",
        "these", "those", "very", "your", "our", "you", "his", "her", "its",
        "only", "over", "under", "after", "before", "between", "through", "during",
        "daily", "reading", "vocabulary", "language", "learning", "chapter",
        "paragraph", "sentence", "summary", "research", "study", "report",
        "project", "however", "therefore", "because", "although", "while"
    )

    private val TOKEN_REGEX = Regex("""[\p{L}']+""")

    fun detect(text: String): DocumentLanguage = analyze(text).language

    fun analyze(text: String): LanguageDetectionResult {
        val rawSample = text.trim().take(12_000)
        if (rawSample.isEmpty()) {
            return LanguageDetectionResult(DocumentLanguage.UNKNOWN, 0f, 0f, 0f)
        }

        // Chuẩn hóa NFC trước khi kiểm tra ký tự dấu tiếng Việt (tránh chuỗi NFD từ macOS/PDF).
        val sample = Normalizer.normalize(rawSample, Normalizer.Form.NFC)
        val lower = sample.lowercase(java.util.Locale.ROOT)
        var letterCount = 0
        var viDiacriticCount = 0
        var viStrongCount = 0
        for (ch in lower) {
            if (ch.isLetter()) {
                letterCount++
                if (ch in VIETNAMESE_DIACRITICS) viDiacriticCount++
                if (ch in VIETNAMESE_STRONG_CHARS) viStrongCount++
            }
        }
        if (letterCount < 4) {
            return LanguageDetectionResult(DocumentLanguage.UNKNOWN, 0f, 0f, 0f)
        }

        val diacriticRatio = viDiacriticCount.toFloat() / letterCount.toFloat()
        val strongRatio = viStrongCount.toFloat() / letterCount.toFloat()

        // Chuẩn hóa không dấu để đếm từ khóa hành chính/stopword tiếng Việt
        val folded = foldToAsciiLower(lower)
        val tokens = TOKEN_REGEX.findAll(folded)
            .map { it.value }
            .filter { it.length >= 2 }
            .toList()
        if (tokens.isEmpty()) {
            return LanguageDetectionResult(DocumentLanguage.UNKNOWN, 0f, 0f, 0f)
        }

        var viWordHits = 0
        var enWordHits = 0
        for (token in tokens) {
            if (token in VIETNAMESE_WORDS) viWordHits++
            if (token in ENGLISH_STOP_WORDS) enWordHits++
        }

        var viPhraseHits = 0
        for (regex in VIETNAMESE_PHRASE_REGEXES) {
            if (regex.containsMatchIn(folded)) viPhraseHits++
        }

        val totalTokens = tokens.size.toFloat()
        val viWordRatio = viWordHits / totalTokens
        val enWordRatio = enWordHits / totalTokens

        // Trọng số kết hợp: dấu tiếng Việt có độ tin cậy cao nhất, bổ trợ bằng cụm từ & stopword.
        val viScore = (diacriticRatio * 8.5f) +
            (strongRatio * 12f) +
            (viWordRatio * 2.2f) +
            (viPhraseHits * 0.45f).coerceAtMost(1.8f)

        val enScore = (enWordRatio * 3.4f) +
            (if (diacriticRatio < 0.005f && enWordHits >= 2) 0.35f else 0f)

        val (language, confidence) = when {
            viDiacriticCount >= 2 && diacriticRatio >= 0.02f && viScore >= enScore * 0.8f -> {
                DocumentLanguage.VI to (viScore / (viScore + enScore + 0.25f)).coerceIn(0.55f, 0.99f)
            }
            viPhraseHits >= 1 && viScore > enScore -> {
                DocumentLanguage.VI to (viScore / (viScore + enScore + 0.35f)).coerceIn(0.55f, 0.95f)
            }
            viScore > enScore && viScore >= 0.5f && (viWordHits >= 2 || viDiacriticCount >= 1) -> {
                DocumentLanguage.VI to (viScore / (viScore + enScore + 0.3f)).coerceIn(0.5f, 0.98f)
            }
            enScore > viScore && (enWordHits >= 2 || (enWordRatio >= 0.14f && tokens.size >= 4)) -> {
                DocumentLanguage.EN to (enScore / (viScore + enScore + 0.25f)).coerceIn(0.5f, 0.99f)
            }
            viDiacriticCount == 0 && enWordHits >= 1 && tokens.size <= 6 -> {
                DocumentLanguage.EN to 0.55f
            }
            else -> DocumentLanguage.UNKNOWN to 0f
        }

        return LanguageDetectionResult(
            language = language,
            vietnameseScore = viScore,
            englishScore = enScore,
            confidence = confidence
        )
    }

    private fun foldToAsciiLower(input: String): String {
        val replaced = input.replace('đ', 'd')
        val decomposed = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            val type = Character.getType(ch)
            if (type != Character.NON_SPACING_MARK.toInt() &&
                type != Character.COMBINING_SPACING_MARK.toInt()
            ) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
