package com.smartscan.reader.ui.theme

import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.domain.scanner.PdfImportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAndImportConfigTest {

    @Test
    fun themeModeResolvesDarkThemeAndHandlesUnknownNames() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName("INVALID"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromName("LIGHT"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromName("DARK"))

        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemInDarkTheme = false))
    }

    @Test
    fun readerThemeParsesSafelyAndSepiaUsesWarmPaperHex() {
        assertEquals(ReaderTheme.DEFAULT, ReaderTheme.fromName(null))
        assertEquals(ReaderTheme.DEFAULT, ReaderTheme.fromName("UNKNOWN"))
        assertEquals(ReaderTheme.SEPIA, ReaderTheme.fromName("SEPIA"))
        assertEquals(ReaderTheme.DEFAULT, ReaderTheme.fromName("DEFAULT"))

        // #FBF4E4 warm paper background
        assertEquals(0xFFFBF4E4.toInt(), SepiaPaperBackground.value.shr(32).toInt())
    }

    @Test
    fun pdfImportDefaultsUseJpeg92ForStorageOptimization() {
        assertEquals("jpg", PdfImportHelper.IMPORT_IMAGE_EXTENSION)
        assertEquals(92, PdfImportHelper.DEFAULT_IMPORT_JPEG_QUALITY)
        assertEquals("page-abc.jpg", PdfImportHelper.buildPageFileName("page-abc"))
        assertEquals(3.0f, PdfImportHelper.calculateRenderScale(width = 600, height = 400, maxDimension = 1800), 0.001f)
        assertEquals(1.0f, PdfImportHelper.calculateRenderScale(width = 1800, height = 1200, maxDimension = 1800), 0.001f)
    }
}
