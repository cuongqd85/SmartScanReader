package com.smartscan.reader.testutil

import android.speech.tts.TextToSpeech
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.smartscan.reader.data.local.PassThroughSecretCipher
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.OcrSearchTrigger
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.remote.GeminiTranslationApi
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfWriterBackend
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer
import com.smartscan.reader.domain.translate.OfflineTranslator
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.DeviceTtsEngine
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.tts.TtsAudioFocusController
import com.smartscan.reader.domain.tts.TtsEngineInfo
import com.smartscan.reader.domain.tts.TtsUtteranceCallbacks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

fun createTestSettingsDataStore(tempFile: File): SettingsDataStore {
    val store = PreferenceDataStoreFactory.create(
        produceFile = { tempFile }
    )
    return SettingsDataStore(dataStore = store, secretCipher = PassThroughSecretCipher)
}

fun createFakePdfBuilder(): PdfBuilder = PdfBuilder(
    backend = object : PdfWriterBackend {
        override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
            outputTempFile.writeText("%PDF-1.4\nPAGES=${imageFiles.size}\n", StandardCharsets.US_ASCII)
            return imageFiles.size
        }
    }
)

class TestDocumentDao : DocumentDao {
    val docs = MutableStateFlow<List<DocumentEntity>>(emptyList())
    val pages = MutableStateFlow<List<PageEntity>>(emptyList())

