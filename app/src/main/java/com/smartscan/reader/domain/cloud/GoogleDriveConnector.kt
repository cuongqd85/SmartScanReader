package com.smartscan.reader.domain.cloud

import com.smartscan.reader.data.remote.SharedHttpClient
import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder

/**
 * Lớp 2 — Google Drive API v3 Connector (scope `https://www.googleapis.com/auth/drive.file`).
 * Hỗ trợ đổi/làm mới OAuth token, liệt kê/tạo thư mục đích, upload multipart (≤ 5 MB)
 * và resumable upload (> 5 MB).
 */
class GoogleDriveConnector(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val uploadBaseUrl: String = DEFAULT_UPLOAD_BASE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL
) : CloudConnector {

    override val provider: CloudProviderType = CloudProviderType.GOOGLE_DRIVE

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    override suspend fun exchangeAuthCode(
        clientId: String,
        code: String,
        codeVerifier: String,
        redirectUri: String
    ): Result<CloudTokenBundle> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("code", code.trim())
                .add("code_verifier", codeVerifier)
                .add("redirect_uri", redirectUri)
                .add("grant_type", "authorization_code")
                .build()
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = executeForBody(req, "Đổi mã OAuth Google Drive thất bại")
            val parsed = json.decodeFromString<GDriveTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Google không trả về access_token." }
            CloudTokenBundle(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken.orEmpty(),
                expiresInSeconds = parsed.expiresIn ?: 3600L,
                tokenType = parsed.tokenType.orEmpty().ifBlank { "Bearer" }
            )
        }
    }

    override suspend fun refreshAccessToken(
        clientId: String,
        refreshToken: String
    ): Result<CloudTokenBundle> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(refreshToken.isNotBlank()) { "Thiếu refresh token của Google Drive." }
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("refresh_token", refreshToken.trim())
                .add("grant_type", "refresh_token")
                .build()
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = executeForBody(req, "Làm mới token Google Drive thất bại")
            val parsed = json.decodeFromString<GDriveTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Google không trả về access_token mới." }
            CloudTokenBundle(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken?.takeIf { it.isNotBlank() } ?: refreshToken,
                expiresInSeconds = parsed.expiresIn ?: 3600L,
                tokenType = parsed.tokenType.orEmpty().ifBlank { "Bearer" }
            )
        }
    }

    override suspend fun fetchAccountLabel(accessToken: String): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val req = Request.Builder()
                .url("$apiBaseUrl/about?fields=user(displayName,emailAddress)")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val body = executeForBody(req, "Không thể kiểm tra tài khoản Google Drive")
            val parsed = json.decodeFromString<GDriveAboutResponse>(body)
            parsed.user?.emailAddress?.takeIf { it.isNotBlank() }
                ?: parsed.user?.displayName?.takeIf { it.isNotBlank() }
                ?: "Google Drive"
        }
    }

    override suspend fun listFolders(
        accessToken: String,
        parentId: String?
    ): Result<List<CloudFolder>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val effectiveParent = parentId?.trim()?.takeIf { it.isNotEmpty() } ?: "root"
            val queryClause = "mimeType='$FOLDER_MIME_TYPE' and trashed=false and '${escapeDriveQuery(effectiveParent)}' in parents"
            val folders = mutableListOf<CloudFolder>()
            val seenTokens = mutableSetOf<String>()
            var pageToken: String? = null
            var pageCount = 0

            while (pageCount < MAX_PAGINATION_PAGES) {
                pageCount++
                val tokenParam = pageToken?.takeIf { it.isNotBlank() }?.let { "&pageToken=${urlEncode(it)}" }.orEmpty()
                val url = "$apiBaseUrl/files?q=${urlEncode(queryClause)}" +
                    "&fields=${urlEncode("nextPageToken,files(id,name)")}&orderBy=name&pageSize=100$tokenParam"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                val body = executeForBody(req, "Không thể tải danh sách thư mục Google Drive")
                val parsed = json.decodeFromString<GDriveFileListResponse>(body)
                parsed.files.forEach { file ->
                    folders += CloudFolder(id = file.id, name = file.name, path = file.name)
                }
                val next = parsed.nextPageToken?.takeIf { it.isNotBlank() } ?: break
                if (!seenTokens.add(next)) break
                pageToken = next
            }
            folders.distinctBy { it.id }
        }
    }

    override suspend fun ensureFolder(
        accessToken: String,
        folderName: String
    ): Result<CloudFolder> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val cleanName = folderName.trim().ifBlank { provider.defaultFolderName }
            val query = "mimeType='$FOLDER_MIME_TYPE' and trashed=false and 'root' in parents and name='${escapeDriveQuery(cleanName)}'"
            val searchUrl = "$apiBaseUrl/files?q=${urlEncode(query)}&fields=${urlEncode("files(id,name)")}&pageSize=5"
            val searchReq = Request.Builder()
                .url(searchUrl)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val searchBody = executeForBody(searchReq, "Không thể tìm thư mục Google Drive")
            val existing = json.decodeFromString<GDriveFileListResponse>(searchBody).files.firstOrNull()
            if (existing != null) {
                return@suspendRunCatching CloudFolder(id = existing.id, name = existing.name, path = existing.name)
            }

            val metadata = GDriveFileMetadata(
                name = cleanName,
                mimeType = FOLDER_MIME_TYPE,
                parents = listOf("root")
            )
            val createReq = Request.Builder()
                .url("$apiBaseUrl/files?fields=id,name")
                .header("Authorization", "Bearer $accessToken")
                .post(json.encodeToString(metadata).toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val createBody = executeForBody(createReq, "Không thể tạo thư mục \"$cleanName\" trên Google Drive")
            val created = json.decodeFromString<GDriveFileItem>(createBody)
            CloudFolder(id = created.id, name = created.name, path = created.name)
        }
    }

    override suspend fun uploadPdf(
        accessToken: String,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(pdfFile.exists() && pdfFile.length() > 0L) {
                "Tệp PDF nguồn không tồn tại hoặc đang rỗng."
            }
            val safeName = CloudFileNameHelper.buildSafePdfFileName(remoteFileName)
            var resolvedFolder = when {
                targetFolder == null -> null
                targetFolder.id.isNotBlank() -> targetFolder
                targetFolder.name.isNotBlank() -> ensureFolder(accessToken, targetFolder.name).getOrThrow()
                else -> null
            }

            fun buildMeta(folder: CloudFolder?): GDriveFileMetadata = GDriveFileMetadata(
                name = safeName,
                mimeType = PDF_MIME_TYPE,
                parents = folder?.id?.takeIf { it.isNotBlank() }?.let { listOf(it) }
            )

            suspend fun performUpload(meta: GDriveFileMetadata): GDriveFileItem =
                if (pdfFile.length() <= MULTIPART_THRESHOLD_BYTES) {
                    uploadMultipart(accessToken, meta, pdfFile)
                } else {
                    uploadResumable(accessToken, meta, pdfFile)
                }

            val uploaded = try {
                performUpload(buildMeta(resolvedFolder))
            } catch (e: CloudApiException) {
                if (e.statusCode == 404 && resolvedFolder != null && resolvedFolder.id.isNotBlank()) {
                    val recreateName = resolvedFolder.name.ifBlank { provider.defaultFolderName }
                    resolvedFolder = ensureFolder(accessToken, recreateName).getOrThrow()
                    performUpload(buildMeta(resolvedFolder))
                } else {
                    throw e
                }
            }

            val actualFileName = uploaded.name.ifBlank { safeName }
            val folderDisplay = resolvedFolder?.name?.takeIf { it.isNotBlank() } ?: "Drive"
            CloudUploadResult(
                provider = provider,
                remoteId = uploaded.id,
                remotePath = "$folderDisplay/$actualFileName",
                fileName = actualFileName,
                sizeBytes = pdfFile.length(),
                resolvedFolderId = resolvedFolder?.id.orEmpty(),
                resolvedFolderName = resolvedFolder?.name.orEmpty()
            )
        }
    }

    private suspend fun uploadMultipart(
        accessToken: String,
        metadata: GDriveFileMetadata,
        pdfFile: File
    ): GDriveFileItem {
        val metadataJson = json.encodeToString(metadata)
        val multipartBody = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
            .addPart(pdfFile.asRequestBody(PDF_MEDIA_TYPE))
            .build()
        val req = Request.Builder()
            .url("$uploadBaseUrl/files?uploadType=multipart&fields=id,name")
            .header("Authorization", "Bearer $accessToken")
            .post(multipartBody)
            .build()
        val body = executeForBody(req, "Tải PDF lên Google Drive thất bại")
        return json.decodeFromString(body)
    }

    private suspend fun uploadResumable(
        accessToken: String,
        metadata: GDriveFileMetadata,
        pdfFile: File
    ): GDriveFileItem {
        val metadataJson = json.encodeToString(metadata)
        val initReq = Request.Builder()
            .url("$uploadBaseUrl/files?uploadType=resumable&fields=id,name")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", PDF_MIME_TYPE)
            .header("X-Upload-Content-Length", pdfFile.length().toString())
            .post(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val sessionUrl = httpClient.awaitResponse(initReq).use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudApiException(
                    statusCode = resp.code,
                    message = "Không thể khởi tạo resumable upload Google Drive (HTTP ${resp.code}): ${raw.take(180)}"
                )
            }
            resp.header("Location")?.takeIf { it.isNotBlank() }
                ?: throw CloudApiException(500, "Google Drive không trả về URL tải lên (Location).")
        }

        val putReq = Request.Builder()
            .url(sessionUrl)
            .header("Content-Type", PDF_MIME_TYPE)
            .put(pdfFile.asRequestBody(PDF_MEDIA_TYPE))
            .build()
        val putBody = executeForBody(putReq, "Ghi dữ liệu resumable lên Google Drive thất bại")
        return json.decodeFromString(putBody)
    }

    private suspend fun executeForBody(request: Request, errorPrefix: String): String {
        httpClient.awaitResponse(request).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val hint = if (response.code == 401) {
                    "Phiên đăng nhập Google Drive đã hết hạn."
                } else {
                    raw.take(200)
                }
                throw CloudApiException(
                    statusCode = response.code,
                    message = "$errorPrefix (HTTP ${response.code}): $hint"
                )
            }
            return raw
        }
    }

    private inline fun <T> suspendRunCatching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    private fun escapeDriveQuery(raw: String): String = raw.replace("\\", "\\\\").replace("'", "\\'")

    private fun urlEncode(raw: String): String = URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    @Serializable
    private data class GDriveTokenResponse(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        @SerialName("token_type") val tokenType: String? = null
    )

    @Serializable
    private data class GDriveAboutResponse(
        val user: GDriveUser? = null
    )

    @Serializable
    private data class GDriveUser(
        val displayName: String? = null,
        val emailAddress: String? = null
    )

    @Serializable
    private data class GDriveFileListResponse(
        val files: List<GDriveFileItem> = emptyList(),
        val nextPageToken: String? = null
    )

    @Serializable
    private data class GDriveFileItem(
        val id: String = "",
        val name: String = ""
    )

    @Serializable
    private data class GDriveFileMetadata(
        val name: String,
        val mimeType: String? = null,
        val parents: List<String>? = null
    )

    companion object {
        const val DEFAULT_API_BASE_URL = "https://www.googleapis.com/drive/v3"
        const val DEFAULT_UPLOAD_BASE_URL = "https://www.googleapis.com/upload/drive/v3"
        const val DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val MULTIPART_THRESHOLD_BYTES = 5L * 1024L * 1024L
        private const val MAX_PAGINATION_PAGES = 50
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        private const val PDF_MIME_TYPE = "application/pdf"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val PDF_MEDIA_TYPE = PDF_MIME_TYPE.toMediaType()

        fun defaultHttpClient(): OkHttpClient = SharedHttpClient.forCloud()
    }
}
