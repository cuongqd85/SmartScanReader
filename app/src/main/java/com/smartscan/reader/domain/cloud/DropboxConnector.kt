package com.smartscan.reader.domain.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Lớp 2 — Dropbox API v2 Connector (`files.content.write`, `files.metadata.read`, `token_access_type=offline`).
 * Tự động escape ký tự tiếng Việt trong header `Dropbox-API-Arg` sang `\uXXXX` để đảm bảo ASCII hợp lệ với OkHttp.
 */
class DropboxConnector(
    private val httpClient: OkHttpClient = GoogleDriveConnector.defaultHttpClient(),
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val contentBaseUrl: String = DEFAULT_CONTENT_BASE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL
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
        runCatching {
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
        runCatching {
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
        runCatching {
            val req = Request.Builder()
                .url("$apiBaseUrl/users/get_current_account")
                .header("Authorization", "Bearer $accessToken")
                .post("null".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val body = executeForBody(req, "Không thể kiểm tra tài khoản Dropbox")
            val obj = json.parseToJsonElement(body).jsonObject
            obj["email"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["name"]?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "Dropbox"
        }
    }

    override suspend fun listFolders(
        accessToken: String,
        parentId: String?
    ): Result<List<CloudFolder>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedPath = normalizeFolderPath(parentId.orEmpty(), allowEmptyRoot = true)
            val payload = buildJsonObject {
                put("path", normalizedPath)
                put("recursive", false)
                put("include_deleted", false)
            }.toString()
            val req = Request.Builder()
                .url("$apiBaseUrl/files/list_folder")
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val body = executeForBody(req, "Không thể tải danh sách thư mục Dropbox")
            val obj = json.parseToJsonElement(body).jsonObject
            val entries = obj["entries"]?.jsonArray ?: return@runCatching emptyList()
            entries.mapNotNull { el ->
                val item = el.jsonObject
                if (item[".tag"]?.jsonPrimitive?.contentOrNull != "folder") return@mapNotNull null
                val pathDisplay = item["path_display"]?.jsonPrimitive?.contentOrNull
                    ?: item["path_lower"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank {
                    pathDisplay.substringAfterLast('/')
                }
                CloudFolder(id = pathDisplay, name = name, path = pathDisplay)
            }.sortedBy { it.name.lowercase() }
        }
    }

    override suspend fun ensureFolder(
        accessToken: String,
        folderName: String
    ): Result<CloudFolder> = withContext(Dispatchers.IO) {
        runCatching {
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
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val meta = json.parseToJsonElement(raw).jsonObject["metadata"]?.jsonObject
                    val createdPath = meta?.get("path_display")?.jsonPrimitive?.contentOrNull ?: path
                    val createdName = meta?.get("name")?.jsonPrimitive?.contentOrNull
                        ?: createdPath.substringAfterLast('/')
                    return@runCatching CloudFolder(id = createdPath, name = createdName, path = createdPath)
                }
                if (resp.code == 409 && raw.contains("conflict", ignoreCase = true)) {
                    val displayName = path.substringAfterLast('/')
                    return@runCatching CloudFolder(id = path, name = displayName, path = path)
                }
                throw CloudApiException(
                    statusCode = resp.code,
                    message = "Không thể tạo thư mục \"$path\" trên Dropbox (HTTP ${resp.code}): ${raw.take(200)}"
                )
            }
        }
    }

    override suspend fun uploadPdf(
        accessToken: String,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult> = withContext(Dispatchers.IO) {
        runCatching {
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

            val apiArgRaw = buildJsonObject {
                put("path", dropboxPath)
                put("mode", "add")
                put("autorename", true)
                put("mute", false)
            }.toString()
            val headerSafeArg = CloudFileNameHelper.escapeDropboxHeaderJson(apiArgRaw)

            val req = Request.Builder()
                .url("$contentBaseUrl/files/upload")
                .header("Authorization", "Bearer $accessToken")
                .header("Dropbox-API-Arg", headerSafeArg)
                .header("Content-Type", "application/octet-stream")
                .post(pdfFile.asRequestBody(OCTET_STREAM_MEDIA_TYPE))
                .build()

            val body = executeForBody(req, "Tải PDF lên Dropbox thất bại")
            val obj = json.parseToJsonElement(body).jsonObject
            val actualPath = obj["path_display"]?.jsonPrimitive?.contentOrNull ?: dropboxPath
            CloudUploadResult(
                provider = provider,
                remoteId = obj["id"]?.jsonPrimitive?.contentOrNull ?: actualPath,
                remotePath = actualPath,
                fileName = obj["name"]?.jsonPrimitive?.contentOrNull ?: safeName,
                sizeBytes = pdfFile.length()
            )
        }
    }

    private fun executeForBody(request: Request, errorPrefix: String): String {
        httpClient.newCall(request).execute().use { response ->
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
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
    }
}
