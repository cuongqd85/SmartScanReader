package com.smartscan.reader.domain.cloud

import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException

enum class CloudProviderType(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val redirectPath: String,
    val defaultFolderName: String,
    val scopeSummary: String,
    val oauthScopes: List<String>,
    val usesOAuth: Boolean = true
) {
    GOOGLE_DRIVE(
        id = "gdrive",
        displayName = "Google Drive",
        shortLabel = "Drive",
        redirectPath = "gdrive",
        defaultFolderName = "SmartScan Reader",
        scopeSummary = "drive.file (chỉ truy cập tệp do ứng dụng tạo)",
        oauthScopes = listOf("https://www.googleapis.com/auth/drive.file")
    ),
    ONEDRIVE(
        id = "onedrive",
        displayName = "OneDrive",
        shortLabel = "OneDrive",
        redirectPath = "onedrive",
        defaultFolderName = "SmartScan Reader",
        scopeSummary = "Files.ReadWrite, offline_access",
        oauthScopes = listOf("Files.ReadWrite", "offline_access", "User.Read")
    ),
    DROPBOX(
        id = "dropbox",
        displayName = "Dropbox",
        shortLabel = "Dropbox",
        redirectPath = "dropbox",
        defaultFolderName = "SmartScan Reader",
        scopeSummary = "files.content.write, files.metadata.read",
        oauthScopes = listOf("files.content.write", "files.metadata.read", "account_info.read")
    ),
    WEBDAV(
        id = "webdav",
        displayName = "WebDAV (NAS / Nextcloud)",
        shortLabel = "WebDAV",
        redirectPath = "webdav",
        defaultFolderName = "SmartScan Reader",
        scopeSummary = "Nextcloud, Synology NAS, Paperless-ngx, OwnCloud",
        oauthScopes = emptyList(),
        usesOAuth = false
    );

    companion object {
        fun fromId(raw: String?): CloudProviderType? {
            if (raw.isNullOrBlank()) return null
            val clean = raw.trim().lowercase()
            return entries.firstOrNull { it.id == clean || it.redirectPath == clean || it.name.equals(clean, ignoreCase = true) }
        }
    }
}

@Serializable
data class CloudAccountConfig(
    val provider: CloudProviderType,
    val clientId: String = "",
    val encryptedAccessToken: String = "",
    val encryptedRefreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val accountLabel: String = "",
    val defaultFolderId: String = "",
    val defaultFolderName: String = "",
    val serverUrl: String = "",
    val username: String = "",
    val encryptedPassword: String = "",
    val enabled: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val lastError: String = ""
) {
    val isConnected: Boolean
        get() = if (provider == CloudProviderType.WEBDAV) {
            enabled && serverUrl.isNotBlank()
        } else {
            enabled && (encryptedAccessToken.isNotBlank() || encryptedRefreshToken.isNotBlank())
        }

    val displayFolderLabel: String
        get() = when {
            defaultFolderName.isNotBlank() -> defaultFolderName
            provider == CloudProviderType.WEBDAV -> "/ (Thư mục gốc WebDAV)"
            provider == CloudProviderType.DROPBOX -> "/${provider.defaultFolderName}"
            else -> "Thư mục gốc"
        }

    fun toTargetFolder(): CloudFolder? {
        if (defaultFolderId.isBlank() && defaultFolderName.isBlank()) return null
        if (provider == CloudProviderType.WEBDAV && defaultFolderName.trim() == "/") return null
        return CloudFolder(
            id = defaultFolderId,
            name = defaultFolderName.ifBlank { provider.defaultFolderName },
            path = when (provider) {
                CloudProviderType.DROPBOX, CloudProviderType.WEBDAV ->
                    defaultFolderId.ifBlank { "/${defaultFolderName.trimStart('/')}" }
                else -> defaultFolderName
            }
        )
    }
}

@Serializable
data class CloudFolder(
    val id: String,
    val name: String,
    val path: String = ""
)

@Serializable
data class CloudTokenBundle(
    val accessToken: String,
    val refreshToken: String = "",
    val expiresInSeconds: Long = 3600L,
    val tokenType: String = "Bearer",
    val accountHint: String = ""
)

@Serializable
data class CloudUploadResult(
    val provider: CloudProviderType,
    val remoteId: String,
    val remotePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val resolvedFolderId: String = "",
    val resolvedFolderName: String = ""
)

@Serializable
data class PendingOAuthSession(
    val provider: CloudProviderType,
    val clientId: String,
    val redirectUri: String,
    val state: String,
    val encryptedCodeVerifier: String,
    val createdAtMs: Long,
    val isByokClientId: Boolean = false
)

