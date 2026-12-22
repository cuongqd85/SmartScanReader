package com.smartscan.reader.domain.update

import com.smartscan.reader.data.remote.SharedHttpClient
import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    val digest: String? = null,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    @SerialName("content_type") val contentType: String = ""
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
)

data class UpdateAssetInfo(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256Digest: String?
)

data class AppUpdateInfo(
    val versionTag: String,
    val versionName: String,
    val releaseTitle: String,
    val changelog: String,
    val htmlUrl: String,
    val publishedAt: String,
    val publishedAtLabel: String = ReleaseTimeFormatter.formatIsoToVietnamLabel(publishedAt),
    val asset: UpdateAssetInfo
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Kiểm tra bản phát hành mới nhất từ GitHub Releases API và tự chọn đúng file APK theo ABI thiết bị.
 */
class AppUpdateChecker(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val releaseApiUrl: String = DEFAULT_RELEASE_API_URL,
    private val json: Json = defaultJson()
) {

    suspend fun checkLatestRelease(
        currentVersion: String,
        supportedAbis: List<String>,
        preferredEdition: String? = null
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(releaseApiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SmartScanReader/$currentVersion")
            .get()
            .build()

        try {
            httpClient.awaitResponse(request).use { response ->
                val body = response.body?.string().orEmpty()
                when (response.code) {
                    in 200..299 -> parseAndEvaluateRelease(
                        bodyJson = body,
                        currentVersion = currentVersion,
                        supportedAbis = supportedAbis,
                        preferredEdition = preferredEdition,
                        json = json
                    )
                    404 -> UpdateCheckResult.UpToDate(currentVersion)
                    403, 429 -> UpdateCheckResult.Error(
                        "Tạm thời vượt giới hạn kiểm tra cập nhật từ GitHub. Vui lòng thử lại sau."
                    )
                    else -> UpdateCheckResult.Error(
                        "Không thể kiểm tra cập nhật (HTTP ${response.code})."
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            UpdateCheckResult.Error("Không có kết nối mạng để kiểm tra cập nhật.")
        } catch (e: Exception) {
            UpdateCheckResult.Error("Lỗi kiểm tra cập nhật: ${e.message ?: "Không rõ"}")
        }
    }

    companion object {
        const val DEFAULT_RELEASE_API_URL =
            "https://api.github.com/repos/cuongqd85/SmartScanReader/releases/latest"

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun defaultHttpClient(): OkHttpClient = SharedHttpClient.forUpdateCheck()

        internal fun parseAndEvaluateRelease(
            bodyJson: String,
            currentVersion: String,
            supportedAbis: List<String>,
            preferredEdition: String? = null,
            json: Json = defaultJson()
        ): UpdateCheckResult {
            val release = runCatching {
                json.decodeFromString<GitHubReleaseDto>(bodyJson)
            }.getOrElse {
                return UpdateCheckResult.Error("Không thể đọc dữ liệu bản phát hành từ GitHub.")
            }

            if (release.draft || release.prerelease || release.tagName.isBlank()) {
                return UpdateCheckResult.UpToDate(currentVersion)
            }

            if (!AppVersionComparator.isNewer(release.tagName, currentVersion)) {
                return UpdateCheckResult.UpToDate(currentVersion)
            }

            val selectedAsset = selectBestApkAsset(release.assets, supportedAbis, preferredEdition)
                ?: return UpdateCheckResult.Error(
                    "Phiên bản ${release.tagName} đã có trên GitHub nhưng chưa kèm file APK phù hợp."
                )

            val info = AppUpdateInfo(
                versionTag = release.tagName.trim(),
                versionName = AppVersionComparator.normalizeVersionLabel(release.tagName),
                releaseTitle = release.name.trim().ifEmpty { "SmartScan Reader ${release.tagName}" },
                changelog = release.body.trim(),
                htmlUrl = release.htmlUrl.trim(),
                publishedAt = release.publishedAt.trim(),
                publishedAtLabel = ReleaseTimeFormatter.formatIsoToVietnamLabel(release.publishedAt),
                asset = selectedAsset
            )
            return UpdateCheckResult.UpdateAvailable(info)
        }

        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
        private val KNOWN_EDITIONS = listOf("standard", "full")
        private val KNOWN_ABI_TOKENS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

        internal fun parseSha256Digest(rawDigest: String?): String? {
            if (rawDigest.isNullOrBlank()) return null
            val cleaned = rawDigest.trim()
            val candidate = if (cleaned.startsWith("sha256:", ignoreCase = true)) {
                cleaned.substringAfter(':').trim()
            } else {
                cleaned
            }
            return candidate.lowercase().takeIf { SHA256_HEX_REGEX.matches(it) }
        }

        internal fun matchesToken(assetName: String, token: String): Boolean {
            val normalized = token.trim().lowercase()
            if (normalized.isEmpty()) return false
            val pattern = Regex("(^|[^a-z0-9])${Regex.escape(normalized)}([^a-z0-9]|$)")
            return pattern.containsMatchIn(assetName.lowercase())
        }

        internal fun matchesEdition(assetName: String, edition: String): Boolean {
            return matchesToken(assetName, edition)
        }

        internal fun matchesAbi(assetName: String, abi: String): Boolean {
            val normalized = abi.trim().lowercase()
            if (normalized.isEmpty()) return false
            val candidate = if (normalized == "x86") {
                assetName.lowercase().replace(Regex("""x86[_-]?64"""), "")
            } else {
                assetName.lowercase()
            }
            val pattern = Regex("(^|[^a-z0-9])${Regex.escape(normalized)}([^a-z0-9]|$)")
            return pattern.containsMatchIn(candidate)
        }

        internal fun selectBestApkAsset(
            assets: List<GitHubAssetDto>,
            supportedAbis: List<String>,
            preferredEdition: String? = null
        ): UpdateAssetInfo? {
            val apkAssets = assets.filter { asset ->
                asset.name.endsWith(".apk", ignoreCase = true) && asset.browserDownloadUrl.isNotBlank()
            }
            if (apkAssets.isEmpty()) return null

            // Không bao giờ chọn APK debug.
            val releaseOnlyPool = apkAssets.filterNot { it.name.contains("debug", ignoreCase = true) }
            if (releaseOnlyPool.isEmpty()) return null

            // Không tự chuyển đổi giữa full <-> standard.
            val candidatePool = selectEditionPool(releaseOnlyPool, preferredEdition)
            if (candidatePool.isEmpty()) return null

            // 1. Ưu tiên APK khớp đúng ABI thiết bị theo ranh giới token regex (tránh "x86" khớp "x86_64").
            for (abi in supportedAbis) {
                val normalizedAbi = abi.trim().lowercase()
                if (normalizedAbi.isEmpty()) continue
                val abiMatch = candidatePool.firstOrNull { matchesAbi(it.name, normalizedAbi) }
                if (abiMatch != null) return abiMatch.toUpdateAssetInfo()
            }

            // 2. Fallback sang universal APK
            val universalMatch = candidatePool.firstOrNull { matchesToken(it.name, "universal") }
            if (universalMatch != null) return universalMatch.toUpdateAssetInfo()

            // 3. Fallback cuối: APK không gắn bất kỳ nhãn ABI cụ thể nào; KHÔNG fallback bừa sang ABI khác.
            val genericMatch = candidatePool.firstOrNull { asset ->
                KNOWN_ABI_TOKENS.none { abiToken -> matchesAbi(asset.name, abiToken) }
            }
            return genericMatch?.toUpdateAssetInfo()
        }

        private fun selectEditionPool(
            pool: List<GitHubAssetDto>,
            preferredEdition: String?
        ): List<GitHubAssetDto> {
            val edition = preferredEdition?.trim()?.lowercase().orEmpty()
            if (edition.isEmpty()) return pool

            val exactMatches = pool.filter { matchesEdition(it.name, edition) }
            if (exactMatches.isNotEmpty()) return exactMatches

            val otherEditions = KNOWN_EDITIONS.filterNot { it == edition }
            return pool.filter { asset ->
                otherEditions.none { other -> matchesEdition(asset.name, other) }
            }
        }

        private fun GitHubAssetDto.toUpdateAssetInfo(): UpdateAssetInfo = UpdateAssetInfo(
            name = name.trim(),
            downloadUrl = browserDownloadUrl.trim(),
            sizeBytes = size.coerceAtLeast(0L),
            sha256Digest = parseSha256Digest(digest)
        )
    }
}
