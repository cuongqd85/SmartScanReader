package com.smartscan.reader.domain.scanner

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.tasks.await

data class ScanResultData(
    val pageUris: List<Uri>,
    val pdfUri: Uri?
)

/**
 * Tích hợp Google ML Kit Document Scanner API ở chế độ đầy đủ:
 * tự động bắt 4 góc, khử bóng đổ/lóa ánh sáng, xóa vết bẩn, hỗ trợ nhiều trang & chọn ảnh thư viện.
 */
class DocumentScannerHelper(
    private val pageLimit: Int = 50
) {
    private fun createClient() = GmsDocumentScanning.getClient(
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(pageLimit)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    )

    suspend fun getStartScanIntentSender(activity: Activity): Result<IntentSender> = runCatching {
        createClient().getStartScanIntent(activity).await()
    }

    suspend fun getStartSinglePageScanIntentSender(activity: Activity): Result<IntentSender> = runCatching {
        val singleClient = GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(1)
                .setResultFormats(
                    GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                    GmsDocumentScannerOptions.RESULT_FORMAT_PDF
                )
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
        )
        singleClient.getStartScanIntent(activity).await()
    }

    fun parseScanResult(data: Intent?): ScanResultData? {
        val result = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return null
        val pageUris = result.pages?.map { it.imageUri }.orEmpty()
        if (pageUris.isEmpty()) return null
        return ScanResultData(
            pageUris = pageUris,
            pdfUri = result.pdf?.uri
        )
    }
}
