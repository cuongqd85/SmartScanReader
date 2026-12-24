package com.smartscan.reader.ui.navigation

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
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.OnboardingModeDialog
import com.smartscan.reader.ui.common.PostScanSaveSheet
import com.smartscan.reader.ui.common.ShareHelper
import com.smartscan.reader.ui.common.UpdateAvailableDialog
import com.smartscan.reader.ui.library.LibraryScreen
import com.smartscan.reader.ui.library.LibraryViewModel
import com.smartscan.reader.ui.session.AppSessionEvent
import com.smartscan.reader.ui.session.AppSessionViewModel
import com.smartscan.reader.ui.settings.SettingsScreen
import com.smartscan.reader.ui.settings.SettingsViewModel
import com.smartscan.reader.ui.share.IncomingShareSheet
import com.smartscan.reader.ui.viewer.DocumentDetailScreen
import com.smartscan.reader.ui.viewer.DocumentDetailViewModel
import com.smartscan.reader.ui.vocab.VocabScreen
import com.smartscan.reader.ui.vocab.VocabViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    sessionViewModel: AppSessionViewModel = viewModel(factory = AppSessionViewModel.factory(container))
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    var isLibrarySelectionMode by remember { mutableStateOf(false) }
    val showBottomBar = currentDestination?.hierarchy?.any { it.route in allTopLevelRoutes } == true &&
        !(currentDestination?.route == Routes.LIBRARY && isLibrarySelectionMode)

    val scope = rememberCoroutineScope()
    val globalSnackbarHostState = remember { SnackbarHostState() }
    val sessionState by sessionViewModel.uiState.collectAsStateWithLifecycle()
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

    val allFolders = remember(allDocuments) {
        allDocuments.map { it.folderName }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val shareSafCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        sessionViewModel.handleShareSafCreateResult(uri)
    }

    val shareSafTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        sessionViewModel.handleShareSafTreeResult(uri)
    }

    // Lắng nghe sự kiện 1 lần từ AppSessionViewModel (buffered Channel, Snackbar không chặn điều hướng)
    LaunchedEffect(sessionViewModel) {
        sessionViewModel.events.collect { event ->
            when (event) {
                is AppSessionEvent.ShowMessage -> {
                    scope.launch { globalSnackbarHostState.showSnackbar(event.message) }
                }
                is AppSessionEvent.NavigateToDocument -> {
                    navController.navigate(
                        Routes.documentDetail(
                            documentId = event.documentId,
                            autoTitled = event.autoTitled,
                            initialPageIndex = event.initialPageIndex,
                            openReader = event.openReader
                        )
                    )
                }
                is AppSessionEvent.LaunchSafCreate -> {
                    shareSafCreateLauncher.launch(event.prepared.suggestedFileName)
                }
                is AppSessionEvent.SharePdf -> {
                    ShareHelper.sharePdf(context, event.filePath, event.title)
                        .onFailure { err ->
                            scope.launch {
                                globalSnackbarHostState.showSnackbar(
                                    err.message ?: "Không thể chia sẻ PDF."
                                )
                            }
                        }
                    navController.navigate(Routes.documentDetail(event.documentId))
                }
            }
        }
    }

    // 1 collector TTS duy nhất toàn ứng dụng (distinctUntilChanged tránh reinit thừa).
    LaunchedEffect(Unit) {
        container.settingsDataStore.settingsFlow
            .map { Triple(it.ttsSpeed, it.ttsAccent, it.preferredTtsEngine) }
            .distinctUntilChanged()
            .collect { (speed, accent, engine) ->
                container.ttsManager.setSpeechRate(speed)
                container.ttsManager.setAccent(accent)
                container.ttsManager.setPreferredEngine(engine, forceReinit = true)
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

    // Reset cờ selection mode khi rời khỏi Library.
    LaunchedEffect(currentDestination?.route) {
        if (currentDestination?.route != Routes.LIBRARY) {
            isLibrarySelectionMode = false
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
                        hasBuildConfigCloudClientId = sessionViewModel::hasBuildConfigCloudClientId,
                        isCloudLoginBusy = sessionState.isCloudAuthBusy,
                        onStartCloudOAuth = { provider, clientId ->
                            sessionViewModel.startCloudOAuth(context, provider, clientId)
                        },
                        onSaveWebDavAccount = sessionViewModel::saveWebDavAccount,
                        onSelectionModeChanged = { isLibrarySelectionMode = it },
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
                            webArticleLessonImporter = container.webArticleLessonImporter,
                            smartTitleGenerator = container.smartTitleGenerator,
                            aiDocumentNamingService = container.aiDocumentNamingService,
                            postScanSaveCoordinator = container.postScanSaveCoordinator,
                            safStorageConnector = container.safStorageConnector,
                            ttsManager = container.ttsManager,
                            settingsDataStore = container.settingsDataStore,
                            exportsDir = container.exportsCacheDir
                        )
                    )
                    VocabScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        hasBuildConfigCloudClientId = sessionViewModel::hasBuildConfigCloudClientId,
                        isCloudLoginBusy = sessionState.isCloudAuthBusy,
                        onStartCloudOAuth = { provider, clientId ->
                            sessionViewModel.startCloudOAuth(context, provider, clientId)
                        },
                        onSaveWebDavAccount = sessionViewModel::saveWebDavAccount,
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
                            aiGateway = container.aiServiceGateway,
                            ttsManager = container.ttsManager,
                            aiVoiceManager = container.aiVoiceTtsManager,
                            backupRestoreManager = container.backupRestoreManager,
                            updateChecker = container.appUpdateChecker,
                            updateDownloader = container.appUpdateDownloader,
                            safStorageConnector = container.safStorageConnector,
                            cloudConnectorRegistry = container.cloudConnectorRegistry,
                            cloudUploadManager = container.cloudUploadManager,
                            appLockController = container.appLockController,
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
                            imageGalleryExporter = container.imageGalleryExporter,
                            safStorageConnector = container.safStorageConnector,
                            cloudUploadManager = container.cloudUploadManager,
                            postScanSaveCoordinator = container.postScanSaveCoordinator,
                            aiServiceGateway = container.aiServiceGateway,
                            pdfImportHelper = container.pdfImportHelper,
                            signatureStore = container.signatureStore
                        )
                    )
                    DocumentDetailScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        autoTitledOnOpen = autoTitled,
                        initialPageIndex = initialPageIndex,
                        openReaderOnOpen = openReader,
                        hasBuildConfigCloudClientId = sessionViewModel::hasBuildConfigCloudClientId,
                        isCloudLoginBusy = sessionState.isCloudAuthBusy,
                        onStartCloudOAuth = { provider, clientId ->
                            sessionViewModel.startCloudOAuth(context, provider, clientId)
                        },
                        onSaveWebDavAccount = sessionViewModel::saveWebDavAccount,
                        onOpenDocument = { newDocId ->
                            navController.navigate(Routes.documentDetail(documentId = newDocId))
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }

    sessionState.sharePayload?.let { payload ->
        IncomingShareSheet(
            payload = payload,
            existingDocuments = allDocuments,
            defaultAutoEnhance = appSettings.autoEnhanceTextOnImport,
            isBusy = sessionState.shareBusyMessage != null,
            onRotateItem = sessionViewModel::rotateShareImage,
            onCropItem = sessionViewModel::cropShareImage,
            onMoveItem = sessionViewModel::moveShareItem,
            onRemoveItem = sessionViewModel::removeShareImageItem,
            onRemovePdfItem = sessionViewModel::removeSharePdfItem,
            onConfirmImagesNew = { title, autoEnhance, allowAutoTitle ->
                sessionViewModel.confirmShareImagesNew(title, autoEnhance, allowAutoTitle)
            },
            onConfirmImagesAppend = { docId, autoEnhance ->
                sessionViewModel.confirmShareImagesAppend(docId, autoEnhance)
            },
            onConfirmPdf = { title, allowAutoTitle ->
                sessionViewModel.confirmSharePdf(title, allowAutoTitle)
            },
            onConfirmBatch = { imageTitle, autoEnhance ->
                sessionViewModel.confirmShareBatch(imageTitle, autoEnhance)
            },
            onConfirmTextLesson = { title, content ->
                sessionViewModel.confirmShareTextLesson(title, content)
            },
            onDismiss = sessionViewModel::dismissSharePayload
        )
    }

    sessionState.sharePostScanDraft?.let { draft ->
        PostScanSaveSheet(
            draft = draft,
            existingFolders = allFolders,
            safDefaultFolderLabel = appSettings.safDefaultFolderLabel,
            hasSafDefaultFolder = appSettings.safDefaultTreeUri.isNotBlank(),
            cloudAccounts = appSettings.cloudAccounts,
            hasBuildConfigClientId = sessionViewModel::hasBuildConfigCloudClientId,
            isCloudLoginBusy = sessionState.isCloudAuthBusy,
            onStartCloudOAuth = { provider, clientId ->
                sessionViewModel.startCloudOAuth(context, provider, clientId)
            },
            onSaveWebDavAccount = sessionViewModel::saveWebDavAccount,
            onConfirm = sessionViewModel::confirmSharePostScanSave,
            onPickSafFolderFirst = { shareSafTreeLauncher.launch(null) },
            onDismissOpenViewer = sessionViewModel::dismissSharePostScanDraft
        )
    }

    sessionState.shareBusyMessage?.let { msg ->
        BusyProgressDialog(
            message = msg,
            onCancel = if (sessionState.shareBusyCancellable) {
                sessionViewModel::cancelActiveShareOperation
            } else {
                null
            }
        )
    }

    if (sessionState.showOnboardingDialog &&
        sessionState.sharePayload == null &&
        sessionState.sharePostScanDraft == null
    ) {
        OnboardingModeDialog(
            onSelectMode = sessionViewModel::completeOnboarding
        )
    }

    sessionState.autoUpdateInfo?.let { info ->
        UpdateAvailableDialog(
            updateInfo = info,
            downloadState = sessionState.autoDownloadState,
            onStartDownload = sessionViewModel::startAutoUpdateDownload,
            onCancelDownload = sessionViewModel::cancelAutoUpdateDownload,
            onDismiss = sessionViewModel::dismissAutoUpdate,
            onSkipVersion = sessionViewModel::skipAutoUpdateVersion,
            onShowMessage = sessionViewModel::postMessage
        )
    }
}
