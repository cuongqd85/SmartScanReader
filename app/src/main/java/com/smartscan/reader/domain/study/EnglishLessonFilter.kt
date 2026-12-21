package com.smartscan.reader.domain.study

import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.domain.ocr.DocumentLanguage
import com.smartscan.reader.domain.ocr.DocumentLanguageDetector

/**
 * Bộ lọc bài học Tiếng Anh thuần Kotlin cho tab **Bài học** trong Trung tâm Học Tiếng Anh:
 * Tài liệu được đưa vào danh sách khi:
 * 1. Nằm trong thư mục `"Tiếng Anh"` hoặc `"English"` (không phân biệt hoa/thường), HOẶC
 * 2. Nội dung OCR của tài liệu được [DocumentLanguageDetector] nhận diện là [DocumentLanguage.EN].
 */
object EnglishLessonFilter {
    private val ENGLISH_FOLDER_NAMES = setOf("tiếng anh", "tieng anh", "english")

    fun isEnglishFolder(folderName: String): Boolean {
        val normalized = folderName.trim().lowercase()
        return normalized in ENGLISH_FOLDER_NAMES
    }

    fun buildLeadTextByDocument(
        rows: List<DocumentOcrTextRow>,
        maxCharsPerDocument: Int = 2000
    ): Map<String, String> {
        if (rows.isEmpty()) return emptyMap()
        val builders = linkedMapOf<String, StringBuilder>()
        for (row in rows) {
            val sb = builders.getOrPut(row.documentId) { StringBuilder() }
            if (sb.length >= maxCharsPerDocument) continue
            if (sb.isNotEmpty()) sb.append('\n')
            val remaining = maxCharsPerDocument - sb.length
            sb.append(row.text.take(remaining))
        }
        return builders.mapValues { it.value.toString() }
    }

    fun filterEnglishLessons(
        documents: List<DocumentEntity>,
        leadTextByDocumentId: Map<String, String>
    ): List<DocumentEntity> {
        return documents.filter { doc ->
            isEnglishFolder(doc.folderName) ||
                DocumentLanguageDetector.detect(leadTextByDocumentId[doc.id].orEmpty()) == DocumentLanguage.EN
        }
    }

    fun formatLessonStatusLabel(pageCount: Int, stats: DocumentPageStatsRow?): String {
        val done = stats?.donePageCount ?: 0
        val textImport = stats?.textImportPageCount ?: 0
        return when {
            pageCount > 0 && textImport >= pageCount -> "Văn bản gốc"
            pageCount > 0 && done >= pageCount -> "Đã OCR"
            done > 0 -> "OCR $done/$pageCount"
            else -> "Chưa OCR"
        }
    }
}
