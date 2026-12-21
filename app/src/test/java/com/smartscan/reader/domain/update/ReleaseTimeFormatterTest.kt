package com.smartscan.reader.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReleaseTimeFormatterTest {

    @Test
    fun formatsUtcTimestampToVietnamTimeLabel() {
        assertEquals(
            "21h30, 12/12/26",
            ReleaseTimeFormatter.formatIsoToVietnamLabel("2026-12-12T14:30:00Z")
        )
    }

    @Test
    fun handlesDateRolloverAcrossMidnightInVietnamTimezone() {
        assertEquals(
            "01h05, 01/01/27",
            ReleaseTimeFormatter.formatIsoToVietnamLabel("2026-12-31T18:05:00Z")
        )
    }

    @Test
    fun handlesOffsetTimestampsAndInvalidValuesSafely() {
        assertEquals(
            "09h15, 21/12/26",
            ReleaseTimeFormatter.formatIsoToVietnamLabel("2026-12-21T09:15:00+07:00")
        )
        assertEquals("", ReleaseTimeFormatter.formatIsoToVietnamLabel(""))
        assertEquals("", ReleaseTimeFormatter.formatIsoToVietnamLabel(null))
        assertEquals("", ReleaseTimeFormatter.formatIsoToVietnamLabel("not-a-timestamp"))
    }

    @Test
    fun validatesBuildTimeLabelFormat() {
        val label = ReleaseTimeFormatter.formatInstant(Instant.parse("2026-12-21T04:40:00Z"))
        assertEquals("11h40, 21/12/26", label)
        assertTrue(ReleaseTimeFormatter.isValidLabelFormat(label))
        assertFalse(ReleaseTimeFormatter.isValidLabelFormat("2026-12-21 11:40"))
    }

    @Test
    fun appUpdateCheckerPopulatesPublishedAtLabel() {
        val releaseJson = """
            {
              "tag_name": "v1.4.0",
              "name": "SmartScan Reader v1.4.0",
              "body": "- Icon MrC PDF Study",
              "html_url": "https://github.com/cuongqd85/SmartScanReader/releases/tag/v1.4.0",
              "published_at": "2026-12-21T05:30:00Z",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "app-universal-release.apk",
                  "size": 25000000,
                  "browser_download_url": "https://example.com/universal.apk"
                }
              ]
            }
        """.trimIndent()

        val res = AppUpdateChecker.parseAndEvaluateRelease(
            bodyJson = releaseJson,
            currentVersion = "1.3.0",
            supportedAbis = listOf("arm64-v8a")
        )
        assertTrue(res is UpdateCheckResult.UpdateAvailable)
        val info = (res as UpdateCheckResult.UpdateAvailable).info
        assertEquals("12h30, 21/12/26", info.publishedAtLabel)
    }
}
