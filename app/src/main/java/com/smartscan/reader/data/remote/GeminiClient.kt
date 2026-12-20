package com.smartscan.reader.data.remote

import com.smartscan.reader.data.local.SettingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

@Serializable
data class GeminiParagraphDto(
    val text: String = "",
    @SerialName("box_2d") val box2d: List<Int>? = null
)

@Serializable
data class GeminiOcrPayloadDto(
    val paragraphs: List<GeminiParagraphDto> = emptyList()
)

@Serializable
private data class GeminiGenerateRequest(
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig
)

@Serializable
private data class GeminiContent(
    val parts: List<GeminiPart>
)

@Serializable
private data class GeminiPart(
    val text: String? = null,
    @SerialName("inline_data") val inlineData: GeminiInlineData? = null
)

@Serializable
private data class GeminiInlineData(
    @SerialName("mime_type") val mimeType: String,
    val data: String
)

@Serializable
private data class GeminiGenerationConfig(
    val temperature: Double = 0.1,
    val responseMimeType: String = "application/json",
    val responseSchema: GeminiSchema? = null
)

@Serializable
private data class GeminiSchema(
    val type: String,
    val properties: Map<String, GeminiSchema>? = null,
    val items: GeminiSchema? = null,
    val required: List<String>? = null
)

@Serializable
private data class GeminiGenerateResponse(
    val candidates: List<GeminiCandidate> = emptyList(),
    val error: GeminiApiError? = null
)

@Serializable
private data class GeminiCandidate(
    val content: GeminiResponseContent? = null,
    val finishReason: String? = null
)

@Serializable
private data class GeminiResponseContent(
    val parts: List<GeminiResponsePart> = emptyList()
)

@Serializable
private data class GeminiResponsePart(
    val text: String? = null,
    val thought: Boolean? = null
)

@Serializable
private data class GeminiModelInfoResponse(
    val name: String? = null,
    val displayName: String? = null,
    val error: GeminiApiError? = null
)

@Serializable
private data class GeminiApiError(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null
)

