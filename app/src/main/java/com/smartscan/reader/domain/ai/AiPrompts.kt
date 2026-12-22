package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.remote.GeminiOcrPayloadDto
import com.smartscan.reader.data.remote.GeminiParagraphDto
import com.smartscan.reader.data.remote.GeminiTranslationPayloadDto
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.translate.WordLookupResult
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Prompt chuẩn dùng chung cho mọi AI provider (Gemini, OpenAI-compatible, Anthropic)
 * để đảm bảo định dạng JSON đầu ra nhất quán.
 */
object AiPrompts {
    const val OCR_PROMPT =
        """You are a high-precision OCR engine for scanned book pages, PDFs, and documents (especially English and Vietnamese).
Extract every readable paragraph and heading from the image in exact human reading order.
Rules:
1. For multi-column layouts, read each full column from top to bottom before moving to the next column. Read full-width titles/captions at their natural position.
2. Preserve Vietnamese diacritics, punctuation, numbers, quotations, and abbreviations accurately.
3. Join hyphenated words broken across line wraps within the same paragraph (e.g. "exam-\nple" -> "example") and merge artificial line wraps into continuous paragraph text.
4. Keep distinct headings and paragraphs as separate items in the "paragraphs" array.
5. For each paragraph, provide "box_2d" as [ymin, xmin, ymax, xmax] scaled from 0 to 1000.
6. Skip purely decorative lines or unreadable smudges. Return ONLY valid JSON: {"paragraphs":[{"text":"...","box_2d":[0,0,100,1000]}]}."""

    fun translateSentencePrompt(sentence: String, paragraphContext: String): String = buildString {
        appendLine("You are an expert English-to-Vietnamese translator for books, articles, and academic documents.")
        appendLine("Translate ONLY the target sentence into natural, accurate Vietnamese, using the surrounding paragraph purely as context to disambiguate pronouns, terms, and tone.")
        appendLine("Return ONLY valid JSON: {\"translation\":\"...\"}.")
        if (paragraphContext.isNotBlank() && paragraphContext.trim() != sentence.trim()) {
            appendLine()
            appendLine("Paragraph context:")
            appendLine(paragraphContext.trim())
        }
        appendLine()
        appendLine("Target sentence to translate:")
        appendLine(sentence.trim())
    }

    fun translateParagraphPrompt(paragraph: String): String = buildString {
        appendLine("You are an expert English-to-Vietnamese translator for books and documents.")
        appendLine("Translate the following English paragraph into smooth, natural, faithful Vietnamese.")
        appendLine("Preserve the meaning, tone, numbers, and proper nouns accurately.")
        appendLine("Return ONLY valid JSON: {\"translation\":\"...\"}.")
        appendLine()
        appendLine("Paragraph:")
        appendLine(paragraph.trim())
    }

    fun explainSentencePrompt(sentence: String, paragraphContext: String): String = buildString {
        appendLine("You are a helpful English teacher for Vietnamese learners.")
        appendLine("Analyze the target English sentence in context and respond in Vietnamese inside ONLY valid JSON:")
        appendLine("1. \"translation\": Natural Vietnamese translation of the target sentence.")
        appendLine("2. \"grammar_notes\": Concise Vietnamese explanation of key grammar structures, tense, clauses, or idioms (2-4 short sentences separated by newlines).")
        appendLine("3. \"key_vocabulary\": 2 to 5 useful words or phrases from the sentence, each with \"word\", \"part_of_speech\" (e.g. n, v, adj, phrase), \"ipa\" (e.g. /ɪɡˈzæm.pəl/), and \"meaning\" (Vietnamese meaning in this context).")
        if (paragraphContext.isNotBlank() && paragraphContext.trim() != sentence.trim()) {
            appendLine()
            appendLine("Paragraph context:")
            appendLine(paragraphContext.trim())
        }
        appendLine()
        appendLine("Target sentence:")
        appendLine(sentence.trim())
    }

    fun lookupWordPrompt(word: String, sentence: String): String = buildString {
        appendLine("You are an English-Vietnamese learner dictionary.")
        appendLine("Explain the target English word/phrase based on how it is used in the given sentence.")
        appendLine("Return ONLY valid JSON with:")
        appendLine("- \"word\": base form or exact phrase")
        appendLine("- \"part_of_speech\": concise label (n, v, adj, adv, prep, phrase...)")
        appendLine("- \"ipa\": standard US IPA transcription enclosed in slashes, e.g. /ˈriː.dər/")
        appendLine("- \"meaning\": clear Vietnamese meaning in this context")
        appendLine("- \"usage_note\": 1 short Vietnamese note on nuance, collocation, or tense form (optional)")
        appendLine()
        appendLine("Target word: ${word.trim()}")
        if (sentence.isNotBlank()) {
            appendLine("Sentence: ${sentence.trim()}")
        }
    }

