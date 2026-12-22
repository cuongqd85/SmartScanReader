package com.smartscan.reader.domain.tts

import com.smartscan.reader.data.repository.ParagraphWithSentences

enum class OverlayInteractionMode(val label: String) {
    DETAILS("Chi tiết"),
    READ_ALONG("Nghe trực tiếp")
}

/**
 * Logic thuần Kotlin điều hướng trước/sau, xác định câu hiển thị và auto-next cho chế độ
 * "Nghe trực tiếp trên trang (Read-Along)".
 */
object ReadAlongController {

    fun resolveParagraphIndex(
        paragraphs: List<ParagraphWithSentences>,
        paragraphId: String?
    ): Int {
        if (paragraphs.isEmpty() || paragraphId == null) return -1
        return paragraphs.indexOfFirst { it.paragraph.id == paragraphId }
    }

    fun nextParagraphIndex(currentIndex: Int, totalParagraphs: Int): Int? {
        if (totalParagraphs <= 0) return null
        val next = currentIndex + 1
        return if (next in 0 until totalParagraphs) next else null
    }

    fun previousParagraphIndex(currentIndex: Int, totalParagraphs: Int): Int? {
        if (totalParagraphs <= 0) return null
        val prev = currentIndex - 1
        return if (prev in 0 until totalParagraphs) prev else null
    }

    fun nextPlayableParagraph(
        paragraphs: List<ParagraphWithSentences>,
        currentParagraphId: String?
    ): ParagraphWithSentences? {
        val currentIndex = resolveParagraphIndex(paragraphs, currentParagraphId)
        if (currentIndex < 0) return paragraphs.firstOrNull { it.paragraph.text.isNotBlank() }
        for (i in (currentIndex + 1) until paragraphs.size) {
            if (paragraphs[i].paragraph.text.isNotBlank()) return paragraphs[i]
        }
        return null
    }

    fun previousPlayableParagraph(
        paragraphs: List<ParagraphWithSentences>,
        currentParagraphId: String?
    ): ParagraphWithSentences? {
        val currentIndex = resolveParagraphIndex(paragraphs, currentParagraphId)
        if (currentIndex < 0) return paragraphs.lastOrNull { it.paragraph.text.isNotBlank() }
        for (i in (currentIndex - 1) downTo 0) {
            if (paragraphs[i].paragraph.text.isNotBlank()) return paragraphs[i]
        }
        return null
    }

    fun shouldAutoAdvance(
        autoNextEnabled: Boolean,
        isReadAlongActive: Boolean,
        manuallyStopped: Boolean,
        completedParagraphId: String?,
        activeReadAlongParagraphId: String?
    ): Boolean {
        if (!autoNextEnabled || !isReadAlongActive || manuallyStopped) return false
        if (completedParagraphId.isNullOrBlank() || activeReadAlongParagraphId.isNullOrBlank()) return false
        return completedParagraphId == activeReadAlongParagraphId
    }

    fun resolveCaptionText(
        paragraph: ParagraphWithSentences,
        activeSentenceId: String?,
        fallbackSentenceId: String?
    ): String {
        val activeMatch = activeSentenceId?.let { target ->
            paragraph.sentences.firstOrNull { it.id == target }?.text?.takeIf { it.isNotBlank() }
        }
        if (activeMatch != null) return activeMatch

        val fallbackMatch = fallbackSentenceId?.let { target ->
            paragraph.sentences.firstOrNull { it.id == target }?.text?.takeIf { it.isNotBlank() }
        }
        if (fallbackMatch != null) return fallbackMatch

        return paragraph.sentences.firstOrNull { it.text.isNotBlank() }?.text
            ?: paragraph.paragraph.text
    }

    fun toggleReadAlongSpeed(currentSpeed: Float): Float {
        return if (kotlin.math.abs(currentSpeed - 0.75f) < 0.05f) 1.0f else 0.75f
    }

    fun formatSpeedLabel(speed: Float): String {
        val rounded = kotlin.math.round(speed * 100f) / 100f
        return when {
            kotlin.math.abs(rounded - 0.6f) < 0.01f -> "0.6x"
            kotlin.math.abs(rounded - 0.75f) < 0.01f -> "0.75x"
            kotlin.math.abs(rounded - 1.0f) < 0.01f -> "1.0x"
            kotlin.math.abs(rounded - 1.25f) < 0.01f -> "1.25x"
            kotlin.math.abs(rounded - 1.5f) < 0.01f -> "1.5x"
            rounded == rounded.toInt().toFloat() -> "${rounded.toInt()}.0x"
            else -> "${String.format(java.util.Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')}x"
        }
    }
}