    override fun observeAllDocuments(): Flow<List<DocumentEntity>> =
        docs.map { list -> list.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt } }

    override suspend fun getAllDocuments(): List<DocumentEntity> =
        docs.value.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt }

    override fun observeTrashedDocuments(): Flow<List<DocumentEntity>> =
        docs.map { list -> list.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt } }

    override suspend fun getTrashedDocuments(): List<DocumentEntity> =
        docs.value.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }

    override fun observeTrashedCount(): Flow<Int> =
        docs.map { list -> list.count { it.deletedAt != null } }

    override suspend fun getExpiredTrashedDocuments(cutoffMillis: Long): List<DocumentEntity> =
        docs.value.filter { it.deletedAt != null && it.deletedAt <= cutoffMillis }

    override fun observeDocument(documentId: String): Flow<DocumentEntity?> =
        docs.map { list -> list.firstOrNull { it.id == documentId } }

    override suspend fun getDocumentById(documentId: String): DocumentEntity? =
        docs.value.firstOrNull { it.id == documentId }

    override suspend fun count(): Int = docs.value.count { it.deletedAt == null }

    override fun observeFolders(): Flow<List<String>> = docs.map { list ->
        list.filter { it.deletedAt == null }
            .map { it.folderName }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    override suspend fun markDocumentDeleted(documentId: String, deletedAt: Long) {
        docs.value = docs.value.map {
            if (it.id == documentId) it.copy(deletedAt = deletedAt) else it
        }
    }

    override suspend fun restoreDocument(documentId: String, updatedAt: Long) {
        docs.value = docs.value.map {
            if (it.id == documentId) it.copy(deletedAt = null, updatedAt = updatedAt) else it
        }
    }

    override suspend fun upsertDocument(document: DocumentEntity) {
        docs.value = docs.value.filterNot { it.id == document.id } + document
    }

    override suspend fun updateDocumentTitle(documentId: String, title: String, updatedAt: Long) {
        docs.value = docs.value.map {
            if (it.id == documentId) it.copy(title = title, updatedAt = updatedAt) else it
        }
    }

    override suspend fun updateDocumentFolder(documentId: String, folderName: String, updatedAt: Long) {
        docs.value = docs.value.map {
            if (it.id == documentId) it.copy(folderName = folderName, updatedAt = updatedAt) else it
        }
    }

    override suspend fun updateDocumentAiMetadata(
        documentId: String,
        docCategory: String,
        aiSummary: String,
        updatedAt: Long
    ) {
        docs.value = docs.value.map {
            if (it.id == documentId) it.copy(docCategory = docCategory, aiSummary = aiSummary, updatedAt = updatedAt) else it
        }
    }

    override suspend fun updateDocumentCloudSync(
        documentId: String,
        cloudSyncStatus: String,
        cloudRemotePath: String,
        updatedAt: Long
    ) {
        docs.value = docs.value.map {
            if (it.id == documentId) {
                it.copy(cloudSyncStatus = cloudSyncStatus, cloudRemotePath = cloudRemotePath, updatedAt = updatedAt)
            } else it
        }
    }

    override suspend fun updateDocumentMeta(
        documentId: String,
        pdfPath: String,
        coverImagePath: String,
        pageCount: Int,
        updatedAt: Long
    ) {
        docs.value = docs.value.map {
            if (it.id == documentId) {
                it.copy(pdfPath = pdfPath, coverImagePath = coverImagePath, pageCount = pageCount, updatedAt = updatedAt)
            } else it
        }
    }

    override suspend fun deleteDocumentById(documentId: String) {
        docs.value = docs.value.filterNot { it.id == documentId }
        pages.value = pages.value.filterNot { it.documentId == documentId }
    }

    override fun observePages(documentId: String): Flow<List<PageEntity>> =
        pages.map { list -> list.filter { it.documentId == documentId }.sortedBy { it.pageIndex } }

    override suspend fun getPagesByDocument(documentId: String): List<PageEntity> =
        pages.value.filter { it.documentId == documentId }.sortedBy { it.pageIndex }

    override suspend fun getPageById(pageId: String): PageEntity? =
        pages.value.firstOrNull { it.id == pageId }

    override suspend fun upsertPage(page: PageEntity) {
        pages.value = pages.value.filterNot { it.id == page.id } + page
    }

    override suspend fun upsertPages(pages: List<PageEntity>) {
        val ids = pages.map { it.id }.toSet()
        this.pages.value = this.pages.value.filterNot { it.id in ids } + pages
    }

    override suspend fun deletePageById(pageId: String) {
        pages.value = pages.value.filterNot { it.id == pageId }
    }

    override suspend fun updatePageIndex(pageId: String, pageIndex: Int) {
        pages.value = pages.value.map { if (it.id == pageId) it.copy(pageIndex = pageIndex) else it }
    }

    override suspend fun decrementPageIndicesAfter(documentId: String, deletedIndex: Int) {
        pages.value = pages.value.map {
            if (it.documentId == documentId && it.pageIndex > deletedIndex) it.copy(pageIndex = it.pageIndex - 1) else it
        }
    }

    override suspend fun shiftPageIndicesFrom(documentId: String, fromIndex: Int, shiftBy: Int) {
        pages.value = pages.value.map {
            if (it.documentId == documentId && it.pageIndex >= fromIndex) it.copy(pageIndex = it.pageIndex + shiftBy) else it
        }
    }

    override suspend fun updatePageImageAndFilter(
        pageId: String,
        imagePath: String,
        originalImagePath: String,
        filterType: String,
        rotationDegrees: Int,
        width: Int,
        height: Int
    ) {
        pages.value = pages.value.map {
            if (it.id == pageId) {
                it.copy(
                    imagePath = imagePath,
                    originalImagePath = originalImagePath,
                    filterType = filterType,
                    rotationDegrees = rotationDegrees,
                    imageWidth = width,
                    imageHeight = height
                )
            } else it
        }
    }

    override suspend fun updatePageRenderState(
        pageId: String,
        imagePath: String,
        originalImagePath: String,
        filterType: String,
        rotationDegrees: Int,
        width: Int,
        height: Int,
        annotationsJson: String,
        adjustmentsJson: String
    ) {
        pages.value = pages.value.map {
            if (it.id == pageId) {
                it.copy(
                    imagePath = imagePath,
                    originalImagePath = originalImagePath,
                    filterType = filterType,
                    rotationDegrees = rotationDegrees,
                    imageWidth = width,
                    imageHeight = height,
                    annotationsJson = annotationsJson,
                    adjustmentsJson = adjustmentsJson
                )
            } else it
        }
    }

    override suspend fun updatePageQuality(pageId: String, qualityScore: Int, qualityIssues: String) {
        pages.value = pages.value.map {
            if (it.id == pageId) it.copy(qualityScore = qualityScore, qualityIssues = qualityIssues) else it
        }
    }

    override suspend fun replacePageImageAndQuality(
        pageId: String,
        imagePath: String,
        originalImagePath: String,
        filterType: String,
        rotationDegrees: Int,
        width: Int,
        height: Int,
        qualityScore: Int,
        qualityIssues: String,
        ocrStatus: String,
        ocrSource: String,
        annotationsJson: String,
        adjustmentsJson: String
    ) {
        pages.value = pages.value.map {
            if (it.id == pageId) {
                it.copy(
                    imagePath = imagePath,
                    originalImagePath = originalImagePath,
                    filterType = filterType,
                    rotationDegrees = rotationDegrees,
                    imageWidth = width,
                    imageHeight = height,
                    qualityScore = qualityScore,
                    qualityIssues = qualityIssues,
                    ocrStatus = ocrStatus,
                    ocrSource = ocrSource,
                    annotationsJson = annotationsJson,
                    adjustmentsJson = adjustmentsJson
                )
            } else it
        }
    }
}

