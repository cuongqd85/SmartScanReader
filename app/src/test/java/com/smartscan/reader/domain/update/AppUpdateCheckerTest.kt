package com.smartscan.reader.domain.update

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
}
