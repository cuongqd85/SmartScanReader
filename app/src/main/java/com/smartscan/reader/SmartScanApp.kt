package com.smartscan.reader

import android.app.Application
import androidx.room.withTransaction
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.remote.GeminiClient
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.ai.AiDocumentNamingService
import com.smartscan.reader.domain.ai.AiServiceGateway
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.backup.RoomLibraryBackupPort
import com.smartscan.reader.domain.branding.AppIconManager
import com.smartscan.reader.domain.cloud.AndroidNetworkChecker
import com.smartscan.reader.domain.cloud.CloudConnectorRegistry
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.CloudUploadWorker
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.export.BilingualPdfExporter
import com.smartscan.reader.domain.export.ImageGalleryExporter
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.ocr.AiVisionOcrEngine
import com.smartscan.reader.domain.ocr.HybridOcrCoordinator
import com.smartscan.reader.domain.ocr.MlKitOcrEngine
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.SignatureStore
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.security.AppLockController
import com.smartscan.reader.domain.share.IncomingShareHandler
import com.smartscan.reader.domain.study.EnglishTextLessonImporter
import com.smartscan.reader.domain.study.WebArticleLessonImporter
import com.smartscan.reader.domain.translate.HybridTranslationService
import com.smartscan.reader.domain.translate.OfflineTranslator
import com.smartscan.reader.domain.translate.OfflineTranslatorFactory
import com.smartscan.reader.domain.tts.AiVoiceTtsManager
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.update.AppUpdateChecker
import com.smartscan.reader.domain.update.AppUpdateDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AppContainer(application: Application) {
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    val database: AppDatabase by lazy { AppDatabase.create(application) }

    val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(application) }

    val appLockController: AppLockController by lazy { AppLockController() }

    val documentsRootDir: File by lazy {
        File(application.filesDir, "documents").apply { mkdirs() }
    }

    val pendingUploadsDir: File by lazy {
        File(application.filesDir, "pending_uploads").apply { mkdirs() }
    }

    val exportsCacheDir: File by lazy {
        File(application.cacheDir, "exports").apply { mkdirs() }
    }

    val updatesCacheDir: File by lazy {
        File(application.cacheDir, "updates").apply { mkdirs() }
    }

    val ttsAudioCacheDir: File by lazy {
        File(application.cacheDir, "tts_audio").apply { mkdirs() }
    }

    val signaturesDir: File by lazy {
        File(application.filesDir, "signatures").apply { mkdirs() }
    }

    val signatureStore: SignatureStore by lazy {
        SignatureStore(signaturesDir = signaturesDir)
    }

    val pdfBuilder: PdfBuilder by lazy { PdfBuilder() }

    val documentScannerHelper: DocumentScannerHelper by lazy { DocumentScannerHelper() }

    val pdfImportHelper: PdfImportHelper by lazy { PdfImportHelper(application) }

    val geminiClient: GeminiClient by lazy { GeminiClient() }

    val aiServiceGateway: AiServiceGateway by lazy {
        AiServiceGateway.createDefault(
            geminiClient = geminiClient,
            settingsProvider = { settingsDataStore.getSettings() },
            secretCipher = settingsDataStore.secretCipher
        )
    }

    val aiDocumentNamingService: AiDocumentNamingService by lazy {
        AiDocumentNamingService(
            aiGateway = aiServiceGateway,
            settingsProvider = { settingsDataStore.getSettings() }
        )
    }

    val mlKitOcrEngine: MlKitOcrEngine by lazy { MlKitOcrEngine() }

    val smartTitleGenerator: SmartTitleGenerator by lazy {
        SmartTitleGenerator(ocrEngine = mlKitOcrEngine)
    }

    val incomingShareHandler: IncomingShareHandler by lazy {
        IncomingShareHandler(context = application)
    }

    val appUpdateChecker: AppUpdateChecker by lazy { AppUpdateChecker() }

    val appUpdateDownloader: AppUpdateDownloader by lazy {
        AppUpdateDownloader(updatesDir = updatesCacheDir)
    }

    val aiVisionOcrEngine: AiVisionOcrEngine by lazy {
        AiVisionOcrEngine(
            aiGateway = aiServiceGateway,
            settingsProvider = { settingsDataStore.getSettings() }
        )
    }

    val hybridOcrCoordinator: HybridOcrCoordinator by lazy {
        HybridOcrCoordinator(
            mlKitEngine = mlKitOcrEngine,
            geminiEngine = aiVisionOcrEngine
        )
    }

    val offlineTranslator: OfflineTranslator by lazy { OfflineTranslatorFactory.create() }

    val hybridTranslationService: HybridTranslationService by lazy {
        HybridTranslationService(
            geminiApi = geminiClient,
            offlineTranslator = offlineTranslator,
            settingsProvider = { settingsDataStore.getSettings() },
            aiGateway = aiServiceGateway
        )
    }

    val aiVoiceTtsManager: AiVoiceTtsManager by lazy {
        AiVoiceTtsManager(
            cacheDir = ttsAudioCacheDir,
            synthesizer = geminiClient,
            settingsProvider = { settingsDataStore.getSettings() },
            aiGateway = aiServiceGateway
        )
    }

    val ttsManager: EnglishTtsManager by lazy {
        EnglishTtsManager(
            context = application,
            aiVoiceManager = aiVoiceTtsManager,
            settingsProvider = { settingsDataStore.getSettings() }
        )
    }

    val searchablePdfExporter: SearchablePdfExporter by lazy { SearchablePdfExporter() }

    val bilingualPdfExporter: BilingualPdfExporter by lazy { BilingualPdfExporter() }

    val imageGalleryExporter: ImageGalleryExporter by lazy { ImageGalleryExporter(context = application) }

    val sampleDocumentGenerator: SampleDocumentGenerator by lazy { SampleDocumentGenerator() }

    val englishTextLessonImporter: EnglishTextLessonImporter by lazy {
        EnglishTextLessonImporter(
            documentDao = database.documentDao(),
            ocrDao = database.ocrDao(),
            documentsRootDir = documentsRootDir,
            pdfBuilder = pdfBuilder,
            runInTransaction = { block ->
                database.withTransaction { block() }
            }
        )
    }

    val webArticleLessonImporter: WebArticleLessonImporter by lazy {
        WebArticleLessonImporter(textLessonImporter = englishTextLessonImporter)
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
            settingsProvider = { settingsDataStore.getSettings() },
            backgroundScope = applicationScope
        )
    }

    val translationRepository: TranslationRepository by lazy {
        TranslationRepository(
            ocrDao = database.ocrDao(),
            translationDao = database.translationDao(),
            translationService = hybridTranslationService
        )
    }

    val vocabRepository: VocabRepository by lazy {
        VocabRepository(vocabDao = database.vocabDao())
    }

    val safStorageConnector: SafStorageConnector by lazy {
        SafStorageConnector(context = application)
    }

    val libraryBackupPort: RoomLibraryBackupPort by lazy {
        RoomLibraryBackupPort(
            database = database,
            documentsRootDir = documentsRootDir
        )
    }

    val backupRestoreManager: BackupRestoreManager by lazy {
        BackupRestoreManager(
            vocabDao = database.vocabDao(),
            translationDao = database.translationDao(),
            settingsProvider = { settingsDataStore.getSettings() },
            settingsApplier = { backup, restoreSecrets ->
                BackupRestoreManager.applySettingsBackup(
                    dataStore = settingsDataStore,
                    backup = backup,
                    restoreSecrets = restoreSecrets,
                    appIconApplier = { option -> AppIconManager.applyIcon(application, option) },
                    safPermissionValidator = { uri -> safStorageConnector.hasValidTreePermission(uri) }
                )
            },
            documentExists = { docId -> database.documentDao().getDocumentById(docId) != null },
            secretDecryptor = { encrypted -> settingsDataStore.decryptApiKey(encrypted) },
            libraryBackupPort = libraryBackupPort,
            settingsWarningsApplier = { backup, restoreSecrets ->
                val warnings = mutableListOf<String>()
                val restoredSecret = BackupRestoreManager.applySettingsBackup(
                    dataStore = settingsDataStore,
                    backup = backup,
                    restoreSecrets = restoreSecrets,
                    appIconApplier = { option -> AppIconManager.applyIcon(application, option) },
                    safPermissionValidator = { uri -> safStorageConnector.hasValidTreePermission(uri) },
                    warningsOut = warnings
                )
                restoredSecret to warnings
            }
        )
    }

    val cloudConnectorRegistry: CloudConnectorRegistry by lazy {
        CloudConnectorRegistry(
            settingsDataStore = settingsDataStore,
            secretCipher = settingsDataStore.secretCipher
        )
    }

    val androidNetworkChecker: AndroidNetworkChecker by lazy {
        AndroidNetworkChecker(context = application)
    }

    val cloudUploadManager: CloudUploadManager by lazy {
        CloudUploadManager(
            settingsDataStore = settingsDataStore,
            uploader = { provider, pdfFile, remoteFileName, targetFolder ->
                cloudConnectorRegistry.uploadPdfWithAutoRefresh(
                    provider = provider,
                    pdfFile = pdfFile,
                    remoteFileName = remoteFileName,
                    targetFolder = targetFolder
                )
            },
            statusUpdater = { docId, syncStatus, remotePath ->
                documentRepository.updateDocumentCloudSync(docId, syncStatus, remotePath)
            },
            networkChecker = androidNetworkChecker,
            scope = applicationScope,
            pendingUploadsDir = pendingUploadsDir,
            workScheduler = CloudUploadWorker.scheduler(application)
        )
    }

    val postScanSaveCoordinator: com.smartscan.reader.ui.common.PostScanSaveCoordinator by lazy {
        com.smartscan.reader.ui.common.PostScanSaveCoordinator(
            documentRepository = documentRepository,
            ocrRepository = ocrRepository,
            settingsDataStore = settingsDataStore,
            searchablePdfExporter = searchablePdfExporter,
            safStorageConnector = safStorageConnector,
            cloudUploadManager = cloudUploadManager,
            exportsDir = exportsCacheDir
        )
    }
}

class SmartScanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Tự động mã hóa gemini_api_key plaintext cũ bằng Android Keystore ngay khi khởi chạy.
        container.applicationScope.launch {
            runCatching { container.appUpdateDownloader.cleanupStaleUpdateApks() }
            runCatching { container.documentRepository.purgeExpiredTrash() }
            runCatching { container.settingsDataStore.migratePlaintextSecretsIfNeeded() }
            runCatching {
                container.cloudUploadManager.loadInitialQueue(resetStuckUploading = true)
                container.cloudUploadManager.processQueue()
            }
        }
        container.androidNetworkChecker.registerOnAvailableCallback {
            container.applicationScope.launch {
                runCatching { container.cloudUploadManager.onNetworkAvailable() }
            }
        }
    }

    override fun onTerminate() {
        if (::container.isInitialized) {
            container.aiVoiceTtsManager.stopPlayback()
            container.ttsManager.shutdown()
            container.offlineTranslator.close()
        }
        super.onTerminate()
    }
}
