package com.smartscan.reader.ui.common

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    private val BARE_DATE_PREFIX_REGEX = Regex("""^\d{6}-$""")
    private val LEADING_DATE_PREFIX_REGEX = Regex("""^(\d{6}-).*""")

    fun formatDate(timestampMillis: Long): String {
        val formatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        return formatter.format(Date(timestampMillis))
    }

    /**
     * Tiền tố ngày mặc định sau khi quét: `YYMMDD-` (VD: `261224-`) để người dùng tự gõ phần nội dung.
     */
    fun formatScanDatePrefix(timestampMillis: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyMMdd", Locale.US)
        return "${formatter.format(Date(timestampMillis))}-"
    }

    fun isBareScanDatePrefix(title: String): Boolean {
        return BARE_DATE_PREFIX_REGEX.matches(title.trim())
    }

    fun extractScanDatePrefixOrNull(title: String): String? {
        return LEADING_DATE_PREFIX_REGEX.matchEntire(title.trim())?.groupValues?.getOrNull(1)
    }

    /**
     * Chuẩn hóa tên tài liệu trước khi lưu chính thức hoặc xuất tệp:
     * - Nếu người dùng đã gõ nội dung sau `YYMMDD-` (VD: `261224-Hop dong`), giữ nguyên.
     * - Nếu người dùng để trống hoặc chỉ giữ đúng `YYMMDD-`, tự bổ sung `Scan HHmm` để tránh trùng tên / dấu `-` thừa.
     */
    fun finalizeScanTitle(
        rawTitle: String,
        timestampMillis: Long = System.currentTimeMillis()
    ): String {
        val trimmed = rawTitle.trim()
        val timeStamp = SimpleDateFormat("HHmm", Locale.US).format(Date(timestampMillis))
        return when {
            trimmed.isEmpty() -> "${formatScanDatePrefix(timestampMillis)}Scan $timeStamp"
            isBareScanDatePrefix(trimmed) -> "${trimmed}Scan $timeStamp"
            else -> trimmed
        }
    }

    fun formatDateTimeTitle(prefix: String = "Scan", timestampMillis: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault())
        return "$prefix ${formatter.format(Date(timestampMillis))}"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
