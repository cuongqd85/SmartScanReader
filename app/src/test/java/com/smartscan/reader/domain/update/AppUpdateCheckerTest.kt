package com.smartscan.reader.domain.update

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class AppUpdateCheckerTest {

    private val sampleHash = "a".repeat(64)

    @Test
    fun parsesReleaseAndSelectsMatchingAbiAssetWithSha256() {
        val releaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "SmartScan Reader v1.2.0",
              "body": "- Auto OCR nền\n- Full-Text Search",
              "html_url": "https://github.com/cuongqd85/SmartScanReader/releases/tag/v1.2.0",
              "published_at": "2026-12-22T01:00:00Z",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "app-armeabi-v7a-release.apk",
                  "size": 15000000,
                  "browser_download_url": "https://example.com/v7a.apk"
                },
                {
                  "name": "app-arm64-v8a-release.apk",
                  "size": 18000000,
                  "digest": "sha256:$sampleHash",
                  "browser_download_url": "https://example.com/arm64.apk"
                },
                {
                  "name": "app-universal-release.apk",
                  "size": 32000000,
                  "browser_download_url": "https://example.com/universal.apk"
                }
              ]
            }
        """.trimIndent()

        val result = AppUpdateChecker.parseAndEvaluateRelease(
            bodyJson = releaseJson,
            currentVersion = "1.1.0",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val info = (result as UpdateCheckResult.UpdateAvailable).info
        assertEquals("v1.2.0", info.versionTag)
        assertEquals("1.2.0", info.versionName)
        assertEquals("app-arm64-v8a-release.apk", info.asset.name)
        assertEquals(18000000L, info.asset.sizeBytes)
        assertEquals(sampleHash, info.asset.sha256Digest)
    }

    @Test
    fun fallsBackToUniversalApkWhenAbiDoesNotMatch() {
        val assets = listOf(
            GitHubAssetDto(
                name = "app-armeabi-v7a-release.apk",
                size = 1000L,
                browserDownloadUrl = "https://example.com/v7a.apk"
            ),
            GitHubAssetDto(
                name = "app-universal-release.apk",
                size = 2000L,
                browserDownloadUrl = "https://example.com/universal.apk"
            )
        )
        val chosen = AppUpdateChecker.selectBestApkAsset(assets, supportedAbis = listOf("x86_64"))
        assertEquals("app-universal-release.apk", chosen?.name)
        assertNull(chosen?.sha256Digest)
    }

    @Test
    fun ignoresSameOrOlderDraftAndPrereleaseVersions() {
        val sameVersionJson = """{"tag_name":"v1.1.0","draft":false,"prerelease":false,"assets":[]}"""
        assertTrue(
            AppUpdateChecker.parseAndEvaluateRelease(
                sameVersionJson,
                currentVersion = "1.1.0",
                supportedAbis = listOf("arm64-v8a")
            ) is UpdateCheckResult.UpToDate
        )

        val prereleaseJson = """{"tag_name":"v1.5.0-rc1","draft":false,"prerelease":true,"assets":[]}"""
        assertTrue(
            AppUpdateChecker.parseAndEvaluateRelease(
                prereleaseJson,
                currentVersion = "1.1.0",
                supportedAbis = listOf("arm64-v8a")
            ) is UpdateCheckResult.UpToDate
        )

        val draftJson = """{"tag_name":"v1.5.0","draft":true,"prerelease":false,"assets":[]}"""
        assertTrue(
            AppUpdateChecker.parseAndEvaluateRelease(
                draftJson,
                currentVersion = "1.1.0",
                supportedAbis = listOf("arm64-v8a")
            ) is UpdateCheckResult.UpToDate
        )
    }

    @Test
    fun reportsErrorWhenNewReleaseHasNoApkAsset() {
        val jsonNoApk = """
            {
              "tag_name": "v2.0.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {"name": "checksums.txt", "browser_download_url": "https://example.com/sum.txt"}
              ]
            }
        """.trimIndent()
        val result = AppUpdateChecker.parseAndEvaluateRelease(
            jsonNoApk,
            currentVersion = "1.1.0",
            supportedAbis = listOf("arm64-v8a")
        )
        assertTrue(result is UpdateCheckResult.Error)
    }

    @Test
    fun verifiesSha256ChecksumOfDownloadedFile() {
        val tmp = File.createTempFile("smartscan_sha_test", ".apk")
        try {
            val content = "SmartScanReaderTestApkPayload".toByteArray()
            tmp.writeBytes(content)
            val expected = MessageDigest.getInstance("SHA-256")
                .digest(content)
                .joinToString("") { "%02x".format(it) }

            assertTrue(AppUpdateDownloader.verifySha256Hex(tmp, expected))
            assertTrue(AppUpdateDownloader.verifySha256Hex(tmp, null))
            assertFalse(AppUpdateDownloader.verifySha256Hex(tmp, "0".repeat(64)))
            assertEquals(
                "SmartScanReader_v1.2.0.apk",
                AppUpdateDownloader.sanitizeApkFileName("SmartScanReader/v1.2.0.apk", "v1.2.0")
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun selectsEditionSpecificApkWhenStandardOrFullPresent() {
        val assets = listOf(
            GitHubAssetDto(
                name = "app-full-arm64-v8a-release.apk",
                size = 12_000_000L,
                browserDownloadUrl = "https://example.com/full-arm64.apk"
            ),
            GitHubAssetDto(
                name = "app-full-universal-release.apk",
                size = 14_000_000L,
                browserDownloadUrl = "https://example.com/full-universal.apk"
            ),
            GitHubAssetDto(
                name = "app-standard-arm64-v8a-release.apk",
                size = 5_000_000L,
                browserDownloadUrl = "https://example.com/standard-arm64.apk"
            ),
            GitHubAssetDto(
                name = "app-standard-universal-release.apk",
                size = 6_000_000L,
                browserDownloadUrl = "https://example.com/standard-universal.apk"
            )
        )

        val standard = AppUpdateChecker.selectBestApkAsset(
            assets = assets,
            supportedAbis = listOf("arm64-v8a"),
            preferredEdition = "standard"
        )
        assertEquals("app-standard-arm64-v8a-release.apk", standard?.name)

        val standardUniversal = AppUpdateChecker.selectBestApkAsset(
            assets = assets,
            supportedAbis = listOf("x86_64"),
            preferredEdition = "standard"
        )
        assertEquals("app-standard-universal-release.apk", standardUniversal?.name)

        val full = AppUpdateChecker.selectBestApkAsset(
            assets = assets,
            supportedAbis = listOf("arm64-v8a"),
            preferredEdition = "full"
        )
        assertEquals("app-full-arm64-v8a-release.apk", full?.name)
    }

    @Test
    fun fallsBackToLegacyUntaggedApkWhenReleaseHasNoEditionTags() {
        val legacyAssets = listOf(
            GitHubAssetDto(
                name = "app-armeabi-v7a-release.apk",
                size = 15_000_000L,
                browserDownloadUrl = "https://example.com/v7a.apk"
            ),
            GitHubAssetDto(
                name = "app-arm64-v8a-release.apk",
                size = 18_000_000L,
                browserDownloadUrl = "https://example.com/arm64.apk"
            ),
            GitHubAssetDto(
                name = "app-universal-release.apk",
                size = 30_000_000L,
                browserDownloadUrl = "https://example.com/universal.apk"
            )
        )

        assertEquals(
            "app-arm64-v8a-release.apk",
            AppUpdateChecker.selectBestApkAsset(
                assets = legacyAssets,
                supportedAbis = listOf("arm64-v8a"),
                preferredEdition = "standard"
            )?.name
        )
        assertEquals(
            "app-arm64-v8a-release.apk",
            AppUpdateChecker.selectBestApkAsset(
                assets = legacyAssets,
                supportedAbis = listOf("arm64-v8a"),
                preferredEdition = "full"
            )?.name
        )
    }

    @Test
    fun editionTokenMatchingAvoidsFalseSubstringHits() {
        assertTrue(AppUpdateChecker.matchesEdition("SmartScan-v1.8.0-full-arm64-v8a.apk", "full"))
        assertTrue(AppUpdateChecker.matchesEdition("app-standard-release.apk", "standard"))
        assertFalse(AppUpdateChecker.matchesEdition("app-useful-arm64-v8a-release.apk", "full"))
        assertFalse(AppUpdateChecker.matchesEdition("app-nonstandard-release.apk", "standard"))
    }

    @Test
    fun cleanupStaleUpdateApksDeletesOnlyApkAndPartFiles() = runTest {
        val dir = kotlin.io.path.createTempDirectory("smartscan_updates_test").toFile()
        try {
            val staleApk = File(dir, "old-v1.7.0.apk").apply { writeText("apk") }
            val stalePart = File(dir, "partial-v1.8.0.apk.part").apply { writeText("part") }
            val unrelated = File(dir, "keep.txt").apply { writeText("keep") }
            val nestedDir = File(dir, "nested").apply { mkdirs() }
            val nestedApk = File(nestedDir, "sub.apk").apply { writeText("sub") }

            val downloader = AppUpdateDownloader(updatesDir = dir)
            val deletedCount = downloader.cleanupStaleUpdateApks()

            assertEquals(2, deletedCount)
            assertFalse(staleApk.exists())
            assertFalse(stalePart.exists())
            assertTrue(unrelated.exists())
            assertTrue(nestedApk.exists())

            // Gọi trên thư mục không tồn tại không được ném lỗi
            val missingDir = File(dir, "does-not-exist")
            assertEquals(0, AppUpdateDownloader(updatesDir = missingDir).cleanupStaleUpdateApks())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun abiBoundaryRejectsWrongAbiNeverSelectsDebugOrCrossEditionAndValidatesShaHex() {
        // 1. "x86" must NOT match "x86_64"
        val x8664Only = listOf(
            GitHubAssetDto(
                name = "app-standard-x86_64-release.apk",
                size = 5_000_000L,
                browserDownloadUrl = "https://example.com/x86_64.apk"
            )
        )
        assertNull(AppUpdateChecker.selectBestApkAsset(x8664Only, listOf("x86"), preferredEdition = "standard"))
        assertEquals(
            "app-standard-x86_64-release.apk",
            AppUpdateChecker.selectBestApkAsset(x8664Only, listOf("x86_64"), preferredEdition = "standard")?.name
        )

        // 2. Never fallback blindly to incompatible ABI
        val arm64Only = listOf(
            GitHubAssetDto(
                name = "app-standard-arm64-v8a-release.apk",
                size = 5_000_000L,
                browserDownloadUrl = "https://example.com/arm64.apk"
            )
        )
        assertNull(AppUpdateChecker.selectBestApkAsset(arm64Only, listOf("armeabi-v7a"), preferredEdition = "standard"))

        // 3. Never select debug APKs
        val debugOnly = listOf(
            GitHubAssetDto(
                name = "app-standard-arm64-v8a-debug.apk",
                size = 9_000_000L,
                browserDownloadUrl = "https://example.com/debug.apk"
            )
        )
        assertNull(AppUpdateChecker.selectBestApkAsset(debugOnly, listOf("arm64-v8a"), preferredEdition = "standard"))

        // 4. Never cross-fallback full <-> standard
        val fullOnly = listOf(
            GitHubAssetDto(
                name = "app-full-universal-release.apk",
                size = 20_000_000L,
                browserDownloadUrl = "https://example.com/full.apk"
            )
        )
        assertNull(AppUpdateChecker.selectBestApkAsset(fullOnly, listOf("arm64-v8a"), preferredEdition = "standard"))

        // 5. parseSha256Digest rejects non-hex chars even with sha256: prefix
        assertNull(AppUpdateChecker.parseSha256Digest("sha256:" + "z".repeat(64)))
        assertNull(AppUpdateChecker.parseSha256Digest("sha256:1234"))
        assertEquals("a".repeat(64), AppUpdateChecker.parseSha256Digest("SHA256:" + "A".repeat(64)))
    }

    @Test
    fun downloaderRejectsTruncatedApkAndCleansPartFile() = runTest {
        val dir = kotlin.io.path.createTempDirectory("smartscan_dl_trunc").toFile()
        try {
            val truncatedClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("SHORT".toByteArray().toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                })
                .build()

            val downloader = AppUpdateDownloader(updatesDir = dir, httpClient = truncatedClient)
            val states = downloader.downloadApk(
                asset = UpdateAssetInfo(
                    name = "app-standard-arm64-v8a-release.apk",
                    downloadUrl = "https://example.com/app.apk",
                    sizeBytes = 100L,
                    sha256Digest = null
                ),
                versionTag = "v2.2.0"
            ).toList()

            assertTrue(states.last() is UpdateDownloadState.Error)
            assertTrue((states.last() as UpdateDownloadState.Error).message.contains("chưa đầy đủ"))
            assertTrue("Part and APK files must be cleaned on truncation", dir.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
