package com.smartscan.reader.ui.common

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.CloudUploadResult
import com.smartscan.reader.domain.cloud.NetworkChecker
import com.smartscan.reader.domain.export.ExportPageData
import com.smartscan.reader.domain.export.SearchablePdfBackend
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.testutil.TestDocumentDao
import com.smartscan.reader.testutil.TestOcrDao
import com.smartscan.reader.testutil.createFakePdfBuilder
import com.smartscan.reader.testutil.createTestSettingsDataStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class PostScanSaveCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val noopOcrRunner = object : OcrRunner {
        override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> =
            Result.success(OcrPageResult("MLKIT", emptyList(), 100, 100))
    }

    private fun fakeCloudUploader(
        provider: CloudProviderType = CloudProviderType.GOOGLE_DRIVE,
        remotePath: String = "/remote/test.pdf"
    ): CloudUploadResult = CloudUploadResult(
        provider = provider,
        remoteId = "rid_1",
        remotePath = remotePath,
        fileName = "test.pdf",
        sizeBytes = 128L
    )

    @Test
    fun executeAppOnly_renamesMovesAndRebuildsPdfWhenPresetChanges() = runTest {
        val docsDir = tempFolder.newFolder("docs")
        val exportsDir = tempFolder.newFolder("exports")
        val pendingDir = tempFolder.newFolder("pending")
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("coord1.preferences_pb"))

        val pdfBuilder = createFakePdfBuilder()
        val docRepo = DocumentRepository(docDao, docsDir, pdfBuilder = pdfBuilder)
        val ocrRepo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = noopOcrRunner,
            settingsProvider = { AppSettings() }
        )

        val docId = "doc_1"
        val docDir = File(docsDir, docId).apply { mkdirs() }
        val pageFile = File(docDir, "page_001.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val pdfFile = File(docDir, "document.pdf").apply { writeText("%PDF-1.4\nOLD", StandardCharsets.US_ASCII) }
        val initialDoc = DocumentEntity(
            id = docId,
            title = "Scan Temp",
            pdfPath = pdfFile.absolutePath,
            coverImagePath = pageFile.absolutePath,
            pageCount = 1,
            sourceType = SourceType.SCAN,
            folderName = "",
            createdAt = 1_000L,
            updatedAt = 1_000L
        )
        docDao.insertDocumentWithPages(
            initialDoc,
            listOf(
                PageEntity(
                    id = "pg_1",
                    documentId = docId,
                    pageIndex = 0,
                    imagePath = pageFile.absolutePath,
                    ocrStatus = OcrStatus.DONE
                )
            )
        )

        val cloudManager = CloudUploadManager(
            settingsDataStore = settingsStore,
            uploader = { provider, _, _, _ -> Result.success(fakeCloudUploader(provider)) },
            statusUpdater = { _, _, _ -> },
            networkChecker = object : NetworkChecker { override fun isOnline(): Boolean = false },
            pendingUploadsDir = pendingDir
        )

        val coordinator = PostScanSaveCoordinator(
            documentRepository = docRepo,
            ocrRepository = ocrRepo,
            settingsDataStore = settingsStore,
            searchablePdfExporter = SearchablePdfExporter(),
            safStorageConnector = null,
            cloudUploadManager = cloudManager,
            exportsDir = exportsDir
        )

        val outcome = coordinator.execute(
            PostScanSaveRequest(
                document = initialDoc,
                finalTitle = "261222_QD_125_Test",
                finalFolder = "Hành chính",
                outputFormat = PostScanOutputFormat.ORIGINAL_PDF,
                qualityPreset = PdfQualityPreset.COMPACT,
                destination = PostScanDestination.AppOnly,
                autoTitled = true,
                initialQualityPreset = PdfQualityPreset.HIGH
            )
        ).getOrThrow()

        assertEquals("261222_QD_125_Test", outcome.document.title)
        assertEquals("Hành chính", outcome.document.folderName)
        assertEquals("261222_QD_125_Test", docDao.getDocumentById(docId)?.title)
        assertEquals("Hành chính", docDao.getDocumentById(docId)?.folderName)
        assertTrue(File(outcome.document.pdfPath).readText(StandardCharsets.US_ASCII).contains("PAGES=1"))
    }

    @Test
    fun executeAppOnly_searchablePdfReplacesDocumentPdfAndCleansTempFile() = runTest {
        val docsDir = tempFolder.newFolder("docs2")
        val exportsDir = tempFolder.newFolder("exports2")
        val pendingDir = tempFolder.newFolder("pending2")
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("coord2.preferences_pb"))

        val docId = "doc_s"
        val docDir = File(docsDir, docId).apply { mkdirs() }
        val pageFile = File(docDir, "page_001.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val pdfFile = File(docDir, "document.pdf").apply { writeText("%PDF-1.4\nORIG", StandardCharsets.US_ASCII) }
        val doc = DocumentEntity(
            id = docId,
            title = "Searchable Test",
            pdfPath = pdfFile.absolutePath,
            coverImagePath = pageFile.absolutePath,
            pageCount = 1,
            sourceType = SourceType.SCAN,
            createdAt = 1_000L,
            updatedAt = 1_000L
        )
        docDao.insertDocumentWithPages(
            doc,
            listOf(PageEntity("pg_s", docId, 0, pageFile.absolutePath, ocrStatus = OcrStatus.DONE))
        )
        ocrDao.upsertParagraphs(
            listOf(ParagraphEntity("para_s", "pg_s", 0, "Hello world", bboxLeft = 0.1f, bboxTop = 0.1f, bboxRight = 0.9f, bboxBottom = 0.2f))
        )

        val fakeExporter = SearchablePdfExporter(
            backend = object : SearchablePdfBackend {
                override fun writeSearchablePdf(pages: List<ExportPageData>, outputTempFile: File): Int {
                    outputTempFile.writeText("%PDF-1.4\nSEARCHABLE_OK", StandardCharsets.US_ASCII)
                    return pages.size
                }
            }
        )

        val cloudManager = CloudUploadManager(
            settingsDataStore = settingsStore,
            uploader = { provider, _, _, _ -> Result.success(fakeCloudUploader(provider, "/r.pdf")) },
            statusUpdater = { _, _, _ -> },
            networkChecker = object : NetworkChecker { override fun isOnline(): Boolean = false },
            pendingUploadsDir = pendingDir
        )

        val coordinator = PostScanSaveCoordinator(
            documentRepository = DocumentRepository(docDao, docsDir, pdfBuilder = createFakePdfBuilder()),
            ocrRepository = OcrRepository(docDao, ocrDao, noopOcrRunner, { AppSettings() }),
            settingsDataStore = settingsStore,
            searchablePdfExporter = fakeExporter,
            safStorageConnector = null,
            cloudUploadManager = cloudManager,
            exportsDir = exportsDir
        )

        val outcome = coordinator.execute(
            PostScanSaveRequest(
                document = doc,
                finalTitle = doc.title,
                finalFolder = "",
                outputFormat = PostScanOutputFormat.SEARCHABLE_PDF,
                qualityPreset = PdfQualityPreset.STANDARD,
                destination = PostScanDestination.AppOnly,
                autoTitled = false
            )
        ).getOrThrow()

        assertEquals("SEARCHABLE_OK", File(outcome.document.pdfPath).readText(StandardCharsets.US_ASCII).substringAfter("\n"))
        assertTrue("Temp searchable export should be cleaned up", exportsDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun executeDirectCloud_failsWhenNotConnectedAndEnqueuesWhenConnected() = runTest {
        val docsDir = tempFolder.newFolder("docs3")
        val exportsDir = tempFolder.newFolder("exports3")
        val pendingDir = tempFolder.newFolder("pending3")
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("coord3.preferences_pb"))

        val pdfFile = File(docsDir, "cloud.pdf").apply { writeText("%PDF-1.4\nDATA", StandardCharsets.US_ASCII) }
        val doc = DocumentEntity("doc_c", "Cloud Doc", pdfFile.absolutePath, "", 1, SourceType.IMPORT, createdAt = 1L, updatedAt = 1L)
        docDao.upsertDocument(doc)

        val cloudManager = CloudUploadManager(
            settingsDataStore = settingsStore,
            uploader = { provider, _, _, _ -> Result.success(fakeCloudUploader(provider, "/drive/doc.pdf")) },
            statusUpdater = { _, _, _ -> },
            networkChecker = object : NetworkChecker { override fun isOnline(): Boolean = false },
            pendingUploadsDir = pendingDir
        )

        val coordinator = PostScanSaveCoordinator(
            documentRepository = DocumentRepository(docDao, docsDir, pdfBuilder = createFakePdfBuilder()),
            ocrRepository = OcrRepository(docDao, ocrDao, noopOcrRunner, { AppSettings() }),
            settingsDataStore = settingsStore,
            searchablePdfExporter = SearchablePdfExporter(),
            safStorageConnector = null,
            cloudUploadManager = cloudManager,
            exportsDir = exportsDir
        )

        val disconnected = coordinator.execute(
            PostScanSaveRequest(
                doc, doc.title, "", PostScanOutputFormat.ORIGINAL_PDF, PdfQualityPreset.STANDARD,
                PostScanDestination.DirectCloud(CloudProviderType.GOOGLE_DRIVE), false
            )
        )
        assertTrue(disconnected.isFailure)

        settingsStore.upsertCloudAccount(
            CloudAccountConfig(
                provider = CloudProviderType.GOOGLE_DRIVE,
                encryptedAccessToken = "token-123",
                tokenExpiresAtMs = System.currentTimeMillis() + 3_600_000L,
                defaultFolderId = "folder_1",
                defaultFolderName = "SmartScan",
                enabled = true
            )
        )
        val connected = coordinator.execute(
            PostScanSaveRequest(
                doc, doc.title, "", PostScanOutputFormat.ORIGINAL_PDF, PdfQualityPreset.STANDARD,
                PostScanDestination.DirectCloud(CloudProviderType.GOOGLE_DRIVE), false
            )
        ).getOrThrow()
        assertNotNull(connected.message)
        assertTrue(connected.message.contains("Google Drive"))
    }
}
