package com.smartscan.reader.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentLanguageDetectorTest {

    @Test
    fun detectsVietnameseOfficialDocumentWithDiacritics() {
        val text = """
            CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM
            Độc lập - Tự do - Hạnh phúc
            Số: 125/QĐ-UBND
            QUYẾT ĐỊNH
            Về việc phê duyệt dự án nâng cấp hạ tầng kỹ thuật năm 2026.
            Căn cứ Luật Đầu tư công và báo cáo thẩm định của các phòng ban liên quan.
        """.trimIndent()

        val result = DocumentLanguageDetector.analyze(text)
        assertEquals(DocumentLanguage.VI, result.language)
        assertTrue(result.confidence >= 0.7f)
        assertTrue(result.vietnameseScore > result.englishScore)
    }

    @Test
    fun detectsVietnameseOfficialDocumentWithoutDiacritics() {
        val text = """
            CONG HOA XA HOI CHU NGHIA VIET NAM
            Doc lap - Tu do - Hanh phuc
            QUYET DINH
            Ve viec phe duyet du an dau tu xay dung va bao cao tien do thang 12.
            Can cu cong van cua phong ban va de nghi cua ban giam doc.
        """.trimIndent()

        val result = DocumentLanguageDetector.analyze(text)
        assertEquals(DocumentLanguage.VI, result.language)
        assertTrue(result.vietnameseScore > result.englishScore)
    }

    @Test
    fun detectsEnglishReadingPassage() {
        val text = """
            Daily reading helps learners build vocabulary naturally and improves critical thinking.
            In this chapter, Dr. Sarah Jenkins explains why consistent practice is more effective
            than cramming before an examination. Therefore, students should read short articles every day.
        """.trimIndent()

        val result = DocumentLanguageDetector.analyze(text)
        assertEquals(DocumentLanguage.EN, result.language)
        assertTrue(result.confidence >= 0.65f)
        assertTrue(result.englishScore > result.vietnameseScore)
    }

    @Test
    fun detectsEnglishWhenMixedWithMinorVietnameseTerms() {
        val text = """
            The project overview describes how our engineering team will migrate the backend service.
            We reviewed the performance report from Ha Noi and confirmed that all tests pass on Android.
            This document summarizes the architecture and timeline for the next release.
        """.trimIndent()

        assertEquals(DocumentLanguage.EN, DocumentLanguageDetector.detect(text))
    }

    @Test
    fun detectsVietnameseWhenContainingEnglishTechnicalTerms() {
        val text = """
            Báo cáo kiểm thử ứng dụng SmartScan Reader phiên bản 1.7.0 trên máy ảo Android.
            Tất cả unit test đều đạt yêu cầu, chức năng Cloud Upload và Backup Schema v2 hoạt động ổn định.
            Đề nghị bộ phận kỹ thuật triển khai phát hành bản cập nhật mới trong tuần này.
        """.trimIndent()

        assertEquals(DocumentLanguage.VI, DocumentLanguageDetector.detect(text))
    }

    @Test
    fun returnsUnknownForEmptyNumericOrTinyText() {
        assertEquals(DocumentLanguage.UNKNOWN, DocumentLanguageDetector.detect(""))
        assertEquals(DocumentLanguage.UNKNOWN, DocumentLanguageDetector.detect("   "))
        assertEquals(DocumentLanguage.UNKNOWN, DocumentLanguageDetector.detect("123456 7890 / 2026"))
        assertEquals(DocumentLanguage.UNKNOWN, DocumentLanguageDetector.detect("OK"))
    }

    @Test
    fun handlesNfdVietnameseStrongBreveHornCharsAndNoisyEnglishWords() {
        val nfdVi = java.text.Normalizer.normalize("Tặng thưởng đường lối mở rộng", java.text.Normalizer.Form.NFD)
        assertEquals(DocumentLanguage.VI, DocumentLanguageDetector.detect(nfdVi))

        val englishWithNoisyTokens = "An engineer can do so much work to build a clean plan. Can you check so we finish?"
        val enResult = DocumentLanguageDetector.analyze(englishWithNoisyTokens)
        assertEquals(DocumentLanguage.EN, enResult.language)
        assertTrue(enResult.englishScore > enResult.vietnameseScore)

        // Substrings like "can", "an", "ban", "ma" inside English words must not trigger Vietnamese tokens.
        val wordBoundaryEn = "The canon and another management banquet are discussed in this report for the team."
        assertEquals(DocumentLanguage.EN, DocumentLanguageDetector.detect(wordBoundaryEn))
    }
}
