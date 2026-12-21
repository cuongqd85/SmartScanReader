package com.smartscan.reader.domain.cloud

import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.SecretCipher
import com.smartscan.reader.data.local.SettingsDataStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Trung tâm điều phối 3 connector Cloud (Google Drive, OneDrive, Dropbox),
 * tự động resolve Client ID (BYOK trong Cài đặt ưu tiên trước BuildConfig),
 * làm mới access token hết hạn và xử lý OAuth 2.0 PKCE callback.
 */
class CloudConnectorRegistry(
    private val googleDriveConnector: CloudConnector = GoogleDriveConnector(),
    private val oneDriveConnector: CloudConnector = OneDriveConnector(),
    private val dropboxConnector: CloudConnector = DropboxConnector(),
    private val settingsDataStore: SettingsDataStore,
    private val secretCipher: SecretCipher = settingsDataStore.secretCipher,
    private val buildConfigClientIdProvider: (CloudProviderType) -> String = { provider ->
        when (provider) {
            CloudProviderType.GOOGLE_DRIVE -> BuildConfig.GDRIVE_OAUTH_CLIENT_ID
            CloudProviderType.ONEDRIVE -> BuildConfig.ONEDRIVE_OAUTH_CLIENT_ID
            CloudProviderType.DROPBOX -> BuildConfig.DROPBOX_OAUTH_CLIENT_ID
        }
    },
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _authEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val authEvents: SharedFlow<String> = _authEvents.asSharedFlow()

    fun connectorFor(provider: CloudProviderType): CloudConnector = when (provider) {
        CloudProviderType.GOOGLE_DRIVE -> googleDriveConnector
        CloudProviderType.ONEDRIVE -> oneDriveConnector
        CloudProviderType.DROPBOX -> dropboxConnector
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
    ): Result<OAuthPkceRequest> = runCatching {
        val settings = settingsDataStore.getSettings()
        val existing = settings.cloudAccounts.firstOrNull { it.provider == provider }
        val resolvedClientId = byokClientIdOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: resolveClientId(provider, existing)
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
            createdAtMs = clock()
        )
        settingsDataStore.setPendingOAuthSession(session)
        if (byokClientIdOverride != null && byokClientIdOverride.isNotBlank()) {
            val base = existing ?: CloudAccountConfig(provider = provider)
            settingsDataStore.upsertCloudAccount(base.copy(clientId = byokClientIdOverride.trim()))
        }
        pkce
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

        val pending = settingsDataStore.getSettings().pendingOAuthSession
            ?: run {
                val msg = "Không tìm thấy phiên đăng nhập OAuth đang chờ cho ${parsed.provider.displayName}."
                _authEvents.tryEmit(msg)
                return Result.failure(IllegalStateException(msg))
            }

        if (pending.provider != parsed.provider ||
            !OAuthPkceHelper.validateState(pending.state, parsed.state)
        ) {
            settingsDataStore.setPendingOAuthSession(null)
            val msg = "Xác thực bảo mật OAuth (state) không khớp. Vui lòng thử kết nối lại."
            _authEvents.tryEmit(msg)
            return Result.failure(SecurityException(msg))
        }

        val codeVerifier = secretCipher.decrypt(pending.encryptedCodeVerifier)
        if (codeVerifier.isBlank()) {
            settingsDataStore.setPendingOAuthSession(null)
            val msg = "Không giải mã được code_verifier OAuth. Vui lòng thử kết nối lại."
            _authEvents.tryEmit(msg)
            return Result.failure(IllegalStateException(msg))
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
            return Result.failure(err)
        }

        val label = connector.fetchAccountLabel(bundle.accessToken)
            .getOrDefault(parsed.provider.displayName)
        val defaultFolder = runCatching {
            connector.ensureFolder(bundle.accessToken, parsed.provider.defaultFolderName).getOrNull()
        }.getOrNull()

        val existing = settingsDataStore.getSettings().cloudAccounts
            .firstOrNull { it.provider == parsed.provider }
        val updated = CloudAccountConfig(
            provider = parsed.provider,
            clientId = existing?.clientId?.ifBlank { pending.clientId } ?: pending.clientId,
            encryptedAccessToken = secretCipher.encryptIfNeeded(bundle.accessToken),
            encryptedRefreshToken = if (bundle.refreshToken.isNotBlank()) {
                secretCipher.encryptIfNeeded(bundle.refreshToken)
            } else {
                existing?.encryptedRefreshToken.orEmpty()
            },
            tokenExpiresAtMs = clock() + (bundle.expiresInSeconds.coerceAtLeast(60L) * 1000L),
            accountLabel = label,
            defaultFolderId = defaultFolder?.id ?: existing?.defaultFolderId.orEmpty(),
            defaultFolderName = defaultFolder?.name ?: existing?.defaultFolderName.orEmpty().ifBlank {
                parsed.provider.defaultFolderName
            },
            enabled = true,
            lastSyncedAtMs = clock(),
            lastError = ""
        )
        settingsDataStore.upsertCloudAccount(updated)
        _authEvents.tryEmit("Đã liên kết ${parsed.provider.displayName} ($label)!")
        return Result.success(updated)
    }

    suspend fun disconnect(provider: CloudProviderType) {
        val existing = settingsDataStore.getSettings().cloudAccounts
            .firstOrNull { it.provider == provider }
        val cleared = CloudAccountConfig(
            provider = provider,
            clientId = existing?.clientId.orEmpty(),
            enabled = false
        )
        settingsDataStore.upsertCloudAccount(cleared)
    }

    suspend fun testConnection(provider: CloudProviderType): Result<String> {
        return withValidAccessToken(provider) { accessToken, connector ->
            val label = connector.fetchAccountLabel(accessToken).getOrThrow()
            val folders = connector.listFolders(accessToken).getOrThrow()
            val existing = settingsDataStore.getSettings().cloudAccounts.firstOrNull { it.provider == provider }
            if (existing != null) {
                settingsDataStore.upsertCloudAccount(
                    existing.copy(accountLabel = label, lastError = "", lastSyncedAtMs = clock())
                )
            }
            "Kết nối ${provider.displayName} tốt ($label • ${folders.size} thư mục)"
        }
    }

    suspend fun listFolders(provider: CloudProviderType): Result<List<CloudFolder>> {
        return withValidAccessToken(provider) { accessToken, connector ->
            connector.listFolders(accessToken).getOrThrow()
        }
    }

    suspend fun createOrEnsureFolder(
        provider: CloudProviderType,
        folderName: String
    ): Result<CloudFolder> {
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
        return withValidAccessToken(provider) { accessToken, connector ->
            connector.uploadPdf(
                accessToken = accessToken,
                pdfFile = pdfFile,
                remoteFileName = remoteFileName,
                targetFolder = targetFolder
            ).getOrThrow()
        }
    }

    private suspend fun <T> withValidAccessToken(
        provider: CloudProviderType,
        block: suspend (accessToken: String, connector: CloudConnector) -> T
    ): Result<T> = runCatching {
        val account = settingsDataStore.getSettings().cloudAccounts
            .firstOrNull { it.provider == provider && it.isConnected }
            ?: error("Chưa liên kết tài khoản ${provider.displayName}.")

        val connector = connectorFor(provider)
        var accessToken = secretCipher.decrypt(account.encryptedAccessToken)
        val refreshToken = secretCipher.decrypt(account.encryptedRefreshToken)
        val clientId = resolveClientId(provider, account)

        val now = clock()
        val needsProactiveRefresh = accessToken.isBlank() ||
            (account.tokenExpiresAtMs > 0L && now >= account.tokenExpiresAtMs - TOKEN_REFRESH_BUFFER_MS)

        if (needsProactiveRefresh && refreshToken.isNotBlank() && clientId.isNotBlank()) {
            val refreshed = refreshAndPersist(account, connector, clientId, refreshToken).getOrThrow()
            accessToken = refreshed
        }

        try {
            block(accessToken, connector)
        } catch (e: CloudApiException) {
            if (e.isAuthError && refreshToken.isNotBlank() && clientId.isNotBlank()) {
                val refreshed = refreshAndPersist(account, connector, clientId, refreshToken).getOrThrow()
                block(refreshed, connector)
            } else {
                settingsDataStore.upsertCloudAccount(account.copy(lastError = e.message.orEmpty()))
                throw e
            }
        }
    }

    private suspend fun refreshAndPersist(
        account: CloudAccountConfig,
        connector: CloudConnector,
        clientId: String,
        refreshToken: String
    ): Result<String> {
        return connector.refreshAccessToken(clientId = clientId, refreshToken = refreshToken)
            .mapCatching { bundle ->
                val updated = account.copy(
                    encryptedAccessToken = secretCipher.encryptIfNeeded(bundle.accessToken),
                    encryptedRefreshToken = if (bundle.refreshToken.isNotBlank()) {
                        secretCipher.encryptIfNeeded(bundle.refreshToken)
                    } else {
                        account.encryptedRefreshToken
                    },
                    tokenExpiresAtMs = clock() + (bundle.expiresInSeconds.coerceAtLeast(60L) * 1000L),
                    lastError = ""
                )
                settingsDataStore.upsertCloudAccount(updated)
                bundle.accessToken
            }
            .onFailure { err ->
                settingsDataStore.upsertCloudAccount(
                    account.copy(lastError = err.message ?: "Không thể làm mới token.")
                )
            }
    }

    companion object {
        private const val TOKEN_REFRESH_BUFFER_MS = 60_000L
    }
}