interface GeminiOcrApi {
    suspend fun extractParagraphsFromImage(
        apiKey: String,
        model: String,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>>

    suspend fun verifyApiKey(
        apiKey: String,
        model: String
    ): Result<String>
}

class GeminiClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = defaultJson()
) : GeminiOcrApi {

    override suspend fun extractParagraphsFromImage(
        apiKey: String,
        model: String,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Chưa cấu hình Gemini API Key. Hãy nhập key trong mục Cài đặt.")
            )
        }
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Dữ liệu ảnh trống, không thể gửi OCR.")
            )
        }

        val cleanModel = SettingsDataStore.sanitizeModelName(model)
        val encodedImage = Base64.getEncoder().encodeToString(jpegBytes)

        val requestPayload = GeminiGenerateRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(text = OCR_PROMPT),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "image/jpeg",
                                data = encodedImage
                            )
                        )
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.1,
                responseMimeType = "application/json",
                responseSchema = ocrResponseSchema()
            )
        )

        val url = "${baseUrl.trimEnd('/')}/models/$cleanModel:generateContent"
        val body = json.encodeToString(requestPayload).toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", cleanKey)
            .post(body)
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                parseOcrResponse(responseBody, json)
            }
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối tới Gemini API. Hãy kiểm tra mạng và thử lại.", err)
                else -> err
            }
        }
    }

    override suspend fun verifyApiKey(
        apiKey: String,
        model: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Vui lòng nhập Gemini API Key trước khi kiểm tra.")
            )
        }
        val cleanModel = SettingsDataStore.sanitizeModelName(model)
        val url = "${baseUrl.trimEnd('/')}/models/$cleanModel"
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", cleanKey)
            .get()
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                val info = runCatching {
                    json.decodeFromString<GeminiModelInfoResponse>(responseBody)
                }.getOrNull()
                info?.displayName?.takeIf { it.isNotBlank() } ?: cleanModel
            }
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối mạng để kiểm tra API Key.", err)
                else -> err
            }
        }
    }

    private fun parseErrorDetail(responseBody: String): String? {
        if (responseBody.isBlank()) return null
        return runCatching {
            json.decodeFromString<GeminiGenerateResponse>(responseBody).error?.message
        }.getOrNull()
    }

    class GeminiRequestException(
        val code: Int,
        override val message: String
    ) : Exception(message)

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val CODE_FENCE_REGEX = Regex("""^\s*```(?:json)?\s*(.*?)\s*```\s*$""", RegexOption.DOT_MATCHES_ALL)

        private const val OCR_PROMPT =
            """You are a high-precision OCR engine for scanned book pages, PDFs, and documents (especially English and Vietnamese).
Extract every readable paragraph and heading from the image in exact human reading order.
Rules:
1. For multi-column layouts, read each full column from top to bottom before moving to the next column. Read full-width titles/captions at their natural position.
2. Preserve Vietnamese diacritics, punctuation, numbers, quotations, and abbreviations accurately.
3. Join hyphenated words broken across line wraps within the same paragraph (e.g. "exam-\nple" -> "example") and merge artificial line wraps into continuous paragraph text.
4. Keep distinct headings and paragraphs as separate items in the "paragraphs" array.
5. For each paragraph, provide "box_2d" as [ymin, xmin, ymax, xmax] scaled from 0 to 1000.
6. Skip purely decorative lines or unreadable smudges. Return an empty array if there is no readable text."""

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        private fun ocrResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "paragraphs" to GeminiSchema(
                    type = "ARRAY",
                    items = GeminiSchema(
                        type = "OBJECT",
                        properties = mapOf(
                            "text" to GeminiSchema(type = "STRING"),
                            "box_2d" to GeminiSchema(
                                type = "ARRAY",
                                items = GeminiSchema(type = "INTEGER")
                            )
                        ),
                        required = listOf("text")
                    )
                )
            ),
            required = listOf("paragraphs")
        )

        internal fun parseOcrResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): List<GeminiParagraphDto> {
            val envelope = json.decodeFromString<GeminiGenerateResponse>(responseBody)
            if (envelope.error != null) {
                throw GeminiRequestException(
                    code = envelope.error.code ?: 500,
                    message = envelope.error.message ?: "Lỗi phản hồi từ Gemini API."
                )
            }
            val candidate = envelope.candidates.firstOrNull()
                ?: throw IllegalStateException("Gemini không trả về kết quả OCR cho trang này.")

            val rawText = candidate.content?.parts
                .orEmpty()
                .filter { it.thought != true }
                .mapNotNull { it.text }
                .joinToString("\n")
                .trim()

            if (rawText.isEmpty()) {
                return emptyList()
            }

            val unwrappedJson = CODE_FENCE_REGEX.matchEntire(rawText)?.groupValues?.get(1)?.trim() ?: rawText
            val payload = json.decodeFromString<GeminiOcrPayloadDto>(unwrappedJson)
            return payload.paragraphs.filter { it.text.isNotBlank() }
        }

        internal fun mapHttpErrorMessage(code: Int, model: String, detail: String?): String {
            val hint = detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return when (code) {
                400 -> "Yêu cầu hoặc API Key không hợp lệ$hint"
                401, 403 -> "Gemini API Key không đúng hoặc không có quyền truy cập model $model."
                404 -> "Không tìm thấy model \"$model\". Hãy kiểm tra lại tên model trong Cài đặt."
                429 -> "Đã vượt giới hạn lượt gọi Gemini (429). Vui lòng chờ ít phút hoặc dùng OCR Offline."
                in 500..599 -> "Máy chủ Gemini đang tạm bận ($code). Vui lòng thử lại sau."
                else -> "Lỗi gọi Gemini API ($code)$hint"
            }
        }
    }
}
