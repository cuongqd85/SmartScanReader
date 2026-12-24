package com.smartscan.reader.domain.viewer

import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrLine
import com.smartscan.reader.domain.ocr.OcrLinesCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceOverlayMapperTest {

    @Test
    fun mapsMultiLineSentencesUsingOcrLinesAccurately() {
        val lines = listOf(
            OcrLine(
                text = "Reading builds focus every day.",
                bbox = NormalizedRect(0.10f, 0.10f, 0.90f, 0.15f)
            ),
            OcrLine(
                text = "It helps you learn fast. Practice daily!",
                bbox = NormalizedRect(0.10f, 0.17f, 0.90f, 0.22f)
            )
        )
        val paragraph = ParagraphEntity(
            id = "p1",
            pageId = "pg1",
            orderIndex = 0,
            text = "Reading builds focus every day. It helps you learn fast. Practice daily!",
            bboxLeft = 0.10f,
            bboxTop = 0.10f,
            bboxRight = 0.90f,
            bboxBottom = 0.22f,
            linesJson = OcrLinesCodec.encode(lines)
        )
        val s1 = SentenceEntity("s1", "p1", 0, "Reading builds focus every day.")
        val s2 = SentenceEntity("s2", "p1", 1, "It helps you learn fast.")
        val s3 = SentenceEntity("s3", "p1", 2, "Practice daily!")

        val hits = SentenceOverlayMapper.mapSentencesToNormalizedRects(
            listOf(ParagraphWithSentences(paragraph, listOf(s1, s2, s3)))
        )

        assertEquals(3, hits.size)
        // Câu 1 nằm trọn dòng 1
        assertEquals(1, hits[0].normalizedRects.size)
        assertEquals(0.10f, hits[0].normalizedRects[0].top, 0.005f)
        // Câu 2 và câu 3 cùng nằm trên dòng 2, câu 2 bên trái, câu 3 bên phải
        assertEquals(1, hits[1].normalizedRects.size)
        assertEquals(1, hits[2].normalizedRects.size)
        assertTrue(hits[1].normalizedRects[0].right <= hits[2].normalizedRects[0].left + 0.05f)
        assertEquals(0.17f, hits[1].normalizedRects[0].top, 0.005f)
        assertEquals(0.17f, hits[2].normalizedRects[0].top, 0.005f)
    }

    @Test
    fun fallsBackToParagraphBandsWhenLinesJsonMissing() {
        val paragraph = ParagraphEntity(
            id = "p1",
            pageId = "pg1",
            orderIndex = 0,
            text = "First sentence here. Second sentence is a bit longer here.",
            bboxLeft = 0.10f,
            bboxTop = 0.20f,
            bboxRight = 0.90f,
            bboxBottom = 0.50f,
            linesJson = ""
        )
        val s1 = SentenceEntity("s1", "p1", 0, "First sentence here.")
        val s2 = SentenceEntity("s2", "p1", 1, "Second sentence is a bit longer here.")

        val hits = SentenceOverlayMapper.mapSentencesToNormalizedRects(
            listOf(ParagraphWithSentences(paragraph, listOf(s1, s2)))
        )

        assertEquals(2, hits.size)
        val r1 = hits[0].normalizedRects.single()
        val r2 = hits[1].normalizedRects.single()
        assertEquals(0.20f, r1.top, 0.001f)
        assertEquals(0.50f, r2.bottom, 0.001f)
        assertTrue(r1.bottom <= r2.top + 0.001f)
        assertTrue("Longer second sentence should get larger vertical band", r2.height > r1.height)
    }

    @Test
    fun hitTestSentenceRespectsZoomTransformAndAdjacentNavigation() {
        val lines = listOf(
            OcrLine("Sentence one.", NormalizedRect(0.10f, 0.10f, 0.90f, 0.20f)),
            OcrLine("Sentence two.", NormalizedRect(0.10f, 0.30f, 0.90f, 0.40f))
        )
        val p = ParagraphEntity(
            id = "p1",
            pageId = "pg1",
            orderIndex = 0,
            text = "Sentence one. Sentence two.",
            bboxLeft = 0.10f,
            bboxTop = 0.10f,
            bboxRight = 0.90f,
            bboxBottom = 0.40f,
            linesJson = OcrLinesCodec.encode(lines)
        )
        val s1 = SentenceEntity("s1", "p1", 0, "Sentence one.")
        val s2 = SentenceEntity("s2", "p1", 1, "Sentence two.")
        val items = listOf(ParagraphWithSentences(p, listOf(s1, s2)))
        val hits = SentenceOverlayMapper.mapSentencesToNormalizedRects(items)

        val transform = ZoomTransform(scale = 2f, offsetX = 0f, offsetY = 0f)
        // Điểm (500, 350) trong container 1000x1000 ảnh vuông 1000x1000 nằm đúng tâm dòng 2 (y=0.35)
        val (screenX, screenY) = OverlayCoordinateCalculator.forwardTransformPoint(
            pointX = 500f,
            pointY = 350f,
            containerWidth = 1000f,
            containerHeight = 1000f,
            transform = transform
        )
        val hit = SentenceOverlayMapper.hitTestSentence(
            screenX = screenX,
            screenY = screenY,
            containerWidth = 1000f,
            containerHeight = 1000f,
            imageWidth = 1000f,
            imageHeight = 1000f,
            hits = hits,
            transform = transform
        )
        assertNotNull(hit)
        assertEquals("s2", hit!!.hit.sentence.id)

        assertEquals("s1", SentenceOverlayMapper.findAdjacentSentence(items, "s2", -1)?.first?.id)
        assertNull(SentenceOverlayMapper.findAdjacentSentence(items, "s2", 1))
        assertEquals("s2", SentenceOverlayMapper.findAdjacentSentence(items, "s1", 1)?.first?.id)
        assertEquals(0 to 2, SentenceOverlayMapper.findSentencePosition(items, "s1"))
        assertEquals(1 to 2, SentenceOverlayMapper.findSentencePosition(items, "s2"))
    }
}