@Serializable
data class CloudUploadTask(
    val id: String,
    val documentId: String,
    val documentTitle: String,
    val filePath: String,
    val fileName: String,
    val provider: CloudProviderType,
    val folderId: String = "",
    val folderName: String = "",
    val deleteFileAfterUpload: Boolean = false,
    val attemptCount: Int = 0,
    val maxAttempts: Int = 3,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastError: String = "",
    val status: String = STATUS_PENDING
) {
    fun targetFolderOrNull(): CloudFolder? {
        if (folderId.isBlank() && folderName.isBlank()) return null
        if (provider == CloudProviderType.WEBDAV && folderName.trim() == "/") return null
        return CloudFolder(
            id = folderId,
            name = folderName.ifBlank { provider.defaultFolderName },
            path = if (provider == CloudProviderType.DROPBOX || provider == CloudProviderType.WEBDAV) {
                folderId.ifBlank { "/${folderName.trimStart('/')}" }
            } else {
                folderName
            }
        )
    }

    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_UPLOADING = "UPLOADING"
        const val STATUS_FAILED = "FAILED"
    }
}

class CloudApiException(
    val statusCode: Int,
    message: String,
    val isAuthError: Boolean = statusCode == 401,
    val isRetryable: Boolean = statusCode in setOf(408, 429, 500, 502, 503, 504),
    cause: Throwable? = null
) : IOException(message, cause)

interface CloudConnector {
    val provider: CloudProviderType

    suspend fun exchangeAuthCode(
        clientId: String,
        code: String,
        codeVerifier: String,
        redirectUri: String
    ): Result<CloudTokenBundle>

    suspend fun refreshAccessToken(
        clientId: String,
        refreshToken: String
    ): Result<CloudTokenBundle>

    suspend fun fetchAccountLabel(accessToken: String): Result<String>

    suspend fun listFolders(
        accessToken: String,
        parentId: String? = null
    ): Result<List<CloudFolder>>

    suspend fun ensureFolder(
        accessToken: String,
        folderName: String
    ): Result<CloudFolder>

    suspend fun uploadPdf(
        accessToken: String,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult>
}

data class CloudOAuthGuide(
    val provider: CloudProviderType,
    val title: String,
    val consoleName: String,
    val consoleUrl: String,
    val redirectUri: String,
    val steps: List<String>,
    val note: String
)

object CloudOAuthGuides {
    fun forProvider(provider: CloudProviderType): CloudOAuthGuide {
        val redirect = OAuthPkceHelper.buildRedirectUri(provider)
        return when (provider) {
            CloudProviderType.GOOGLE_DRIVE -> CloudOAuthGuide(
                provider = provider,
                title = "Thiết lập Google Drive OAuth 2.0",
                consoleName = "Google Cloud Console",
                consoleUrl = "https://console.cloud.google.com/apis/credentials",
                redirectUri = redirect,
                steps = listOf(
                    "Mở Google Cloud Console → tạo Project mới (hoặc chọn Project sẵn có) → bật Google Drive API.",
                    "Vào OAuth consent screen → chọn External → điền tên app & email của bạn → thêm scope `drive.file` và thêm email vào Test users.",
                    "Vào Credentials → Create Credentials → OAuth client ID → Application type: Android (hoặc Desktop/Custom URI scheme hỗ trợ PKCE), package `com.smartscan.reader`, điền Redirect URI bên dưới nếu được yêu cầu.",
                    "Sao chép Client ID dán vào ô bên dưới (hoặc khai báo `SMARTSCAN_GDRIVE_CLIENT_ID` trong `local.properties` lúc build) rồi bấm Kết nối."
                ),
                note = "Mẹo nhanh: Nếu chưa muốn tạo Client ID, bạn vẫn lưu thẳng vào Google Drive bằng Lớp 1 (Bộ chọn tệp SAF) mà không cần OAuth!"
            )

            CloudProviderType.ONEDRIVE -> CloudOAuthGuide(
                provider = provider,
                title = "Thiết lập OneDrive (Microsoft Entra ID)",
                consoleName = "Azure App Registrations",
                consoleUrl = "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade",
                redirectUri = redirect,
                steps = listOf(
                    "Mở Azure Portal → App registrations → New registration.",
                    "Chọn loại tài khoản: Personal Microsoft accounts & Work/School (hoặc Accounts in any organizational directory and personal Microsoft accounts).",
                    "Tại mục Redirect URI → chọn Public client/native (mobile & desktop) và dán đúng URI bên dưới.",
                    "Vào API permissions → thêm Microsoft Graph Delegated: `Files.ReadWrite`, `offline_access`, `User.Read` rồi sao chép Application (client) ID dán vào app."
                ),
                note = "OneDrive sử dụng PKCE thuần không cần Client Secret — chỉ cần đúng Client ID và Redirect URI."
            )

            CloudProviderType.DROPBOX -> CloudOAuthGuide(
                provider = provider,
                title = "Thiết lập Dropbox App (API v2)",
                consoleName = "Dropbox App Console",
                consoleUrl = "https://www.dropbox.com/developers/apps",
                redirectUri = redirect,
                steps = listOf(
                    "Mở Dropbox App Console → Create app → chọn Scoped access → Full Dropbox (hoặc App folder).",
                    "Ở tab Permissions → bật `files.content.write`, `files.metadata.read` và `account_info.read` → bấm Submit.",
                    "Ở tab Settings → mục Redirect URIs → dán đúng Redirect URI bên dưới rồi bấm Add.",
                    "Sao chép App key dán vào ô Client ID trong SmartScan Reader rồi bấm Kết nối."
                ),
                note = "Dropbox hỗ trợ tốt OAuth 2.0 PKCE + refresh token (`token_access_type=offline`), thiết lập 1 lần dùng lâu dài."
            )

            CloudProviderType.WEBDAV -> CloudOAuthGuide(
                provider = provider,
                title = "Hướng dẫn kết nối WebDAV (Nextcloud / NAS / Paperless-ngx)",
                consoleName = "Máy chủ WebDAV cá nhân / doanh nghiệp",
                consoleUrl = "https://docs.nextcloud.com/server/latest/user_manual/en/files/access_webdav.html",
                redirectUri = "https://<domain>/remote.php/dav/files/<username>/",
                steps = listOf(
                    "Nextcloud / OwnCloud: dùng URL `https://<domain>/remote.php/dav/files/<username>/` và tạo **App Password** trong Settings → Security.",
                    "Synology NAS: bật gói **WebDAV Server** (cổng HTTPS `5006`), nhập `https://<ip-hoac-ddns>:5006/<shared-folder>/` kèm tài khoản DSM.",
                    "Paperless-ngx (thư mục consume qua Nginx/Rclone/WebDAV): nhập thẳng URL WebDAV trỏ vào thư mục `consume` và đặt Thư mục đích là `/` để Paperless tự động lập chỉ mục ngay khi đẩy PDF.",
                    "Mật khẩu WebDAV được mã hóa an toàn bằng **Android Keystore (AES-256-GCM)** ngay trên thiết bị."
                ),
                note = "Mẹo bảo mật: Ưu tiên dùng `https://` và mật khẩu ứng dụng riêng (App Password) thay vì mật khẩu quản trị chính."
            )
        }
    }
}

object CloudFileNameHelper {
    private val INVALID_FILE_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")
    private val MULTI_SPACE = Regex("""\s+""")