class TestOcrDao(private val docDao: TestDocumentDao) : OcrDao {
    val paragraphs = MutableStateFlow<List<ParagraphEntity>>(emptyList())
    val sentences = MutableStateFlow<List<SentenceEntity>>(emptyList())

    override fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>> =
        paragraphs.map { list -> list.filter { it.pageId == pageId }.sortedBy { it.orderIndex } }

    override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> =
        paragraphs.value.filter { it.pageId == pageId }.sortedBy { it.orderIndex }

    override suspend fun getParagraphsForDocument(documentId: String): List<ParagraphEntity> {
        val pageOrder = docDao.getPagesByDocument(documentId).associate { it.id to it.pageIndex }
        return paragraphs.value.filter { it.pageId in pageOrder }
            .sortedWith(compareBy({ pageOrder[it.pageId] ?: 0 }, { it.orderIndex }))
    }

    override suspend fun getParagraphById(paragraphId: String): ParagraphEntity? =
        paragraphs.value.firstOrNull { it.id == paragraphId }

    override suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>) {
        val ids = paragraphs.map { it.id }.toSet()
        this.paragraphs.value = this.paragraphs.value.filterNot { it.id in ids } + paragraphs
    }

    override suspend fun insertParagraphFts(entries: List<ParagraphFtsEntity>) = Unit
    override suspend fun deleteParagraphFts(paragraphId: String) = Unit
    override suspend fun deleteParagraphFtsByIds(paragraphIds: List<String>) = Unit

    override suspend fun deleteParagraphsForPage(pageId: String) {
        val removedIds = paragraphs.value.filter { it.pageId == pageId }.map { it.id }.toSet()
        paragraphs.value = paragraphs.value.filterNot { it.pageId == pageId }
        sentences.value = sentences.value.filterNot { it.paragraphId in removedIds }
    }

    override suspend fun updateParagraphText(paragraphId: String, text: String) {
        paragraphs.value = paragraphs.value.map { if (it.id == paragraphId) it.copy(text = text) else it }
    }

    override suspend fun updateParagraphTextAndClearTranslation(paragraphId: String, text: String) {
        paragraphs.value = paragraphs.value.map {
            if (it.id == paragraphId) it.copy(text = text, translatedText = null, linesJson = "") else it
        }
    }

    override suspend fun updateParagraphTranslation(paragraphId: String, translatedText: String?) {
        paragraphs.value = paragraphs.value.map {
            if (it.id == paragraphId) it.copy(translatedText = translatedText) else it
        }
    }

    override fun observeSentences(paragraphId: String): Flow<List<SentenceEntity>> =
        sentences.map { list -> list.filter { it.paragraphId == paragraphId }.sortedBy { it.orderIndex } }

    override fun observeSentencesForPage(pageId: String): Flow<List<SentenceEntity>> =
        combine(paragraphs, sentences) { pList, sList ->
            val pIds = pList.filter { it.pageId == pageId }.map { it.id }.toSet()
            sList.filter { it.paragraphId in pIds }.sortedBy { it.orderIndex }
        }

    override suspend fun getSentencesForPage(pageId: String): List<SentenceEntity> {
        val pIds = paragraphs.value.filter { it.pageId == pageId }.map { it.id }.toSet()
        return sentences.value.filter { it.paragraphId in pIds }.sortedBy { it.orderIndex }
    }

    override suspend fun getSentencesForDocument(documentId: String): List<SentenceEntity> {
        val pIds = getParagraphsForDocument(documentId).map { it.id }.toSet()
        return sentences.value.filter { it.paragraphId in pIds }.sortedBy { it.orderIndex }
    }

    override suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity> =
        sentences.value.filter { it.paragraphId == paragraphId }.sortedBy { it.orderIndex }

    override suspend fun upsertSentences(sentences: List<SentenceEntity>) {
        val ids = sentences.map { it.id }.toSet()
        this.sentences.value = this.sentences.value.filterNot { it.id in ids } + sentences
    }

    override suspend fun deleteSentencesForParagraph(paragraphId: String) {
        sentences.value = sentences.value.filterNot { it.paragraphId == paragraphId }
    }

    override suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?) {
        sentences.value = sentences.value.map {
            if (it.id == sentenceId) it.copy(translatedText = translatedText) else it
        }
    }

    override suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?) {
        sentences.value = sentences.value.map {
            if (it.id == sentenceId) it.copy(explanationJson = explanationJson) else it
        }
    }

    override suspend fun updatePageOcrStatus(pageId: String, status: String, source: String) {
        docDao.pages.value = docDao.pages.value.map {
            if (it.id == pageId) it.copy(ocrStatus = status, ocrSource = source) else it
        }
    }

    override fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>> =
        combine(docDao.pages, paragraphs) { pageList, pList ->
            val pageMap = pageList.associateBy { it.id }
            pList.mapNotNull { p ->
                val pg = pageMap[p.pageId] ?: return@mapNotNull null
                if (pg.pageIndex > 1) return@mapNotNull null
                DocumentOcrTextRow(pg.documentId, pg.pageIndex, p.orderIndex, p.text)
            }
        }

    override fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>> =
        docDao.pages.map { pageList ->
            pageList.groupBy { it.documentId }.map { (docId, list) ->
                DocumentPageStatsRow(
                    documentId = docId,
                    donePageCount = list.count { it.ocrStatus == "DONE" },
                    textImportPageCount = list.count { it.ocrSource == "TEXT_IMPORT" }
                )
            }
        }

    override fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> =
        combine(docDao.pages, paragraphs) { pageList, pList ->
            OcrSearchTrigger(
                donePages = pageList.count { it.ocrStatus == "DONE" },
                paragraphCount = pList.size,
                translatedCount = pList.count { it.translatedText != null }
            )
        }

    override suspend fun searchParagraphsFts(
        ftsQuery: String,
        selectedFolder: String?,
        uncategorizedSentinel: String,
        limit: Int
    ): List<ParagraphSearchRow> {
        val tokens = ftsQuery.replace("*", "").split(" ").filter { it.isNotBlank() }
        val pageMap = docDao.pages.value.associateBy { it.id }
        val docMap = docDao.docs.value.associateBy { it.id }
        return paragraphs.value.mapNotNull { p ->
            val pg = pageMap[p.pageId] ?: return@mapNotNull null
            val doc = docMap[pg.documentId] ?: return@mapNotNull null
            if (doc.deletedAt != null) return@mapNotNull null
            val folderMatches = when {
                selectedFolder == null -> true
                selectedFolder == uncategorizedSentinel -> doc.folderName.isEmpty()
                else -> doc.folderName.equals(selectedFolder, ignoreCase = true)
            }
            if (!folderMatches) return@mapNotNull null
            val folded = VietnameseSearchNormalizer.foldForSearch("${p.text} ${p.translatedText.orEmpty()}")
            if (tokens.all { folded.contains(it) }) {
                ParagraphSearchRow(p.id, doc.id, doc.title, doc.folderName, pg.pageIndex, p.text, p.translatedText)
            } else null
        }.take(limit)
    }

    override suspend fun searchParagraphs(
        escapedQuery: String,
        selectedFolder: String?,
        uncategorizedSentinel: String,
        limit: Int
    ): List<ParagraphSearchRow> = searchParagraphsFts(
        ftsQuery = VietnameseSearchNormalizer.foldForSearch(escapedQuery),
        selectedFolder = selectedFolder,
        uncategorizedSentinel = uncategorizedSentinel,
        limit = limit
    )
}

