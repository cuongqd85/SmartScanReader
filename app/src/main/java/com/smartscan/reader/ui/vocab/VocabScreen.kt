package com.smartscan.reader.ui.vocab

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.ReviewGrade
import com.smartscan.reader.data.repository.Sm2Scheduler
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.ConfirmDeleteDialog
import com.smartscan.reader.ui.common.PostScanSaveSheet
import com.smartscan.reader.ui.common.PreparedPdfExport
import com.smartscan.reader.ui.common.ShareHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VocabScreen(
    viewModel: VocabViewModel,
    scannerHelper: DocumentScannerHelper? = null,
    hasBuildConfigCloudClientId: (com.smartscan.reader.domain.cloud.CloudProviderType) -> Boolean = { false },
    isCloudLoginBusy: Boolean = false,
    onStartCloudOAuth: ((com.smartscan.reader.domain.cloud.CloudProviderType, String) -> Unit)? = null,
    onSaveWebDavAccount: ((serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit)? = null,
    onOpenDocument: (documentId: String, openReader: Boolean) -> Unit = { _, _ -> }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddDialog by remember { mutableStateOf(false) }
    var showAddLessonSheet by remember { mutableStateOf(false) }
    var showPasteLessonDialog by remember { mutableStateOf(false) }
    var showImportUrlDialog by remember { mutableStateOf(false) }
    var vocabToDelete by remember { mutableStateOf<VocabEntity?>(null) }
    var pendingSafExport by remember { mutableStateOf<Pair<PreparedPdfExport, String?>?>(null) }

    val safCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pending = pendingSafExport
        pendingSafExport = null
        if (uri != null && pending != null) {
            viewModel.writePreparedPdfToSafUri(uri, pending.first, pending.second)
        } else if (pending != null && pending.first.isTemporary) {
            runCatching { pending.first.file.delete() }
        }
    }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.saveDefaultSafTree(uri)
        }
    }

    val importCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importVocabFromUri(context.contentResolver, uri)
        }
    }

    val importLessonPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importEnglishPdf(uri)
        }
    }

    val importLessonImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importEnglishImages(context.contentResolver, uris)
        }
    }

    val importLessonTextLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importEnglishTextFromUri(context.contentResolver, uri)
        }
    }

    val scanLessonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && scannerHelper != null) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null) {
                viewModel.saveEnglishScanResult(context.contentResolver, scanData)
            } else {
                viewModel.notifyMessage("Không nhận được ảnh nào từ máy quét")
            }
        }
    }

    val startScanLesson: () -> Unit = {
        val helper = scannerHelper
        val activity = context.findActivity()
        if (helper == null || activity == null) {
            viewModel.notifyMessage("Không thể khởi chạy máy quét ở trạng thái hiện tại")
        } else {
            scope.launch {
                helper.getStartScanIntentSender(activity)
                    .onSuccess { sender ->
                        scanLessonLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.notifyMessage(
                            "Không mở được ML Kit Scanner: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val launchCsvImport: () -> Unit = {
        importCsvLauncher.launch(
            arrayOf(
                "text/csv",
                "text/tab-separated-values",
                "text/comma-separated-values",
                "text/plain",
                "*/*"
            )
        )
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is VocabEvent.ShowMessage -> scope.launch {
                    snackbarHostState.showSnackbar(event.message)
                }
                is VocabEvent.ShareCsvFile -> {
                    ShareHelper.shareCsv(context, event.filePath, "SmartScan Reader Vocab")
                        .onFailure { err ->
                            scope.launch {
                                snackbarHostState.showSnackbar(err.message ?: "Không thể chia sẻ file CSV.")
                            }
                        }
                }
                is VocabEvent.OpenDocument -> {
                    onOpenDocument(event.documentId, event.openReader)
                }
                is VocabEvent.LaunchSafCreate -> {
                    pendingSafExport = event.prepared to event.openDocumentId
                    safCreateLauncher.launch(event.prepared.suggestedFileName)
                }
                is VocabEvent.SharePdf -> {
                    ShareHelper.sharePdf(context, event.filePath, event.title)
                        .onFailure { err ->
                            scope.launch {
                                snackbarHostState.showSnackbar(err.message ?: "Không thể chia sẻ file PDF.")
                            }
                        }
                    onOpenDocument(event.documentId, false)
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text("Học Tiếng Anh")
                        if (state.lessons.isNotEmpty() || state.allItems.isNotEmpty()) {
                            Text(
                                text = "${state.lessons.size} bài học • ${state.allItems.size} từ • ${state.dueCount} cần ôn",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (state.activeTab == StudyTab.VOCAB) {
                        IconButton(onClick = launchCsvImport) {
                            Icon(
                                imageVector = Icons.Rounded.FileUpload,
                                contentDescription = "Nhập CSV/TSV"
                            )
                        }
                    }
                    if (state.activeTab != StudyTab.LESSONS) {
                        IconButton(
                            onClick = { viewModel.exportCsv() },
                            enabled = state.allItems.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileDownload,
                                contentDescription = "Xuất CSV / Anki"
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        floatingActionButton = {
            when (state.activeTab) {
                StudyTab.LESSONS -> {
                    ExtendedFloatingActionButton(
                        onClick = { showAddLessonSheet = true },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("Thêm bài học") }
                    )
                }
                StudyTab.VOCAB -> {
                    FloatingActionButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Thêm từ vựng")
                    }
                }
                StudyTab.FLASHCARD -> Unit
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                StudyTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = state.activeTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = StudyTab.entries.size
                        )
                    ) {
                        val label = if (tab == StudyTab.FLASHCARD && state.dueCount > 0) {
                            "${tab.label} (${state.dueCount})"
                        } else {
                            tab.label
                        }
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (state.isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                when (state.activeTab) {
                    StudyTab.LESSONS -> {
                        EnglishLessonsTab(
                            lessons = state.lessons,
                            statsByDocumentId = state.lessonStatsByDocId,
                            onOpenLesson = onOpenDocument,
                            onAddLessonClick = { showAddLessonSheet = true }
                        )
                    }

                    StudyTab.VOCAB -> {
                        if (state.allItems.isEmpty()) {
                            EmptyVocabState(
                                onAddClick = { showAddDialog = true },
                                onImportCsvClick = launchCsvImport
                            )
                        } else {
                            VocabListTab(
                                state = state,
                                onSearchChange = viewModel::setSearchQuery,
                                onSelectLessonFilter = viewModel::selectLessonFilter,
                                onSpeak = viewModel::speak,
                                onDeleteRequest = { vocabToDelete = it }
                            )
                        }
                    }

                    StudyTab.FLASHCARD -> {
                        if (state.allItems.isEmpty()) {
                            EmptyVocabState(
                                onAddClick = { showAddDialog = true },
                                onImportCsvClick = launchCsvImport
                            )
                        } else {
                            FlashcardReviewTab(
                                state = state,
                                onSelectFilter = viewModel::setFlashcardFilter,
                                onSelectLessonFilter = viewModel::selectLessonFilter,
                                onSpeak = viewModel::speak,
                                onAnswer = viewModel::answerFlashcard,
                                onRestart = viewModel::resetReviewSession
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddLessonSheet) {
        AddEnglishLessonSheet(
            onPickPdf = { importLessonPdfLauncher.launch(arrayOf("application/pdf")) },
            onPickImages = { importLessonImagesLauncher.launch(arrayOf("image/*")) },
            onScanBookPages = startScanLesson,
            onPickTextFile = {
                importLessonTextLauncher.launch(arrayOf("text/plain", "text/markdown", "*/*"))
            },
            onPasteText = { showPasteLessonDialog = true },
            onImportFromUrl = { showImportUrlDialog = true },
            onDismiss = { showAddLessonSheet = false }
        )
    }

    if (showPasteLessonDialog) {
        PasteEnglishTextDialog(
            onConfirm = { title, content ->
                showPasteLessonDialog = false
                viewModel.importEnglishPastedText(title, content)
            },
            onDismiss = { showPasteLessonDialog = false }
        )
    }

    if (showImportUrlDialog) {
        ImportUrlLessonDialog(
            onConfirm = { url, title ->
                showImportUrlDialog = false
                viewModel.importEnglishFromUrl(url, title)
            },
            onDismiss = { showImportUrlDialog = false }
        )
    }

    state.postScanDraft?.let { draft ->
        PostScanSaveSheet(
            draft = draft,
            existingFolders = state.allFolders,
            safDefaultFolderLabel = state.settings.safDefaultFolderLabel,
            hasSafDefaultFolder = state.settings.safDefaultTreeUri.isNotBlank(),
            cloudAccounts = state.settings.cloudAccounts,
            hasBuildConfigClientId = hasBuildConfigCloudClientId,
            isCloudLoginBusy = isCloudLoginBusy,
            onStartCloudOAuth = onStartCloudOAuth,
            onSaveWebDavAccount = onSaveWebDavAccount,
            onConfirm = viewModel::confirmPostScanSave,
            onPickSafFolderFirst = { safTreeLauncher.launch(null) },
            onDismissOpenViewer = viewModel::dismissPostScanDraftAndOpen
        )
    }

    if (showAddDialog) {
        AddVocabDialog(
            onConfirm = { word, meaning, ipa, sentence ->
                showAddDialog = false
                viewModel.addManualWord(word, meaning, ipa, sentence)
            },
            onDismiss = { showAddDialog = false }
        )
    }

    vocabToDelete?.let { target ->
        ConfirmDeleteDialog(
            title = "Xóa từ \"${target.word}\"?",
            message = "Từ này sẽ bị xóa khỏi Sổ tay từ vựng của bạn.",
            onConfirm = {
                vocabToDelete = null
                viewModel.deleteWord(target)
            },
            onDismiss = { vocabToDelete = null }
        )
    }

    state.busyMessage?.let { msg ->
        BusyProgressDialog(message = msg)
    }
}

private tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

@Composable
private fun EmptyVocabState(
    onAddClick: () -> Unit,
    onImportCsvClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.Style,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(52.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Chưa có từ vựng nào",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Khi đọc tài liệu trong Reader, hãy chạm vào một câu và chọn từ để lưu kèm ngữ cảnh — hoặc thêm từ mới / nhập file CSV/TSV ngay tại đây.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Button(onClick = onAddClick) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Thêm từ đầu tiên")
                    }
                    OutlinedButton(onClick = onImportCsvClick) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Nhập CSV / TSV")
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyProgressSummaryCard(
    dueCount: Int,
    masteredCount: Int,
    streakDays: Int,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudyMetricItem(
                label = "Đến hạn",
                value = dueCount.toString(),
                accent = if (dueCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            StudyMetricItem(
                label = "Đã thuộc",
                value = masteredCount.toString(),
                accent = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
            StudyMetricItem(
                label = "Chuỗi ôn",
                value = "$streakDays ngày",
                accent = if (streakDays > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                showFlame = streakDays > 0,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun StudyMetricItem(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    showFlame: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (showFlame) {
                    Icon(
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LessonFilterChipRow(
    options: List<VocabLessonFilterOption>,
    totalCount: Int,
    selectedLessonId: String?,
    onSelectLesson: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.size <= 1) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "__ALL__") {
            FilterChip(
                selected = selectedLessonId == null,
                onClick = { onSelectLesson(null) },
                label = { Text("Tất cả ($totalCount)", maxLines = 1) }
            )
        }
        items(items = options, key = { it.id }) { opt ->
            FilterChip(
                selected = selectedLessonId == opt.id,
                onClick = { onSelectLesson(opt.id) },
                label = {
                    val shortTitle = if (opt.label.length > 22) opt.label.take(21) + "…" else opt.label
                    Text("$shortTitle (${opt.wordCount})", maxLines = 1)
                }
            )
        }
    }
}

@Composable
private fun VocabListTab(
    state: VocabUiState,
    onSearchChange: (String) -> Unit,
    onSelectLessonFilter: (String?) -> Unit,
    onSpeak: (String) -> Unit,
    onDeleteRequest: (VocabEntity) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudyProgressSummaryCard(
            dueCount = state.dueCount,
            masteredCount = state.masteredCount,
            streakDays = state.streakDays,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Tìm từ, nghĩa hoặc câu ví dụ...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Xóa tìm kiếm")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        )

        LessonFilterChipRow(
            options = state.lessonFilterOptions,
            totalCount = state.allItems.size,
            selectedLessonId = state.selectedLessonFilterId,
            onSelectLesson = onSelectLessonFilter,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        if (state.filteredItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (state.searchQuery.isNotBlank()) {
                        "Không tìm thấy từ vựng khớp với \"${state.searchQuery}\""
                    } else {
                        "Chưa có từ vựng nào trong bộ lọc này."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items = state.filteredItems, key = { it.id }) { item ->
                    VocabItemCard(
                        item = item,
                        onSpeakWord = { onSpeak(item.word) },
                        onSpeakSentence = {
                            if (item.contextSentence.isNotBlank()) onSpeak(item.contextSentence)
                        },
                        onDelete = { onDeleteRequest(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun VocabItemCard(
    item: VocabEntity,
    onSpeakWord: () -> Unit,
    onSpeakSentence: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.word,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (item.ipa.isNotBlank()) {
                        Text(
                            text = item.ipa,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Ôn ${item.reviewCount}×",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(onClick = onSpeakWord, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Nghe phát âm ${item.word}",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Xóa từ",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = item.meaning,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (item.contextSentence.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSpeakSentence)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "\"${item.contextSentence}\"",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Nghe câu ví dụ",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlashcardReviewTab(
    state: VocabUiState,
    onSelectFilter: (FlashcardFilter) -> Unit,
    onSelectLessonFilter: (String?) -> Unit,
    onSpeak: (String) -> Unit,
    onAnswer: (VocabEntity, ReviewGrade) -> Unit,
    onRestart: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        StudyProgressSummaryCard(
            dueCount = state.dueCount,
            masteredCount = state.masteredCount,
            streakDays = state.streakDays,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        LessonFilterChipRow(
            options = state.lessonFilterOptions,
            totalCount = state.allItems.size,
            selectedLessonId = state.selectedLessonFilterId,
            onSelectLesson = onSelectLessonFilter,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlashcardFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.flashcardFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        label = {
                            Text(
                                text = when (filter) {
                                    FlashcardFilter.DUE -> "${filter.label} (${state.dueCount})"
                                    FlashcardFilter.ALL -> "${filter.label} (${state.allItems.size})"
                                }
                            )
                        }
                    )
                }
            }
            if (state.reviewQueue.isNotEmpty()) {
                Text(
                    text = "Còn ${state.reviewQueue.size} thẻ",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val currentCard = state.reviewQueue.firstOrNull()
        if (currentCard == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (state.reviewedInSession > 0) {
                                "Tuyệt vời! Đã hoàn thành phiên ôn"
                            } else {
                                "Không còn từ nào đến hạn hôm nay"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (state.reviewedInSession > 0) {
                                "Bạn đã ôn ${state.reviewedInSession} thẻ (nhớ ${state.rememberedInSession} thẻ)."
                            } else {
                                "Chuyển sang \"Tất cả\" nếu bạn muốn ôn thêm toàn bộ sổ tay từ vựng."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (state.flashcardFilter == FlashcardFilter.DUE && state.allItems.isNotEmpty()) {
                                Button(onClick = { onSelectFilter(FlashcardFilter.ALL) }) {
                                    Text("Ôn tất cả (${state.allItems.size})")
                                }
                            } else {
                                FilledTonalButton(onClick = onRestart) {
                                    Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ôn lại từ đầu")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            var isFlipped by remember(currentCard.id) { mutableStateOf(false) }
            val rotation by animateFloatAsState(
                targetValue = if (isFlipped) 180f else 0f,
                animationSpec = tween(durationMillis = 360),
                label = "flashcard_flip"
            )
            val showBack = rotation > 90f

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (showBack) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    }
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .graphicsLayer {
                        rotationY = rotation
                        cameraDistance = 14f * density
                    }
                    .clickable { isFlipped = !isFlipped }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (showBack) rotationY = 180f
                        }
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!showBack) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "MẶT TRƯỚC",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = currentCard.word,
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            FilledTonalButton(onClick = { onSpeak(currentCard.word) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Nghe phát âm")
                            }
                            if (currentCard.contextSentence.isNotBlank()) {
                                Spacer(modifier = Modifier.height(22.dp))
                                HorizontalDivider(modifier = Modifier.fillMaxWidth(0.5f))
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "\"${currentCard.contextSentence}\"",
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontFamily = FontFamily.Serif,
                                        fontStyle = FontStyle.Italic
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                text = "Chạm vào thẻ để lật xem nghĩa",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "MẶT SAU",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = currentCard.word,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            if (currentCard.ipa.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = currentCard.ipa,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = currentCard.meaning,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                textAlign = TextAlign.Center
                            )
                            if (currentCard.contextSentence.isNotBlank()) {
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = "\"${currentCard.contextSentence}\"",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Serif,
                                        fontStyle = FontStyle.Italic
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                    textAlign = TextAlign.Center
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedButton(onClick = { onSpeak(currentCard.word) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Nghe lại")
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val gradePreviews = remember(
                currentCard.id,
                currentCard.reviewCount,
                currentCard.easeFactor,
                currentCard.intervalDays,
                currentCard.lapses
            ) {
                Sm2Scheduler.previewLabels(currentCard)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Sm2GradeButton(
                    grade = ReviewGrade.AGAIN,
                    intervalLabel = gradePreviews[ReviewGrade.AGAIN].orEmpty(),
                    enabled = !state.isAnsweringCard,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    onClick = { onAnswer(currentCard, ReviewGrade.AGAIN) },
                    modifier = Modifier.weight(1f)
                )
                Sm2GradeButton(
                    grade = ReviewGrade.HARD,
                    intervalLabel = gradePreviews[ReviewGrade.HARD].orEmpty(),
                    enabled = !state.isAnsweringCard,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    onClick = { onAnswer(currentCard, ReviewGrade.HARD) },
                    modifier = Modifier.weight(1f)
                )
                Sm2GradeButton(
                    grade = ReviewGrade.GOOD,
                    intervalLabel = gradePreviews[ReviewGrade.GOOD].orEmpty(),
                    enabled = !state.isAnsweringCard,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = { onAnswer(currentCard, ReviewGrade.GOOD) },
                    modifier = Modifier.weight(1f)
                )
                Sm2GradeButton(
                    grade = ReviewGrade.EASY,
                    intervalLabel = gradePreviews[ReviewGrade.EASY].orEmpty(),
                    enabled = !state.isAnsweringCard,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = { onAnswer(currentCard, ReviewGrade.EASY) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun Sm2GradeButton(
    grade: ReviewGrade,
    intervalLabel: String,
    enabled: Boolean,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.5f),
        contentColor = contentColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = grade.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = intervalLabel,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AddVocabDialog(
    onConfirm: (word: String, meaning: String, ipa: String, contextSentence: String) -> Unit,
    onDismiss: () -> Unit
) {
    var word by remember { mutableStateOf("") }
    var meaning by remember { mutableStateOf("") }
    var ipa by remember { mutableStateOf("") }
    var sentence by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm từ vựng mới") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = word,
                    onValueChange = { word = it },
                    label = { Text("Từ / cụm từ tiếng Anh *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = { meaning = it },
                    label = { Text("Nghĩa tiếng Việt *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = ipa,
                    onValueChange = { ipa = it },
                    label = { Text("Phiên âm IPA (tùy chọn)") },
                    placeholder = { Text("/ɪɡˈzæm.pəl/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = sentence,
                    onValueChange = { sentence = it },
                    label = { Text("Câu ví dụ (tùy chọn)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(word, meaning, ipa, sentence) },
                enabled = word.isNotBlank() && meaning.isNotBlank()
            ) {
                Text("Lưu từ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}