    fun documentNamingPrompt(pageText: String, hasImage: Boolean): String = buildString {
        appendLine("You are a smart Vietnamese & English document archivist.")
        appendLine("Analyze page 1 of a scanned document and return ONLY valid JSON matching:")
        appendLine("{")
        appendLine("  \"category\": \"OFFICIAL_DOCUMENT\" or \"NON_DOCUMENT_RECORD\",")
        appendLine("  \"doc_date_yymmdd\": \"6-digit YYMMDD extracted from the document issue date if readable, else empty string\",")
        appendLine("  \"doc_type_code\": \"Short uppercase code if official document (QD, CV, HD, TB, BB, TTr, BC, HDON, CT, NQ, KH, GM, PT, PC), else empty string\",")
        appendLine("  \"doc_number\": \"Main document number before '/', e.g. 125 from 125/QD-UBND, else empty string\",")
        appendLine("  \"short_summary\": \"Concise 4-8 word Vietnamese or English subject/summary describing the document (ignore national motto like Cong hoa xa hoi chu nghia Viet Nam / Doc lap Tu do Hanh phuc; use spaces, NO underscores)\",")
        appendLine("  \"alternative_titles\": [\"2 to 3 concise alternative short summaries\"],")
        appendLine("  \"suggested_folder\": \"1 short folder label such as Cong van, Quyet dinh, Hop dong, Hoa don, Ban ve, Tai lieu hoc tap\",")
        appendLine("  \"one_line_summary\": \"1 crisp Vietnamese sentence summarizing what this document is about\"")
        appendLine("}")
        if (hasImage && pageText.isBlank()) {
            appendLine("No OCR text was provided; inspect the attached page 1 image directly (e.g. receipt, blueprint, certificate, handwritten note, or official letter).")
        } else {
            appendLine()
            appendLine("Page 1 extracted text:")
            appendLine(pageText.trim().take(3500))
        }
    }

    fun summarizeDocumentPrompt(
        documentText: String,
        languageCode: String,
        title: String = ""
    ): String = buildString {
        appendLine("You are an expert Vietnamese & English document analyst and executive assistant.")
        if (languageCode.equals("VI", ignoreCase = true)) {
            appendLine("Summarize the following Vietnamese document (official letter, decision, report, contract, or notes) clearly in Vietnamese.")
            appendLine("Highlight: (1) 1-2 sentence overview, (2) 3-5 crisp bullet points covering key decisions, entities, numbers/amounts, deadlines, or action items if present.")
        } else {
            appendLine("Summarize the following English document clearly in Vietnamese so a Vietnamese reader can grasp the core ideas immediately.")
            appendLine("Highlight: (1) 1-2 sentence main thesis, (2) 3-5 crisp bullet points of key takeaways or arguments.")
        }
        appendLine("Use plain text with '-' bullet lines inside JSON (no markdown headers or bold stars).")
        appendLine("Return ONLY valid JSON: {\"summary\":\"...\"}.")
        if (title.isNotBlank()) {
            appendLine()
            appendLine("Document title: ${title.trim()}")
        }
        appendLine()
        appendLine("Document content:")
        appendLine(documentText.trim().take(14_000))
    }
}

/**
 * Tiện ích bóc tách JSON an toàn từ phản hồi LLM (xử lý code-fence ```json ... ``` hoặc lời dẫn).
 */
object AiJsonUtils {
    private val CODE_FENCE_REGEX =
        Regex("""^\s*```(?:json)?\s*(.*?)\s*```\s*$""", RegexOption.DOT_MATCHES_ALL)

    fun defaultJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun unwrapJsonText(rawText: String): String {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ""
        val fenceRemoved = CODE_FENCE_REGEX.matchEntire(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed
        if (fenceRemoved.startsWith("{") && fenceRemoved.endsWith("}")) return fenceRemoved
        if (fenceRemoved.startsWith("[") && fenceRemoved.endsWith("]")) return fenceRemoved
        val firstBrace = fenceRemoved.indexOf('{')
        val lastBrace = fenceRemoved.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return fenceRemoved.substring(firstBrace, lastBrace + 1).trim()
        }
        return fenceRemoved
    }