class TestVocabDao : VocabDao {
    val state = MutableStateFlow<Map<String, VocabEntity>>(emptyMap())

    override fun observeAll(): Flow<List<VocabEntity>> =
        state.map { map -> map.values.sortedByDescending { it.createdAt } }

    override fun observeDueForReview(nowMillis: Long): Flow<List<VocabEntity>> =
        state.map { map -> map.values.filter { it.nextReviewAt <= nowMillis }.sortedBy { it.nextReviewAt } }

    override fun observeByDocument(documentId: String): Flow<List<VocabEntity>> =
        state.map { map -> map.values.filter { it.documentId == documentId }.sortedByDescending { it.createdAt } }

    override suspend fun getById(id: String): VocabEntity? = state.value[id]

    override suspend fun findByNormalizedWord(normalizedWord: String): VocabEntity? =
        state.value.values.firstOrNull { it.normalizedWord == normalizedWord }

    override suspend fun getAllNormalizedWords(): List<String> =
        state.value.values.map { it.normalizedWord }

    override suspend fun getAll(): List<VocabEntity> =
        state.value.values.sortedByDescending { it.createdAt }

    override suspend fun upsert(entry: VocabEntity) {
        state.value = state.value + (entry.id to entry)
    }

    override suspend fun upsertAll(entries: List<VocabEntity>) {
        val next = state.value.toMutableMap()
        entries.forEach { next[it.id] = it }
        state.value = next
    }

