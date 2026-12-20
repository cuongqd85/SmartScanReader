package com.smartscan.reader

import android.app.Application
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfImportHelper
import java.io.File

class AppContainer(application: Application) {
    val database: AppDatabase by lazy { AppDatabase.create(application) }

    val documentsRootDir: File by lazy {
        File(application.filesDir, "documents").apply { mkdirs() }
    }

    val pdfBuilder: PdfBuilder by lazy { PdfBuilder() }

    val documentScannerHelper: DocumentScannerHelper by lazy { DocumentScannerHelper() }

    val pdfImportHelper: PdfImportHelper by lazy { PdfImportHelper(application) }

    val documentRepository: DocumentRepository by lazy {
        DocumentRepository(
            documentDao = database.documentDao(),
            documentsRootDir = documentsRootDir,
            pdfBuilder = pdfBuilder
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
