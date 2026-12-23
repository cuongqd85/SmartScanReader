package com.smartscan.reader.domain.cloud

import com.smartscan.reader.data.remote.SharedHttpClient
import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Kết nối WebDAV thuần Kotlin dựa trên `OkHttpClient` dùng chung (0 KB thư viện ngoài):
 * tương thích Nextcloud, OwnCloud, Synology NAS WebDAV Server, Paperless-ngx consume folder, Caddy/Nginx WebDAV.
 */
class WebDavConnector(
    private val httpClient: OkHttpClient = SharedHttpClient.forCloud()
) {
    suspend fun testConnection(
        serverUrl: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeServerUrl(serverUrl)
            val targetUrl = joinWebDavUrl(baseUrl, trailingSlash = true)
            val propfindReq = buildAuthenticatedRequest(targetUrl, username, password)
                .method("PROPFIND", PROPFIND_MINIMAL_XML.toRequestBody(XML_MEDIA_TYPE))
                .header("Depth", "0")
                .build()

            httpClient.awaitResponse(propfindReq).use { response ->
                val code = response.code
                when {
                    code == 207 || code in 200..299 -> {
                        val hostLabel = extractHostLabel(baseUrl)
                        return@withContext Result.success(
                            if (username.isNotBlank()) "$username@$hostLabel" else hostLabel
                        )
                    }
                    code == 405 -> {
                        // Một số reverse-proxy WebDAV tối giản chặn PROPFIND nhưng hỗ trợ OPTIONS/PUT.
                        val optReq = buildAuthenticatedRequest(targetUrl, username, password)
                            .method("OPTIONS", null)
                            .build()
                        httpClient.awaitResponse(optReq).use { optResp ->
                            if (optResp.isSuccessful) {
                                val hostLabel = extractHostLabel(baseUrl)
                                return@withContext Result.success(
                                    if (username.isNotBlank()) "$username@$hostLabel" else hostLabel
                                )
                            }
                            throw mapWebDavError(optResp.code, "Kiểm tra kết nối WebDAV")
                        }
                    }
                    else -> throw mapWebDavError(code, "Kiểm tra kết nối WebDAV")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun listSubfolders(
        serverUrl: String,
        username: String,
        password: String,
        parentRelativePath: String = ""
    ): Result<List<CloudFolder>> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeServerUrl(serverUrl)
            val targetUrl = joinWebDavUrl(baseUrl, parentRelativePath, trailingSlash = true)
            val request = buildAuthenticatedRequest(targetUrl, username, password)
                .method("PROPFIND", PROPFIND_MINIMAL_XML.toRequestBody(XML_MEDIA_TYPE))
                .header("Depth", "1")
                .build()

            httpClient.awaitResponse(request).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code != 207 && !response.isSuccessful) {
                    throw mapWebDavError(response.code, "Tải danh sách thư mục WebDAV")
                }
                val basePath = runCatching { URI(targetUrl).rawPath.orEmpty().trimEnd('/') }.getOrDefault("")
                Result.success(parsePropfindFolders(body, basePath))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun ensureFolder(
        serverUrl: String,
        username: String,
        password: String,
        folderPath: String
    ): Result<CloudFolder> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeServerUrl(serverUrl)
            val segments = splitCleanSegments(folderPath)
            if (segments.isEmpty()) {
                return@withContext Result.success(
                    CloudFolder(id = "/", name = "/", path = "/")
                )
            }

            val accumulated = mutableListOf<String>()
            for (seg in segments) {
                accumulated += seg
                val currentRel = accumulated.joinToString("/")
                val colUrl = joinWebDavUrl(baseUrl, currentRel, trailingSlash = true)
                ensureSingleCollection(colUrl, username, password)
            }
            val fullRel = segments.joinToString("/")
            Result.success(
                CloudFolder(
                    id = "/$fullRel",
                    name = fullRel,
                    path = "/$fullRel"
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun uploadPdf(
        serverUrl: String,
        username: String,
        password: String,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult> = withContext(Dispatchers.IO) {
        try {
            require(pdfFile.exists() && pdfFile.length() > 0L) {
                "Tệp PDF nguồn không tồn tại hoặc đang rỗng."
            }
            val baseUrl = normalizeServerUrl(serverUrl)
            val safeName = CloudFileNameHelper.buildSafePdfFileName(remoteFileName)
            val rawFolderRel = targetFolder?.path?.ifBlank { targetFolder.name }.orEmpty().trim()
            val folderSegments = splitCleanSegments(rawFolderRel)

            if (folderSegments.isNotEmpty()) {
                ensureFolder(baseUrl, username, password, folderSegments.joinToString("/")).getOrThrow()
            }

            val relativeFilePath = if (folderSegments.isEmpty()) {
                safeName
            } else {
                folderSegments.joinToString("/") + "/" + safeName
            }
            val fileUrl = joinWebDavUrl(baseUrl, relativeFilePath, trailingSlash = false)
            val streamingBody = createStreamingFileBody(pdfFile, PDF_MEDIA_TYPE)
            val putRequest = buildAuthenticatedRequest(fileUrl, username, password)
                .put(streamingBody)
                .build()

            httpClient.awaitResponse(putRequest).use { response ->
                if (!isPutSuccessStatus(response.code)) {
                    throw mapWebDavError(response.code, "Tải tệp lên WebDAV")
                }
                val displayRemotePath = "/" + relativeFilePath.trimStart('/')
                val folderDisplay = if (folderSegments.isEmpty()) "/" else folderSegments.joinToString("/")
                Result.success(
                    CloudUploadResult(
                        provider = CloudProviderType.WEBDAV,
                        remoteId = fileUrl,
                        remotePath = displayRemotePath,
                        fileName = safeName,
                        sizeBytes = pdfFile.length(),
                        resolvedFolderId = if (folderSegments.isEmpty()) "/" else "/$folderDisplay",
                        resolvedFolderName = folderDisplay
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private suspend fun ensureSingleCollection(
        collectionUrl: String,
        username: String,
        password: String
    ) {
        val mkcolReq = buildAuthenticatedRequest(collectionUrl, username, password)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        httpClient.awaitResponse(mkcolReq).use { response ->
            val code = response.code
            if (isMkcolCreatedOrExistsStatus(code)) {
                return
            }
            throw mapWebDavError(code, "Tạo thư mục WebDAV")
        }
    }

    private fun buildAuthenticatedRequest(
        url: String,
        username: String,
        password: String
    ): Request.Builder {
        val builder = try {
            Request.Builder().url(url)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("URL máy chủ WebDAV không hợp lệ: $url", e)
        }
        buildBasicAuthHeader(username, password)?.let { authHeader ->
            builder.header("Authorization", authHeader)
        }
        return builder
    }

    companion object {
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val PDF_MEDIA_TYPE = "application/pdf".toMediaType()
        private const val STREAM_CHUNK_BYTES = 16 * 1024

        private const val PROPFIND_MINIMAL_XML =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""

        private val RESPONSE_BLOCK_REGEX = Regex(
            """<(?:\w+:)?response\b[^>]*>(.*?)</(?:\w+:)?response>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val HREF_TAG_REGEX = Regex(
            """<(?:\w+:)?href\b[^>]*>(.*?)</(?:\w+:)?href>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val COLLECTION_TAG_REGEX = Regex(
            """<(?:\w+:)?collection\b[^>]*/?>""",
            RegexOption.IGNORE_CASE
        )

        fun normalizeServerUrl(rawUrl: String): String {
            val clean = rawUrl.trim()
            require(clean.isNotEmpty()) { "Vui lòng nhập URL máy chủ WebDAV." }
            require(
                clean.startsWith("https://", ignoreCase = true) ||
                    clean.startsWith("http://", ignoreCase = true)
            ) {
                "URL WebDAV phải bắt đầu bằng https:// hoặc http://."
            }
            val parsed = runCatching { URI(clean) }.getOrNull()
            require(parsed != null && !parsed.host.isNullOrBlank()) {
                "URL máy chủ WebDAV không hợp lệ: $clean"
            }
            return clean.trimEnd('/')
        }

        fun splitCleanSegments(rawPath: String): List<String> {
            return rawPath.trim()
                .replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
        }

        fun encodePathSegment(segment: String): String {
            return URLEncoder.encode(segment, "UTF-8")
                .replace("+", "%20")
                .replace("%7E", "~")
        }

        fun joinWebDavUrl(
            baseUrl: String,
            relativePath: String = "",
            trailingSlash: Boolean = false
        ): String {
            val normalizedBase = normalizeServerUrl(baseUrl)
            val segments = splitCleanSegments(relativePath)
            val encodedRel = segments.joinToString("/") { encodePathSegment(it) }
            val combined = if (encodedRel.isEmpty()) {
                normalizedBase
            } else {
                "$normalizedBase/$encodedRel"
            }
            return if (trailingSlash) "$combined/" else combined
        }

        fun buildBasicAuthHeader(username: String, password: String): String? {
            require(username.none { it == '\r' || it == '\n' || it == ':' }) {
                "Tên đăng nhập WebDAV không được chứa dấu ':' hoặc ký tự xuống dòng."
            }
            require(password.none { it == '\r' || it == '\n' }) {
                "Mật khẩu WebDAV không được chứa ký tự xuống dòng."
            }
            val cleanUser = username.trim()
            if (cleanUser.isEmpty() && password.isEmpty()) return null
            val rawPair = "$cleanUser:$password".toByteArray(StandardCharsets.UTF_8)
            val encoded = Base64.getEncoder().encodeToString(rawPair)
            return "Basic $encoded"
        }

        /**
         * Theo RFC 4918 §9.3.1:
         * - `201 Created` (hoặc `200`/`204` trên một số server): tạo thư mục thành công.
         * - `405 Method Not Allowed` / `301` / `302`: thư mục đã tồn tại sẵn trên máy chủ WebDAV -> coi là thành công!
         */
        fun isMkcolCreatedOrExistsStatus(statusCode: Int): Boolean {
            return statusCode in 200..299 || statusCode == 405 || statusCode == 301 || statusCode == 302
        }

        fun isPutSuccessStatus(statusCode: Int): Boolean {
            return statusCode == 200 || statusCode == 201 || statusCode == 204
        }

        internal fun parsePropfindFolders(
            xmlBody: String,
            parentRawPath: String
        ): List<CloudFolder> {
            if (xmlBody.isBlank()) return emptyList()
            val normalizedParent = parentRawPath.trimEnd('/')
            val folders = mutableListOf<CloudFolder>()

            RESPONSE_BLOCK_REGEX.findAll(xmlBody).forEach { match ->
                val block = match.groupValues[1]
                if (!COLLECTION_TAG_REGEX.containsMatchIn(block)) return@forEach
                val rawHref = HREF_TAG_REGEX.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                if (rawHref.isEmpty()) return@forEach
                val hrefPath = runCatching {
                    if (rawHref.startsWith("http://", true) || rawHref.startsWith("https://", true)) {
                        URI(rawHref).rawPath.orEmpty()
                    } else {
                        rawHref
                    }
                }.getOrDefault(rawHref).trimEnd('/')

                if (hrefPath.isEmpty() || hrefPath.equals(normalizedParent, ignoreCase = false)) {
                    return@forEach
                }
                val lastRawSeg = hrefPath.substringAfterLast('/').trim()
                if (lastRawSeg.isEmpty()) return@forEach
                val decodedName = runCatching {
                    URLDecoder.decode(lastRawSeg.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(lastRawSeg).trim()
                if (decodedName.isNotEmpty() && !decodedName.startsWith(".")) {
                    folders += CloudFolder(
                        id = "/$decodedName",
                        name = decodedName,
                        path = "/$decodedName"
                    )
                }
            }
            return folders.distinctBy { it.name.lowercase() }.sortedBy { it.name.lowercase() }
        }

        internal fun mapWebDavError(code: Int, actionLabel: String): CloudApiException {
            val message = when (code) {
                401 -> "$actionLabel thất bại (401): Sai tên đăng nhập hoặc mật khẩu WebDAV."
                403 -> "$actionLabel bị từ chối (403): Tài khoản WebDAV không có quyền ghi vào đường dẫn này."
                404 -> "$actionLabel thất bại (404): Đường dẫn WebDAV không tồn tại. Hãy kiểm tra lại URL (ví dụ Nextcloud cần /remote.php/dav/files/<user>/)."
                409 -> "$actionLabel xung đột đường dẫn (409): Thư mục cha trên máy chủ WebDAV chưa tồn tại."
                413 -> "$actionLabel thất bại (413): Tệp PDF vượt quá giới hạn kích thước tải lên của máy chủ."
                507 -> "$actionLabel thất bại (507): Máy chủ WebDAV / NAS đã hết dung lượng lưu trữ."
                in 500..599 -> "$actionLabel tạm lỗi từ máy chủ WebDAV ($code). Sẽ tự động thử lại."
                else -> "$actionLabel thất bại (HTTP $code)."
            }
            return CloudApiException(
                statusCode = code,
                message = message,
                isAuthError = code == 401 || code == 403,
                isRetryable = code in setOf(408, 429, 500, 502, 503, 504)
            )
        }

        private fun extractHostLabel(baseUrl: String): String {
            return runCatching {
                val uri = URI(baseUrl)
                if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host.orEmpty()
            }.getOrDefault(baseUrl).ifBlank { "WebDAV" }
        }

        private fun createStreamingFileBody(file: File, mediaType: MediaType): RequestBody {
            return object : RequestBody() {
                override fun contentType(): MediaType = mediaType
                override fun contentLength(): Long = file.length()
                override fun writeTo(sink: BufferedSink) {
                    file.inputStream().use { input ->
                        val buffer = ByteArray(STREAM_CHUNK_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            sink.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }
}