    /**
     * Chuẩn hóa tên file PDF giữ nguyên khoảng trắng tự nhiên phần trích yếu sau `_`
     * (ví dụ: `261221_QD_125_Phe duyet du an.pdf`), loại bỏ ký tự cấm của hệ thống tệp/Cloud.
     */
    fun buildSafePdfFileName(
        documentTitle: String,
        suffix: String = "",
        maxBaseLength: Int = 80
    ): String {
        val raw = documentTitle.trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(INVALID_FILE_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim(' ', '.', '_', '-')
            .take(maxBaseLength)
            .ifBlank { "SmartScan_Document" }
        val cleanSuffix = suffix.trim()
            .replace(INVALID_FILE_CHARS, "")
        return "$raw$cleanSuffix.pdf"
    }

    fun resolveUniqueFileName(
        desiredFileName: String,
        existingNames: Collection<String>
    ): String {
        val normalizedExisting = existingNames.map { it.lowercase() }.toSet()
        if (desiredFileName.lowercase() !in normalizedExisting) return desiredFileName

        val dotIdx = desiredFileName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredFileName.substring(0, dotIdx) else desiredFileName
        val ext = if (dotIdx > 0) desiredFileName.substring(dotIdx) else ""
        var counter = 1
        while (counter < 10_000) {
            val candidate = "$base ($counter)$ext"
            if (candidate.lowercase() !in normalizedExisting) return candidate
            counter++
        }
        return "${base}_${System.currentTimeMillis()}$ext"
    }

    fun buildSafeFileName(
        rawName: String,
        maxBaseLength: Int = 80,
        fallback: String = "SmartScan_File"
    ): String {
        val cleaned = rawName.trim()
            .replace(INVALID_FILE_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim(' ', '.', '_')
        if (cleaned.isEmpty()) return fallback
        val dotIdx = cleaned.lastIndexOf('.')
        return if (dotIdx > 0 && dotIdx < cleaned.lastIndex) {
            val base = cleaned.substring(0, dotIdx).trim(' ', '.', '_').take(maxBaseLength).ifBlank { fallback }
            val ext = cleaned.substring(dotIdx)
            "$base$ext"
        } else {
            cleaned.take(maxBaseLength).ifBlank { fallback }
        }
    }

    fun escapeDropboxHeaderJson(rawJson: String): String {
        val sb = StringBuilder(rawJson.length + 16)
        rawJson.forEach { ch ->
            if (ch.code < 0x20 || ch.code >= 0x7F) {
                sb.append("\\u")
                sb.append(ch.code.toString(16).padStart(4, '0'))
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
