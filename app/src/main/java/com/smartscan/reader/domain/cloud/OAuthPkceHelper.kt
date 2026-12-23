package com.smartscan.reader.domain.cloud

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class OAuthPkceRequest(
    val provider: CloudProviderType,
    val clientId: String,
    val redirectUri: String,
    val state: String,
    val codeVerifier: String,
    val codeChallenge: String,
    val authorizationUrl: String
)

sealed interface OAuthRedirectResult {
    data class Success(
        val provider: CloudProviderType,
        val code: String,
        val state: String,
        val redirectUri: String
    ) : OAuthRedirectResult

    data class Failure(
        val provider: CloudProviderType?,
        val error: String,
        val description: String
    ) : OAuthRedirectResult
}

/**
 * Bộ hỗ trợ OAuth 2.0 PKCE (RFC 7636 S256) thuần Kotlin — dễ unit test trên JVM.
 * Hỗ trợ mở Chrome Custom Tab (fallback trình duyệt mặc định) và nhận callback deep link
 * `com.smartscan.reader:/oauth2redirect/<provider>`.
 */
object OAuthPkceHelper {
    const val REDIRECT_SCHEME = "com.smartscan.reader"
    const val REDIRECT_HOST = "oauth2redirect"
    const val REDIRECT_PATH_PREFIX = "/oauth2redirect/"
    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val SHOW_PAGE_TITLE = 1

    private val secureRandom = SecureRandom()

    fun generateCodeVerifier(numBytes: Int = 64): String {
        val safeBytes = numBytes.coerceIn(32, 96)
        val buffer = ByteArray(safeBytes)
        secureRandom.nextBytes(buffer)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }

    fun generateState(numBytes: Int = 24): String {
        val buffer = ByteArray(numBytes.coerceIn(16, 48))
        secureRandom.nextBytes(buffer)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }

