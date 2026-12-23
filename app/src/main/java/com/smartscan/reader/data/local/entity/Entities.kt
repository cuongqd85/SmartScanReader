package com.smartscan.reader.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

object SourceType {
    const val SCAN = "SCAN"
    const val IMPORT = "IMPORT"
}

object OcrStatus {
    const val NONE = "NONE"
    const val PENDING = "PENDING"
    const val DONE = "DONE"
    const val ERROR = "ERROR"
}

object OcrSource {
    const val NONE = "NONE"
    const val MLKIT = "MLKIT"
    const val GEMINI = "GEMINI"
    const val TEXT_IMPORT = "TEXT_IMPORT"

    fun displayLabel(source: String): String {
        return when {
            source == TEXT_IMPORT -> "Văn bản gốc"
            source == GEMINI -> "Gemini AI Pro"
            source == MLKIT -> "ML Kit Offline"
            source.startsWith("AI_") -> {
                val raw = source.removePrefix("AI_").lowercase().replaceFirstChar { it.uppercase() }
                "$raw Vision AI"
            }
            else -> "OCR"
        }
    }
}

object CloudSyncStatus {
    const val LOCAL_ONLY = "LOCAL_ONLY"
    const val UPLOADING = "UPLOADING"
    const val SYNCED = "SYNCED"
    const val FAILED = "FAILED"
}

@Entity(
    tableName = "documents",
    indices = [
        Index(value = ["folderName"]),
        Index(value = ["updatedAt"]),
        Index(value = ["deletedAt"])
    ]
)
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val pdfPath: String,
    val coverImagePath: String,
    val pageCount: Int,
    val sourceType: String,
    val folderName: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val docCategory: String = "",
    val aiSummary: String = "",
    val cloudSyncStatus: String = CloudSyncStatus.LOCAL_ONLY,
    val cloudRemotePath: String = "",
    val deletedAt: Long? = null
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["documentId", "pageIndex"])
    ]
)
data class PageEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val pageIndex: Int,
    val imagePath: String,
    val ocrStatus: String = OcrStatus.NONE,
    val ocrSource: String = OcrSource.NONE,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val originalImagePath: String = "",
    val filterType: String = "ORIGINAL",
    val rotationDegrees: Int = 0,
    val qualityScore: Int = -1,
    val qualityIssues: String = "",
    val annotationsJson: String = "",
    val adjustmentsJson: String = ""
)

@Entity(
    tableName = "paragraphs",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["pageId", "orderIndex"])
    ]
)
data class ParagraphEntity(
    @PrimaryKey val id: String,
    val pageId: String,
    val orderIndex: Int,
    val text: String,
    val translatedText: String? = null,
    val bboxLeft: Float = 0f,
    val bboxTop: Float = 0f,
    val bboxRight: Float = 0f,
    val bboxBottom: Float = 0f,
    val linesJson: String = ""
)

@Fts4(
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    notIndexed = ["paragraphId"]
)
@Entity(tableName = "paragraphs_fts")
data class ParagraphFtsEntity(
    val paragraphId: String,
    val normalizedText: String,
    val normalizedTranslatedText: String
)

@Entity(
    tableName = "sentences",
    foreignKeys = [
        ForeignKey(
            entity = ParagraphEntity::class,
            parentColumns = ["id"],
            childColumns = ["paragraphId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["paragraphId", "orderIndex"])
    ]
)
data class SentenceEntity(
    @PrimaryKey val id: String,
    val paragraphId: String,
    val orderIndex: Int,
    val text: String,
    val translatedText: String? = null,
    val explanationJson: String? = null
)

@Entity(
    tableName = "translation_cache",
    indices = [
        Index(value = ["updatedAt"])
    ]
)
data class TranslationCacheEntity(
    @PrimaryKey val hashKey: String,
    val sourceText: String,
    val contextHash: String,
    val translatedText: String,
    val explanationJson: String? = null,
    val provider: String,
    val updatedAt: Long
)

@Entity(
    tableName = "vocab",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["documentId"]),
        Index(value = ["normalizedWord"], unique = true),
        Index(value = ["nextReviewAt"])
    ]
)
data class VocabEntity(
    @PrimaryKey val id: String,
    val word: String,
    val normalizedWord: String = normalizeWord(word),
    val meaning: String,
    val ipa: String = "",
    val contextSentence: String = "",
    val documentId: String? = null,
    val createdAt: Long,
    val reviewCount: Int = 0,
    val nextReviewAt: Long = 0L,
    val easeFactor: Float = DEFAULT_EASE_FACTOR,
    val intervalDays: Int = 0,
    val lapses: Int = 0
) {
    companion object {
        const val DEFAULT_EASE_FACTOR = 2.5f

        fun normalizeWord(raw: String): String {
            return raw.trim().lowercase(java.util.Locale.ROOT)
        }
    }
}
