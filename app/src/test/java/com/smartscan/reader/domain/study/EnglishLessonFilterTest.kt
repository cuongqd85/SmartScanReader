package com.smartscan.reader.domain.study

import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishLessonFilterTest {

    private fun doc(id: String, title: String, folderName: String, pageCount: Int = 2) = DocumentEntity(
        id = id,
        title = title,
        pdfPath = "/tmp/$id.pdf",
        coverImagePath = "/tmp/$id.jpg",
        pageCount = pageCount,
        sourceType = SourceType.IMPORT,
        folderName = folderName,
        createdAt = 1L,
        updatedAt = 1L
    )

    @Test
    fun isEnglishFolder_matchesVietnameseAndEnglishNamesIgnoreCase() {
        assertTrue(EnglishLessonFilter.isEnglishFolder("Tiếng Anh"))
        assertTrue(EnglishLessonFilter.isEnglishFolder("tiếng anh"))
        assertTrue(EnglishLessonFilter.isEnglishFolder("  English  "))
        assertTrue(EnglishLessonFilter.isEnglishFolder("tieng anh"))
        assertFalse(EnglishLessonFilter.isEnglishFolder("Hồ sơ"))
        assertFalse(EnglishLessonFilter.isEnglishFolder(""))
    }

    @Test
    fun filterEnglishLessons_includesFolderMatchesAndOcrDetectedEnglishOnly() {
        val docs = listOf(
            doc("d1", "Bài đọc mới", "Tiếng Anh"),
            doc("d2", "Grammar Notes", "english"),
            doc("d3", "Scan bài báo", "Mẫu thử"),
            doc("d4", "Quyết định 125", "Hành chính"),
            doc("d5", "Chưa OCR", "")
        )
        val leadRows = listOf(
            DocumentOcrTextRow(
                documentId = "d3",
                pageIndex = 0,
                orderIndex = 0,
                text = "Reading every day is one of the most effective ways to expand your vocabulary and improve thinking."
            ),
            DocumentOcrTextRow(
                documentId = "d4",
                pageIndex = 0,
                orderIndex = 0,
                text = "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM. Quyết định về việc phê duyệt dự án nâng cấp hạ tầng."
            )
        )
        val leadMap = EnglishLessonFilter.buildLeadTextByDocument(leadRows)
        val filtered = EnglishLessonFilter.filterEnglishLessons(docs, leadMap)
        assertEquals(listOf("d1", "d2", "d3"), filtered.map { it.id })
    }

    @Test
    fun formatLessonStatusLabel_handlesTextImportDonePartialAndNone() {
        assertEquals(
            "Văn bản gốc",
            EnglishLessonFilter.formatLessonStatusLabel(2, DocumentPageStatsRow("d1", donePageCount = 2, textImportPageCount = 2))
        )
        assertEquals(
            "Đã OCR",
            EnglishLessonFilter.formatLessonStatusLabel(2, DocumentPageStatsRow("d1", donePageCount = 2, textImportPageCount = 0))
        )
        assertEquals(
            "OCR 1/3",
            EnglishLessonFilter.formatLessonStatusLabel(3, DocumentPageStatsRow("d1", donePageCount = 1, textImportPageCount = 0))
        )
        assertEquals("Chưa OCR", EnglishLessonFilter.formatLessonStatusLabel(2, null))
    }
}
