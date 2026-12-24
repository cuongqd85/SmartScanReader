package com.smartscan.reader.ui.common

import com.smartscan.reader.domain.cloud.CloudFileNameHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class FormatUtilsTest {

    @Test
    fun formatScanDatePrefix_returnsYyMmDdWithHyphen() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 24, 9, 5, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val prefix = FormatUtils.formatScanDatePrefix(cal.timeInMillis)
        assertEquals("261224-", prefix)
        assertTrue(FormatUtils.isBareScanDatePrefix(prefix))
        assertFalse(FormatUtils.isBareScanDatePrefix("261224-Hop dong"))
        assertEquals("261224-", FormatUtils.extractScanDatePrefixOrNull("261224-Hop dong"))
        assertNull(FormatUtils.extractScanDatePrefixOrNull("Hop dong"))
    }

    @Test
    fun finalizeScanTitle_preservesUserContentAndCleansBarePrefix() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 24, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("261224-Hop dong mua ban", FormatUtils.finalizeScanTitle("261224-Hop dong mua ban", cal.timeInMillis))
        assertEquals("261224-Scan 1430", FormatUtils.finalizeScanTitle("261224-", cal.timeInMillis))
        assertEquals("261224-Scan 1430", FormatUtils.finalizeScanTitle("   ", cal.timeInMillis))
        assertEquals("261224.pdf", CloudFileNameHelper.buildSafePdfFileName("261224-"))
    }
}
