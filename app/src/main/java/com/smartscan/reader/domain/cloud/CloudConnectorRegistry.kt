package com.smartscan.reader.domain.cloud

import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.SecretCipher
import com.smartscan.reader.data.local.SettingsDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Trung tâm điều phối 3 connector Cloud (Google Drive, OneDrive, Dropbox),
 * tự động resolve Client ID (BYOK trong Cài đặt ưu tiên trước BuildConfig),
 * làm mới access token hết hạn an toàn bằng Mutex riêng cho từng hãng,
 * kiểm tra TTL 15 phút cho phiên OAuth và chống trộn token giữa các tài khoản.
 */
class CloudConnectorRegistry(
    private val googleDriveConnector: CloudConnector = GoogleDriveConnector(),
    private val oneDriveConnector: CloudConnector = OneDriveConnector(),
    private val dropboxConnector: CloudConnector = DropboxConnector(),
    private val webDavConnector: WebDavConnector = WebDavConnector(),
    private val settingsDataStore: SettingsDataStore,
    private val secretCipher: SecretCipher = settingsDataStore.secretCipher,
    private val buildConfigClientIdProvider: (CloudProviderType) -> String = { provider ->
        when (provider) {
            CloudProviderType.GOOGLE_DRIVE -> BuildConfig.GDRIVE_OAUTH_CLIENT_ID
            CloudProviderType.ONEDRIVE -> BuildConfig.ONEDRIVE_OAUTH_CLIENT_ID
            CloudProviderType.DROPBOX -> BuildConfig.DROPBOX_OAUTH_CLIENT_ID
            CloudProviderType.WEBDAV -> ""
        }
    },
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val providerMutexes: Map<CloudProviderType, Mutex> =
        CloudProviderType.entries.associateWith { Mutex() }

    private val _authEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val authEvents: SharedFlow<String> = _authEvents.asSharedFlow()

    fun connectorFor(provider: CloudProviderType): CloudConnector = when (provider) {
        CloudProviderType.GOOGLE_DRIVE -> googleDriveConnector
        CloudProviderType.ONEDRIVE -> oneDriveConnector
        CloudProviderType.DROPBOX -> dropboxConnector
        CloudProviderType.WEBDAV -> error("WebDAV sử dụng WebDavConnector trực tiếp.")
    }

    fun resolveClientId(provider: CloudProviderType, account: CloudAccountConfig?): String {
        val byok = account?.clientId?.trim().orEmpty()
        if (byok.isNotEmpty()) return byok
        return buildConfigClientIdProvider(provider).trim()
    }

    fun hasBuildConfigClientId(provider: CloudProviderType): Boolean {
        return buildConfigClientIdProvider(provider).isNotBlank()
    }

    suspend fun beginOAuth(
        provider: CloudProviderType,
        byokClientIdOverride: String? = null
    ): Result<OAuthPkceRequest> = try {
        val settings = settingsDataStore.getSettings()
        val existing = settings.cloudAccounts.firstOrNull { it.provider == provider }
        val byokOverride = byokClientIdOverride?.trim().orEmpty()
        val existingByok = existing?.clientId?.trim().orEmpty()
        val isByok = byokOverride.isNotEmpty() || existingByok.isNotEmpty()
        val resolvedClientId = byokOverride
            .ifEmpty { existingByok }
            .ifEmpty { buildConfigClientIdProvider(provider).trim() }

        require(resolvedClientId.isNotEmpty()) {
            "Chưa có OAuth Client ID cho ${provider.displayName}. Hãy nhập Client ID hoặc xem hướng dẫn thiết lập 1 lần."
        }
        val pkce = OAuthPkceHelper.createPkceRequest(provider = provider, clientId = resolvedClientId)
        val session = PendingOAuthSession(
            provider = provider,
            clientId = resolvedClientId,
            redirectUri = pkce.redirectUri,
            state = pkce.state,
            encryptedCodeVerifier = secretCipher.encryptIfNeeded(pkce.codeVerifier),
            createdAtMs = clock(),
            isByokClientId = isByok
        )
        settingsDataStore.setPendingOAuthSession(session)
        // Chỉ lưu Client ID vào CloudAccountConfig khi người dùng nhập BYOK (không đóng băng BuildConfig ID).
        if (byokOverride.isNotEmpty()) {
            settingsDataStore.mutateCloudAccount(provider) { current ->
                current.copy(clientId = byokOverride)
            }
        }
        Result.success(pkce)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        Result.failure(err)
    }

    suspend fun handleOAuthRedirect(rawRedirectUri: String): Result<CloudAccountConfig> {
        val parsed = OAuthPkceHelper.parseRedirectUri(rawRedirectUri)
        if (parsed is OAuthRedirectResult.Failure) {
            settingsDataStore.setPendingOAuthSession(null)
            val msg = parsed.description
            _authEvents.tryEmit(msg)
            return Result.failure(IllegalStateException(msg))
        }
        parsed as OAuthRedirectResult.Success

        return providerMutexes.getValue(parsed.provider).withLock {
            val pending = settingsDataStore.getSettings().pendingOAuthSession
                ?: run {
                    val msg = "Không tìm thấy phiên đăng nhập OAuth đang chờ cho ${parsed.provider.displayName}."
                    _authEvents.tryEmit(msg)
                    return@withLock Result.failure(IllegalStateException(msg))
                }

            val ageMs = clock() - pending.createdAtMs
            if (pending.createdAtMs <= 0L || ageMs < 0L || ageMs > PENDING_OAUTH_TTL_MS) {
                settingsDataStore.setPendingOAuthSession(null)
                val msg = "Phiên đăng nhập OAuth cho ${parsed.provider.displayName} đã hết hạn (quá 15 phút). Vui lòng kết nối lại."
                _authEvents.tryEmit(msg)
                return@withLock Result.failure(IllegalStateException(msg))
            }

            if (pending.provider != parsed.provider ||
                !OAuthPkceHelper.validateState(pending.state, parsed.state)
            ) {
                settingsDataStore.setPendingOAuthSession(null)
                val msg = "Xác thực bảo mật OAuth (state) không khớp. Vui lòng thử kết nối lại."
                _authEvents.tryEmit(msg)
                return@withLock Result.failure(SecurityException(msg))
            }

            val codeVerifier = secretCipher.decrypt(pending.encryptedCodeVerifier)
            if (codeVerifier.isBlank()) {
                settingsDataStore.setPendingOAuthSession(null)
                val msg = "Không giải mã được code_verifier OAuth. Vui lòng thử kết nối lại."
                _authEvents.tryEmit(msg)
                return@withLock Result.failure(IllegalStateException(msg))
            }

            val connector = connectorFor(parsed.provider)
            val tokenResult = connector.exchangeAuthCode(
                clientId = pending.clientId,
                code = parsed.code,
                codeVerifier = codeVerifier,
                redirectUri = pending.redirectUri
            )
            settingsDataStore.setPendingOAuthSession(null)

            val bundle = tokenResult.getOrElse { err ->
                val msg = err.message ?: "Đổi mã OAuth ${parsed.provider.displayName} thất bại."
                _authEvents.tryEmit(msg)
                return@withLock Result.failure(err)
            }

            val fetchedLabel = connector.fetchAccountLabel(bundle.accessToken)
                .getOrNull()
                ?.trim()
                .orEmpty()
            val label = fetchedLabel.ifBlank { parsed.provider.displayName }

            val defaultFolder = runCatching {
                connector.ensureFolder(bundle.accessToken, parsed.provider.defaultFolderName).getOrNull()
            }.getOrNull()

            val existing = settingsDataStore.getSettings().cloudAccounts
                .firstOrNull { it.provider == parsed.provider }
            val existingLabel = existing?.accountLabel?.trim().orEmpty()
            val isSameVerifiedAccount = existing != null &&
                fetchedLabel.isNotEmpty() &&
                existingLabel.isNotEmpty() &&
                fetchedLabel.equals(existingLabel, ignoreCase = true)

            // Không giữ lại encryptedRefreshToken cũ khi người dùng đăng nhập sang tài khoản khác
            // hoặc khi không xác minh được danh tính có trùng khớp tài khoản cũ hay không.
            val nextRefreshToken = when {
                bundle.refreshToken.isNotBlank() -> secretCipher.encryptIfNeeded(bundle.refreshToken)
                isSameVerifiedAccount -> existing.encryptedRefreshToken
                else -> ""
            }

            // Chỉ lưu clientId vào CloudAccountConfig nếu là BYOK.
            val nextClientId = if (pending.isByokClientId) {
                pending.clientId.ifBlank { existing?.clientId.orEmpty() }
            } else {
                existing?.clientId?.trim().orEmpty()
            }

            val nextFolderId = when {
                defaultFolder != null -> defaultFolder.id
                isSameVerifiedAccount -> existing.defaultFolderId
                else -> ""
            }
            val nextFolderName = when {
                defaultFolder != null -> defaultFolder.name
                isSameVerifiedAccount -> existing.defaultFolderName.ifBlank {
                    parsed.provider.defaultFolderName
                }
                else -> parsed.provider.defaultFolderName
            }

            val updated = CloudAccountConfig(
                provider = parsed.provider,
                clientId = nextClientId,
                encryptedAccessToken = secretCipher.encryptIfNeeded(bundle.accessToken),
                encryptedRefreshToken = nextRefreshToken,
                tokenExpiresAtMs = clock() + (bundle.expiresInSeconds.coerceAtLeast(60L) * 1000L),
                accountLabel = label,
                defaultFolderId = nextFolderId,
                defaultFolderName = nextFolderName,
                enabled = true,
                lastSyncedAtMs = clock(),
                lastError = ""
            )
            settingsDataStore.upsertCloudAccount(updated)
            _authEvents.tryEmit("Đã liên kết ${parsed.provider.displayName} ($label)!")
            Result.success(updated)
        }
    }

    suspend fun disconnect(provider: CloudProviderType) {
        providerMutexes.getValue(provider).withLock {
            settingsDataStore.mutateCloudAccount(provider) { existing ->
                CloudAccountConfig(
                    provider = provider,
                    clientId = existing.clientId,
                    serverUrl = if (provider == CloudProviderType.WEBDAV) existing.serverUrl else "",
                    username = if (provider == CloudProviderType.WEBDAV) existing.username else "",
                    defaultFolderName = if (provider == CloudProviderType.WEBDAV) existing.defaultFolderName else "",
                    enabled = false
                )
            }
        }
    }

    suspend fun saveAndVerifyWebDavAccount(
        serverUrl: String,
        username: String,
        rawPassword: String?,
        defaultFolderName: String
    ): Result<CloudAccountConfig> = providerMutexes.getValue(CloudProviderType.WEBDAV).withLock {
        try {
            val normalizedUrl = WebDavConnector.normalizeServerUrl(serverUrl)
            val cleanUser = username.trim()
            val existing = settingsDataStore.getSettings().cloudAccountFor(CloudProviderType.WEBDAV)
            val plainPassword = rawPassword ?: secretCipher.decrypt(existing.encryptedPassword)

            val hostLabel = webDavConnector.testConnection(
                serverUrl = normalizedUrl,
                username = cleanUser,
                password = plainPassword
            ).getOrThrow()

            val cleanFolder = defaultFolderName.trim()
            if (cleanFolder.isNotBlank() && cleanFolder != "/") {
                webDavConnector.ensureFolder(
                    serverUrl = normalizedUrl,
                    username = cleanUser,
                    password = plainPassword,
                    folderPath = cleanFolder
                ).getOrThrow()
            }

            val folderId = when {
                cleanFolder.isBlank() || cleanFolder == "/" -> "/"
                else -> "/${WebDavConnector.splitCleanSegments(cleanFolder).joinToString("/")}"
            }
            val folderDisplay = when {
                cleanFolder.isBlank() || cleanFolder == "/" -> "/"
                else -> WebDavConnector.splitCleanSegments(cleanFolder).joinToString("/")
            }

            val updated = CloudAccountConfig(
                provider = CloudProviderType.WEBDAV,
                serverUrl = normalizedUrl,
                username = cleanUser,
                encryptedPassword = secretCipher.encryptIfNeeded(plainPassword),
                accountLabel = hostLabel,
                defaultFolderId = folderId,
                defaultFolderName = folderDisplay,
                enabled = true,
                lastSyncedAtMs = clock(),
                lastError = ""
            )
            settingsDataStore.upsertCloudAccount(updated)
            Result.success(updated)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun testConnection(provider: CloudProviderType): Result<String> {
        if (provider == CloudProviderType.WEBDAV) {
            return withValidWebDavCredentials { account, plainPassword ->
                val label = webDavConnector.testConnection(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = plainPassword
                ).getOrThrow()
                val folders = webDavConnector.listSubfolders(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = plainPassword
                ).getOrDefault(emptyList())
                settingsDataStore.mutateCloudAccount(CloudProviderType.WEBDAV) { current ->
                    current.copy(accountLabel = label, lastError = "", lastSyncedAtMs = clock())
                }
                "Kết nối WebDAV tốt ($label • ${folders.size} thư mục con)"
            }
        }
        return withValidAccessToken(provider) { accessToken, connector ->
            val label = connector.fetchAccountLabel(accessToken).getOrThrow()
            val folders = connector.listFolders(accessToken).getOrThrow()
            settingsDataStore.mutateCloudAccount(provider) { current ->
                current.copy(accountLabel = label, lastError = "", lastSyncedAtMs = clock())
            }
            "Kết nối ${provider.displayName} tốt ($label • ${folders.size} thư mục)"
        }
    }

    suspend fun listFolders(provider: CloudProviderType): Result<List<CloudFolder>> {
        if (provider == CloudProviderType.WEBDAV) {
            return withValidWebDavCredentials { account, plainPassword ->
                val sub = webDavConnector.listSubfolders(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = plainPassword
                ).getOrThrow()
                listOf(CloudFolder(id = "/", name = "/ (Thư mục gốc WebDAV)", path = "/")) + sub
            }
        }
        return withValidAccessToken(provider) { accessToken, connector ->
            connector.listFolders(accessToken).getOrThrow()
        }
    }

    suspend fun createOrEnsureFolder(
        provider: CloudProviderType,
        folderName: String
    ): Result<CloudFolder> {
        if (provider == CloudProviderType.WEBDAV) {
            return withValidWebDavCredentials { account, plainPassword ->
                webDavConnector.ensureFolder(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = plainPassword,
                    folderPath = folderName
                ).getOrThrow()
            }
        }
        return withValidAccessToken(provider) { accessToken, connector ->
            connector.ensureFolder(accessToken, folderName).getOrThrow()
        }
    }

    suspend fun uploadPdfWithAutoRefresh(
        provider: CloudProviderType,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult> {
        if (provider == CloudProviderType.WEBDAV) {
            return withValidWebDavCredentials { account, plainPassword ->
                val result = webDavConnector.uploadPdf(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = plainPassword,
                    pdfFile = pdfFile,
                    remoteFileName = remoteFileName,
                    targetFolder = targetFolder
                ).getOrThrow()
                settingsDataStore.mutateCloudAccount(CloudProviderType.WEBDAV) { current ->
                    current.copy(lastError = "", lastSyncedAtMs = clock())
                }
                result
            }
        }
        return withValidAccessToken(provider) { accessToken, connector ->
            val result = connector.uploadPdf(
                accessToken = accessToken,
                pdfFile = pdfFile,
                remoteFileName = remoteFileName,
                targetFolder = targetFolder
            ).getOrThrow()
            if (targetFolder != null &&
                result.resolvedFolderId.isNotBlank() &&
                result.resolvedFolderId != targetFolder.id
            ) {
                settingsDataStore.mutateCloudAccount(provider) { current ->
                    if (current.defaultFolderId == targetFolder.id) {
                        current.copy(
                            defaultFolderId = result.resolvedFolderId,
                            defaultFolderName = result.resolvedFolderName.ifBlank { current.defaultFolderName },
                            lastError = ""
                        )
                    } else {
                        current
                    }
                }
            } else {
                settingsDataStore.mutateCloudAccount(provider) { current ->
                    if (current.lastError.isNotEmpty()) current.copy(lastError = "") else current
                }
            }
            result
        }
    }

    private suspend fun <T> withValidWebDavCredentials(
        block: suspend (account: CloudAccountConfig, plainPassword: String) -> T
    ): Result<T> = providerMutexes.getValue(CloudProviderType.WEBDAV).withLock {
        try {
            val account = settingsDataStore.getSettings().cloudAccounts
                .firstOrNull { it.provider == CloudProviderType.WEBDAV && it.isConnected }
                ?: error("Chưa cấu hình máy chủ WebDAV.")
            val plainPassword = secretCipher.decrypt(account.encryptedPassword)
            val result = try {
                block(account, plainPassword)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                settingsDataStore.mutateCloudAccount(CloudProviderType.WEBDAV) { current ->
                    current.copy(lastError = err.message.orEmpty())
                }
                throw err
            }
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private data class RefreshOutcome(
        val account: CloudAccountConfig,
        val accessToken: String,
        val refreshToken: String
    )

    private suspend fun <T> withValidAccessToken(
        provider: CloudProviderType,
        block: suspend (accessToken: String, connector: CloudConnector) -> T
    ): Result<T> = providerMutexes.getValue(provider).withLock {
        try {
            var account = settingsDataStore.getSettings().cloudAccounts
                .firstOrNull { it.provider == provider && it.isConnected }
                ?: error("Chưa liên kết tài khoản ${provider.displayName}.")

            val connector = connectorFor(provider)
            var accessToken = secretCipher.decrypt(account.encryptedAccessToken)
            var refreshToken = secretCipher.decrypt(account.encryptedRefreshToken)
            val clientId = resolveClientId(provider, account)

            val now = clock()
            val needsProactiveRefresh = accessToken.isBlank() ||
                (account.tokenExpiresAtMs > 0L && now >= account.tokenExpiresAtMs - TOKEN_REFRESH_BUFFER_MS)

            if (needsProactiveRefresh && refreshToken.isNotBlank() && clientId.isNotBlank()) {
                val outcome = refreshAndPersist(account, connector, clientId, refreshToken).getOrThrow()
                // Cập nhật ngay snapshot cục bộ để lỗi 403/429/5xx sau đó không ghi đè token cũ vào DataStore.
                account = outcome.account
                accessToken = outcome.accessToken
                refreshToken = outcome.refreshToken
            }

            val value = try {
                block(accessToken, connector)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: CloudApiException) {
                if (e.isAuthError && refreshToken.isNotBlank() && clientId.isNotBlank()) {
                    val outcome = refreshAndPersist(account, connector, clientId, refreshToken).getOrThrow()
                    account = outcome.account
                    accessToken = outcome.accessToken
                    refreshToken = outcome.refreshToken
                    try {
                        block(accessToken, connector)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (retryErr: CloudApiException) {
                        settingsDataStore.upsertCloudAccount(
                            account.copy(lastError = retryErr.message.orEmpty())
                        )
                        throw retryErr
                    }
                } else {
                    settingsDataStore.upsertCloudAccount(account.copy(lastError = e.message.orEmpty()))
                    throw e
                }
            }
            Result.success(value)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private suspend fun refreshAndPersist(
        account: CloudAccountConfig,
        connector: CloudConnector,
        clientId: String,
        refreshToken: String
    ): Result<RefreshOutcome> {
        return try {
            val bundle = connector.refreshAccessToken(clientId = clientId, refreshToken = refreshToken)
                .getOrThrow()
            val effectiveRefreshToken = bundle.refreshToken.takeIf { it.isNotBlank() } ?: refreshToken
            val updated = account.copy(
                encryptedAccessToken = secretCipher.encryptIfNeeded(bundle.accessToken),
                encryptedRefreshToken = secretCipher.encryptIfNeeded(effectiveRefreshToken),
                tokenExpiresAtMs = clock() + (bundle.expiresInSeconds.coerceAtLeast(60L) * 1000L),
                lastError = ""
            )
            settingsDataStore.upsertCloudAccount(updated)
            Result.success(
                RefreshOutcome(
                    account = updated,
                    accessToken = bundle.accessToken,
                    refreshToken = effectiveRefreshToken
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            settingsDataStore.upsertCloudAccount(
                account.copy(lastError = err.message ?: "Không thể làm mới token.")
            )
            Result.failure(err)
        }
    }

    companion object {
        private const val TOKEN_REFRESH_BUFFER_MS = 60_000L
        const val PENDING_OAUTH_TTL_MS = 15L * 60L * 1000L
    }
}
