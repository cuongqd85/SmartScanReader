package com.smartscan.reader.ui.library

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMerge
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.data.local.entity.CloudSyncStatus
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.search.ContentSearchHit
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.ConfirmDeleteDialog
import com.smartscan.reader.ui.common.FormatUtils
import com.smartscan.reader.ui.common.MoveFolderDialog
import com.smartscan.reader.ui.common.PostScanSaveSheet
import com.smartscan.reader.ui.common.PreparedPdfExport
import com.smartscan.reader.ui.common.RenameDocumentDialog
import com.smartscan.reader.ui.common.ShareHelper
import com.smartscan.reader.ui.viewer.BookSplitDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    scannerHelper: DocumentScannerHelper,
    hasBuildConfigCloudClientId: (CloudProviderType) -> Boolean = { false },
    isCloudLoginBusy: Boolean = false,
    onStartCloudOAuth: ((CloudProviderType, String) -> Unit)? = null,
    onSaveWebDavAccount: ((serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit)? = null,
    onSelectionModeChanged: (Boolean) -> Unit = {},
    onOpenDocument: (documentId: String, autoTitled: Boolean, initialPageIndex: Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.isSelectionMode) {
        onSelectionModeChanged(state.isSelectionMode)
    }

    var renameTarget by remember { mutableStateOf<DocumentEntity?>(null) }
    var folderTarget by remember { mutableStateOf<DocumentEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<DocumentEntity?>(null) }
    var showBatchFolderDialog by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var showBatchMergeDialog by remember { mutableStateOf(false) }
    var showBatchCloudDialog by remember { mutableStateOf(false) }
    var headerMenuExpanded by remember { mutableStateOf(false) }
    var showTrashSheet by remember { mutableStateOf(false) }
    var scanMenuExpanded by remember { mutableStateOf(false) }
    var showIdCardDialog by remember { mutableStateOf(false) }
    var showBookSplitSourceDialog by remember { mutableStateOf(false) }
    var pendingBookSpreadBatch by remember { mutableStateOf<Pair<File, List<File>>?>(null) }
    var pendingSafCreate by remember { mutableStateOf<Pair<PreparedPdfExport, String>?>(null) }

    BackHandler(enabled = state.isSelectionMode || scanMenuExpanded) {
        if (scanMenuExpanded) {
            scanMenuExpanded = false
        } else {
            viewModel.clearSelection()
        }
    }

    val safCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pending = pendingSafCreate
        pendingSafCreate = null
        if (uri != null && pending != null) {
            viewModel.writePreparedPdfToSafUri(uri, pending.first, pending.second)
        } else if (pending != null) {
            if (pending.first.isTemporary) runCatching { pending.first.file.delete() }
            onOpenDocument(pending.second, false, 0)
        }
    }

    val pickSafFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.saveDefaultSafTree(uri)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> {
                    onOpenDocument(event.documentId, event.autoTitled, event.initialPageIndex)
                }
                is LibraryEvent.ShowMessage -> {
                    scope.launch { snackbarHostState.showSnackbar(event.message) }
                }
                is LibraryEvent.LaunchSafCreateDocument -> {
                    pendingSafCreate = event.prepared to event.documentId
                    safCreateLauncher.launch(event.prepared.suggestedFileName)
                }
                is LibraryEvent.SharePreparedPdf -> {
                    ShareHelper.sharePdf(context, event.prepared.file.absolutePath, event.title)
                        .onFailure { err ->
                            viewModel.notifyMessage(err.message ?: "Không thể chia sẻ PDF")
                        }
                    onOpenDocument(event.documentId, false, 0)
                }
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null) {
                viewModel.saveScanResult(context.contentResolver, scanData)
            } else {
                viewModel.notifyMessage("Không nhận được ảnh nào từ máy quét")
            }
        }
    }

    val importPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPdf(uri)
        }
    }

    val stageBookSpreadUris: (List<android.net.Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val draftDir = File(context.cacheDir, "book_split_drafts/${UUID.randomUUID().toString().take(8)}")
                val staged = withContext(Dispatchers.IO) {
                    runCatching {
                        draftDir.mkdirs()
                        uris.mapIndexedNotNull { idx, uri ->
                            val outFile = File(draftDir, "spread_${idx + 1}.jpg")
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(outFile).use { out ->
                                    input.copyTo(out)
                                    out.flush()
                                }
                            }
                            outFile.takeIf { it.exists() && it.length() > 0L }
                        }
                    }
                }
                staged.onSuccess { files ->
                    if (files.isNotEmpty()) {
                        pendingBookSpreadBatch = draftDir to files
                    } else {
                        withContext(Dispatchers.IO) { runCatching { draftDir.deleteRecursively() } }
                        viewModel.notifyMessage("Không đọc được ảnh sách đôi đã chọn.")
                    }
                }.onFailure { err ->
                    withContext(Dispatchers.IO) { runCatching { draftDir.deleteRecursively() } }
                    viewModel.notifyMessage(err.message ?: "Không thể tải ảnh sách đôi.")
                }
            }
        }
    }

    val bookScanLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null && scanData.pageUris.isNotEmpty()) {
                stageBookSpreadUris(scanData.pageUris)
            } else {
                viewModel.notifyMessage("Không nhận được ảnh trang sách từ máy quét.")
            }
        }
    }

    val bookGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            stageBookSpreadUris(uris)
        }
    }

    val startBookSpreadScan: () -> Unit = {
        val activity = context.findActivity()
        if (activity == null) {
            viewModel.notifyMessage("Không thể khởi chạy máy quét ở trạng thái hiện tại")
        } else {
            scope.launch {
                scannerHelper.getStartScanIntentSender(activity)
                    .onSuccess { sender ->
                        bookScanLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.notifyMessage(
                            "Không mở được ML Kit Scanner: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val startScan: () -> Unit = {
        val activity = context.findActivity()
        if (activity == null) {
            viewModel.notifyMessage("Không thể khởi chạy máy quét ở trạng thái hiện tại")
        } else {
            scope.launch {
                scannerHelper.getStartScanIntentSender(activity)
                    .onSuccess { sender ->
                        scanLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.notifyMessage(
                            "Không mở được ML Kit Scanner: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val startImportPdf: () -> Unit = {
        importPdfLauncher.launch(arrayOf("application/pdf"))
    }

    val shareDocument: (DocumentEntity) -> Unit = { doc ->
        ShareHelper.sharePdf(context, doc.pdfPath, doc.title)
            .onFailure { err ->
                viewModel.notifyMessage(err.message ?: "Không thể chia sẻ PDF")
            }
    }

    val selectedIdSet = remember(state.selectedDocumentIds) { state.selectedDocumentIds.toSet() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.isSelectionMode) {
                val allVisibleSelected = state.documents.isNotEmpty() &&
                    state.documents.all { it.id in selectedIdSet }
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Rounded.Close, contentDescription = "Thoát chọn nhiều")
                        }
                    },
                    title = {
                        Text(
                            text = "Đã chọn ${state.selectedCount}",
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                if (allVisibleSelected) {
                                    viewModel.clearSelection()
                                } else {
                                    viewModel.selectAllVisible()
                                }
                            }
                        ) {
                            Text(if (allVisibleSelected) "Bỏ chọn" else "Chọn tất cả")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "SmartScan Reader",
                                style = MaterialTheme.typography.titleLarge
                            )
                            if (state.totalDocumentCount > 0) {
                                Text(
                                    text = "${state.totalDocumentCount} tài liệu",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        if (state.documents.isNotEmpty()) {
                            IconButton(onClick = { viewModel.enterSelectionMode() }) {
                                Icon(
                                    imageVector = Icons.Rounded.Checklist,
                                    contentDescription = "Chọn nhiều"
                                )
                            }
                        }
                        IconButton(onClick = startImportPdf) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = "Import PDF"
                            )
                        }
                        IconButton(onClick = viewModel::toggleViewMode) {
                            Icon(
                                imageVector = if (state.isGridView) {
                                    Icons.AutoMirrored.Rounded.ViewList
                                } else {
                                    Icons.Rounded.GridView
                                },
                                contentDescription = if (state.isGridView) "Xem danh sách" else "Xem lưới"
                            )
                        }
                        Box {
                            IconButton(onClick = { headerMenuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Tùy chọn thư viện"
                                )
                            }
                            DropdownMenu(
                                expanded = headerMenuExpanded,
                                onDismissRequest = { headerMenuExpanded = false }
                            ) {
                                if (state.documents.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Chọn nhiều tài liệu") },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Checklist, contentDescription = null)
                                        },
                                        onClick = {
                                            headerMenuExpanded = false
                                            viewModel.enterSelectionMode()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Quét CCCD / Thẻ 2 mặt") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Badge, contentDescription = null)
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        showIdCardDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Tách 2 trang sách") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.AutoStories, contentDescription = null)
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        showBookSplitSourceDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Tạo tài liệu mẫu (English)") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.AutoStories, contentDescription = null)
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        viewModel.createSampleDocument()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Import file PDF") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.UploadFile, contentDescription = null)
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        startImportPdf()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (state.trashedCount > 0) {
                                                "Thùng rác (${state.trashedCount})"
                                            } else {
                                                "Thùng rác"
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        showTrashSheet = true
                                    }
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        floatingActionButton = {
            if (!state.isSelectionMode) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (scanMenuExpanded) {
                        ScanModeOptionChip(
                            icon = Icons.Rounded.AutoStories,
                            label = "Tách 2 trang sách",
                            onClick = {
                                scanMenuExpanded = false
                                showBookSplitSourceDialog = true
                            }
                        )
                        ScanModeOptionChip(
                            icon = Icons.Rounded.Badge,
                            label = "Quét CCCD / Thẻ 2 mặt",
                            onClick = {
                                scanMenuExpanded = false
                                showIdCardDialog = true
                            }
                        )
                        ScanModeOptionChip(
                            icon = Icons.Rounded.DocumentScanner,
                            label = "Quét tài liệu",
                            isPrimary = true,
                            onClick = {
                                scanMenuExpanded = false
                                startScan()
                            }
                        )
                    }
                    ExtendedFloatingActionButton(
                        onClick = { scanMenuExpanded = !scanMenuExpanded },
                        icon = {
                            Icon(
                                imageVector = if (scanMenuExpanded) {
                                    Icons.Rounded.Close
                                } else {
                                    Icons.Rounded.DocumentScanner
                                },
                                contentDescription = null
                            )
                        },
                        text = { Text(if (scanMenuExpanded) "Đóng" else "Quét") }
                    )
                }
            }
        },
        bottomBar = {
            if (state.isSelectionMode) {
                BatchSelectionActionBar(
                    selectedCount = state.selectedCount,
                    onPushCloud = { showBatchCloudDialog = true },
                    onMoveFolder = { showBatchFolderDialog = true },
                    onMergePdf = { showBatchMergeDialog = true },
                    onDelete = { showBatchDeleteDialog = true }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                placeholder = { Text("Tìm tài liệu, thư mục hoặc nội dung...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Xóa tìm kiếm")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )

            if (state.totalDocumentCount > 0 || state.folders.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = state.selectedFolder == null,
                            onClick = { viewModel.selectFolder(null) },
                            label = { Text("Tất cả") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFolder == FOLDER_FILTER_UNCATEGORIZED,
                            onClick = { viewModel.selectFolder(FOLDER_FILTER_UNCATEGORIZED) },
                            label = { Text("Chung") }
                        )
                    }
                    items(state.folders) { folder ->
                        FilterChip(
                            selected = state.selectedFolder == folder,
                            onClick = { viewModel.selectFolder(folder) },
                            label = { Text(folder) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            when {
                state.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                state.totalDocumentCount == 0 -> {
                    EmptyLibraryState(
                        trashedCount = state.trashedCount,
                        onOpenTrashClick = { showTrashSheet = true },
                        onScanClick = startScan,
                        onIdCardClick = { showIdCardDialog = true },
                        onBookSplitClick = { showBookSplitSourceDialog = true },
                        onImportClick = startImportPdf,
                        onCreateSampleClick = viewModel::createSampleDocument
                    )
                }

                state.searchQuery.isNotBlank() -> {
                    SearchResultsList(
                        documents = state.documents,
                        contentHits = state.contentHits,
                        isSearchingContent = state.isSearchingContent,
                        activeDocumentOcr = state.activeDocumentOcr,
                        isSelectionMode = state.isSelectionMode,
                        selectedIds = selectedIdSet,
                        onOpenDocument = { docId, pageIdx ->
                            if (state.isSelectionMode) {
                                viewModel.toggleDocumentSelection(docId)
                            } else {
                                onOpenDocument(docId, false, pageIdx)
                            }
                        },
                        onLongPressDocument = { doc -> viewModel.enterSelectionMode(doc.id) },
                        onRename = { renameTarget = it },
                        onMoveFolder = { folderTarget = it },
                        onShare = shareDocument,
                        onDelete = { deleteTarget = it },
                        onRetryCloud = { viewModel.retryCloudUpload(it.id) }
                    )
                }

                state.documents.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Không tìm thấy tài liệu phù hợp",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                state.isGridView -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 96.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.documents, key = { it.id }) { doc ->
                            val isSelected = doc.id in selectedIdSet
                            DocumentGridCard(
                                document = doc,
                                ocrProgress = state.activeDocumentOcr[doc.id],
                                isSelectionMode = state.isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        viewModel.toggleDocumentSelection(doc.id)
                                    } else {
                                        onOpenDocument(doc.id, false, 0)
                                    }
                                },
                                onLongClick = { viewModel.enterSelectionMode(doc.id) },
                                onRename = { renameTarget = doc },
                                onMoveFolder = { folderTarget = doc },
                                onShare = { shareDocument(doc) },
                                onDelete = { deleteTarget = doc },
                                onRetryCloud = { viewModel.retryCloudUpload(doc.id) }
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 96.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.documents, key = { it.id }) { doc ->
                            val isSelected = doc.id in selectedIdSet
                            DocumentListCard(
                                document = doc,
                                ocrProgress = state.activeDocumentOcr[doc.id],
                                isSelectionMode = state.isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        viewModel.toggleDocumentSelection(doc.id)
                                    } else {
                                        onOpenDocument(doc.id, false, 0)
                                    }
                                },
                                onLongClick = { viewModel.enterSelectionMode(doc.id) },
                                onRename = { renameTarget = doc },
                                onMoveFolder = { folderTarget = doc },
                                onShare = { shareDocument(doc) },
                                onDelete = { deleteTarget = doc },
                                onRetryCloud = { viewModel.retryCloudUpload(doc.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    state.busyMessage?.let { message ->
        BusyProgressDialog(message = message)
    }

    state.postScanDraft?.let { draft ->
        PostScanSaveSheet(
            draft = draft,
            existingFolders = state.folders,
            safDefaultFolderLabel = state.settings.safDefaultFolderLabel,
            hasSafDefaultFolder = state.settings.safDefaultTreeUri.isNotBlank(),
            cloudAccounts = state.settings.cloudAccounts,
            hasBuildConfigClientId = hasBuildConfigCloudClientId,
            isCloudLoginBusy = isCloudLoginBusy,
            onStartCloudOAuth = onStartCloudOAuth,
            onSaveWebDavAccount = onSaveWebDavAccount,
            onConfirm = { request -> viewModel.confirmPostScanSave(request) },
            onPickSafFolderFirst = { pickSafFolderLauncher.launch(null) },
            onDismissOpenViewer = { viewModel.dismissPostScanDraftAndOpen() }
        )
    }

    renameTarget?.let { target ->
        RenameDocumentDialog(
            initialTitle = target.title,
            onConfirm = { newTitle ->
                renameTarget = null
                viewModel.renameDocument(target.id, newTitle)
            },
            onDismiss = { renameTarget = null }
        )
    }

    folderTarget?.let { target ->
        MoveFolderDialog(
            currentFolder = target.folderName,
            existingFolders = state.folders,
            onConfirm = { newFolder ->
                folderTarget = null
                viewModel.moveDocumentToFolder(target.id, newFolder)
            },
            onDismiss = { folderTarget = null }
        )
    }

    deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = "Chuyển vào Thùng rác?",
            message = "Tài liệu \"${target.title}\" (${target.pageCount} trang) sẽ được chuyển vào Thùng rác và tự xóa vĩnh viễn sau 30 ngày.",
            confirmLabel = "Chuyển vào Thùng rác",
            onConfirm = {
                deleteTarget = null
                viewModel.deleteDocument(target.id)
            },
            onDismiss = { deleteTarget = null }
        )
    }

    if (showTrashSheet) {
        TrashSheet(
            trashedDocuments = state.trashedDocuments,
            onRestore = { doc -> viewModel.restoreDocumentFromTrash(doc.id) },
            onDeletePermanently = { doc -> viewModel.permanentlyDeleteFromTrash(doc.id) },
            onEmptyTrash = { viewModel.emptyTrash() },
            onDismiss = { showTrashSheet = false }
        )
    }

    if (showBatchFolderDialog && state.selectedCount > 0) {
        MoveFolderDialog(
            currentFolder = "",
            existingFolders = state.folders,
            onConfirm = { newFolder ->
                showBatchFolderDialog = false
                viewModel.moveSelectedToFolder(newFolder)
            },
            onDismiss = { showBatchFolderDialog = false }
        )
    }

    if (showBatchDeleteDialog && state.selectedCount > 0) {
        ConfirmDeleteDialog(
            title = "Chuyển ${state.selectedCount} tài liệu vào Thùng rác?",
            message = "Toàn bộ ${state.selectedCount} tài liệu đã chọn sẽ được giữ trong Thùng rác 30 ngày trước khi xóa vĩnh viễn.",
            confirmLabel = "Chuyển ${state.selectedCount}",
            onConfirm = {
                showBatchDeleteDialog = false
                viewModel.deleteSelectedDocuments()
            },
            onDismiss = { showBatchDeleteDialog = false }
        )
    }

    if (showBatchMergeDialog && state.selectedCount >= 2) {
        MergeDocumentsDialog(
            selectedDocs = state.selectedDocuments,
            existingFolders = state.folders,
            defaultFolder = state.selectedFolder
                ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                .orEmpty(),
            onConfirm = { newTitle, folder ->
                showBatchMergeDialog = false
                viewModel.mergeSelectedDocuments(newTitle, folder)
            },
            onDismiss = { showBatchMergeDialog = false }
        )
    }

    if (showBatchCloudDialog && state.selectedCount > 0) {
        BatchCloudUploadDialog(
            selectedCount = state.selectedCount,
            cloudAccounts = state.settings.cloudAccounts,
            defaultPreset = state.settings.pdfQualityPreset,
            onConfirm = { provider, preset ->
                showBatchCloudDialog = false
                viewModel.uploadSelectedToCloud(provider, preset)
            },
            onDismiss = { showBatchCloudDialog = false }
        )
    }

    if (showIdCardDialog) {
        IdCardScanDialog(
            scannerHelper = scannerHelper,
            onConfirmCompose = { title, frontFile, backFile, options, draftDir ->
                showIdCardDialog = false
                viewModel.saveComposedIdCard(
                    title = title,
                    frontFile = frontFile,
                    backFile = backFile,
                    options = options,
                    draftDirToClean = draftDir
                )
            },
            onNotify = { viewModel.notifyMessage(it) },
            onDismiss = { showIdCardDialog = false }
        )
    }

    if (showBookSplitSourceDialog) {
        AlertDialog(
            onDismissRequest = { showBookSplitSourceDialog = false },
            title = { Text("Tách 2 trang sách") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Quét hoặc chọn 1 hay nhiều ảnh chụp ngang 2 trang sách liền nhau. Ứng dụng sẽ tự tách thành các trang đơn liên tiếp.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            showBookSplitSourceDialog = false
                            startBookSpreadScan()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Quét trang sách đôi")
                    }
                    OutlinedButton(
                        onClick = {
                            showBookSplitSourceDialog = false
                            bookGalleryLauncher.launch(arrayOf("image/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Chọn ảnh từ Thư viện")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBookSplitSourceDialog = false }) {
                    Text("Đóng")
                }
            }
        )
    }

    pendingBookSpreadBatch?.let { (draftDir, files) ->
        val firstFile = files.firstOrNull()
        if (firstFile != null && firstFile.exists()) {
            BookSplitDialog(
                previewImageFile = firstFile,
                spreadCount = files.size,
                onConfirm = { options ->
                    pendingBookSpreadBatch = null
                    viewModel.saveBookSpreadFiles(
                        spreadFiles = files,
                        options = options,
                        draftDirToClean = draftDir
                    )
                },
                onDismiss = {
                    pendingBookSpreadBatch = null
                    scope.launch(Dispatchers.IO) { runCatching { draftDir.deleteRecursively() } }
                }
            )
        } else {
            pendingBookSpreadBatch = null
        }
    }
}

@Composable
private fun ScanModeOptionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isPrimary: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isPrimary) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isPrimary) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isPrimary) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )
        }
    }
}

@Composable
private fun EmptyLibraryState(
    trashedCount: Int = 0,
    onOpenTrashClick: () -> Unit = {},
    onScanClick: () -> Unit,
    onIdCardClick: () -> Unit,
    onBookSplitClick: () -> Unit,
    onImportClick: () -> Unit,
    onCreateSampleClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.size(88.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(44.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Thư viện đang trống",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Quét trang sách/tài liệu bằng camera, nhập file PDF có sẵn, hoặc tạo nhanh tài liệu tiếng Anh mẫu để dùng thử.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onScanClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Quét tài liệu đầu tiên")
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onIdCardClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("CCCD 2 mặt", maxLines = 1)
            }
            OutlinedButton(
                onClick = onBookSplitClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.AutoStories, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Tách sách đôi", maxLines = 1)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onImportClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Import file PDF")
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onCreateSampleClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.AutoStories, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Tạo tài liệu mẫu (English)")
        }
        if (trashedCount > 0) {
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(
                onClick = onOpenTrashClick,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Mở Thùng rác ($trashedCount tài liệu)")
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentGridCard(
    document: DocumentEntity,
    ocrProgress: OcrProgress? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onRetryCloud: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 3.dp else 1.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.76f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                CoverThumbnail(
                    imagePath = document.coverImagePath,
                    contentDescription = document.title,
                    modifier = Modifier.fillMaxSize()
                )
                SourceBadge(
                    sourceType = document.sourceType,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                )
                if (isSelectionMode) {
                    SelectionCheckBadge(
                        isSelected = isSelected,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                } else {
                    ocrProgress?.let { progress ->
                        OcrProgressBadge(
                            progress = progress,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        )
                    }
                }
                if (document.cloudSyncStatus != CloudSyncStatus.LOCAL_ONLY) {
                    CloudSyncBadge(
                        syncStatus = document.cloudSyncStatus,
                        remotePath = document.cloudRemotePath,
                        onRetry = onRetryCloud,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    )
                }
                PageCountBadge(
                    pageCount = document.pageCount,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = document.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = buildMetaLine(document),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!isSelectionMode) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "Tùy chọn",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DocumentActionMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            onRename = {
                                menuExpanded = false
                                onRename()
                            },
                            onMoveFolder = {
                                menuExpanded = false
                                onMoveFolder()
                            },
                            onShare = {
                                menuExpanded = false
                                onShare()
                            },
                            onDelete = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentListCard(
    document: DocumentEntity,
    ocrProgress: OcrProgress? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onRetryCloud: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 3.dp else 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = if (isSelected) "Đã chọn" else "Chưa chọn",
                    tint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(22.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(58.dp)
                    .height(78.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                CoverThumbnail(
                    imagePath = document.coverImagePath,
                    contentDescription = document.title,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SourceBadge(sourceType = document.sourceType)
                    Text(
                        text = "${document.pageCount} trang",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ocrProgress?.let { progress ->
                        OcrProgressBadge(progress = progress)
                    }
                    if (document.cloudSyncStatus != CloudSyncStatus.LOCAL_ONLY) {
                        CloudSyncBadge(
                            syncStatus = document.cloudSyncStatus,
                            remotePath = document.cloudRemotePath,
                            onRetry = onRetryCloud
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildMetaLine(document),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!isSelectionMode) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Tùy chọn")
                    }
                    DocumentActionMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onRename = {
                            menuExpanded = false
                            onRename()
                        },
                        onMoveFolder = {
                            menuExpanded = false
                            onMoveFolder()
                        },
                        onShare = {
                            menuExpanded = false
                            onShare()
                        },
                        onDelete = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverThumbnail(
    imagePath: String,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val file = remember(imagePath) { File(imagePath) }
    if (imagePath.isNotBlank() && file.exists()) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(file)
                .crossfade(true)
                .build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

@Composable
private fun SourceBadge(sourceType: String, modifier: Modifier = Modifier) {
    val isImport = sourceType == SourceType.IMPORT
    Surface(
        modifier = modifier,
        color = if (isImport) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = if (isImport) Icons.Rounded.PictureAsPdf else Icons.Rounded.DocumentScanner,
                contentDescription = null,
                tint = if (isImport) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = if (isImport) "PDF" else "SCAN",
                style = MaterialTheme.typography.labelSmall,
                color = if (isImport) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
            )
        }
    }
}

@Composable
private fun SearchResultsList(
    documents: List<DocumentEntity>,
    contentHits: List<ContentSearchHit>,
    isSearchingContent: Boolean,
    activeDocumentOcr: Map<String, OcrProgress>,
    isSelectionMode: Boolean = false,
    selectedIds: Set<String> = emptySet(),
    onOpenDocument: (documentId: String, initialPageIndex: Int) -> Unit,
    onLongPressDocument: (DocumentEntity) -> Unit = {},
    onRename: (DocumentEntity) -> Unit,
    onMoveFolder: (DocumentEntity) -> Unit,
    onShare: (DocumentEntity) -> Unit,
    onDelete: (DocumentEntity) -> Unit,
    onRetryCloud: (DocumentEntity) -> Unit = {}
) {
    if (documents.isEmpty() && contentHits.isEmpty() && !isSearchingContent) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Không tìm thấy tài liệu hoặc nội dung phù hợp",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = 96.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        if (documents.isNotEmpty()) {
            item(key = "header_docs") {
                Text(
                    text = "Tài liệu khớp tên / thư mục (${documents.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )
            }
            items(documents, key = { "doc_${it.id}" }) { doc ->
                DocumentListCard(
                    document = doc,
                    ocrProgress = activeDocumentOcr[doc.id],
                    isSelectionMode = isSelectionMode,
                    isSelected = doc.id in selectedIds,
                    onClick = { onOpenDocument(doc.id, 0) },
                    onLongClick = { onLongPressDocument(doc) },
                    onRename = { onRename(doc) },
                    onMoveFolder = { onMoveFolder(doc) },
                    onShare = { onShare(doc) },
                    onDelete = { onDelete(doc) },
                    onRetryCloud = { onRetryCloud(doc) }
                )
            }
        }

        if (isSearchingContent || contentHits.isNotEmpty()) {
            item(key = "header_content") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = if (documents.isNotEmpty()) 10.dp else 4.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = if (contentHits.isNotEmpty()) {
                            "Khớp trong nội dung tài liệu (${contentHits.size})"
                        } else {
                            "Khớp trong nội dung tài liệu"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (isSearchingContent) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
            }
            items(contentHits, key = { "hit_${it.paragraphId}_${it.matchedTranslation}" }) { hit ->
                ContentSearchHitCard(
                    hit = hit,
                    isSelectionMode = isSelectionMode,
                    isSelected = hit.documentId in selectedIds,
                    onClick = { onOpenDocument(hit.documentId, hit.pageIndex) }
                )
            }
        }
    }
}

@Composable
private fun ContentSearchHitCard(
    hit: ContentSearchHit,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val annotatedSnippet = remember(hit.snippet, hit.matchStart, hit.matchEnd, highlightBg, highlightFg) {
        buildAnnotatedString {
            append(hit.snippet)
            if (hit.matchStart in 0 until hit.matchEnd && hit.matchEnd <= hit.snippet.length) {
                addStyle(
                    style = SpanStyle(
                        background = highlightBg,
                        color = highlightFg,
                        fontWeight = FontWeight.SemiBold
                    ),
                    start = hit.matchStart,
                    end = hit.matchEnd
                )
            }
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = hit.documentTitle,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Đã chọn" else "Chưa chọn",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp).size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hit.matchedTranslation) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Bản dịch",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "Trang ${hit.pageIndex + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = annotatedSnippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OcrProgressBadge(progress: OcrProgress, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.5.dp,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            val label = if (progress.currentPage > 0 && progress.totalPages > 0) {
                "OCR ${progress.currentPage}/${progress.totalPages}"
            } else {
                "OCR..."
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun CloudSyncBadge(
    syncStatus: String,
    remotePath: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val providerHint = remotePath.substringBefore(':', "").takeIf {
        it.isNotBlank() && remotePath.contains(':')
    }.orEmpty().ifBlank { "Cloud" }
    val (bg, fg, label) = when (syncStatus) {
        CloudSyncStatus.UPLOADING -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Đang tải..."
        )
        CloudSyncStatus.SYNCED -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            providerHint
        )
        CloudSyncStatus.FAILED -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Lỗi tải"
        )
        else -> return
    }
    Surface(
        modifier = if (syncStatus == CloudSyncStatus.FAILED) {
            modifier.clickable(onClick = onRetry)
        } else {
            modifier
        },
        color = bg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            when (syncStatus) {
                CloudSyncStatus.UPLOADING -> CircularProgressIndicator(
                    modifier = Modifier.size(9.dp),
                    strokeWidth = 1.4.dp,
                    color = fg
                )
                CloudSyncStatus.SYNCED -> Icon(
                    imageVector = Icons.Rounded.CloudDone,
                    contentDescription = "Đã đồng bộ Cloud",
                    tint = fg,
                    modifier = Modifier.size(11.dp)
                )
                CloudSyncStatus.FAILED -> Icon(
                    imageVector = Icons.Rounded.CloudOff,
                    contentDescription = "Thử lại tải lên Cloud",
                    tint = fg,
                    modifier = Modifier.size(11.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PageCountBadge(pageCount: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = "$pageCount trang",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun DocumentActionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("Đổi tên") },
            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
            onClick = onRename
        )
        DropdownMenuItem(
            text = { Text("Phân thư mục") },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null) },
            onClick = onMoveFolder
        )
        DropdownMenuItem(
            text = { Text("Chia sẻ PDF") },
            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
            onClick = onShare
        )
        DropdownMenuItem(
            text = { Text("Xóa tài liệu", color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            onClick = onDelete
        )
    }
}

@Composable
private fun SelectionCheckBadge(
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
        },
        shape = RoundedCornerShape(50)
    ) {
        Icon(
            imageVector = if (isSelected) {
                Icons.Rounded.CheckCircle
            } else {
                Icons.Rounded.RadioButtonUnchecked
            },
            contentDescription = if (isSelected) "Đã chọn" else "Chưa chọn",
            tint = if (isSelected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .padding(2.dp)
                .size(20.dp)
        )
    }
}

@Composable
private fun BatchSelectionActionBar(
    selectedCount: Int,
    onPushCloud: () -> Unit,
    onMoveFolder: () -> Unit,
    onMergePdf: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BatchActionItem(
                icon = Icons.Rounded.CloudUpload,
                label = "Cloud",
                enabled = selectedCount > 0,
                onClick = onPushCloud
            )
            BatchActionItem(
                icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                label = "Thư mục",
                enabled = selectedCount > 0,
                onClick = onMoveFolder
            )
            BatchActionItem(
                icon = Icons.AutoMirrored.Rounded.CallMerge,
                label = "Gộp PDF",
                enabled = selectedCount >= 2,
                onClick = onMergePdf
            )
            BatchActionItem(
                icon = Icons.Rounded.DeleteOutline,
                label = "Xóa",
                enabled = selectedCount > 0,
                isDestructive = true,
                onClick = onDelete
            )
        }
    }
}

@Composable
private fun BatchActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MergeDocumentsDialog(
    selectedDocs: List<DocumentEntity>,
    existingFolders: List<String>,
    defaultFolder: String,
    onConfirm: (newTitle: String, folderName: String) -> Unit,
    onDismiss: () -> Unit
) {
    val todayPrefix = remember { SmartTitleGenerator.formatYyMmDd(System.currentTimeMillis()) }
    var title by remember(selectedDocs.size) {
        mutableStateOf("${todayPrefix}_Gop ${selectedDocs.size} tai lieu")
    }
    var folder by remember(defaultFolder) { mutableStateOf(defaultFolder) }
    val totalPages = remember(selectedDocs) { selectedDocs.sumOf { it.pageCount } }
    val suggestedFolders = remember(existingFolders) {
        (listOf("Công việc", "Học tập") + existingFolders)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gộp thành 1 PDF mới") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Ghép ${selectedDocs.size} tài liệu ($totalPages trang) theo thứ tự chọn. Các tài liệu gốc sẽ được giữ nguyên.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Tên tài liệu PDF mới") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Thư mục lưu (tùy chọn)") },
                    placeholder = { Text("Để trống để lưu vào Chung") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = folder.isBlank(),
                        onClick = { folder = "" },
                        label = { Text("Chung", style = MaterialTheme.typography.labelSmall) }
                    )
                    suggestedFolders.forEach { name ->
                        FilterChip(
                            selected = folder.equals(name, ignoreCase = true),
                            onClick = { folder = name },
                            label = { Text(name, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Text(
                    text = "Thứ tự ghép trang:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                selectedDocs.forEachIndexed { idx, doc ->
                    Text(
                        text = "${idx + 1}. ${doc.title} (${doc.pageCount} trang)",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title.trim(), folder.trim()) },
                enabled = title.trim().isNotEmpty()
            ) {
                Text("Gộp PDF")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchCloudUploadDialog(
    selectedCount: Int,
    cloudAccounts: List<CloudAccountConfig>,
    defaultPreset: PdfQualityPreset,
    onConfirm: (CloudProviderType, PdfQualityPreset) -> Unit,
    onDismiss: () -> Unit
) {
    val connected = remember(cloudAccounts) { cloudAccounts.filter { it.isConnected } }
    var selectedPreset by remember(defaultPreset) { mutableStateOf(defaultPreset) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đẩy $selectedCount tài liệu lên Cloud") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connected.isEmpty()) {
                    Text(
                        text = "Chưa có tài khoản Google Drive, OneDrive hoặc Dropbox nào được liên kết. Hãy vào Cài đặt → Liên kết Cloud & Nơi lưu mặc định để kết nối.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "Mức nén PDF trước khi tải lên:",
                        style = MaterialTheme.typography.labelMedium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PdfQualityPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = selectedPreset == preset,
                                onClick = { selectedPreset = preset },
                                label = { Text(preset.shortLabel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Text(
                        text = "Chọn dịch vụ Cloud đích:",
                        style = MaterialTheme.typography.labelMedium
                    )
                    connected.forEach { account ->
                        OutlinedButton(
                            onClick = { onConfirm(account.provider, selectedPreset) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${account.provider.displayName} (${account.displayFolderLabel})",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Đóng")
            }
        }
    )
}

private fun buildMetaLine(document: DocumentEntity): String {
    val date = FormatUtils.formatDate(document.createdAt)
    return if (document.folderName.isNotBlank()) {
        "${document.folderName} • $date"
    } else {
        date
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