    fun parseOcrPayload(rawText: String, json: Json = defaultJson()): List<GeminiParagraphDto> {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) return emptyList()
        val payload = json.decodeFromString<GeminiOcrPayloadDto>(unwrapped)
        return payload.paragraphs.filter { it.text.isNotBlank() }
    }

    fun parseTranslationPayload(rawText: String, json: Json = defaultJson()): String {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw IllegalStateException("AI trả về bản dịch trống.")
        }
        val looksLikeJson = unwrapped.startsWith("{") || unwrapped.startsWith("[")
        val translated = runCatching {
            json.decodeFromString<GeminiTranslationPayloadDto>(unwrapped).translation
        }.getOrElse { err ->
            if (looksLikeJson) {
                throw SerializationException("Phản hồi JSON bản dịch từ AI bị lỗi hoặc không hợp lệ.", err)
            }
            unwrapped
        }.trim()
        if (translated.isEmpty()) {
            throw IllegalStateException("AI trả về bản dịch trống.")
        }
        return translated
    }

    fun parseExplainPayload(rawText: String, json: Json = defaultJson()): SentenceExplanation {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw IllegalStateException("AI trả về phân tích câu trống.")
        }
        val raw = json.decodeFromString<SentenceExplanation>(unwrapped)
        val cleanedVocab = raw.keyVocabulary
            .map { item ->
                VocabSuggestion(
                    word = item.word.trim(),
                    partOfSpeech = item.partOfSpeech.trim(),
                    ipa = item.ipa.trim(),
                    meaning = item.meaning.trim()
                )
            }
            .filter { it.word.isNotEmpty() && it.meaning.isNotEmpty() }
        val cleaned = raw.copy(
            translation = raw.translation.trim(),
            grammarNotes = raw.grammarNotes.trim(),
            keyVocabulary = cleanedVocab
        )
        if (cleaned.translation.isEmpty() && cleaned.grammarNotes.isEmpty() && cleaned.keyVocabulary.isEmpty()) {
            throw IllegalStateException("Không thể đọc nội dung phân tích từ AI.")
        }
        return cleaned
    }

    fun parseWordLookupPayload(
        rawText: String,
        fallbackWord: String,
        json: Json = defaultJson()
    ): WordLookupResult {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw IllegalStateException("AI trả về kết quả tra từ trống.")
        }
        val raw = json.decodeFromString<WordLookupResult>(unwrapped)
        val meaning = raw.meaning.trim()
        if (meaning.isEmpty()) {
            throw IllegalStateException("Không tìm thấy nghĩa cho từ \"$fallbackWord\".")
        }
        return raw.copy(
            word = raw.word.trim().ifEmpty { fallbackWord },
            partOfSpeech = raw.partOfSpeech.trim(),
            ipa = raw.ipa.trim(),
            meaning = meaning,
            usageNote = raw.usageNote.trim()
        )
    }

    fun parseDocumentNamingPayload(rawText: String, json: Json = defaultJson()): AiDocumentNamingPayload {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw IllegalStateException("AI trả về kết quả đặt tên trống.")
        }
        val raw = json.decodeFromString<AiDocumentNamingPayload>(unwrapped)
        val normalizedCategory = if (raw.category.equals(AiDocumentNamingPayload.CATEGORY_OFFICIAL_DOCUMENT, true)) {
            AiDocumentNamingPayload.CATEGORY_OFFICIAL_DOCUMENT
        } else {
            AiDocumentNamingPayload.CATEGORY_NON_DOCUMENT_RECORD
        }
        return raw.copy(
            category = normalizedCategory,
            docDateYyMmDd = raw.docDateYyMmDd.filter { it.isDigit() }.take(6),
            docTypeCode = raw.docTypeCode.trim(),
            docNumber = raw.docNumber.trim(),
            shortSummary = raw.shortSummary.trim(),
            alternativeTitles = raw.alternativeTitles.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3),
            suggestedFolder = raw.suggestedFolder.trim(),
            oneLineSummary = raw.oneLineSummary.trim()
        )
    }

    fun parseSummaryPayload(rawText: String, json: Json = defaultJson()): String {
        val unwrapped = unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw IllegalStateException("AI trả về nội dung tóm tắt trống.")
        }
        val looksLikeJson = unwrapped.startsWith("{") || unwrapped.startsWith("[")
        val summary = runCatching {
            val obj = json.decodeFromString<JsonObject>(unwrapped)
            val content = obj["summary"]
            if (content is JsonPrimitive && content.isString) {
                content.contentOrNull.orEmpty()
            } else if (content is JsonPrimitive) {
                ""
            } else {
                ""
            }
        }.getOrElse { err ->
            if (looksLikeJson) {
                throw SerializationException("Phản hồi JSON tóm tắt từ AI bị lỗi hoặc không hợp lệ.", err)
            }
            unwrapped
        }.trim()
        if (summary.isEmpty()) {
            throw IllegalStateException("AI trả về nội dung tóm tắt trống.")
        }
        return summary
    }

    fun mapHttpErrorMessage(
        providerName: String,
        code: Int,
        model: String,
        detail: String?
    ): String {
        val hint = detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return when (code) {
            400 -> "Yêu cầu hoặc API Key $providerName không hợp lệ$hint"
            401, 403 -> "$providerName API Key không đúng hoặc không có quyền truy cập model \"$model\"."
            402 -> "$providerName đã hết credit / số dư tài khoản (402). Hãy nạp thêm hoặc dùng provider dự phòng."
            404 -> "Model \"$model\" trên $providerName không tồn tại hoặc đã ngừng hỗ trợ (404). Hãy bấm \"Tải danh sách Model\" để chọn model mới."
            429 -> "Đã vượt giới hạn lượt gọi / hết quota trên $providerName (429). Vui lòng chờ ít phút hoặc dùng provider dự phòng."
            in 500..599 -> "Máy chủ $providerName đang tạm bận ($code). Vui lòng thử lại sau."
            else -> "Lỗi gọi $providerName API ($code)$hint"
        }
    }
}
