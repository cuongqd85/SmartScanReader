package com.smartscan.reader.domain.cloud

import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.RandomAccessFile

/**
 * Lớp 2 — Dropbox API v2 Connector (`files.content.write`, `files.metadata.read`, `token_access_type=offline`).
 * - Escape đầy đủ ký tự điều khiển (< 0x20) và non-ASCII (>= 0x7F) trong `Dropbox-API-Arg`.
 * - Phân trang đầy đủ `has_more` / `list_folder/continue`.
 * - Phân biệt rõ `conflict/folder` vs `conflict/file` trong `ensureFolder`.
 * - Chunked `upload_session` (`start`/`append_v2`/`finish`) cho file lớn hơn ngưỡng (`8 MB` mặc định).
 */
class DropboxConnector(
    private val httpClient: OkHttpClient = GoogleDriveConnector.defaultHttpClient(),
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val contentBaseUrl: String = DEFAULT_CONTENT_BASE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL,
    private val chunkedUploadThresholdBytes: Long = DEFAULT_CHUNKED_THRESHOLD_BYTES,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
) : CloudConnector {

    override val provider: CloudProviderType = CloudProviderType.DROPBOX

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
            val body = executeForBody(req, "Đổi mã OAuth Dropbox thất bại")
            val parsed = json.decodeFromString<DropboxTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Dropbox không trả về access_token." }
            CloudTokenBundle(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken.orEmpty(),
                expiresInSeconds = parsed.expiresIn ?: 14_400L,
                tokenType = parsed.tokenType.orEmpty().ifBlank { "Bearer" }
            )
        }
    }

    override suspend fun refreshAccessToken(
        clientId: String,
        refreshToken: String
    ): Result<CloudTokenBundle> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(refreshToken.isNotBlank()) { "Thiếu refresh token của Dropbox." }
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("refresh_token", refreshToken.trim())
                .add("grant_type", "refresh_token")
                .build()
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = executeForBody(req, "Làm mới token Dropbox thất bại")
            val parsed = json.decodeFromString<DropboxTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Dropbox không trả về access_token mới." }
            CloudTokenBundle(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken?.takeIf { it.isNotBlank() } ?: refreshToken,
                expiresInSeconds = parsed.expiresIn ?: 14_400L,
                tokenType = parsed.tokenType.orEmpty().ifBlank { "Bearer" }
            )
        }
    }

    override suspend fun fetchAccountLabel(accessToken: String): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val req = Request.Builder()
                .url("$apiBaseUrl/users/get_current_account")
                .header("Authorization", "Bearer $accessToken")
                .post("null".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val body = executeForBody(req, "Không thể kiểm tra tài khoản Dropbox")
            val obj = json.parseToJsonElement(body).jsonObject
            obj["email"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["name"]?.let { it as? JsonObject }?.get("display_name")?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                ?: "Dropbox"
        }
    }

    override suspend fun listFolders(
        accessToken: String,
        parentId: String?
    ): Result<List<CloudFolder>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val normalizedPath = normalizeFolderPath(parentId.orEmpty(), allowEmptyRoot = true)
            val initPayload = buildJsonObject {
                put("path", normalizedPath)
                put("recursive", false)
                put("include_deleted", false)
            }.toString()
            val folders = mutableListOf<CloudFolder>()
            var body = executeForBody(
                Request.Builder()
                    .url("$apiBaseUrl/files/list_folder")
                    .header("Authorization", "Bearer $accessToken")
                    .post(initPayload.toRequestBody(JSON_MEDIA_TYPE))
                    .build(),
                "Không thể tải danh sách thư mục Dropbox"
            )
            var pageCount = 0
            while (pageCount < MAX_PAGINATION_PAGES) {
                pageCount++
                val obj = json.parseToJsonElement(body).jsonObject
                obj["entries"]?.jsonArray?.forEach { el ->
                    val item = el as? JsonObject ?: return@forEach
                    if (item[".tag"]?.jsonPrimitive?.contentOrNull != "folder") return@forEach
                    val pathDisplay = item["path_display"]?.jsonPrimitive?.contentOrNull
                        ?: item["path_lower"]?.jsonPrimitive?.contentOrNull
                        ?: return@forEach
                    val name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank {
                        pathDisplay.substringAfterLast('/')
                    }
                    folders += CloudFolder(id = pathDisplay, name = name, path = pathDisplay)
                }
                val hasMore = obj["has_more"]?.jsonPrimitive?.booleanOrNull == true
                val cursor = obj["cursor"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (!hasMore || cursor.isBlank()) break
                val continuePayload = buildJsonObject { put("cursor", cursor) }.toString()
                body = executeForBody(
                    Request.Builder()
                        .url("$apiBaseUrl/files/list_folder/continue")
                        .header("Authorization", "Bearer $accessToken")
                        .post(continuePayload.toRequestBody(JSON_MEDIA_TYPE))
                        .build(),
                    "Không thể tải thêm danh sách thư mục Dropbox"
                )
            }
            folders.distinctBy { it.path.lowercase() }.sortedBy { it.name.lowercase() }
        }
    }

    override suspend fun ensureFolder(
        accessToken: String,
        folderName: String
    ): Result<CloudFolder> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val path = normalizeFolderPath(folderName, allowEmptyRoot = false)
            val payload = buildJsonObject {
                put("path", path)
                put("autorename", false)
            }.toString()
            val req = Request.Builder()
                .url("$apiBaseUrl/files/create_folder_v2")
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.awaitResponse(req).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val meta = json.parseToJsonElement(raw).jsonObject["metadata"] as? JsonObject
                    val createdPath = meta?.get("path_display")?.jsonPrimitive?.contentOrNull ?: path
                    val createdName = meta?.get("name")?.jsonPrimitive?.contentOrNull
                        ?: createdPath.substringAfterLast('/')
                    return@suspendRunCatching CloudFolder(id = createdPath, name = createdName, path = createdPath)
                }
                if (resp.code == 409) {
                    val conflictKind = classifyDropboxFolderConflict(raw)
                    if (conflictKind == FolderConflictKind.EXISTING_FOLDER) {
                        val displayName = path.substringAfterLast('/')
                        return@suspendRunCatching CloudFolder(id = path, name = displayName, path = path)
                    }
                    if (conflictKind == FolderConflictKind.EXISTING_FILE) {
                        throw CloudApiException(
                            statusCode = 409,
                            message = "Đã tồn tại tệp trùng tên \"$path\" trên Dropbox, không thể tạo thư mục."
                        )
                    }
                }
                throw CloudApiException(
                    statusCode = resp.code,
                    message = "Không thể tạo thư mục \"$path\" trên Dropbox (HTTP ${resp.code}): ${raw.take(200)}"
                )
            }
        }
    }

    private enum class FolderConflictKind {
        EXISTING_FOLDER,
        EXISTING_FILE,
        OTHER
    }

    private fun classifyDropboxFolderConflict(rawBody: String): FolderConflictKind {
        val structuredTag = runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            val errObj = root["error"] as? JsonObject ?: return@runCatching null
            val pathObj = errObj["path"] as? JsonObject ?: return@runCatching null
            if (pathObj[".tag"]?.jsonPrimitive?.contentOrNull == "conflict") {
                val conflictObj = pathObj["conflict"] as? JsonObject
                conflictObj?.get(".tag")?.jsonPrimitive?.contentOrNull
            } else {
                null
            }
        }.getOrNull()

        return when {
            structuredTag == "folder" || rawBody.contains("conflict/folder", ignoreCase = true) ->
                FolderConflictKind.EXISTING_FOLDER
            structuredTag == "file" || rawBody.contains("conflict/file", ignoreCase = true) ->
                FolderConflictKind.EXISTING_FILE
            else -> FolderConflictKind.OTHER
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
            val folderPath = when {
                targetFolder == null -> ""
                targetFolder.path.isNotBlank() -> normalizeFolderPath(targetFolder.path, allowEmptyRoot = true)
                targetFolder.id.startsWith("/") -> normalizeFolderPath(targetFolder.id, allowEmptyRoot = true)
                targetFolder.name.isNotBlank() -> ensureFolder(accessToken, targetFolder.name).getOrThrow().path
                else -> ""
            }
            val dropboxPath = if (folderPath.isBlank()) "/$safeName" else "$folderPath/$safeName"

            val responseBody = if (pdfFile.length() > chunkedUploadThresholdBytes) {
                uploadChunkedSession(accessToken, dropboxPath, pdfFile)
            } else {
                uploadSingleShot(accessToken, dropboxPath, pdfFile)
            }

            val obj = json.parseToJsonElement(responseBody).jsonObject
            val actualPath = obj["path_display"]?.jsonPrimitive?.contentOrNull ?: dropboxPath
            CloudUploadResult(
                provider = provider,
                remoteId = obj["id"]?.jsonPrimitive?.contentOrNull ?: actualPath,
                remotePath = actualPath,
                fileName = obj["name"]?.jsonPrimitive?.contentOrNull ?: safeName,
                sizeBytes = pdfFile.length(),
                resolvedFolderId = folderPath,
                resolvedFolderName = folderPath.substringAfterLast('/').takeIf { folderPath.isNotBlank() }.orEmpty()
            )
        }
    }

    private suspend fun uploadSingleShot(
        accessToken: String,
        dropboxPath: String,
        pdfFile: File
    ): String {
        val apiArgRaw = buildJsonObject {
            put("path", dropboxPath)
            put("mode", "add")
            put("autorename", true)
            put("mute", false)
        }.toString()
        val req = Request.Builder()
            .url("$contentBaseUrl/files/upload")
            .header("Authorization", "Bearer $accessToken")
            .header("Dropbox-API-Arg", CloudFileNameHelper.escapeDropboxHeaderJson(apiArgRaw))
            .header("Content-Type", "application/octet-stream")
            .post(pdfFile.asRequestBody(OCTET_STREAM_MEDIA_TYPE))
            .build()
        return executeForBody(req, "Tải PDF lên Dropbox thất bại")
    }

    private suspend fun uploadChunkedSession(
        accessToken: String,
        dropboxPath: String,
        pdfFile: File
    ): String {
        val totalLen = pdfFile.length()
        val safeChunkSize = chunkSizeBytes.coerceAtLeast(1)
        var offset = 0L

        RandomAccessFile(pdfFile, "r").use { raf ->
            // 1. Start session with first chunk
            val firstLen = minOf(safeChunkSize.toLong(), totalLen).toInt()
            val firstBytes = ByteArray(firstLen)
            raf.seek(0L)
            raf.readFully(firstBytes)
            val startArg = buildJsonObject { put("close", false) }.toString()
            val startReq = Request.Builder()
                .url("$contentBaseUrl/files/upload_session/start")
                .header("Authorization", "Bearer $accessToken")
                .header("Dropbox-API-Arg", CloudFileNameHelper.escapeDropboxHeaderJson(startArg))
                .header("Content-Type", "application/octet-stream")
                .post(firstBytes.toRequestBody(OCTET_STREAM_MEDIA_TYPE))
                .build()
            val startBody = executeForBody(startReq, "Không thể khởi tạo phiên tải lên Dropbox")
            val sessionId = json.parseToJsonElement(startBody).jsonObject["session_id"]
                ?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: throw CloudApiException(500, "Dropbox không trả về session_id.")
            offset += firstLen

            // 2. Append intermediate chunks (leave final chunk or 0 bytes for finish)
            while (totalLen - offset > safeChunkSize.toLong()) {
                val len = safeChunkSize
                val chunkBytes = ByteArray(len)
                raf.seek(offset)
                raf.readFully(chunkBytes)
                val appendArg = buildJsonObject {
                    putJsonObject("cursor") {
                        put("session_id", sessionId)
                        put("offset", offset)
                    }
                    put("close", false)
                }.toString()
                val appendReq = Request.Builder()
                    .url("$contentBaseUrl/files/upload_session/append_v2")
                    .header("Authorization", "Bearer $accessToken")
                    .header("Dropbox-API-Arg", CloudFileNameHelper.escapeDropboxHeaderJson(appendArg))
                    .header("Content-Type", "application/octet-stream")
                    .post(chunkBytes.toRequestBody(OCTET_STREAM_MEDIA_TYPE))
                    .build()
                executeForBody(appendReq, "Ghi phần dữ liệu Dropbox thất bại")
                offset += len
            }

            // 3. Finish session with remaining bytes (0..safeChunkSize)
            val remainingLen = (totalLen - offset).toInt().coerceAtLeast(0)
            val finalBytes = ByteArray(remainingLen)
            if (remainingLen > 0) {
                raf.seek(offset)
                raf.readFully(finalBytes)
            }
            val finishArg = buildJsonObject {
                putJsonObject("cursor") {
                    put("session_id", sessionId)
                    put("offset", offset)
                }
                putJsonObject("commit") {
                    put("path", dropboxPath)
                    put("mode", "add")
                    put("autorename", true)
                    put("mute", false)
                }
            }.toString()
            val finishReq = Request.Builder()
                .url("$contentBaseUrl/files/upload_session/finish")
                .header("Authorization", "Bearer $accessToken")
                .header("Dropbox-API-Arg", CloudFileNameHelper.escapeDropboxHeaderJson(finishArg))
                .header("Content-Type", "application/octet-stream")
                .post(finalBytes.toRequestBody(OCTET_STREAM_MEDIA_TYPE))
                .build()
            return executeForBody(finishReq, "Hoàn tất phiên tải lên Dropbox thất bại")
        }
    }

    private suspend fun executeForBody(request: Request, errorPrefix: String): String {
        httpClient.awaitResponse(request).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val isExpiredAuth = response.code == 401 || raw.contains("expired_access_token", ignoreCase = true)
                val hint = if (isExpiredAuth) {
                    "Phiên đăng nhập Dropbox đã hết hạn."
                } else {
                    raw.take(200)
                }
                throw CloudApiException(
                    statusCode = response.code,
                    message = "$errorPrefix (HTTP ${response.code}): $hint",
                    isAuthError = isExpiredAuth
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

    private fun normalizeFolderPath(raw: String, allowEmptyRoot: Boolean): String {
        val cleaned = raw.trim().replace('\\', '/').trimEnd('/')
        if (cleaned.isEmpty() || cleaned == "/") {
            return if (allowEmptyRoot) "" else "/${provider.defaultFolderName}"
        }
        return if (cleaned.startsWith('/')) cleaned else "/$cleaned"
    }

    @Serializable
    private data class DropboxTokenResponse(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        @SerialName("token_type") val tokenType: String? = null
    )

    companion object {
        const val DEFAULT_API_BASE_URL = "https://api.dropboxapi.com/2"
        const val DEFAULT_CONTENT_BASE_URL = "https://content.dropboxapi.com/2"
        const val DEFAULT_TOKEN_URL = "https://api.dropboxapi.com/oauth2/token"
        const val DEFAULT_CHUNKED_THRESHOLD_BYTES = 8L * 1024L * 1024L
        private const val DEFAULT_CHUNK_SIZE_BYTES = 4 * 1024 * 1024
        private const val MAX_PAGINATION_PAGES = 50
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
    }
}
