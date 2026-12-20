package com.smartscan.reader

import android.app.Application
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.remote.GeminiClient
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.domain.ocr.GeminiOcrEngine
import com.smartscan.reader.domain.ocr.HybridOcrCoordinator
import com.smartscan.reader.domain.ocr.MlKitOcrEngine
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfImportHelper
import java.io.File

class AppContainer(application: Application) {
    val database: AppDatabase by lazy { AppDatabase.create(application) }

    val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(application) }

    val documentsRootDir: File by lazy {
        File(application.filesDir, "documents").apply { mkdirs() }
    }

    val pdfBuilder: PdfBuilder by lazy { PdfBuilder() }

    val documentScannerHelper: DocumentScannerHelper by lazy { DocumentScannerHelper() }

    val pdfImportHelper: PdfImportHelper by lazy { PdfImportHelper(application) }

    val geminiClient: GeminiClient by lazy { GeminiClient() }

    val mlKitOcrEngine: MlKitOcrEngine by lazy { MlKitOcrEngine() }

    val geminiOcrEngine: GeminiOcrEngine by lazy {
        GeminiOcrEngine(
            geminiApi = geminiClient,
            settingsProvider = { settingsDataStore.getSettings() }
        )
    }

    val hybridOcrCoordinator: HybridOcrCoordinator by lazy {
        HybridOcrCoordinator(
            mlKitEngine = mlKitOcrEngine,
            geminiEngine = geminiOcrEngine
        )
    }

    val documentRepository: DocumentRepository by lazy {
        DocumentRepository(
            documentDao = database.documentDao(),
            documentsRootDir = documentsRootDir,
            pdfBuilder = pdfBuilder
        )
    }

    val ocrRepository: OcrRepository by lazy {
        OcrRepository(
            documentDao = database.documentDao(),
            ocrDao = database.ocrDao(),
            ocrRunner = hybridOcrCoordinator,
            settingsProvider = { settingsDataStore.getSettings() }
        )
    }
}

class SmartScanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