    override suspend fun deleteById(id: String) {
        state.value = state.value - id
    }

    override suspend fun updateReviewProgress(
        id: String,
        reviewCount: Int,
        nextReviewAt: Long,
        easeFactor: Float,
        intervalDays: Int,
        lapses: Int
    ) {
        val existing = state.value[id] ?: return
        state.value = state.value + (
            id to existing.copy(
                reviewCount = reviewCount,
                nextReviewAt = nextReviewAt,
                easeFactor = easeFactor,
                intervalDays = intervalDays,
                lapses = lapses
            )
        )
    }

    override suspend fun count(): Int = state.value.size
}

class TestTranslationDao : TranslationDao {
    val store = linkedMapOf<String, TranslationCacheEntity>()

    override suspend fun getAll(): List<TranslationCacheEntity> = store.values.toList()
    override suspend fun getByHash(hashKey: String): TranslationCacheEntity? = store[hashKey]
    override suspend fun upsert(entry: TranslationCacheEntity) {
        store[entry.hashKey] = entry
    }
    override suspend fun updateTranslationOnly(
        hashKey: String,
        translatedText: String,
        provider: String,
        updatedAt: Long
    ): Int {
        val existing = store[hashKey] ?: return 0
        store[hashKey] = existing.copy(translatedText = translatedText, provider = provider, updatedAt = updatedAt)
        return 1
    }
    override suspend fun updateExplanation(
        hashKey: String,
        explanationJson: String,
        translatedText: String,
        provider: String,
        updatedAt: Long
    ): Int {
        val existing = store[hashKey] ?: return 0
        store[hashKey] = existing.copy(
            explanationJson = explanationJson,
            translatedText = translatedText.ifEmpty { existing.translatedText },
            provider = provider,
            updatedAt = updatedAt
        )
        return 1
    }
    override suspend fun pruneOldEntries(maxEntries: Int) {
        val keep = store.values.sortedByDescending { it.updatedAt }.take(maxEntries).map { it.hashKey }.toSet()
        store.keys.retainAll(keep)
    }
    override suspend fun deleteAll() {
        store.clear()
    }
    override suspend fun count(): Int = store.size
}

