package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences

enum class ExportFormat(
    val displayName: String,
    val description: String,
    val mimeType: String,
    val extension: String,
    val fileSuffix: String,
    val requiresOcr: Boolean
) {
    ORIGINAL_PDF(
        displayName = "PDF gốc",
        description = "Chia sẻ file PDF hiện tại của tài liệu (giữ nguyên bộ lọc màu đã chỉnh).",
        mimeType = "application/pdf",
        extension = "pdf",
        fileSuffix = "",
        requiresOcr = false
    ),
    SEARCHABLE_PDF(
        displayName = "Searchable PDF (Tìm kiếm được)",
        description = "Ảnh trang sắc nét kèm lớp chữ ẩn đúng vị trí — tìm kiếm & copy chữ trong mọi app PDF.",
        mimeType = "application/pdf",
        extension = "pdf",
        fileSuffix = "_searchable",
        requiresOcr = true
    ),
    BILINGUAL_PDF(
        displayName = "PDF Song ngữ Anh – Việt",
        description = "Khổ A4 sạch đẹp: mỗi đoạn tiếng Anh đi kèm khung dịch tiếng Việt ngay bên dưới.",
        mimeType = "application/pdf",
        extension = "pdf",
        fileSuffix = "_song_ngu",
        requiresOcr = true
    ),
    PLAIN_TEXT(
        displayName = "File văn bản (.txt)",
        description = "Xuất toàn bộ văn bản OCR thuần UTF-8 (kèm bản dịch tiếng Việt nếu đã dịch).",
        mimeType = "text/plain",
        extension = "txt",
        fileSuffix = "_text",
        requiresOcr = true
    )
}

data class ExportPageData(
    val page: PageEntity,
    val paragraphs: List<ParagraphWithSentences>
)

object ExportTranslationHelper {
    /**
     * Lấy bản dịch của khổ văn: ưu tiên `paragraph.translatedText`,
     * nếu chưa có thì tự ghép các bản dịch từng câu (`SentenceEntity.translatedText`).
     */
    fun resolveParagraphTranslation(item: ParagraphWithSentences): String? {
        val direct = item.paragraph.translatedText?.trim()?.takeIf { it.isNotEmpty() }
        if (direct != null) return direct
        val fromSentences = item.sentences
            .sortedBy { it.orderIndex }
            .mapNotNull { it.translatedText?.trim()?.takeIf { t -> t.isNotEmpty() } }
        return if (fromSentences.isNotEmpty()) fromSentences.joinToString(" ") else null
    }
}

object ExportFileNameHelper {
    private val INVALID_CHARS_REGEX = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun buildSafeFileName(
        documentTitle: String,
        suffix: String,
        extension: String,
        maxBaseLength: Int = 60
    ): String {
        val cleanedBase = documentTitle
            .trim()
            .replace(INVALID_CHARS_REGEX, "_")
            .replace(MULTI_SPACE_REGEX, "_")
            .trim('_', '.')
            .take(maxBaseLength)
            .ifBlank { "SmartScan_Document" }
        val cleanExt = extension.trim().trimStart('.').ifBlank { "bin" }
        return "${cleanedBase}${suffix}.${cleanExt}"
    }
}
