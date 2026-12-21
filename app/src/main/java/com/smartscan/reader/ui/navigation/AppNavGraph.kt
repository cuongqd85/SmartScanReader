package com.smartscan.reader.ui.navigation

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Style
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
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.update.AppUpdateInfo
import com.smartscan.reader.domain.update.UpdateCheckResult
import com.smartscan.reader.domain.update.UpdateDownloadState
import com.smartscan.reader.ui.common.UpdateAvailableDialog
import com.smartscan.reader.ui.library.LibraryScreen
import com.smartscan.reader.ui.library.LibraryViewModel
import com.smartscan.reader.ui.settings.SettingsScreen
import com.smartscan.reader.ui.settings.SettingsViewModel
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

private val topLevelDestinations = listOf(
    TopLevelDestination(Routes.LIBRARY, "Thư viện", Icons.AutoMirrored.Rounded.LibraryBooks),
    TopLevelDestination(Routes.VOCAB, "Từ vựng", Icons.Rounded.Style),
    TopLevelDestination(Routes.SETTINGS, "Cài đặt", Icons.Rounded.Settings)
)

@Composable
fun AppNavGraph(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val showBottomBar = topLevelDestinations.any { dest ->
        currentDestination?.hierarchy?.any { it.route == dest.route } == true
    }

    val scope = rememberCoroutineScope()
    val globalSnackbarHostState = remember { SnackbarHostState() }
    var autoUpdateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var autoDownloadState by remember { mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle) }
    var autoDownloadJob by remember { mutableStateOf<Job?>(null) }

    // Đồng bộ cấu hình TTS toàn cục
    LaunchedEffect(Unit) {
        container.settingsDataStore.settingsFlow.collect { settings ->
            container.ttsManager.setSpeechRate(settings.ttsSpeed)
            container.ttsManager.setAccent(settings.ttsAccent)
            container.ttsManager.setPreferredEngine(settings.preferredTtsEngine, forceReinit = true)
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
            supportedAbis = Build.SUPPORTED_ABIS.toList()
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
                    topLevelDestinations.forEach { destination ->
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
                            ocrRepository = container.ocrRepository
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
                            ttsManager = container.ttsManager,
                            settingsDataStore = container.settingsDataStore,
                            exportsDir = container.exportsCacheDir
                        )
                    )
                    VocabScreen(viewModel = vm)
                }

                composable(Routes.SETTINGS) {
                    val vm: SettingsViewModel = viewModel(
                        factory = SettingsViewModel.factory(
                            settingsDataStore = container.settingsDataStore,
                            documentRepository = container.documentRepository,
                            translationRepository = container.translationRepository,
                            offlineTranslator = container.mlKitTranslator,
                            geminiApi = container.geminiClient,
                            ttsManager = container.ttsManager,
                            aiVoiceManager = container.aiVoiceTtsManager,
                            backupRestoreManager = container.backupRestoreManager,
                            updateChecker = container.appUpdateChecker,
                            updateDownloader = container.appUpdateDownloader,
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
                        }
                    )
                ) { entry ->
                    val documentId = entry.arguments?.getString(Routes.ARG_DOCUMENT_ID)
                        ?: return@composable
                    val autoTitled = entry.arguments?.getBoolean(Routes.ARG_AUTO_TITLED) ?: false
                    val initialPageIndex = (entry.arguments?.getInt(Routes.ARG_INITIAL_PAGE) ?: 0)
                        .coerceAtLeast(0)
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
                            bilingualPdfExporter = container.bilingualPdfExporter
                        )
                    )
                    DocumentDetailScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        autoTitledOnOpen = autoTitled,
                        initialPageIndex = initialPageIndex,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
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
