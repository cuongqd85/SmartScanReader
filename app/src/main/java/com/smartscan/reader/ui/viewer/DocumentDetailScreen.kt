package com.smartscan.reader.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.ConfirmDeleteDialog
import com.smartscan.reader.ui.common.MoveFolderDialog
import com.smartscan.reader.ui.common.RenameDocumentDialog
import com.smartscan.reader.ui.common.ShareHelper
import com.smartscan.reader.ui.reader.ReaderPane
import kotlinx.coroutines.launch
import java.io.File

private enum class ViewerMode(val label: String) {
    PDF("Ảnh/PDF"),
    READER("Reader")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentDetailScreen(
    viewModel: DocumentDetailViewModel,
    scannerHelper: DocumentScannerHelper,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var viewerMode by remember { mutableStateOf(ViewerMode.PDF) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showDeleteDocDialog by remember { mutableStateOf(false) }
    var pageToDelete by remember { mutableStateOf<PageEntity?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.stopTts()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is DocumentDetailEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                DocumentDetailEvent.DocumentDeleted -> onBack()
            }
        }
    }

    val addPagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null) {
                viewModel.appendScannedPages(context.contentResolver, scanData)
            }
        }
    }

    val startAddPages: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null) {
            scope.launch {
                scannerHelper.getStartScanIntentSender(activity)
                    .onSuccess { sender ->
                        addPagesLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.notifyMessage(
                            "Không mở được máy quét: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val pages = state.pages
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { pages.size.coerceAtLeast(1) }
    )
    val thumbListState = rememberLazyListState()

    val safeCurrentIndex = if (pages.isNotEmpty()) {
        pagerState.currentPage.coerceIn(0, pages.lastIndex)
    } else {
        0
    }
    val currentPage = pages.getOrNull(safeCurrentIndex)

    LaunchedEffect(safeCurrentIndex, pages.size) {
        viewModel.selectPage(safeCurrentIndex)
        if (pages.isNotEmpty() && safeCurrentIndex < pages.size) {
            thumbListState.animateScrollToItem(safeCurrentIndex)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = state.document?.title ?: "Đang tải...",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (pages.isNotEmpty()) {
                            Text(
                                text = "Trang ${safeCurrentIndex + 1} / ${pages.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = startAddPages) {
                        Icon(Icons.Rounded.AddAPhoto, contentDescription = "Thêm trang")
                    }
                    IconButton(
                        onClick = {
                            val doc = state.document ?: return@IconButton
                            ShareHelper.sharePdf(context, doc.pdfPath, doc.title)
                                .onFailure { viewModel.notifyMessage(it.message ?: "Không thể chia sẻ PDF") }
                        },
                        enabled = state.document != null
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Chia sẻ PDF")
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Thêm tùy chọn")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("OCR trang này (${state.settings.defaultOcrMode.shortLabel})") },
                                leadingIcon = { Icon(Icons.Rounded.DocumentScanner, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { page ->
                                        viewModel.runOcrForPage(page, state.settings.defaultOcrMode)
                                    }
                                    viewerMode = ViewerMode.READER
                                },
                                enabled = currentPage != null && state.ocrProgress == null
                            )
                            DropdownMenuItem(
                                text = { Text("OCR toàn bộ tài liệu (Offline)") },
                                leadingIcon = { Icon(Icons.Rounded.DocumentScanner, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.runOcrForAllPages(OcrMode.MLKIT_OFFLINE)
                                    viewerMode = ViewerMode.READER
                                },
                                enabled = pages.isNotEmpty() && state.ocrProgress == null
                            )
                            DropdownMenuItem(
                                text = { Text("OCR toàn bộ tài liệu (AI Pro)") },
                                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.runOcrForAllPages(OcrMode.GEMINI_PRO)
                                    viewerMode = ViewerMode.READER
                                },
                                enabled = pages.isNotEmpty() && state.ocrProgress == null
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Đổi tên tài liệu") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    showRenameDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Phân thư mục") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    showFolderDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tái tạo file PDF") },
                                leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.rebuildPdf()
                                }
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
                                onClick = {
                                    menuExpanded = false
                                    showDeleteDocDialog = true
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        when {
            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            state.document == null || pages.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Không tìm thấy nội dung tài liệu",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    // Thanh chuyển chế độ Ảnh/PDF | Reader
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            ViewerMode.entries.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = viewerMode == mode,
                                    onClick = { viewerMode = mode },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = ViewerMode.entries.size
                                    ),
                                    icon = {
                                        Icon(
                                            imageVector = when (mode) {
                                                ViewerMode.PDF -> Icons.Rounded.Image
                                                ViewerMode.READER -> Icons.AutoMirrored.Rounded.Article
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                ) {
                                    Text(mode.label)
                                }
                            }
                        }
                    }

                    if (viewerMode == ViewerMode.READER && currentPage != null) {
                        ReaderPane(
                            page = currentPage,
                            pageIndex = safeCurrentIndex,
                            totalPages = pages.size,
                            paragraphs = state.currentPageParagraphs,
                            fontSizeSp = state.settings.readerFontSizeSp,
                            defaultOcrMode = state.settings.defaultOcrMode,
                            hasGeminiApiKey = state.settings.hasGeminiApiKey,
                            isOcrBusy = state.ocrProgress != null || state.busyMessage != null,
                            ttsState = state.ttsState,
                            learningState = state.learningState,
                            onPreviousPage = {
                                if (safeCurrentIndex > 0) {
                                    scope.launch { pagerState.animateScrollToPage(safeCurrentIndex - 1) }
                                }
                            },
                            onNextPage = {
                                if (safeCurrentIndex < pages.lastIndex) {
                                    scope.launch { pagerState.animateScrollToPage(safeCurrentIndex + 1) }
                                }
                            },
                            onFontSizeChange = { viewModel.setReaderFontSize(it) },
                            onRunPageOcr = { mode -> viewModel.runOcrForPage(currentPage, mode) },
                            onRunAllPagesOcr = { mode -> viewModel.runOcrForAllPages(mode) },
                            onEditParagraph = { paragraphId, newText ->
                                viewModel.updateParagraphText(paragraphId, newText)
                            },
                            onToggleBilingualMode = { viewModel.toggleBilingualMode() },
                            onTranslateParagraph = { paragraphId, text ->
                                viewModel.translateParagraph(paragraphId, text)
                            },
                            onTranslatePage = { viewModel.translateCurrentPage() },
                            onOpenSentenceSheet = { sentence, paragraph ->
                                viewModel.openSentenceSheet(sentence, paragraph)
                            },
                            onDismissSentenceSheet = { viewModel.dismissSentenceSheet() },
                            onRetrySentenceTranslation = { viewModel.translateSelectedSentence(forceRefresh = true) },
                            onExplainSentence = { viewModel.explainSelectedSentence(forceRefresh = false) },
                            onLookupWord = { word -> viewModel.lookupWordInSelectedSentence(word) },
                            onClearWordLookup = { viewModel.clearWordLookup() },
                            onSpeakSentence = { sentence, paragraphId, slow ->
                                viewModel.speakSentence(sentence, paragraphId, slow)
                            },
                            onToggleSpeakParagraph = { item -> viewModel.toggleSpeakParagraph(item) },
                            onSpeakWord = { word -> viewModel.speakWord(word) },
                            onStopTts = { viewModel.stopTts() },
                            onSelectTtsAccent = { accent -> viewModel.setTtsAccent(accent) },
                            onSaveVocab = { word, meaning, ipa, contextSentence ->
                                viewModel.saveVocabWord(word, meaning, ipa, contextSentence)
                            },
                            onNotify = { viewModel.notifyMessage(it) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            HorizontalPager(
                                state = pagerState,
                                key = { index -> pages.getOrNull(index)?.id ?: "empty_$index" },
                                modifier = Modifier.fillMaxSize()
                            ) { pageIndex ->
                                val page = pages.getOrNull(pageIndex) ?: return@HorizontalPager
                                ZoomablePageImage(
                                    imagePath = page.imagePath,
                                    contentDescription = "Trang ${pageIndex + 1}",
                                    isCurrentPage = pageIndex == pagerState.currentPage
                                )
                            }

                            // Badge nổi hiển thị bộ lọc, trạng thái OCR & chỉ số trang
                            currentPage?.let { page ->
                                val filter = PageFilter.fromName(page.filterType)
                                val ocrBadge = if (page.ocrStatus == OcrStatus.DONE) " • Đã OCR" else ""
                                Surface(
                                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 12.dp)
                                ) {
                                    Text(
                                        text = "${safeCurrentIndex + 1}/${pages.size} • ${filter.shortLabel}$ocrBadge",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // Dải ảnh thu nhỏ để nhảy nhanh tới bất kỳ trang nào
                        if (pages.size > 1) {
                            LazyRow(
                                state = thumbListState,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            ) {
                                itemsIndexed(pages, key = { _, p -> p.id }) { index, page ->
                                    val selected = index == safeCurrentIndex
                                    Box(
                                        modifier = Modifier
                                            .width(42.dp)
                                            .height(56.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .border(
                                                border = BorderStroke(
                                                    width = if (selected) 2.dp else 1.dp,
                                                    color = if (selected) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.outlineVariant
                                                    }
                                                ),
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            .clickable {
                                                scope.launch { pagerState.animateScrollToPage(index) }
                                            }
                                    ) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(File(page.imagePath))
                                                .size(120, 160)
                                                .build(),
                                            contentDescription = "Thu nhỏ trang ${index + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                                            shape = RoundedCornerShape(topStart = 4.dp),
                                            modifier = Modifier.align(Alignment.BottomEnd)
                                        ) {
                                            Text(
                                                text = "${index + 1}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.surface,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Thanh công cụ bộ lọc & thao tác trang
                        currentPage?.let { page ->
                            val activeFilter = PageFilter.fromName(page.filterType)
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 3.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .navigationBarsPadding()
                                        .padding(top = 8.dp, bottom = 6.dp)
                                ) {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        itemsIndexed(PageFilter.entries) { _, filter ->
                                            FilterChip(
                                                selected = activeFilter == filter,
                                                onClick = { viewModel.applyFilter(page, filter) },
                                                label = { Text(filter.shortLabel) }
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(onClick = { viewModel.rotatePage(page, clockwise = true) }) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Xoay 90°")
                                        }
                                        TextButton(
                                            onClick = { viewModel.applyFilterToAll(activeFilter) },
                                            enabled = pages.size > 1
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoFixHigh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Áp dụng hết")
                                        }
                                        TextButton(
                                            onClick = {
                                                if (pages.size <= 1) {
                                                    viewModel.notifyMessage(
                                                        "Không thể xóa trang cuối cùng. Hãy chọn \"Xóa tài liệu\" ở menu góc trên."
                                                    )
                                                } else {
                                                    pageToDelete = page
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Xóa trang", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.ocrProgress?.let { progress ->
        OcrProgressDialog(
            progress = progress,
            onCancel = { viewModel.cancelActiveOcr() }
        )
    }

    state.busyMessage?.let { message ->
        BusyProgressDialog(message = message)
    }

    if (showRenameDialog && state.document != null) {
        RenameDocumentDialog(
            initialTitle = state.document!!.title,
            onConfirm = { newTitle ->
                showRenameDialog = false
                viewModel.renameDocument(newTitle)
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showFolderDialog && state.document != null) {
        MoveFolderDialog(
            currentFolder = state.document!!.folderName,
            existingFolders = state.existingFolders,
            onConfirm = { folder ->
                showFolderDialog = false
                viewModel.moveDocumentToFolder(folder)
            },
            onDismiss = { showFolderDialog = false }
        )
    }

    if (showDeleteDocDialog && state.document != null) {
        ConfirmDeleteDialog(
            title = "Xóa tài liệu?",
            message = "Tài liệu \"${state.document!!.title}\" và tất cả trang sẽ bị xóa vĩnh viễn.",
            onConfirm = {
                showDeleteDocDialog = false
                viewModel.deleteDocument()
            },
            onDismiss = { showDeleteDocDialog = false }
        )
    }

    pageToDelete?.let { target ->
        ConfirmDeleteDialog(
            title = "Xóa trang ${target.pageIndex + 1}?",
            message = "Trang này sẽ bị gỡ khỏi tài liệu và file PDF sẽ được cập nhật lại.",
            onConfirm = {
                pageToDelete = null
                viewModel.deletePage(target)
            },
            onDismiss = { pageToDelete = null }
        )
    }
}

@Composable
private fun ZoomablePageImage(
    imagePath: String,
    contentDescription: String,
    isCurrentPage: Boolean
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isCurrentPage, imagePath) {
        if (!isCurrentPage) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.size
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (pointerCount >= 2 || scale > 1.01f) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            val maxOffsetX = (containerSize.width * (newScale - 1f)) / 2f
                            val maxOffsetY = (containerSize.height * (newScale - 1f)) / 2f
                            scale = newScale
                            offset = if (newScale <= 1.01f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    x = (offset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                                    y = (offset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY)
                                )
                            }
                            if (pointerCount >= 2 || newScale > 1.01f) {
                                event.changes.forEach { change -> change.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(File(imagePath))
                .crossfade(true)
                .build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}

@Composable
private fun OcrProgressDialog(
    progress: OcrProgress,
    onCancel: () -> Unit
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp)
            ) {
                Text(
                    text = "Đang nhận dạng chữ (${progress.engineLabel})",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${progress.pageLabel} (${progress.currentPage}/${progress.totalPages})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(14.dp))
                if (progress.totalPages > 1 && progress.currentPage > 0) {
                    LinearProgressIndicator(
                        progress = { progress.currentPage.toFloat() / progress.totalPages.toFloat() },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onCancel) {
                        Text("Hủy")
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