    fun computeCodeChallengeS256(codeVerifier: String): String {
        require(codeVerifier.length in 43..128) {
            "Độ dài code_verifier phải từ 43 đến 128 ký tự (hiện tại: ${codeVerifier.length})."
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildRedirectUri(provider: CloudProviderType): String {
        return if (provider == CloudProviderType.ONEDRIVE) {
            "$REDIRECT_SCHEME://$REDIRECT_HOST/${provider.redirectPath}"
        } else {
            "$REDIRECT_SCHEME:$REDIRECT_PATH_PREFIX${provider.redirectPath}"
        }
    }

    fun isOAuthRedirectUri(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false
        return runCatching {
            val uri = URI(rawUri.trim())
            uri.scheme.equals(REDIRECT_SCHEME, ignoreCase = true) && (
                uri.path.orEmpty().startsWith(REDIRECT_PATH_PREFIX) ||
                    uri.host.equals("oauth2redirect", ignoreCase = true)
                )
        }.getOrDefault(false)
    }

    fun createPkceRequest(
        provider: CloudProviderType,
        clientId: String,
        codeVerifier: String = generateCodeVerifier(),
        state: String = generateState()
    ): OAuthPkceRequest {
        val cleanClientId = clientId.trim()
        require(cleanClientId.isNotEmpty()) { "Vui lòng nhập OAuth Client ID cho ${provider.displayName}." }
        val redirectUri = buildRedirectUri(provider)
        val challenge = computeCodeChallengeS256(codeVerifier)
        val url = buildAuthorizationUrl(
            provider = provider,
            clientId = cleanClientId,
            redirectUri = redirectUri,
            state = state,
            codeChallenge = challenge
        )
        return OAuthPkceRequest(
            provider = provider,
            clientId = cleanClientId,
            redirectUri = redirectUri,
            state = state,
            codeVerifier = codeVerifier,
            codeChallenge = challenge,
            authorizationUrl = url
        )
    }

    fun buildAuthorizationUrl(
        provider: CloudProviderType,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String
    ): String {
        val scopesJoined = provider.oauthScopes.joinToString(" ")
        val (endpoint, params) = when (provider) {
            CloudProviderType.GOOGLE_DRIVE -> {
                "https://accounts.google.com/o/oauth2/v2/auth" to linkedMapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "response_type" to "code",
                    "scope" to scopesJoined,
                    "code_challenge" to codeChallenge,
                    "code_challenge_method" to "S256",
                    "access_type" to "offline",
                    "prompt" to "consent",
                    "state" to state
                )
            }

            CloudProviderType.ONEDRIVE -> {
                "https://login.microsoftonline.com/common/oauth2/v2.0/authorize" to linkedMapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "response_type" to "code",
                    "response_mode" to "query",
                    "scope" to scopesJoined,
                    "code_challenge" to codeChallenge,
                    "code_challenge_method" to "S256",
                    "state" to state
                )
            }

            CloudProviderType.DROPBOX -> {
                "https://www.dropbox.com/oauth2/authorize" to linkedMapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "response_type" to "code",
                    "token_access_type" to "offline",
                    "scope" to scopesJoined,
                    "code_challenge" to codeChallenge,
                    "code_challenge_method" to "S256",
                    "state" to state
                )
            }

            CloudProviderType.WEBDAV -> {
                throw IllegalArgumentException("WebDAV sử dụng xác thực HTTP Basic trực tiếp, không dùng OAuth 2.0.")
            }
        }
        val query = params.entries.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        return "$endpoint?$query"
    }

    fun parseRedirectUri(rawUri: String): OAuthRedirectResult {
        val trimmed = rawUri.trim()
        val parsed = runCatching { URI(trimmed) }.getOrElse {
            return OAuthRedirectResult.Failure(
                provider = null,
                error = "invalid_uri",
                description = "Đường dẫn phản hồi OAuth không hợp lệ."
            )
        }
        if (!parsed.scheme.equals(REDIRECT_SCHEME, ignoreCase = true)) {
            return OAuthRedirectResult.Failure(
                provider = null,
                error = "invalid_scheme",
                description = "Scheme không khớp: ${parsed.scheme.orEmpty()}"
            )
        }

        val providerKey = when {
            parsed.path.orEmpty().startsWith(REDIRECT_PATH_PREFIX) ->
                parsed.path.removePrefix(REDIRECT_PATH_PREFIX).trim('/').substringBefore('/')
            parsed.host.equals("oauth2redirect", ignoreCase = true) ->
                parsed.path.orEmpty().trim('/').substringBefore('/')
            else -> ""
        }
        val provider = CloudProviderType.fromId(providerKey)
        val params = parseQueryParams(parsed.rawQuery)

        val error = params["error"].orEmpty()
        if (error.isNotBlank()) {
            return OAuthRedirectResult.Failure(
                provider = provider,
                error = error,
                description = params["error_description"].orEmpty().ifBlank {
                    "Người dùng đã hủy hoặc nhà cung cấp từ chối cấp quyền ($error)."
                }
            )
        }

        val code = params["code"].orEmpty()
        val state = params["state"].orEmpty()
        if (provider == null) {
            return OAuthRedirectResult.Failure(
                provider = null,
                error = "unknown_provider",
                description = "Không xác định được dịch vụ Cloud từ callback \"$providerKey\"."
            )
        }
        if (code.isBlank()) {
            return OAuthRedirectResult.Failure(
                provider = provider,
                error = "missing_code",
                description = "Callback từ ${provider.displayName} không chứa mã xác thực (code)."
            )
        }
        if (state.isBlank()) {
            return OAuthRedirectResult.Failure(
                provider = provider,
                error = "missing_state",
                description = "Callback từ ${provider.displayName} thiếu tham số bảo mật (state)."
            )
        }

        val matchedRedirectUri = when {
            parsed.host.equals(REDIRECT_HOST, ignoreCase = true) ->
                "$REDIRECT_SCHEME://$REDIRECT_HOST/${provider.redirectPath}"
            parsed.path.orEmpty().startsWith(REDIRECT_PATH_PREFIX) ->
                "$REDIRECT_SCHEME:$REDIRECT_PATH_PREFIX${provider.redirectPath}"
            else -> buildRedirectUri(provider)
        }

        return OAuthRedirectResult.Success(
            provider = provider,
            code = code,
            state = state,
            redirectUri = matchedRedirectUri
        )
    }

    fun validateState(expectedState: String, receivedState: String): Boolean {
        if (expectedState.isBlank() || receivedState.isBlank()) return false
        return MessageDigest.isEqual(
            expectedState.toByteArray(Charsets.UTF_8),
            receivedState.toByteArray(Charsets.UTF_8)
        )
    }

    fun openAuthorizationInBrowser(context: Context, authorizationUrl: String): Result<Unit> = runCatching {
        val uri = Uri.parse(authorizationUrl)
        val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            putExtras(Bundle().apply {
                putBinder(EXTRA_CUSTOM_TABS_SESSION, null)
            })
            putExtra(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, SHOW_PAGE_TITLE)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(customTabIntent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(fallback)
        }
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)
            val decodedVal = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            map[decodedKey] = decodedVal
        }
        return map
    }

    private fun urlEncode(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
