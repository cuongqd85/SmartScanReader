package com.smartscan.reader.ui.navigation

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.smartscan.reader.ui.library.LibraryScreen
import com.smartscan.reader.ui.library.LibraryViewModel
import com.smartscan.reader.ui.settings.SettingsScreen
import com.smartscan.reader.ui.settings.SettingsViewModel
import com.smartscan.reader.ui.viewer.DocumentDetailScreen
import com.smartscan.reader.ui.viewer.DocumentDetailViewModel
import com.smartscan.reader.ui.vocab.VocabScreen
import com.smartscan.reader.ui.vocab.VocabViewModel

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

    Scaffold(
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
                            sampleDocumentGenerator = container.sampleDocumentGenerator
                        )
                    )
                    LibraryScreen(
                        viewModel = vm,
                        scannerHelper = container.documentScannerHelper,
                        onOpenDocument = { docId ->
                            navController.navigate(Routes.documentDetail(docId))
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
                            exportsDir = container.exportsCacheDir,
                            sampleDocumentGenerator = container.sampleDocumentGenerator
                        )
                    )
                    SettingsScreen(viewModel = vm)
                }

                composable(
                    route = Routes.DOCUMENT_DETAIL,
                    arguments = listOf(
                        navArgument(Routes.ARG_DOCUMENT_ID) { type = NavType.StringType }
                    )
                ) { entry ->
                    val documentId = entry.arguments?.getString(Routes.ARG_DOCUMENT_ID)
                        ?: return@composable
                    val vm: DocumentDetailViewModel = viewModel(
                        factory = DocumentDetailViewModel.factory(
                            documentId = documentId,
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
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