class TestOfflineTranslator(
    var downloaded: Boolean = false,
    var translateResult: Result<String> = Result.success("Xin chào")
) : OfflineTranslator {
    override suspend fun isModelDownloaded(): Boolean = downloaded
    override suspend fun downloadModel(requireWifi: Boolean): Result<Unit> {
        downloaded = true
        return Result.success(Unit)
    }
    override suspend fun deleteModel(): Result<Unit> {
        downloaded = false
        return Result.success(Unit)
    }
    override suspend fun translateEnToVi(text: String, autoDownloadIfNeeded: Boolean): Result<String> = translateResult
    override fun close() = Unit
}

class TestGeminiTranslationApi : GeminiTranslationApi {
    override suspend fun translateSentence(apiKey: String, model: String, sentence: String, paragraphContext: String): Result<String> =
        Result.success("Bản dịch câu AI")
    override suspend fun translateParagraph(apiKey: String, model: String, paragraph: String): Result<String> =
        Result.success("Bản dịch khổ AI")
    override suspend fun explainSentenceForLearner(apiKey: String, model: String, sentence: String, paragraphContext: String): Result<SentenceExplanation> =
        Result.success(SentenceExplanation("Bản dịch", "Ngữ pháp", emptyList()))
    override suspend fun lookupWordInContext(apiKey: String, model: String, word: String, sentence: String): Result<WordLookupResult> =
        Result.success(WordLookupResult(word, "noun", "/ipa/", "nghĩa", "note"))
}

fun createTestTtsManager(): EnglishTtsManager {
    val engine = object : DeviceTtsEngine {
        override val defaultEngine: String? = EnglishTtsManager.GOOGLE_TTS_PACKAGE
        override val engines: List<TtsEngineInfo> = listOf(
            TtsEngineInfo(EnglishTtsManager.GOOGLE_TTS_PACKAGE, "Google TTS", isSystemDefault = true)
        )
        override fun isLanguageAvailable(locale: Locale): Int = TextToSpeech.LANG_COUNTRY_AVAILABLE
        override fun setLanguage(locale: Locale): Int = TextToSpeech.LANG_COUNTRY_AVAILABLE
        override fun setSpeechRate(rate: Float): Int = TextToSpeech.SUCCESS
        override fun setOnUtteranceListener(listener: TtsUtteranceCallbacks) = Unit
        override fun speak(text: String, queueMode: Int, utteranceId: String): Int = TextToSpeech.SUCCESS
        override fun stop(): Int = TextToSpeech.SUCCESS
        override fun shutdown() = Unit
    }
    return EnglishTtsManager.TestFactory.forTesting(
        managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        audioFocusController = object : TtsAudioFocusController {
            override fun requestFocus(onFocusLost: () -> Unit): Boolean = true
            override fun abandonFocus() = Unit
        },
        engineFactory = { _, onInit ->
            onInit(TextToSpeech.SUCCESS, engine)
            engine
        }
    )
}
