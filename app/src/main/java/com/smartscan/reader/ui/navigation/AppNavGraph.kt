package com.smartscan.reader.ui.navigation

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smartscan.reader.AppContainer
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.cloud.CloudUploadEvent
import com.smartscan.reader.domain.onboarding.OnboardingDecision
import com.smartscan.reader.domain.onboarding.OnboardingResolver
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.share.IncomingSharePayload
import com.smartscan.reader.domain.update.AppUpdateInfo
import com.smartscan.reader.domain.update.UpdateCheckResult
import com.smartscan.reader.domain.update.UpdateDownloadState
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.OnboardingModeDialog
import com.smartscan.reader.ui.common.PostScanSaveDraft
import com.smartscan.reader.ui.common.PostScanSaveSheet
import com.smartscan.reader.ui.common.PreparedPdfExport
import com.smartscan.reader.ui.common.ShareHelper
import com.smartscan.reader.ui.common.UpdateAvailableDialog
import com.smartscan.reader.ui.library.LibraryScreen
import com.smartscan.reader.ui.library.LibraryViewModel
import com.smartscan.reader.ui.settings.SettingsScreen
import com.smartscan.reader.ui.settings.SettingsViewModel
import com.smartscan.reader.ui.share.IncomingShareSheet
import com.smartscan.reader.ui.viewer.DocumentDetailScreen
import com.smartscan.reader.ui.viewer.DocumentDetailViewModel
import com.smartscan.reader.ui.vocab.VocabScreen
import com.smartscan.reader.ui.vocab.VocabViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val scanOnlyDestinations = listOf(
    TopLevelDestination(Routes.LIBRARY, "Thư viện", Icons.AutoMirrored.Rounded.LibraryBooks),
    TopLevelDestination(Routes.SETTINGS, "Cài đặt", Icons.Rounded.Settings)
)

private val fullStudyDestinations = listOf(
    TopLevelDestination(Routes.LIBRARY, "Thư viện", Icons.AutoMirrored.Rounded.LibraryBooks),
    TopLevelDestination(Routes.VOCAB, "Học TA", Icons.Rounded.School),
    TopLevelDestination(Routes.SETTINGS, "Cài đặt", Icons.Rounded.Settings)
)

private val allTopLevelRoutes = setOf(Routes.LIBRARY, Routes.VOCAB, Routes.SETTINGS)

