package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.ocr.OcrImageCompressor
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.scanner.TitleNamingOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class DocumentNamingRecommendation(
    val title: String,
    val alternativeTitles: List<String> = emptyList(),
    val category: String = AiDocumentNamingPayload.CATEGORY_NON_DOCUMENT_RECORD,
    val suggestedFolder: String = "",
    val oneLineSummary: String = "",
    val providerLabel: String = "",
    val usedFallback: Boolean = false
)

/**
 * Tầng 2 Đặt tên & Tóm tắt hồ sơ bằng AI qua AiServiceGateway.
 * Trả về tên chuẩn `YYMMDD_LOAI_SO_Trich yeu` hoặc `YYMMDD_Tom tat`,
 * danh sách tên gợi ý, phân loại và tóm tắt 1 dòng lưu vào Room.
 */
class AiDocumentNamingService(
    private val aiGateway: AiServiceGateway,
    private val settingsProvider: suspend () -> AppSettings,
    private val imageCompressor: (File) -> ByteArray = { file ->
        OcrImageCompressor.compressForVisionAi(file).jpegBytes
    }
) {
    suspend fun suggestNaming(
        pageText: String,
        firstPageImage: File?,
        timestampMillis: Long = System.currentTimeMillis(),
        fallbackDateYyMmDd: String? = null
    ): Result<DocumentNamingRecommendation> = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        if (!settings.namingUseAiWhenAvailable ||
            (!settings.hasAnyTextAiProvider && !settings.hasAnyVisionAiProvider)
        ) {
            return@withContext Result.failure(
                IllegalStateException("Chưa bật hoặc chưa cấu hình AI Provider để đặt tên.")
            )
        }

        val cleanText = pageText.trim()
        val needsImage = cleanText.length < 40 && firstPageImage != null && firstPageImage.exists()
        val jpegBytes = if (needsImage) {
            runCatching { imageCompressor(firstPageImage) }.getOrNull()
        } else {
            null
        }

        if (cleanText.isEmpty() && (jpegBytes == null || jpegBytes.isEmpty())) {
            return@withContext Result.failure(
                IllegalArgumentException("Không có nội dung chữ hoặc ảnh trang 1 để AI đặt tên.")
            )
        }

        val options = TitleNamingOptions(
            stripAccents = settings.namingStripAccents,
            preferDocumentDate = settings.namingPreferDocumentDate
        )

        aiGateway.generateDocumentNaming(
            pageText = cleanText,
            jpegBytes = jpegBytes
        ).mapCatching { gatewayRes ->
            buildRecommendation(
                payload = gatewayRes.value,
                timestampMillis = timestampMillis,
                options = options,
                fallbackDateYyMmDd = fallbackDateYyMmDd,
                providerLabel = gatewayRes.sourceSummaryLabel,
                usedFallback = gatewayRes.usedFallback
            )
        }
    }

    companion object {
        fun buildRecommendation(
            payload: AiDocumentNamingPayload,
            timestampMillis: Long,
            options: TitleNamingOptions = TitleNamingOptions(),
            fallbackDateYyMmDd: String? = null,
            providerLabel: String = "",
            usedFallback: Boolean = false
        ): DocumentNamingRecommendation {
            val scanDate = SmartTitleGenerator.formatYyMmDd(timestampMillis)
            val resolvedDate = when {
                options.preferDocumentDate && SmartTitleGenerator.isValidYyMmDd(payload.docDateYyMmDd) ->
                    payload.docDateYyMmDd
                options.preferDocumentDate && !fallbackDateYyMmDd.isNullOrBlank() &&
                    SmartTitleGenerator.isValidYyMmDd(fallbackDateYyMmDd) -> fallbackDateYyMmDd
                else -> scanDate
            }

            val cleanType = SmartTitleGenerator.normalizeDocTypeCode(payload.docTypeCode)
            val cleanNumber = SmartTitleGenerator.sanitizeDocNumber(payload.docNumber)
            val isOfficial = payload.category.equals(
                AiDocumentNamingPayload.CATEGORY_OFFICIAL_DOCUMENT,
                ignoreCase = true
            ) && cleanType.isNotEmpty() && cleanNumber.isNotEmpty()

            val primaryTitle = SmartTitleGenerator.formatStandardizedTitle(
                yyMmDd = resolvedDate,
                docTypeCode = if (isOfficial) cleanType else "",
                docNumber = if (isOfficial) cleanNumber else "",
                summary = payload.shortSummary,
                stripAccents = options.stripAccents
            ) ?: error("AI trả về trích yếu trống.")

            val alternatives = payload.alternativeTitles
                .mapNotNull { alt ->
                    SmartTitleGenerator.formatStandardizedTitle(
                        yyMmDd = resolvedDate,
                        docTypeCode = if (isOfficial) cleanType else "",
                        docNumber = if (isOfficial) cleanNumber else "",
                        summary = alt,
                        stripAccents = options.stripAccents
                    )
                }
                .filterNot { it.equals(primaryTitle, ignoreCase = true) }
                .distinct()
                .take(3)

            return DocumentNamingRecommendation(
                title = primaryTitle,
                alternativeTitles = alternatives,
                category = payload.category,
                suggestedFolder = payload.suggestedFolder,
                oneLineSummary = payload.oneLineSummary,
                providerLabel = providerLabel,
                usedFallback = usedFallback
            )
        }
    }
}
