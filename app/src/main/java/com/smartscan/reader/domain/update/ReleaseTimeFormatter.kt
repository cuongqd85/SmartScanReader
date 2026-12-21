package com.smartscan.reader.domain.update

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Định dạng thời gian phát hành / nâng cấp phiên bản theo múi giờ Việt Nam (UTC+7):
 * ví dụ `21h30, 12/12/26`.
 */
object ReleaseTimeFormatter {
    val VIETNAM_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val LABEL_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH'h'mm, dd/MM/yy", Locale.ENGLISH)

    fun formatInstant(instant: Instant): String {
        return instant.atZone(VIETNAM_ZONE).format(LABEL_FORMATTER)
    }

    fun formatEpochMillis(epochMillis: Long): String {
        return formatInstant(Instant.ofEpochMilli(epochMillis))
    }

    fun formatIsoToVietnamLabel(isoTimestamp: String?): String {
        val cleaned = isoTimestamp?.trim().orEmpty()
        if (cleaned.isEmpty()) return ""
        return runCatching {
            formatInstant(Instant.parse(cleaned))
        }.recoverCatching {
            formatInstant(OffsetDateTime.parse(cleaned).toInstant())
        }.getOrDefault("")
    }

    fun isValidLabelFormat(label: String): Boolean {
        return LABEL_REGEX.matches(label.trim())
    }

    private val LABEL_REGEX = Regex("""^\d{2}h\d{2}, \d{2}/\d{2}/\d{2}$""")
}