@Composable
fun AppNavGraph(
    container: AppContainer,
    incomingShareIntent: Intent? = null,
    onConsumeIncomingShareIntent: () -> Unit = {},
    oauthRedirectUri: String? = null,
    onConsumeOAuthRedirectUri: () -> Unit = {}
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val showBottomBar = currentDestination?.hierarchy?.any { it.route in allTopLevelRoutes } == true

    val scope = rememberCoroutineScope()
    val globalSnackbarHostState = remember { SnackbarHostState() }
    val allDocuments by container.documentRepository.observeAllDocuments()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val appSettingsState by container.settingsDataStore.settingsFlow
        .collectAsStateWithLifecycle(initialValue = null)
    val appSettings = appSettingsState ?: AppSettings()
    val visibleDestinations = if (appSettings.englishStudyAddonEnabled) {
        fullStudyDestinations
    } else {
        scanOnlyDestinations
    }
    var showOnboardingDialog by remember { mutableStateOf(false) }
    var autoUpdateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var autoDownloadState by remember { mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle) }
    var autoDownloadJob by remember { mutableStateOf<Job?>(null) }
    var sharePayload by remember { mutableStateOf<IncomingSharePayload?>(null) }
    var shareBusyMessage by remember { mutableStateOf<String?>(null) }
    var sharePostScanDraft by remember { mutableStateOf<PostScanSaveDraft?>(null) }
    var pendingShareSafCreate by remember { mutableStateOf<Pair<PreparedPdfExport, String>?>(null) }

    val allFolders = remember(allDocuments) {
        allDocuments.map { it.folderName }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val shareSafCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pending = pendingShareSafCreate
        pendingShareSafCreate = null
        if (uri != null && pending != null) {
            scope.launch {
                shareBusyMessage = "Đang lưu PDF ra thư mục đã chọn..."
                val res = container.safStorageConnector.writeFileToDocumentUri(uri, pending.first.file)
                if (pending.first.isTemporary) runCatching { pending.first.file.delete() }
                shareBusyMessage = null
                res.onSuccess {
                    globalSnackbarHostState.showSnackbar("Đã lưu \"${pending.first.suggestedFileName}\"")
                }.onFailure { err ->
                    globalSnackbarHostState.showSnackbar(err.message ?: "Không thể ghi tệp PDF.")
                }
                navController.navigate(Routes.documentDetail(pending.second))
            }
        } else if (pending != null) {
            if (pending.first.isTemporary) runCatching { pending.first.file.delete() }
            navController.navigate(Routes.documentDetail(pending.second))
        }
    }

    val shareSafTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                container.safStorageConnector.takePersistableTreePermission(uri)
                    .onSuccess { label ->
                        container.settingsDataStore.setSafDefaultFolder(uri.toString(), label)
                        globalSnackbarHostState.showSnackbar("Đã đặt thư mục lưu mặc định: \"$label\"")
                    }
                    .onFailure { err ->
                        globalSnackbarHostState.showSnackbar(err.message ?: "Không thể lưu quyền thư mục.")
                    }
            }
        }
    }

    // Xử lý callback OAuth 2.0 PKCE (Google Drive / OneDrive / Dropbox)
    LaunchedEffect(oauthRedirectUri) {
        val rawUri = oauthRedirectUri ?: return@LaunchedEffect
        onConsumeOAuthRedirectUri()
        shareBusyMessage = "Đang hoàn tất liên kết tài khoản Cloud..."
        val res = container.cloudConnectorRegistry.handleOAuthRedirect(rawUri)
        shareBusyMessage = null
        res.onSuccess { acc ->
            globalSnackbarHostState.showSnackbar(
                "Đã liên kết ${acc.provider.displayName} (${acc.accountLabel.ifBlank { acc.provider.shortLabel }})"
            )
        }.onFailure { err ->
            globalSnackbarHostState.showSnackbar(err.message ?: "Liên kết Cloud thất bại.")
        }
    }

    // Lắng nghe thông báo hoàn tất/lỗi từ hàng đợi tải lên Cloud nền
    LaunchedEffect(Unit) {
        container.cloudUploadManager.events.collect { event ->
            val msg = when (event) {
                is CloudUploadEvent.Succeeded ->
                    "Đã tải lên ${event.provider.displayName}: ${event.remotePath}"
                is CloudUploadEvent.Failed ->
                    "Lỗi tải lên ${event.provider.displayName}: ${event.message}"
                is CloudUploadEvent.QueuedOffline ->
                    "Mất mạng — đã lưu hàng đợi chờ tải lên ${event.provider.displayName}"
            }
            globalSnackbarHostState.showSnackbar(msg)
        }
    }

    // Dọn dẹp thư mục chia sẻ tạm quá 24 giờ
    LaunchedEffect(Unit) {
        container.incomingShareHandler.cleanupStaleSessions()
    }

    // Xử lý Share Intent (onCreate & onNewIntent): sao chép stream content:// ngay lập tức
    LaunchedEffect(incomingShareIntent) {
        val intent = incomingShareIntent ?: return@LaunchedEffect
        onConsumeIncomingShareIntent()
        shareBusyMessage = "Đang nhận tệp chia sẻ..."
        val parsed = container.incomingShareHandler.handleIntent(intent)
        shareBusyMessage = null
        if (parsed != null) {
            sharePayload = parsed
        }
    }

    // Đồng bộ cấu hình TTS toàn cục
    LaunchedEffect(Unit) {
        container.settingsDataStore.settingsFlow.collect { settings ->
            container.ttsManager.setSpeechRate(settings.ttsSpeed)
            container.ttsManager.setAccent(settings.ttsAccent)
            container.ttsManager.setPreferredEngine(settings.preferredTtsEngine, forceReinit = true)
        }
    }

    // Tự nhận diện người dùng nâng cấp từ v1.0–v1.8 để không mất tab Học Tiếng Anh;
    // chỉ hiện hộp thoại chọn chế độ lần đầu cho người cài mới chưa có dữ liệu.
    LaunchedEffect(Unit) {
        val settings = container.settingsDataStore.getSettings()
        if (!settings.hasCompletedOnboarding) {
            val vocabCount = container.vocabRepository.count()
            val documentCount = container.documentRepository.getDocumentCount()
            when (
                val decision = OnboardingResolver.resolve(
                    hasCompletedOnboarding = settings.hasCompletedOnboarding,
                    vocabCount = vocabCount,
                    documentCount = documentCount
                )
            ) {
                OnboardingDecision.AlreadyCompleted -> Unit
                is OnboardingDecision.AutoCompleteExistingUser -> {
                    container.settingsDataStore.completeOnboarding(decision.enableEnglishAddon)
                }
                OnboardingDecision.ShowOnboardingDialog -> {
                    showOnboardingDialog = true
                }
            }
        }
    }

    // Nếu tắt công tắc Học Tiếng Anh khi đang đứng ở route VOCAB, điều hướng an toàn về Thư viện.
    LaunchedEffect(appSettingsState?.englishStudyAddonEnabled, currentDestination?.route) {
        val loaded = appSettingsState ?: return@LaunchedEffect
        if (!loaded.englishStudyAddonEnabled && currentDestination?.route == Routes.VOCAB) {
            navController.navigate(Routes.LIBRARY) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = false
                }
                launchSingleTop = true
                restoreState = false
            }
        }
    }

    // Kiểm tra cập nhật tự động nhẹ nhàng khi mở app (giãn cách tối thiểu 12 giờ)
    LaunchedEffect(Unit) {
        val settings = container.settingsDataStore.getSettings()
        if (!settings.autoCheckUpdates) return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheckMs < SettingsDataStore.AUTO_UPDATE_CHECK_INTERVAL_MS) {
            return@LaunchedEffect
        }
        container.settingsDataStore.setLastUpdateCheckMs(now)
        val result = container.appUpdateChecker.checkLatestRelease(
            currentVersion = BuildConfig.VERSION_NAME,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            preferredEdition = BuildConfig.APP_EDITION
        )
        if (result is UpdateCheckResult.UpdateAvailable &&
            result.info.versionTag != settings.skippedUpdateVersion
        ) {
            autoUpdateInfo = result.info
            autoDownloadState = UpdateDownloadState.Idle
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(globalSnackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    visibleDestinations.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any {
                            it.route == destination.route
                        } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = destination.label) },
                            label = { Text(destination.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = if (showBottomBar) {
                val bottomPadding = innerPadding.calculateBottomPadding()
                Modifier
                    .padding(bottom = bottomPadding)
                    .consumeWindowInsets(PaddingValues(bottom = bottomPadding))
            } else {
                Modifier
            }
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.LIBRARY
            ) {
                composable(Routes.LIBRARY) {
                    val vm: LibraryViewModel = viewModel(
                        factory = LibraryViewModel.factory(
                            repository = container.documentRepository,
                            pdfImportHelper = container.pdfImportHelper,
                            settingsDataStore = container.settingsDataStore,
                            sampleDocumentGenerator = container.sampleDocumentGenerator,
                            smartTitleGenerator = container.smartTitleGenerator,
                            aiDocumentNamingService = container.aiDocumentNamingService,
                            ocrRepository = container.ocrRepository,
                            safStorageConnector = container.safStorageConnector,
                            cloudUploadManager = container.cloudUploadManager,
                            postScanSaveCoordinator = container.postScanSaveCoordinator
                        )
                    )
                    LibraryScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        onOpenDocument = { docId, autoTitled, initialPageIndex ->
                            navController.navigate(
                                Routes.documentDetail(
                                    documentId = docId,
                                    autoTitled = autoTitled,
                                    initialPageIndex = initialPageIndex
                                )
                            )
                        }
                    )
                }

                composable(Routes.VOCAB) {
                    val vm: VocabViewModel = viewModel(
                        factory = VocabViewModel.factory(
                            vocabRepository = container.vocabRepository,
                            documentRepository = container.documentRepository,
                            ocrDao = container.database.ocrDao(),
                            ocrRepository = container.ocrRepository,
                            pdfImportHelper = container.pdfImportHelper,
                            englishTextLessonImporter = container.englishTextLessonImporter,
                            ttsManager = container.ttsManager,
                            settingsDataStore = container.settingsDataStore,
                            exportsDir = container.exportsCacheDir
                        )
                    )
                    VocabScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        onOpenDocument = { docId, openReader ->
                            navController.navigate(
                                Routes.documentDetail(
                                    documentId = docId,
                                    openReader = openReader
                                )
                            )
                        }
                    )
                }

                composable(Routes.SETTINGS) {
                    val vm: SettingsViewModel = viewModel(
                        factory = SettingsViewModel.factory(
                            settingsDataStore = container.settingsDataStore,
                            documentRepository = container.documentRepository,
                            translationRepository = container.translationRepository,
                            offlineTranslator = container.offlineTranslator,
                            geminiApi = container.geminiClient,
                            aiGateway = container.aiServiceGateway,
                            ttsManager = container.ttsManager,
                            aiVoiceManager = container.aiVoiceTtsManager,
                            backupRestoreManager = container.backupRestoreManager,
                            updateChecker = container.appUpdateChecker,
                            updateDownloader = container.appUpdateDownloader,
                            safStorageConnector = container.safStorageConnector,
                            cloudConnectorRegistry = container.cloudConnectorRegistry,
                            cloudUploadManager = container.cloudUploadManager,
                            exportsDir = container.exportsCacheDir,
                            sampleDocumentGenerator = container.sampleDocumentGenerator
                        )
                    )
                    SettingsScreen(viewModel = vm)
                }

                composable(
                    route = Routes.DOCUMENT_DETAIL,
                    arguments = listOf(
                        navArgument(Routes.ARG_DOCUMENT_ID) { type = NavType.StringType },
                        navArgument(Routes.ARG_AUTO_TITLED) {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument(Routes.ARG_INITIAL_PAGE) {
                            type = NavType.IntType
                            defaultValue = 0
                        },
                        navArgument(Routes.ARG_OPEN_READER) {
                            type = NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { entry ->
                    val documentId = entry.arguments?.getString(Routes.ARG_DOCUMENT_ID)
                        ?: return@composable
                    val autoTitled = entry.arguments?.getBoolean(Routes.ARG_AUTO_TITLED) ?: false
                    val initialPageIndex = (entry.arguments?.getInt(Routes.ARG_INITIAL_PAGE) ?: 0)
                        .coerceAtLeast(0)
                    val openReader = entry.arguments?.getBoolean(Routes.ARG_OPEN_READER) ?: false
                    val vm: DocumentDetailViewModel = viewModel(
                        factory = DocumentDetailViewModel.factory(
                            documentId = documentId,
                            initialPageIndex = initialPageIndex,
                            repository = container.documentRepository,
                            ocrRepository = container.ocrRepository,
                            translationRepository = container.translationRepository,
                            vocabRepository = container.vocabRepository,
                            ttsManager = container.ttsManager,
                            settingsDataStore = container.settingsDataStore,
                            exportsDir = container.exportsCacheDir,
                            searchablePdfExporter = container.searchablePdfExporter,
                            bilingualPdfExporter = container.bilingualPdfExporter,
                            safStorageConnector = container.safStorageConnector,
                            cloudUploadManager = container.cloudUploadManager,
                            postScanSaveCoordinator = container.postScanSaveCoordinator,
                            aiServiceGateway = container.aiServiceGateway
                        )
                    )
                    DocumentDetailScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        autoTitledOnOpen = autoTitled,
                        initialPageIndex = initialPageIndex,
                        openReaderOnOpen = openReader,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }

    sharePayload?.let { payload ->
        IncomingShareSheet(
            payload = payload,
            existingDocuments = allDocuments,
            defaultAutoEnhance = appSettings.autoEnhanceTextOnImport,
            isBusy = shareBusyMessage != null,
            onRotateItem = { target ->
                if (payload is IncomingSharePayload.Images) {
                    scope.launch {
                        shareBusyMessage = "Đang xoay ảnh..."
                        val rotated = container.incomingShareHandler.rotateSharedImage(target, clockwise = true)
                        shareBusyMessage = null
                        sharePayload = payload.copy(
                            items = payload.items.map { if (it.id == rotated.id) rotated else it }
                        )
                    }
                }
            },
            onMoveItem = { from, to ->
                if (payload is IncomingSharePayload.Images &&
                    from in payload.items.indices &&
                    to in payload.items.indices &&
                    from != to
                ) {
                    val mutable = payload.items.toMutableList()
                    val moved = mutable.removeAt(from)
                    mutable.add(to, moved)
                    sharePayload = payload.copy(items = mutable)
                }
            },
            onRemoveItem = { itemId ->
                if (payload is IncomingSharePayload.Images && payload.items.size > 1) {
                    sharePayload = payload.copy(
                        items = payload.items.filterNot { it.id == itemId }
                    )
                }
            },
            onConfirmImagesNew = { title, autoEnhance ->
                if (payload is IncomingSharePayload.Images) {
                    scope.launch {
                        shareBusyMessage = "Đang tạo tài liệu từ ảnh chia sẻ..."
                        val filter = if (autoEnhance) PageFilter.SHARP_TEXT else PageFilter.ORIGINAL
                        val res = container.documentRepository.saveScannedDocument(
                            title = title,
                            pageStreamProviders = payload.items.map { item -> { item.file.inputStream() } },
                            initialFilter = filter,
                            autoDeskew = autoEnhance,
                            qualityPreset = appSettings.pdfQualityPreset,
                            onProgress = { cur, tot ->
                                shareBusyMessage = "Đang xử lý ảnh $cur/$tot..."
                            }
                        )
                        container.incomingShareHandler.cleanupSession(payload.sessionId)
                        shareBusyMessage = null
                        sharePayload = null
                        res.onSuccess { doc ->
                            if (appSettings.autoOcrAfterImport) {
                                container.ocrRepository.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE)
                            }
                            if (appSettings.promptSaveDestinationAfterScan) {
                                sharePostScanDraft = PostScanSaveDraft(
                                    document = doc,
                                    initialQualityPreset = appSettings.pdfQualityPreset
                                )
                            } else {
                                globalSnackbarHostState.showSnackbar("Đã lưu \"${doc.title}\" (${doc.pageCount} trang)")
                                navController.navigate(Routes.documentDetail(doc.id))
                            }
                        }.onFailure { err ->
                            globalSnackbarHostState.showSnackbar(err.message ?: "Không thể lưu ảnh chia sẻ.")
                        }
                    }
                }
            },
            onConfirmImagesAppend = { docId, autoEnhance ->
                if (payload is IncomingSharePayload.Images) {
                    scope.launch {
                        shareBusyMessage = "Đang thêm ảnh vào tài liệu..."
                        val filter = if (autoEnhance) PageFilter.SHARP_TEXT else PageFilter.ORIGINAL
                        val res = container.documentRepository.appendScannedPages(
                            documentId = docId,
                            pageStreamProviders = payload.items.map { item -> { item.file.inputStream() } },
                            initialFilter = filter,
                            autoDeskew = autoEnhance,
                            onProgress = { cur, tot ->
                                shareBusyMessage = "Đang thêm ảnh $cur/$tot..."
                            }
                        )
                        container.incomingShareHandler.cleanupSession(payload.sessionId)
                        shareBusyMessage = null
                        sharePayload = null
                        res.onSuccess { pages ->
                            if (appSettings.autoOcrAfterImport) {
                                container.ocrRepository.enqueueBackgroundOcr(
                                    docId,
                                    OcrMode.MLKIT_OFFLINE,
                                    skipAlreadyDone = true
                                )
                            }
                            globalSnackbarHostState.showSnackbar("Đã thêm ${payload.items.size} trang (tổng ${pages.size} trang)")
                            navController.navigate(
                                Routes.documentDetail(
                                    documentId = docId,
                                    initialPageIndex = (pages.size - payload.items.size).coerceAtLeast(0)
                                )
                            )
                        }.onFailure { err ->
                            globalSnackbarHostState.showSnackbar(err.message ?: "Không thể thêm ảnh vào tài liệu.")
                        }
                    }
                }
            },
            onConfirmPdf = { title ->
                if (payload is IncomingSharePayload.Pdf) {
                    scope.launch {
                        shareBusyMessage = "Đang nhập file PDF chia sẻ..."
                        val docId = container.documentRepository.newDocumentId()
                        val res = runCatching {
                            val imported = container.pdfImportHelper.importPdf(
                                sourceUri = Uri.fromFile(payload.file),
                                documentId = docId,
                                documentDir = container.documentRepository.documentDirectory(docId),
                                onProgress = { cur, tot ->
                                    shareBusyMessage = "Đang chuyển trang PDF $cur/$tot..."
                                }
                            ).copy(title = title)
                            container.documentRepository.saveImportedPdf(imported).getOrThrow()
                        }
                        container.incomingShareHandler.cleanupSession(payload.sessionId)
                        shareBusyMessage = null
                        sharePayload = null
                        res.onSuccess { doc ->
                            if (appSettings.autoOcrAfterImport) {
                                container.ocrRepository.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE)
                            }
                            if (appSettings.promptSaveDestinationAfterScan) {
                                sharePostScanDraft = PostScanSaveDraft(
                                    document = doc,
                                    initialQualityPreset = appSettings.pdfQualityPreset
                                )
                            } else {
                                globalSnackbarHostState.showSnackbar("Đã nhập \"${doc.title}\" (${doc.pageCount} trang)")
                                navController.navigate(Routes.documentDetail(doc.id))
                            }
                        }.onFailure { err ->
                            container.documentRepository.documentDirectory(docId).deleteRecursively()
                            globalSnackbarHostState.showSnackbar(err.message ?: "Không thể nhập file PDF chia sẻ.")
                        }
                    }
                }
            },
            onDismiss = {
                when (payload) {
                    is IncomingSharePayload.Images -> container.incomingShareHandler.cleanupSession(payload.sessionId)
                    is IncomingSharePayload.Pdf -> container.incomingShareHandler.cleanupSession(payload.sessionId)
                    is IncomingSharePayload.Error -> Unit
                }
                sharePayload = null
            }
        )
    }

    sharePostScanDraft?.let { draft ->
        PostScanSaveSheet(
            draft = draft,
            existingFolders = allFolders,
            safDefaultFolderLabel = appSettings.safDefaultFolderLabel,
            hasSafDefaultFolder = appSettings.safDefaultTreeUri.isNotBlank(),
            cloudAccounts = appSettings.cloudAccounts,
            onConfirm = { req ->
                sharePostScanDraft = null
                scope.launch {
                    shareBusyMessage = "Đang hoàn tất lưu tài liệu..."
                    val out = container.postScanSaveCoordinator.execute(req) { p ->
                        shareBusyMessage = p
                    }
                    shareBusyMessage = null
                    out.onSuccess { outcome ->
                        globalSnackbarHostState.showSnackbar(outcome.message)
                        when {
                            outcome.pendingSafCreate != null -> {
                                pendingShareSafCreate = outcome.pendingSafCreate to outcome.document.id
                                shareSafCreateLauncher.launch(outcome.pendingSafCreate.suggestedFileName)
                            }
                            outcome.pendingShare != null -> {
                                ShareHelper.sharePdf(
                                    context,
                                    outcome.pendingShare.file.absolutePath,
                                    outcome.document.title
                                ).onFailure { err ->
                                    globalSnackbarHostState.showSnackbar(err.message ?: "Không thể chia sẻ PDF.")
                                }
                                navController.navigate(Routes.documentDetail(outcome.document.id))
                            }
                            outcome.shouldOpenViewer -> {
                                navController.navigate(Routes.documentDetail(outcome.document.id))
                            }
                        }
                    }.onFailure { err ->
                        globalSnackbarHostState.showSnackbar(err.message ?: "Không thể hoàn tất lưu tài liệu.")
                        navController.navigate(Routes.documentDetail(req.document.id))
                    }
                }
            },
            onPickSafFolderFirst = { shareSafTreeLauncher.launch(null) },
            onDismissOpenViewer = {
                val id = draft.document.id
                sharePostScanDraft = null
                navController.navigate(Routes.documentDetail(id))
            }
        )
    }

    shareBusyMessage?.let { msg ->
        BusyProgressDialog(message = msg)
    }

    if (showOnboardingDialog && sharePayload == null && sharePostScanDraft == null) {
        OnboardingModeDialog(
            onSelectMode = { enableEnglishAddon ->
                showOnboardingDialog = false
                scope.launch {
                    container.settingsDataStore.completeOnboarding(enableEnglishAddon)
                }
            }
        )
    }

    autoUpdateInfo?.let { info ->
        UpdateAvailableDialog(
            updateInfo = info,
            downloadState = autoDownloadState,
            onStartDownload = {
                if (autoDownloadJob?.isActive == true) return@UpdateAvailableDialog
                autoDownloadJob = scope.launch {
                    container.appUpdateDownloader.downloadApk(info.asset, info.versionTag).collect { st ->
                        autoDownloadState = st
                    }
                }
            },
            onDismiss = {
                if (autoDownloadState !is UpdateDownloadState.Downloading) {
                    autoUpdateInfo = null
                    autoDownloadState = UpdateDownloadState.Idle
                }
            },
            onSkipVersion = {
                scope.launch {
                    container.settingsDataStore.setSkippedUpdateVersion(info.versionTag)
                }
                autoUpdateInfo = null
                autoDownloadState = UpdateDownloadState.Idle
            },
            onShowMessage = { msg ->
                scope.launch { globalSnackbarHostState.showSnackbar(msg) }
            }
        )
    }
}
