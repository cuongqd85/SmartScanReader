package com.smartscan.reader.domain.ocr

import com.google.mlkit.common.MlKitException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MlKitOcrEngineTest {

    @Test
    fun mapsPlayServicesUnavailableAndPendingDownloadErrorsToVietnameseGuidance() {
        assertTrue(
            MlKitOcrEngine.isModuleUnavailableError(
                errorCode = MlKitException.UNAVAILABLE,
                message = "Waiting for module"
            )
        )
        assertTrue(
            MlKitOcrEngine.isModuleUnavailableError(
                errorCode = MlKitException.INTERNAL,
                message = "Google Play services updating"
            )
        )
        val dynamiteError = RuntimeException("Dynamite optional module not installed yet")
        val mapped = MlKitOcrEngine.mapOcrError(dynamiteError)
        assertTrue(mapped is IllegalStateException)
        assertEquals(MlKitOcrEngine.MODULE_DOWNLOADING_MESSAGE, mapped.message)
    }

    @Test
    fun preservesUnrelatedErrors() {
        val unrelated = IllegalArgumentException("Corrupt bitmap")
        assertSame(unrelated, MlKitOcrEngine.mapOcrError(unrelated))
    }
}
