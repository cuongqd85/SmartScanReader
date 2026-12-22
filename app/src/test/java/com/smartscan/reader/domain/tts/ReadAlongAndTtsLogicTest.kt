package com.smartscan.reader.domain.tts

import android.speech.tts.TextToSpeech
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAlongAndTtsLogicTest {

    private fun makeParagraph(id: String, text: String, sentenceTexts: List<String>): ParagraphWithSentences {
        val p = ParagraphEntity(
            id = id,
            pageId = "page1",
            orderIndex = 0,
            text = text,
            translatedText = null,
            bboxLeft = 0.1f,
            bboxTop = 0.1f,
            bboxRight = 0.9f,
            bboxBottom = 0.3f
        )
        val sentences = sentenceTexts.mapIndexed { idx, s ->
            SentenceEntity(
                id = "${id}_s$idx",
                paragraphId = id,
                orderIndex = idx,
                text = s,
                translatedText = null,
                explanationJson = null
            )
        }
        return ParagraphWithSentences(paragraph = p, sentences = sentences)
    }

    @Test
    fun readAlongNavigatesPreviousAndNextPlayableParagraphs() {
        val p1 = makeParagraph("p1", "First paragraph.", listOf("First paragraph."))
        val blank = makeParagraph("p_blank", "   ", emptyList())
        val p2 = makeParagraph("p2", "Second paragraph.", listOf("Second paragraph."))
        val p3 = makeParagraph("p3", "Third paragraph.", listOf("Third paragraph."))
        val list = listOf(p1, blank, p2, p3)

        assertEquals("p2", ReadAlongController.nextPlayableParagraph(list, "p1")?.paragraph?.id)
        assertNull(ReadAlongController.nextPlayableParagraph(list, "p3"))
        assertEquals("p1", ReadAlongController.previousPlayableParagraph(list, "p2")?.paragraph?.id)
        assertNull(ReadAlongController.previousPlayableParagraph(list, "p1"))
        assertEquals("p1", ReadAlongController.nextPlayableParagraph(list, null)?.paragraph?.id)
    }

    @Test
    fun shouldAutoAdvanceOnlyOnNaturalCompletionWhenEnabled() {
        assertTrue(
            ReadAlongController.shouldAutoAdvance(
                autoNextEnabled = true,
                isReadAlongActive = true,
                manuallyStopped = false,
                completedParagraphId = "p1",
                activeReadAlongParagraphId = "p1"
            )
        )
        assertFalse(
            ReadAlongController.shouldAutoAdvance(
                autoNextEnabled = false,
                isReadAlongActive = true,
                manuallyStopped = false,
                completedParagraphId = "p1",
                activeReadAlongParagraphId = "p1"
            )
        )
        assertFalse(
            ReadAlongController.shouldAutoAdvance(
                autoNextEnabled = true,
                isReadAlongActive = true,
                manuallyStopped = true,
                completedParagraphId = "p1",
                activeReadAlongParagraphId = "p1"
            )
        )
        assertFalse(
            ReadAlongController.shouldAutoAdvance(
                autoNextEnabled = true,
                isReadAlongActive = false,
                manuallyStopped = false,
                completedParagraphId = "p1",
                activeReadAlongParagraphId = "p1"
            )
        )
        assertFalse(
            ReadAlongController.shouldAutoAdvance(
                autoNextEnabled = true,
                isReadAlongActive = true,
                manuallyStopped = false,
                completedParagraphId = "p1",
                activeReadAlongParagraphId = "p2"
            )
        )
    }

    @Test
    fun resolvesCaptionSentenceAndTogglesSpeed() {
        val item = makeParagraph(
            id = "p1",
            text = "First sentence. Second sentence.",
            sentenceTexts = listOf("First sentence.", "Second sentence.")
        )
        assertEquals(
            "Second sentence.",
            ReadAlongController.resolveCaptionText(item, activeSentenceId = "p1_s1", fallbackSentenceId = "p1_s0")
        )
        assertEquals(
            "First sentence.",
            ReadAlongController.resolveCaptionText(item, activeSentenceId = null, fallbackSentenceId = "p1_s0")
        )
        assertEquals(0.75f, ReadAlongController.toggleReadAlongSpeed(1.0f), 0.001f)
        assertEquals(1.0f, ReadAlongController.toggleReadAlongSpeed(0.75f), 0.001f)
        assertEquals("0.6x", ReadAlongController.formatSpeedLabel(0.6f))
        assertEquals("0.75x", ReadAlongController.formatSpeedLabel(0.75f))
        assertEquals("1.0x", ReadAlongController.formatSpeedLabel(1.0f))
        assertEquals("1.25x", ReadAlongController.formatSpeedLabel(1.25f))
        assertEquals("1.5x", ReadAlongController.formatSpeedLabel(1.5f))
    }

    @Test
    fun ttsEngineSelectionPrefersUserThenGoogleThenDefault() {
        val engines = listOf(
            TtsEngineInfo("com.xiaomi.mibrain.speech", "XiaoAI TTS", isSystemDefault = true),
            TtsEngineInfo(EnglishTtsManager.GOOGLE_TTS_PACKAGE, "Google Speech Services", isSystemDefault = false),
            TtsEngineInfo("com.example.other", "Other TTS", isSystemDefault = false)
        )

        val autoOrder = EnglishTtsManager.selectBestEngineOrder(
            available = engines,
            preferredPackage = "",
            defaultPackage = "com.xiaomi.mibrain.speech"
        )
        assertEquals(
            listOf(EnglishTtsManager.GOOGLE_TTS_PACKAGE, "com.xiaomi.mibrain.speech", "com.example.other"),
            autoOrder
        )

        val pinnedOrder = EnglishTtsManager.selectBestEngineOrder(
            available = engines,
            preferredPackage = "com.example.other",
            defaultPackage = "com.xiaomi.mibrain.speech"
        )
        assertEquals("com.example.other", pinnedOrder.first())
    }

    @Test
    fun ttsEnglishAvailabilityDistinguishesReadyMissingDataAndUnsupported() {
        val ready = EnglishTtsManager.classifyEnglishAvailability(
            usCode = TextToSpeech.LANG_NOT_SUPPORTED,
            ukCode = TextToSpeech.LANG_COUNTRY_AVAILABLE,
            enCode = TextToSpeech.LANG_AVAILABLE,
            preferredAccent = TtsAccent.US
        )
        assertEquals(TtsEnglishStatus.AVAILABLE, ready.status)
        assertEquals("en-GB", ready.selectedLocaleTag)

        val missing = EnglishTtsManager.classifyEnglishAvailability(
            usCode = TextToSpeech.LANG_MISSING_DATA,
            ukCode = TextToSpeech.LANG_NOT_SUPPORTED,
            enCode = TextToSpeech.LANG_NOT_SUPPORTED,
            preferredAccent = TtsAccent.US
        )
        assertEquals(TtsEnglishStatus.MISSING_DATA, missing.status)
        assertNull(missing.selectedLocaleTag)

        val unsupported = EnglishTtsManager.classifyEnglishAvailability(
            usCode = TextToSpeech.LANG_NOT_SUPPORTED,
            ukCode = TextToSpeech.LANG_NOT_SUPPORTED,
            enCode = TextToSpeech.LANG_NOT_SUPPORTED,
            preferredAccent = TtsAccent.US
        )
        assertEquals(TtsEnglishStatus.NOT_SUPPORTED, unsupported.status)
    }
}
