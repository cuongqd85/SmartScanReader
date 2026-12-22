package com.smartscan.reader.domain.cloud

import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder

/**
 * Lớp 2 — Microsoft Graph API v1.0 OneDrive Connector (`Files.ReadWrite`, `offline_access`).
 * Hỗ trợ đổi/làm mới token, tra cứu thư mục trực tiếp theo path, phân trang `@odata.nextLink`
 * kèm `$filter=folder ne null`, và luôn dùng Upload Session (`Content-Type: application/octet-stream`)
 * để tương thích cả OneDrive cá nhân lẫn OneDrive Business.
 */
class OneDriveConnector(
    private val httpClient: OkHttpClient = GoogleDriveConnector.defaultHttpClient(),
    private val graphBaseUrl: String = DEFAULT_GRAPH_BASE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
) : CloudConnector {

    override val provider: CloudProviderType = CloudProviderType.ONEDRIVE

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
                .add("scope", provider.oauthScopes.joinToString(" "))
                .build()
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = executeForBody(req, "Đổi mã OAuth OneDrive thất bại")
            val parsed = json.decodeFromString<MsTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Microsoft không trả về access_token." }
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
            require(refreshToken.isNotBlank()) { "Thiếu refresh token của OneDrive." }
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("refresh_token", refreshToken.trim())
                .add("grant_type", "refresh_token")
                .add("scope", provider.oauthScopes.joinToString(" "))
                .build()
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = executeForBody(req, "Làm mới token OneDrive thất bại")
            val parsed = json.decodeFromString<MsTokenResponse>(body)
            require(parsed.accessToken.isNotBlank()) { "Microsoft không trả về access_token mới." }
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
                .url("$graphBaseUrl/me?\$select=displayName,userPrincipalName,mail")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val body = executeForBody(req, "Không thể kiểm tra tài khoản OneDrive")
            val obj = json.parseToJsonElement(body).jsonObject
            obj["mail"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["userPrincipalName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "OneDrive"
        }
    }

    override suspend fun listFolders(
        accessToken: String,
        parentId: String?
    ): Result<List<CloudFolder>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val baseChildrenUrl = if (parentId.isNullOrBlank()) {
                "$graphBaseUrl/me/drive/root/children?\$filter=folder%20ne%20null&\$select=id,name,folder,parentReference"
            } else {
                "$graphBaseUrl/me/drive/items/${encodePathSegment(parentId)}/children?\$filter=folder%20ne%20null&\$select=id,name,folder,parentReference"
            }
            val folders = mutableListOf<CloudFolder>()
            val visitedUrls = mutableSetOf<String>()
            var nextUrl: String? = baseChildrenUrl
            var pageCount = 0

            while (!nextUrl.isNullOrBlank() && pageCount < MAX_PAGINATION_PAGES) {
                if (!visitedUrls.add(nextUrl)) break
                pageCount++
                val req = Request.Builder()
                    .url(nextUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                val body = executeForBody(req, "Không thể tải danh sách thư mục OneDrive")
                val root = json.parseToJsonElement(body).jsonObject
                val arr = root["value"]?.jsonArray
                arr?.forEach { el ->
                    val item = el as? JsonObject ?: return@forEach
                    if (item["folder"] !is JsonObject) return@forEach
                    val id = item["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (id.isNotBlank() && name.isNotBlank()) {
                        folders += CloudFolder(id = id, name = name, path = name)
                    }
                }
                nextUrl = root["@odata.nextLink"]?.jsonPrimitive?.contentOrNull
            }
            folders.distinctBy { it.id }.sortedBy { it.name.lowercase() }
        }
    }

    override suspend fun ensureFolder(
        accessToken: String,
        folderName: String
    ): Result<CloudFolder> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val cleanName = folderName.trim().ifBlank { provider.defaultFolderName }
            val existing = lookupRootFolderByPath(accessToken, cleanName)
            if (existing != null) return@suspendRunCatching existing

            val payload = buildJsonObject {
                put("name", cleanName)
                putJsonObject("folder") {}
                put("@microsoft.graph.conflictBehavior", "fail")
            }.toString()

            val req = Request.Builder()
                .url("$graphBaseUrl/me/drive/root/children")
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.awaitResponse(req).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 409) {
                    val refreshed = lookupRootFolderByPath(accessToken, cleanName)
                    return@suspendRunCatching refreshed
                        ?: throw CloudApiException(409, "Thư mục \"$cleanName\" đã tồn tại nhưng không truy cập được.")
                }
                if (!resp.isSuccessful) {
                    throw CloudApiException(
                        statusCode = resp.code,
                        message = "Không thể tạo thư mục \"$cleanName\" trên OneDrive (HTTP ${resp.code}): ${raw.take(180)}"
                    )
                }
                val item = json.parseToJsonElement(raw).jsonObject
                CloudFolder(
                    id = item["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { cleanName },
                    path = cleanName
                )
            }
        }
    }

    private suspend fun lookupRootFolderByPath(accessToken: String, folderName: String): CloudFolder? {
        val req = Request.Builder()
            .url("$graphBaseUrl/me/drive/root:/${encodePathSegment(folderName)}?\$select=id,name,folder")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.awaitResponse(req).use { resp ->
            if (resp.code == 404) return null
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudApiException(
                    statusCode = resp.code,
                    message = "Không thể kiểm tra thư mục \"$folderName\" trên OneDrive (HTTP ${resp.code}): ${raw.take(180)}"
                )
            }
            val item = json.parseToJsonElement(raw).jsonObject
            if (item["folder"] !is JsonObject) {
                throw CloudApiException(
                    statusCode = 409,
                    message = "Đã tồn tại tệp trùng tên \"$folderName\" trên OneDrive, không thể tạo thư mục."
                )
            }
            val id = item["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { folderName }
            if (id.isBlank()) return null
            return CloudFolder(id = id, name = name, path = name)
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

            var uploadedItem: JsonObject = try {
                uploadViaSession(accessToken, buildItemPathSegment(resolvedFolder, safeName), pdfFile)
            } catch (e: CloudApiException) {
                if (e.statusCode == 404 && resolvedFolder != null && resolvedFolder.id.isNotBlank()) {
                    val recreateName = resolvedFolder.name.ifBlank { provider.defaultFolderName }
                    resolvedFolder = ensureFolder(accessToken, recreateName).getOrThrow()
                    uploadViaSession(accessToken, buildItemPathSegment(resolvedFolder, safeName), pdfFile)
                } else {
                    throw e
                }
            }

            val actualFileName = uploadedItem["name"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: safeName
            val folderDisplay = resolvedFolder?.name?.takeIf { it.isNotBlank() } ?: "OneDrive"
            CloudUploadResult(
                provider = provider,
                remoteId = uploadedItem["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                remotePath = "$folderDisplay/$actualFileName",
                fileName = actualFileName,
                sizeBytes = pdfFile.length(),
                resolvedFolderId = resolvedFolder?.id.orEmpty(),
                resolvedFolderName = resolvedFolder?.name.orEmpty()
            )
        }
    }

    private fun buildItemPathSegment(folder: CloudFolder?, safeName: String): String {
        return if (folder != null && folder.id.isNotBlank()) {
            "/me/drive/items/${encodePathSegment(folder.id)}:/${encodePathSegment(safeName)}:"
        } else {
            "/me/drive/root:/${encodePathSegment(safeName)}:"
        }
    }

    private suspend fun uploadViaSession(
        accessToken: String,
        itemPathSegment: String,
        pdfFile: File
    ): JsonObject {
        val sessionBody = buildJsonObject {
            putJsonObject("item") {
                put("@microsoft.graph.conflictBehavior", "rename")
            }
        }.toString()
        val sessionReq = Request.Builder()
            .url("$graphBaseUrl$itemPathSegment/createUploadSession")
            .header("Authorization", "Bearer $accessToken")
            .post(sessionBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val sessionResp = executeForBody(sessionReq, "Không thể tạo phiên tải lên OneDrive")
        val uploadUrl = json.parseToJsonElement(sessionResp).jsonObject["uploadUrl"]
            ?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: throw CloudApiException(500, "OneDrive không trả về uploadUrl.")

        val totalLen = pdfFile.length()
        val safeChunkSize = chunkSizeBytes.coerceAtLeast(1)
        var offset = 0L
        var lastBody = "{}"

        RandomAccessFile(pdfFile, "r").use { raf ->
            while (offset < totalLen) {
                val len = minOf(safeChunkSize.toLong(), totalLen - offset).toInt()
                val bytes = ByteArray(len)
                raf.seek(offset)
                raf.readFully(bytes)
                val endByte = offset + len - 1L
                val putReq = Request.Builder()
                    .url(uploadUrl)
                    .header("Content-Range", "bytes $offset-$endByte/$totalLen")
                    .header("Content-Type", OCTET_STREAM_MIME_TYPE)
                    .put(bytes.toRequestBody(OCTET_STREAM_MEDIA_TYPE))
                    .build()
                lastBody = executeForBody(putReq, "Tải phần dữ liệu OneDrive thất bại")
                offset += len
            }
        }
        return runCatching { json.parseToJsonElement(lastBody).jsonObject }.getOrDefault(buildJsonObject {})
    }

    private suspend fun executeForBody(request: Request, errorPrefix: String): String {
        httpClient.awaitResponse(request).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val hint = if (response.code == 401) {
                    "Phiên đăng nhập OneDrive đã hết hạn."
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

    private fun encodePathSegment(raw: String): String {
        return URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
    }

    @Serializable
    private data class MsTokenResponse(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        @SerialName("token_type") val tokenType: String? = null
    )

    companion object {
        const val DEFAULT_GRAPH_BASE_URL = "https://graph.microsoft.com/v1.0"
        const val DEFAULT_TOKEN_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/token"
        private const val DEFAULT_CHUNK_SIZE_BYTES = 320 * 1024 * 8 // 2.5 MiB, bội số 320 KiB theo chuẩn MS Graph
        private const val MAX_PAGINATION_PAGES = 50
        private const val OCTET_STREAM_MIME_TYPE = "application/octet-stream"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = OCTET_STREAM_MIME_TYPE.toMediaType()
    }
}
