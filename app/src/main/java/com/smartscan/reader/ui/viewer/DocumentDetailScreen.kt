package com.smartscan.reader.ui.viewer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.ContactPage
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PostAdd
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.smartscan.reader.data.local.entity.ParagraphEntity
import kotlin.math.abs
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.domain.ai.AiTableExtractor
import com.smartscan.reader.domain.ai.BusinessCardVcardBuilder
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.ImageAdjustments
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageQualityResult
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageAnnotationsCodec
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PageRenderPipeline
import com.smartscan.reader.domain.scanner.RedactStyle
import com.smartscan.reader.domain.tts.OverlayInteractionMode
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import com.smartscan.reader.domain.viewer.ZoomTransform
import com.smartscan.reader.ui.common.BusyProgressDialog
import com.smartscan.reader.ui.common.ConfirmDeleteDialog
import com.smartscan.reader.ui.common.MoveFolderDialog
import com.smartscan.reader.ui.common.PreparedPdfExport
import com.smartscan.reader.ui.common.RenameDocumentDialog
import com.smartscan.reader.ui.common.ShareHelper
import com.smartscan.reader.ui.common.TtsFixDialog
import com.smartscan.reader.ui.reader.OnPageReaderPane
import com.smartscan.reader.ui.reader.ReaderPane
import com.smartscan.reader.ui.reader.SentenceActionSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class ViewerMode(val label: String) {
    PDF("Ảnh/PDF"),
    READER("Reader")
}

private enum class ReaderSubMode {
    ORIGINAL_PAGE,
    REFLOW_TEXT
}

private sealed interface PendingStampedOverwriteAction {
    data class ApplyFilter(val page: PageEntity, val filter: PageFilter) : PendingStampedOverwriteAction
    data class ApplyFilterAll(val filter: PageFilter, val stampedCount: Int) : PendingStampedOverwriteAction
    data class Rotate(val page: PageEntity, val clockwise: Boolean) : PendingStampedOverwriteAction
    data class Crop(val page: PageEntity) : PendingStampedOverwriteAction
    data class BookSplit(val page: PageEntity) : PendingStampedOverwriteAction
}

/**
 * Chỉ các trang bản cũ (trước v2.7.0) đã ghi cứng `_stamped_` vào ảnh mà không có `annotationsJson`
 * mới bị mất dấu khi đổi bộ lọc / xoay. Trang v2.7.0+ dùng `annotationsJson` giữ nguyên 100%!
 */
private fun PageEntity.isLegacyBakedStampOnly(): Boolean =
    imagePath.contains("_stamped_") && annotationsJson.isBlank()

private fun PageEntity.hasAnyAnnotationsOrBakedStamp(): Boolean =
    annotationsJson.isNotBlank() || imagePath.contains("_stamped_")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentDetailScreen(
    viewModel: DocumentDetailViewModel,
    scannerHelper: DocumentScannerHelper,
    autoTitledOnOpen: Boolean = false,
    initialPageIndex: Int = 0,
    openReaderOnOpen: Boolean = false,
    hasBuildConfigCloudClientId: (CloudProviderType) -> Boolean = { false },
    isCloudLoginBusy: Boolean = false,
    onStartCloudOAuth: ((CloudProviderType, String) -> Unit)? = null,
    onSaveWebDavAccount: ((serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit)? = null,
    onOpenDocument: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var viewerMode by rememberSaveable(openReaderOnOpen) {
        mutableStateOf(if (openReaderOnOpen) ViewerMode.READER else ViewerMode.PDF)
    }
    var readerSubMode by rememberSaveable {
        mutableStateOf(ReaderSubMode.ORIGINAL_PAGE)
    }
    var menuExpanded by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showReorderSheet by remember { mutableStateOf(false) }
    var showSplitDialog by remember { mutableStateOf(false) }
    var showInsertSheet by remember { mutableStateOf(false) }
    var showSignatureSheet by remember { mutableStateOf(false) }
    var signatureSheetInitialTab by remember { mutableStateOf(StampSheetTab.SIGNATURE) }
    var savedSignatures by remember { mutableStateOf<List<File>>(emptyList()) }
    var extractedPaperSigPng by remember { mutableStateOf<ByteArray?>(null) }
    var isExtractingPaperSig by remember { mutableStateOf(false) }
    var paperSigError by remember { mutableStateOf<String?>(null) }

    var showAnnotationStudio by remember { mutableStateOf(false) }
    var studioPageId by remember { mutableStateOf<String?>(null) }
    var studioAnnotations by remember { mutableStateOf<List<PageAnnotation>>(emptyList()) }
    var studioSelectedId by remember { mutableStateOf<String?>(null) }
    var studioUndoStack by remember { mutableStateOf<List<List<PageAnnotation>>>(emptyList()) }
    var studioBaseBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var showTextBoxDialog by remember { mutableStateOf(false) }
    var editingTextBoxTarget by remember { mutableStateOf<PageAnnotation.TextBox?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showDeleteDocDialog by remember { mutableStateOf(false) }
    var pageToDelete by remember { mutableStateOf<PageEntity?>(null) }
    var showQualityWarningSheet by remember { mutableStateOf(false) }
    var dismissedQualityWarning by rememberSaveable { mutableStateOf(false) }
    var holdingCompareOriginal by remember { mutableStateOf(false) }
    var summaryExpanded by remember { mutableStateOf(false) }
    var autoTitleNoticeShown by rememberSaveable { mutableStateOf(false) }
    var showAdjustmentsPanel by remember { mutableStateOf(false) }
    var pendingAdjustments by remember { mutableStateOf(ImageAdjustments()) }
    var adjustmentBaseBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var adjustmentPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingStampedAction by remember { mutableStateOf<PendingStampedOverwriteAction?>(null) }
    var cropTargetPage by remember { mutableStateOf<PageEntity?>(null) }
    var pendingCropQueueIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var bookSplitTargetPage by remember { mutableStateOf<PageEntity?>(null) }
    var activePageIndex by rememberSaveable(initialPageIndex) {
        mutableIntStateOf(initialPageIndex.coerceAtLeast(0))
    }
    var pendingPagerSync by remember { mutableStateOf(false) }
    var didApplyInitialPage by rememberSaveable(initialPageIndex) { mutableStateOf(false) }

    val safCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pending = viewModel.pendingSafCreate
        viewModel.pendingSafCreate = null
        if (uri != null && pending != null) {
            viewModel.writePreparedPdfToSafUri(uri, pending)
        } else if (pending != null && pending.isTemporary) {
            runCatching { pending.file.delete() }
        }
    }

    LaunchedEffect(autoTitledOnOpen, state.document?.title) {
        val docTitle = state.document?.title ?: return@LaunchedEffect
        if (autoTitledOnOpen && !autoTitleNoticeShown) {
            autoTitleNoticeShown = true
            val res = snackbarHostState.showSnackbar(
                message = "Đã tự đặt tên: \"$docTitle\"",
                actionLabel = "Đổi tên",
                duration = SnackbarDuration.Long
            )
            if (res == SnackbarResult.ActionPerformed) {
                showRenameDialog = true
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is DocumentDetailEvent.ShowMessage -> {
                    scope.launch { snackbarHostState.showSnackbar(event.message) }
                }
                is DocumentDetailEvent.OpenDocument -> {
                    onOpenDocument(event.documentId)
                }
                is DocumentDetailEvent.JumpToPage -> {
                    viewerMode = ViewerMode.PDF
                    pendingPagerSync = true
                    activePageIndex = event.pageIndex.coerceAtLeast(0)
                    if (event.cropPageIds.isNotEmpty()) {
                        pendingCropQueueIds = event.cropPageIds
                    }
                }
                is DocumentDetailEvent.ShareExportedFile -> {
                    ShareHelper.shareFile(
                        context = context,
                        filePath = event.filePath,
                        mimeType = event.mimeType,
                        subject = event.subject,
                        chooserTitle = event.chooserTitle
                    ).onFailure { err ->
                        scope.launch {
                            snackbarHostState.showSnackbar(err.message ?: "Không thể chia sẻ file.")
                        }
                    }
                }
                is DocumentDetailEvent.LaunchSafCreateDocument -> {
                    viewModel.pendingSafCreate = event.prepared
                    safCreateLauncher.launch(event.prepared.suggestedFileName)
                }
                DocumentDetailEvent.DocumentDeleted -> onBack()
            }
        }
    }

    val addPagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val insertIdx = viewModel.pendingInsertIndex
        viewModel.pendingInsertIndex = null
        if (result.resultCode == Activity.RESULT_OK) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null) {
                if (insertIdx != null) {
                    viewModel.insertScannedPagesAt(context.contentResolver, scanData, insertIdx)
                } else {
                    viewModel.appendScannedPages(context.contentResolver, scanData)
                }
            }
        }
    }

    val insertGalleryImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val insertIdx = viewModel.pendingInsertIndex
        val cropAfter = viewModel.pendingCropAfterInsert
        viewModel.pendingInsertIndex = null
        viewModel.pendingCropAfterInsert = false
        if (!uris.isNullOrEmpty() && insertIdx != null) {
            viewModel.insertImageUrisAt(
                contentResolver = context.contentResolver,
                uris = uris,
                insertIndex = insertIdx,
                openCropAfterInsert = cropAfter
            )
        }
    }

    val insertOtherPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val insertIdx = viewModel.pendingInsertIndex
        viewModel.pendingInsertIndex = null
        if (uri != null && insertIdx != null) {
            viewModel.insertPdfAt(uri, insertIdx)
        }
    }

    val startScanForInsertOrAppend: (Int?) -> Unit = { insertIdx ->
        val activity = context.findActivity()
        if (activity != null) {
            viewModel.pendingInsertIndex = insertIdx
            scope.launch {
                scannerHelper.getStartScanIntentSender(activity)
                    .onSuccess { sender ->
                        addPagesLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.pendingInsertIndex = null
                        viewModel.notifyMessage(
                            "Không mở được máy quét: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val startAddPages: () -> Unit = { startScanForInsertOrAppend(null) }

    val replacePageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val target = viewModel.pagePendingReplace
        viewModel.pagePendingReplace = null
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            val scanData = scannerHelper.parseScanResult(result.data)
            if (scanData != null) {
                viewModel.replacePage(context.contentResolver, target, scanData)
            } else {
                viewModel.notifyMessage("Không nhận được ảnh thay thế từ máy quét")
            }
        }
    }

    val startRetakePage: (PageEntity) -> Unit = { targetPage ->
        val activity = context.findActivity()
        if (activity != null) {
            viewModel.pagePendingReplace = targetPage
            scope.launch {
                scannerHelper.getStartSinglePageScanIntentSender(activity)
                    .onSuccess { sender ->
                        replacePageLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        viewModel.pagePendingReplace = null
                        viewModel.notifyMessage(
                            "Không mở được máy quét chụp lại: ${err.message ?: "Kiểm tra Google Play Services"}"
                        )
                    }
            }
        }
    }

    val extractPaperSignatureUri: (android.net.Uri) -> Unit = { uri ->
        isExtractingPaperSig = true
        paperSigError = null
        signatureSheetInitialTab = StampSheetTab.PAPER_SIGNATURE
        showSignatureSheet = true
        scope.launch {
            viewModel.extractPaperSignatureFromUri(context.contentResolver, uri)
                .onSuccess { pngBytes ->
                    extractedPaperSigPng = pngBytes
                    paperSigError = null
                }
                .onFailure { err ->
                    extractedPaperSigPng = null
                    paperSigError = err.message ?: "Không thể tách nền chữ ký từ ảnh này."
                }
            isExtractingPaperSig = false
        }
    }

    val paperSignatureCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanData = scannerHelper.parseScanResult(result.data)
            val uri = scanData?.pageUris?.firstOrNull()
            if (uri != null) {
                extractPaperSignatureUri(uri)
            }
        }
    }

    val paperSignatureGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            extractPaperSignatureUri(uri)
        }
    }

    val startCapturePaperSignatureCamera: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null) {
            scope.launch {
                scannerHelper.getStartSinglePageScanIntentSender(activity)
                    .onSuccess { sender ->
                        paperSignatureCameraLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        paperSigError = "Không mở được máy quét: ${err.message ?: "Hãy thử Chọn ảnh từ thư viện"}"
                    }
            }
        }
    }

    val pages = state.pages
    val flaggedQualityPages = remember(pages) {
        pages.filter { page ->
            val q = ImageQualityResult.fromPersisted(page.qualityScore, page.qualityIssues)
            q != null && q.needsAttention
        }
    }

    LaunchedEffect(flaggedQualityPages.size) {
        if (flaggedQualityPages.isNotEmpty() && !dismissedQualityWarning && !showQualityWarningSheet) {
            showQualityWarningSheet = true
        }
    }
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { pages.size.coerceAtLeast(1) }
    )
    val thumbListState = rememberLazyListState()

    val safeCurrentIndex = if (pages.isNotEmpty()) {
        activePageIndex.coerceIn(0, pages.lastIndex)
    } else {
        0
    }
    val currentPage = pages.getOrNull(safeCurrentIndex)

    // Mở lần lượt trình cắt 4 góc cho các ảnh vừa chèn từ Thư viện khi người dùng bật tùy chọn cắt nhanh.
    LaunchedEffect(pendingCropQueueIds, pages, cropTargetPage, state.busyMessage) {
        if (cropTargetPage == null && state.busyMessage == null && pendingCropQueueIds.isNotEmpty()) {
            val nextId = pendingCropQueueIds.first()
            val match = pages.firstOrNull { it.id == nextId }
            if (match != null) {
                pendingPagerSync = true
                activePageIndex = match.pageIndex
                cropTargetPage = match
            } else if (pages.isNotEmpty()) {
                pendingCropQueueIds = pendingCropQueueIds.drop(1)
            }
        }
    }

    val openAnnotationStudioFor: (PageEntity) -> Unit = { page ->
        viewerMode = ViewerMode.PDF
        showAdjustmentsPanel = false
        val decoded = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
        studioPageId = page.id
        studioAnnotations = decoded
        studioSelectedId = decoded.lastOrNull()?.id
        studioUndoStack = emptyList()
        showAnnotationStudio = true
    }

    val addAnnotationToStudio: (PageEntity, PageAnnotation) -> Unit = { page, newAnn ->
        if (!showAnnotationStudio || studioPageId != page.id) {
            val existing = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
            studioPageId = page.id
            studioUndoStack = listOf(existing)
            studioAnnotations = existing + newAnn
            studioSelectedId = newAnn.id
            showAdjustmentsPanel = false
            viewerMode = ViewerMode.PDF
            showAnnotationStudio = true
        } else {
            studioUndoStack = (studioUndoStack + listOf(studioAnnotations)).takeLast(30)
            studioAnnotations = studioAnnotations + newAnn
            studioSelectedId = newAnn.id
        }
    }

    // Giải mã trang nền sạch (original -> filter -> adjustments, không nướng sẵn annotations cũ) cho Studio Chú thích
    LaunchedEffect(
        showAnnotationStudio,
        currentPage?.id,
        currentPage?.originalImagePath,
        currentPage?.filterType,
        currentPage?.adjustmentsJson
    ) {
        if (!showAnnotationStudio || currentPage == null) {
            studioBaseBitmap?.takeIf { !it.isRecycled }?.recycle()
            studioBaseBitmap = null
            return@LaunchedEffect
        }
        if (studioPageId != currentPage.id) {
            showAnnotationStudio = false
            return@LaunchedEffect
        }
        val origPath = currentPage.originalImagePath.ifEmpty { currentPage.imagePath }
        val filter = PageFilter.fromName(currentPage.filterType)
        val adj = PageAnnotationsCodec.decodeAdjustments(currentPage.adjustmentsJson)
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(origPath)
                if (f.exists() && f.length() > 0L) {
                    PageRenderPipeline.decodeCleanFilteredAdjustedBitmap(
                        originalFile = f,
                        filter = filter,
                        adjustments = adj,
                        maxDimension = 1280
                    )
                } else {
                    null
                }
            }.getOrNull()
        }
        val old = studioBaseBitmap
        studioBaseBitmap = loaded
        if (old != null && !old.isRecycled && old !== loaded) {
            old.recycle()
        }
    }

    // Đóng panel chỉnh ảnh thủ công và giải phóng bitmap xem trước khi đổi trang hoặc thoát chế độ chỉnh.
    LaunchedEffect(currentPage?.id, currentPage?.originalImagePath, currentPage?.filterType, currentPage?.adjustmentsJson, showAdjustmentsPanel) {
        if (!showAdjustmentsPanel || currentPage == null) {
            adjustmentPreviewBitmap?.takeIf { !it.isRecycled && it !== adjustmentBaseBitmap }?.recycle()
            adjustmentPreviewBitmap = null
            adjustmentBaseBitmap?.takeIf { !it.isRecycled }?.recycle()
            adjustmentBaseBitmap = null
            pendingAdjustments = ImageAdjustments()
            return@LaunchedEffect
        }
        pendingAdjustments = PageAnnotationsCodec.decodeAdjustments(currentPage.adjustmentsJson)
        val origPath = currentPage.originalImagePath.ifEmpty { currentPage.imagePath }
        val filter = PageFilter.fromName(currentPage.filterType)
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(origPath)
                if (f.exists() && f.length() > 0L) {
                    PageRenderPipeline.decodeCleanFilteredAdjustedBitmap(
                        originalFile = f,
                        filter = filter,
                        adjustments = ImageAdjustments(),
                        maxDimension = 720
                    )
                } else {
                    null
                }
            }.getOrNull()
        }
        val oldPreview = adjustmentPreviewBitmap
        val oldBase = adjustmentBaseBitmap
        adjustmentBaseBitmap = loaded
        adjustmentPreviewBitmap = null
        if (oldPreview != null && !oldPreview.isRecycled && oldPreview !== oldBase) {
            oldPreview.recycle()
        }
        if (oldBase != null && !oldBase.isRecycled && oldBase !== loaded) {
            oldBase.recycle()
        }
    }

    LaunchedEffect(
        showAdjustmentsPanel,
        adjustmentBaseBitmap,
        pendingAdjustments,
        currentPage?.filterType,
        currentPage?.annotationsJson
    ) {
        if (!showAdjustmentsPanel) return@LaunchedEffect
        val base = adjustmentBaseBitmap ?: return@LaunchedEffect
        if (base.isRecycled) return@LaunchedEffect
        val isBw = PageFilter.fromName(currentPage?.filterType) == PageFilter.BW_DOCUMENT
        val adjSnapshot = pendingAdjustments
        val anns = PageAnnotationsCodec.decodeAnnotations(currentPage?.annotationsJson)
        val rendered = withContext(Dispatchers.Default) {
            if (base.isRecycled) null
            else runCatching {
                val step = if (adjSnapshot.isNeutral) {
                    base.copy(Bitmap.Config.ARGB_8888, true)
                } else {
                    ImageFilterProcessor.applyAdjustments(base, adjSnapshot, isBlackAndWhiteMode = isBw)
                        .let { bmp ->
                            if (bmp.isMutable || anns.isEmpty()) bmp
                            else bmp.copy(Bitmap.Config.ARGB_8888, true).also { if (!bmp.isRecycled) bmp.recycle() }
                        }
                }
                if (anns.isNotEmpty() && step.isMutable) {
                    PageRenderPipeline.drawAnnotationsOnBitmap(step, anns)
                }
                step
            }.getOrNull()
        }
        val prev = adjustmentPreviewBitmap
        adjustmentPreviewBitmap = rendered
        if (prev != null && !prev.isRecycled && prev !== base && prev !== rendered) {
            prev.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val prev = adjustmentPreviewBitmap
            val base = adjustmentBaseBitmap
            val sBase = studioBaseBitmap
            adjustmentPreviewBitmap = null
            adjustmentBaseBitmap = null
            studioBaseBitmap = null
            if (prev != null && !prev.isRecycled && prev !== base) prev.recycle()
            if (base != null && !base.isRecycled) base.recycle()
            if (sBase != null && !sBase.isRecycled) sBase.recycle()
        }
    }

    LaunchedEffect(pages.size, initialPageIndex) {
        if (pages.isNotEmpty() && !didApplyInitialPage) {
            didApplyInitialPage = true
            val target = initialPageIndex.coerceIn(0, pages.lastIndex)
            activePageIndex = target
            pendingPagerSync = true
            if (viewerMode == ViewerMode.PDF && pagerState.currentPage != target) {
                pagerState.scrollToPage(target)
                pendingPagerSync = false
            }
            viewModel.selectPage(target)
            if (viewerMode == ViewerMode.PDF) {
                thumbListState.scrollToItem(target)
            }
        }
    }

    // Đồng bộ ngược Pager & Thumbnail khi đổi trang từ Reader hoặc initialPageIndex rồi hiển thị Ảnh/PDF
    LaunchedEffect(safeCurrentIndex, viewerMode, pages.size, didApplyInitialPage) {
        if (!didApplyInitialPage) return@LaunchedEffect
        viewModel.selectPage(safeCurrentIndex)
        if (viewerMode == ViewerMode.PDF && pages.isNotEmpty()) {
            if (pendingPagerSync || pagerState.currentPage != safeCurrentIndex) {
                pagerState.scrollToPage(safeCurrentIndex)
            }
            pendingPagerSync = false
            thumbListState.animateScrollToItem(safeCurrentIndex)
        }
    }

    // Đồng bộ khi người dùng vuốt HorizontalPager trong chế độ Ảnh/PDF
    LaunchedEffect(pagerState, viewerMode, pages.size, didApplyInitialPage) {
        if (!didApplyInitialPage || viewerMode != ViewerMode.PDF || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .collect { paged ->
                if (!pendingPagerSync && paged in pages.indices && paged != activePageIndex) {
                    activePageIndex = paged
                }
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
                        onClick = { showExportSheet = true },
                        enabled = state.document != null
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Xuất / Chia sẻ")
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
                                enabled = currentPage != null && state.ocrProgress == null && state.backgroundOcrProgress == null
                            )
                            DropdownMenuItem(
                                text = { Text("OCR toàn bộ tài liệu (Offline)") },
                                leadingIcon = { Icon(Icons.Rounded.DocumentScanner, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.runOcrForAllPages(OcrMode.MLKIT_OFFLINE)
                                    viewerMode = ViewerMode.READER
                                },
                                enabled = pages.isNotEmpty() && state.ocrProgress == null && state.backgroundOcrProgress == null
                            )
                            DropdownMenuItem(
                                text = { Text("OCR toàn bộ tài liệu (AI Pro)") },
                                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.runOcrForAllPages(OcrMode.GEMINI_PRO)
                                    viewerMode = ViewerMode.READER
                                },
                                enabled = pages.isNotEmpty() && state.ocrProgress == null && state.backgroundOcrProgress == null
                            )
                            DropdownMenuItem(
                                text = { Text("Tóm tắt tài liệu bằng AI") },
                                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    viewerMode = ViewerMode.READER
                                    viewModel.summarizeDocumentWithAi()
                                },
                                enabled = pages.isNotEmpty() && !state.isSummarizingDocument
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.settings.hasAnyVisionAiProvider) {
                                            "AI Trích bảng → Excel (.csv)"
                                        } else {
                                            "AI Trích bảng → Excel (Cần API Key)"
                                        }
                                    )
                                },
                                leadingIcon = { Icon(Icons.Rounded.TableChart, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { page ->
                                        viewModel.extractTableFromPage(page)
                                    }
                                },
                                enabled = currentPage != null && state.busyMessage == null && state.ocrProgress == null
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.settings.hasAnyVisionAiProvider) {
                                            "AI Quét danh thiếp → Danh bạ"
                                        } else {
                                            "AI Quét danh thiếp (Cần API Key)"
                                        }
                                    )
                                },
                                leadingIcon = { Icon(Icons.Rounded.ContactPage, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { page ->
                                        viewModel.extractBusinessCardFromPage(page)
                                    }
                                },
                                enabled = currentPage != null && state.busyMessage == null && state.ocrProgress == null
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
                                text = { Text("Sắp xếp thứ tự trang") },
                                leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null) },
                                enabled = pages.size > 1,
                                onClick = {
                                    menuExpanded = false
                                    showReorderSheet = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Chèn trang vào vị trí...") },
                                leadingIcon = { Icon(Icons.Rounded.PostAdd, contentDescription = null) },
                                enabled = pages.isNotEmpty(),
                                onClick = {
                                    menuExpanded = false
                                    showInsertSheet = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tách trang PDF...") },
                                leadingIcon = { Icon(Icons.Rounded.CallSplit, contentDescription = null) },
                                enabled = pages.isNotEmpty(),
                                onClick = {
                                    menuExpanded = false
                                    showSplitDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Cắt 4 góc phối cảnh...") },
                                leadingIcon = { Icon(Icons.Rounded.Crop, contentDescription = null) },
                                enabled = currentPage != null,
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { target ->
                                        viewerMode = ViewerMode.PDF
                                        if (target.hasAnyAnnotationsOrBakedStamp()) {
                                            pendingStampedAction = PendingStampedOverwriteAction.Crop(target)
                                        } else {
                                            cropTargetPage = target
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tách đôi trang sách...") },
                                leadingIcon = { Icon(Icons.Rounded.AutoStories, contentDescription = null) },
                                enabled = currentPage != null,
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { target ->
                                        viewerMode = ViewerMode.PDF
                                        if (target.hasAnyAnnotationsOrBakedStamp()) {
                                            pendingStampedAction = PendingStampedOverwriteAction.BookSplit(target)
                                        } else {
                                            bookSplitTargetPage = target
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Ký tên / Điền chữ / Che bảo mật...") },
                                leadingIcon = { Icon(Icons.Rounded.Draw, contentDescription = null) },
                                enabled = currentPage != null,
                                onClick = {
                                    menuExpanded = false
                                    currentPage?.let { target ->
                                        openAnnotationStudioFor(target)
                                    }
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
                    // Thanh trạng thái OCR nền không chặn thao tác (cập nhật thời gian thực khi người dùng mở tài liệu)
                    state.backgroundOcrProgress?.let { bg ->
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                        val detailText = if (bg.currentPage > 0 && bg.totalPages > 0) {
                                            "Đang OCR nền (${bg.engineLabel}) • ${bg.pageLabel} (${bg.currentPage}/${bg.totalPages})"
                                        } else {
                                            "Đang chuẩn bị OCR nền (${bg.engineLabel})..."
                                        }
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(
                                        onClick = { viewModel.cancelBackgroundOcr() },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) {
                                        Text(
                                            text = "Hủy",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                                if (bg.totalPages > 0 && bg.currentPage > 0) {
                                    LinearProgressIndicator(
                                        progress = { (bg.currentPage.toFloat() / bg.totalPages.toFloat()).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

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
                        if (readerSubMode == ReaderSubMode.ORIGINAL_PAGE) {
                            OnPageReaderPane(
                                page = currentPage,
                                pageIndex = safeCurrentIndex,
                                totalPages = pages.size,
                                paragraphs = state.currentPageParagraphs,
                                readerTheme = state.settings.readerTheme,
                                defaultOcrMode = state.settings.defaultOcrMode,
                                isOcrBusy = state.ocrProgress != null || state.busyMessage != null,
                                ttsState = state.ttsState,
                                learningState = state.learningState,
                                detectedLanguage = state.detectedLanguage,
                                isSummarizing = state.isSummarizingDocument,
                                onSwitchToReflowText = { readerSubMode = ReaderSubMode.REFLOW_TEXT },
                                onPreviousPage = {
                                    if (safeCurrentIndex > 0) {
                                        pendingPagerSync = true
                                        activePageIndex = safeCurrentIndex - 1
                                    }
                                },
                                onNextPage = {
                                    if (safeCurrentIndex < pages.lastIndex) {
                                        pendingPagerSync = true
                                        activePageIndex = safeCurrentIndex + 1
                                    }
                                },
                                onToggleReaderTheme = { viewModel.toggleReaderTheme() },
                                onRunPageOcr = { mode -> viewModel.runOcrForPage(currentPage, mode) },
                                onRunAllPagesOcr = { mode -> viewModel.runOcrForAllPages(mode) },
                                onSummarizeDocument = { viewModel.summarizeDocumentWithAi() },
                                onSentenceTap = { sentence, paragraph ->
                                    viewModel.openSentenceSheet(sentence, paragraph)
                                },
                                onStartReadPage = { viewModel.startReadCurrentPage() },
                                onStopTts = { viewModel.stopTts() },
                                onNotify = { viewModel.notifyMessage(it) },
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            ReaderPane(
                                page = currentPage,
                                pageIndex = safeCurrentIndex,
                                totalPages = pages.size,
                                paragraphs = state.currentPageParagraphs,
                                fontSizeSp = state.settings.readerFontSizeSp,
                                readerTheme = state.settings.readerTheme,
                                defaultOcrMode = state.settings.defaultOcrMode,
                                hasGeminiApiKey = state.settings.hasAnyVisionAiProvider,
                                hasTextAiProvider = state.settings.hasAnyTextAiProvider,
                                isOcrBusy = state.ocrProgress != null || state.busyMessage != null,
                                englishStudyAddonEnabled = state.settings.englishStudyAddonEnabled,
                                ttsState = state.ttsState,
                                learningState = state.learningState,
                                detectedLanguage = state.detectedLanguage,
                                aiSummary = state.document?.aiSummary.orEmpty(),
                                isSummarizing = state.isSummarizingDocument,
                                summaryError = state.summaryError,
                                onSummarizeDocument = { viewModel.summarizeDocumentWithAi() },
                                onDismissSummaryError = { viewModel.clearSummaryError() },
                                onOpenExportSheet = { showExportSheet = true },
                                onSwitchToOriginalPage = { readerSubMode = ReaderSubMode.ORIGINAL_PAGE },
                                onPreviousPage = {
                                    if (safeCurrentIndex > 0) {
                                        pendingPagerSync = true
                                        activePageIndex = safeCurrentIndex - 1
                                    }
                                },
                                onNextPage = {
                                    if (safeCurrentIndex < pages.lastIndex) {
                                        pendingPagerSync = true
                                        activePageIndex = safeCurrentIndex + 1
                                    }
                                },
                                onFontSizeChange = { viewModel.setReaderFontSize(it) },
                                onToggleReaderTheme = { viewModel.toggleReaderTheme() },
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
                                onToggleSpeakParagraph = { item -> viewModel.toggleSpeakParagraph(item) },
                                onStopTts = { viewModel.stopTts() },
                                onCycleShadowingRepeat = { viewModel.cycleShadowingRepeat() },
                                onNotify = { viewModel.notifyMessage(it) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        val currentPageParagraphEntities = remember(state.currentPageParagraphs) {
                            state.currentPageParagraphs.map { it.paragraph }
                        }
                        val currentHasValidBbox = remember(currentPageParagraphEntities) {
                            OverlayCoordinateCalculator.hasAnyValidBbox(currentPageParagraphEntities)
                        }
                        // Thẻ tóm tắt AI gọn ngay đầu chế độ Ảnh/PDF (nếu đã có tóm tắt)
                        state.document?.aiSummary?.takeIf { it.isNotBlank() }?.let { summary ->
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { summaryExpanded = !summaryExpanded }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(16.dp)
                                    )
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = if (summaryExpanded) 12 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            copyPlainText(context, "Tóm tắt AI", summary)
                                            viewModel.notifyMessage("Đã copy bản tóm tắt AI")
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy tóm tắt",
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Thanh trạng thái trang, cảnh báo mờ, so sánh Trước/Sau & nút Overlay đặt ngoài vùng ảnh.
                        currentPage?.let { page ->
                            val filter = PageFilter.fromName(page.filterType)
                            val ocrBadge = if (page.ocrStatus == OcrStatus.DONE) " • Đã OCR" else ""
                            val overlayActive = state.overlayEnabled && currentHasValidBbox
                            val canCompareOriginal = filter != PageFilter.ORIGINAL &&
                                page.originalImagePath.isNotBlank() &&
                                page.originalImagePath != page.imagePath &&
                                File(page.originalImagePath).exists()
                            val pageQuality = ImageQualityResult.fromPersisted(page.qualityScore, page.qualityIssues)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Text(
                                        text = "${safeCurrentIndex + 1}/${pages.size} • ${filter.shortLabel}$ocrBadge",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }

                                if (pageQuality != null && pageQuality.needsAttention) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(20.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable { showQualityWarningSheet = true }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.WarningAmber,
                                                contentDescription = "Cảnh báo chất lượng ảnh",
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "${page.qualityScore}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.weight(1f))

                                if (canCompareOriginal) {
                                    Surface(
                                        color = if (holdingCompareOriginal) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .pointerInput(page.id) {
                                                detectTapGestures(
                                                    onPress = {
                                                        try {
                                                            holdingCompareOriginal = true
                                                            tryAwaitRelease()
                                                        } finally {
                                                            holdingCompareOriginal = false
                                                        }
                                                    }
                                                )
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Compare,
                                                contentDescription = "Giữ để xem ảnh gốc",
                                                tint = if (holdingCompareOriginal) {
                                                    MaterialTheme.colorScheme.onTertiary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = if (holdingCompareOriginal) "Gốc" else "So sánh",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (holdingCompareOriginal) {
                                                    MaterialTheme.colorScheme.onTertiary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    color = if (overlayActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    shape = RoundedCornerShape(20.dp),
                                    tonalElevation = 1.dp,
                                    border = if (!overlayActive) {
                                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { viewModel.toggleOverlayMode() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (overlayActive) {
                                                Icons.Rounded.TouchApp
                                            } else {
                                                Icons.Rounded.Layers
                                            },
                                            contentDescription = null,
                                            tint = if (overlayActive) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else if (currentHasValidBbox) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = if (overlayActive) "Đang tương tác" else "Overlay",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (overlayActive) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else if (currentHasValidBbox) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        val englishStudyEnabled = state.settings.englishStudyAddonEnabled
                        val activeOverlayMode = if (englishStudyEnabled) {
                            state.overlayInteractionMode
                        } else {
                            OverlayInteractionMode.DETAILS
                        }
                        val isReadAlongOverlay = englishStudyEnabled &&
                            state.overlayEnabled &&
                            currentHasValidBbox &&
                            activeOverlayMode == OverlayInteractionMode.READ_ALONG

                        // Thanh chuyển chế độ tương tác Chi tiết | Nghe trực tiếp khi bật Overlay (chỉ khi bật Add-on Học Tiếng Anh)
                        if (englishStudyEnabled && state.overlayEnabled && currentHasValidBbox) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OverlayInteractionMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = activeOverlayMode == mode,
                                        onClick = { viewModel.setOverlayInteractionMode(mode) },
                                        label = { Text(mode.label) }
                                    )
                                }
                            }
                        }

                        val highlightedParagraphId = when {
                            isReadAlongOverlay ->
                                state.ttsState.activeParagraphId ?: state.readAlongState.activeParagraphId
                            else -> state.overlayParagraphId
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            if (showAnnotationStudio && currentPage != null && studioPageId == currentPage.id) {
                                PageAnnotationStudioOverlay(
                                    baseBitmap = studioBaseBitmap,
                                    fallbackImagePath = currentPage.originalImagePath.ifEmpty { currentPage.imagePath },
                                    pageWidth = currentPage.imageWidth.coerceAtLeast(100),
                                    pageHeight = currentPage.imageHeight.coerceAtLeast(140),
                                    annotations = studioAnnotations,
                                    selectedAnnotationId = studioSelectedId,
                                    canUndo = studioUndoStack.isNotEmpty(),
                                    onSelectAnnotation = { studioSelectedId = it },
                                    onUpdateAnnotations = { updatedList, pushUndo ->
                                        if (pushUndo) {
                                            studioUndoStack = (studioUndoStack + listOf(studioAnnotations)).takeLast(30)
                                        }
                                        studioAnnotations = updatedList
                                    },
                                    onDeleteSelected = {
                                        val sel = studioSelectedId ?: return@PageAnnotationStudioOverlay
                                        studioUndoStack = (studioUndoStack + listOf(studioAnnotations)).takeLast(30)
                                        studioAnnotations = studioAnnotations.filterNot { it.id == sel }
                                        studioSelectedId = studioAnnotations.lastOrNull()?.id
                                    },
                                    onUndo = {
                                        if (studioUndoStack.isNotEmpty()) {
                                            val prev = studioUndoStack.last()
                                            studioUndoStack = studioUndoStack.dropLast(1)
                                            studioAnnotations = prev
                                            if (studioSelectedId != null && prev.none { it.id == studioSelectedId }) {
                                                studioSelectedId = prev.lastOrNull()?.id
                                            }
                                        }
                                    },
                                    onRequestAddStamp = {
                                        savedSignatures = viewModel.listSavedSignatures()
                                        signatureSheetInitialTab = StampSheetTab.SIGNATURE
                                        showSignatureSheet = true
                                    },
                                    onRequestAddTextBox = {
                                        editingTextBoxTarget = null
                                        showTextBoxDialog = true
                                    },
                                    onRequestEditTextBox = { targetTb ->
                                        editingTextBoxTarget = targetTb
                                        showTextBoxDialog = true
                                    },
                                    onAddRedactBox = {
                                        val offsetStep = (studioAnnotations.size % 5) * 0.04f
                                        addAnnotationToStudio(
                                            currentPage,
                                            PageAnnotation.RedactBox(
                                                normCenterX = (0.48f + offsetStep).coerceIn(0.2f, 0.8f),
                                                normCenterY = (0.46f + offsetStep).coerceIn(0.2f, 0.8f),
                                                style = RedactStyle.MOSAIC_PIXELATE
                                            )
                                        )
                                    },
                                    onAddHighlightRect = {
                                        val offsetStep = (studioAnnotations.size % 5) * 0.04f
                                        addAnnotationToStudio(
                                            currentPage,
                                            PageAnnotation.HighlightRect(
                                                normCenterX = (0.50f + offsetStep).coerceIn(0.2f, 0.8f),
                                                normCenterY = (0.42f + offsetStep).coerceIn(0.2f, 0.8f)
                                            )
                                        )
                                    },
                                    onSave = {
                                        val toSave = studioAnnotations
                                        showAnnotationStudio = false
                                        viewModel.savePageAnnotations(currentPage, toSave)
                                    },
                                    onCancel = {
                                        showAnnotationStudio = false
                                    }
                                )
                            } else {
                                HorizontalPager(
                                    state = pagerState,
                                    key = { index -> pages.getOrNull(index)?.id ?: "empty_$index" },
                                    modifier = Modifier.fillMaxSize()
                                ) { pageIndex ->
                                    val page = pages.getOrNull(pageIndex) ?: return@HorizontalPager
                                    val isActivePage = pageIndex == safeCurrentIndex
                                    val pageParagraphs = if (isActivePage) currentPageParagraphEntities else emptyList()
                                    val displayImagePath = if (isActivePage &&
                                        holdingCompareOriginal &&
                                        page.originalImagePath.isNotBlank() &&
                                        File(page.originalImagePath).exists()
                                    ) {
                                        page.originalImagePath
                                    } else {
                                        page.imagePath
                                    }
                                    if (isActivePage && showAdjustmentsPanel &&
                                        adjustmentPreviewBitmap != null &&
                                        !adjustmentPreviewBitmap!!.isRecycled &&
                                        !holdingCompareOriginal
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                bitmap = adjustmentPreviewBitmap!!.asImageBitmap(),
                                                contentDescription = "Xem trước chỉnh sáng/nét trang ${pageIndex + 1}",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    } else {
                                        ZoomablePageImage(
                                            imagePath = displayImagePath,
                                            rotationDegrees = page.rotationDegrees,
                                            contentDescription = "Trang ${pageIndex + 1}",
                                            isCurrentPage = pageIndex == pagerState.currentPage,
                                            knownImageWidth = page.imageWidth,
                                            knownImageHeight = page.imageHeight,
                                            overlayEnabled = isActivePage && state.overlayEnabled && currentHasValidBbox && !holdingCompareOriginal,
                                            paragraphs = pageParagraphs,
                                            selectedParagraphId = if (isActivePage) highlightedParagraphId else null,
                                            highlightAsSpeaking = isReadAlongOverlay,
                                            onParagraphTap = { paragraph ->
                                                viewModel.handleOverlayParagraphTap(paragraph.id)
                                            }
                                        )
                                    }
                                }
                                if (holdingCompareOriginal) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiary,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(top = 12.dp)
                                    ) {
                                        Text(
                                            text = "Đang xem ảnh gốc (Trước khi làm nét)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (state.overlayEnabled && currentHasValidBbox && !isReadAlongOverlay && state.overlayParagraphId == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (englishStudyEnabled) {
                                        "Chạm vào khung chữ để dịch, copy & phân tích"
                                    } else {
                                        "Chạm vào khung chữ để xem, copy & dịch nhanh"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        if (isReadAlongOverlay) {
                            val activeReadAlongIdx = state.readAlongState.activeParagraphId?.let { id ->
                                state.currentPageParagraphs.indexOfFirst { it.paragraph.id == id }
                            } ?: -1
                            val activeReadAlongItem = state.currentPageParagraphs.getOrNull(activeReadAlongIdx)
                            ReadAlongCaptionBar(
                                paragraphs = state.currentPageParagraphs,
                                activeParagraph = activeReadAlongItem,
                                activeParagraphIndex = activeReadAlongIdx,
                                lastSentenceId = state.readAlongState.lastSentenceId,
                                ttsState = state.ttsState,
                                autoNext = state.readAlongState.autoNext,
                                showTranslation = state.readAlongState.showTranslation,
                                isTranslating = activeReadAlongItem != null &&
                                    state.learningState.translatingParagraphIds.contains(activeReadAlongItem.paragraph.id),
                                currentSpeed = state.settings.ttsSpeed,
                                onPrevious = viewModel::readAlongPreviousParagraph,
                                onTogglePlayStop = viewModel::toggleReadAlongPlayStop,
                                onNext = viewModel::readAlongNextParagraph,
                                onToggleAutoNext = viewModel::toggleReadAlongAutoNext,
                                onToggleTranslation = viewModel::toggleReadAlongTranslation,
                                onToggleSpeed = viewModel::toggleReadAlongSpeed,
                                onSelectRepeatCount = viewModel::setShadowingRepeat,
                                onSelectShadowingPause = viewModel::setShadowingPause,
                                onOpenDetails = viewModel::openDetailsForReadAlongParagraph,
                                onRequestTranslate = {
                                    activeReadAlongItem?.let { item ->
                                        viewModel.translateParagraph(
                                            paragraphId = item.paragraph.id,
                                            text = item.paragraph.text,
                                            forceRefresh = false,
                                            switchToBilingual = false
                                        )
                                    }
                                }
                            )
                        }

                        // Dải ảnh thu nhỏ để nhảy nhanh tới bất kỳ trang nào
                        if (pages.size > 1 && !showAnnotationStudio) {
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
                                                pendingPagerSync = true
                                                activePageIndex = index
                                            }
                                    ) {
                                        val thumbFile = File(page.imagePath)
                                        val thumbCacheKey = "${page.id}_r${page.rotationDegrees}_${thumbFile.lastModified()}"
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(thumbFile)
                                                .memoryCacheKey(thumbCacheKey)
                                                .diskCacheKey(thumbCacheKey)
                                                .size(120, 160)
                                                .build(),
                                            contentDescription = "Thu nhỏ trang ${index + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        val thumbQuality = ImageQualityResult.fromPersisted(
                                            page.qualityScore,
                                            page.qualityIssues
                                        )
                                        if (thumbQuality != null && thumbQuality.needsAttention) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = RoundedCornerShape(bottomEnd = 4.dp),
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.WarningAmber,
                                                    contentDescription = "Trang kém nét",
                                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier
                                                        .padding(2.dp)
                                                        .size(12.dp)
                                                )
                                            }
                                        }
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

                        // Thanh công cụ bộ lọc & thao tác trang (hoặc panel Chỉnh sáng/nét thủ công)
                        if (!isReadAlongOverlay && !showAnnotationStudio) currentPage?.let { page ->
                            val activeFilter = PageFilter.fromName(page.filterType)
                            if (showAdjustmentsPanel) {
                                PageImageAdjustmentsPanel(
                                    adjustments = pendingAdjustments,
                                    isBlackAndWhiteMode = activeFilter == PageFilter.BW_DOCUMENT,
                                    isBusy = state.busyMessage != null || state.ocrProgress != null,
                                    canApplyNeutralReset = page.adjustmentsJson.isNotBlank(),
                                    onAdjustmentsChange = { pendingAdjustments = it },
                                    onReset = { pendingAdjustments = ImageAdjustments() },
                                    onApply = {
                                        val toApply = pendingAdjustments
                                        showAdjustmentsPanel = false
                                        viewModel.applyManualAdjustments(page, toApply)
                                    },
                                    onDismiss = {
                                        showAdjustmentsPanel = false
                                    }
                                )
                            } else {
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 3.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 6.dp)
                                    ) {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            itemsIndexed(PageFilter.entries) { _, filter ->
                                                FilterChip(
                                                    selected = activeFilter == filter,
                                                    onClick = {
                                                        if (page.filterType != filter.name) {
                                                            if (page.isLegacyBakedStampOnly()) {
                                                                pendingStampedAction =
                                                                    PendingStampedOverwriteAction.ApplyFilter(page, filter)
                                                            } else {
                                                                viewModel.applyFilter(page, filter)
                                                            }
                                                        }
                                                    },
                                                    label = { Text(filter.shortLabel) }
                                                )
                                            }
                                        }
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                        )
                                        val pageAnnotationCount = remember(page.annotationsJson) {
                                            PageAnnotationsCodec.decodeAnnotations(page.annotationsJson).size
                                        }
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        if (page.hasAnyAnnotationsOrBakedStamp()) {
                                                            pendingStampedAction =
                                                                PendingStampedOverwriteAction.Crop(page)
                                                        } else {
                                                            cropTargetPage = page
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Crop,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Cắt góc", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = { showAdjustmentsPanel = true },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Tune,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Chỉnh sáng/nét", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        if (page.isLegacyBakedStampOnly()) {
                                                            pendingStampedAction =
                                                                PendingStampedOverwriteAction.Rotate(page, clockwise = true)
                                                        } else {
                                                            viewModel.rotatePage(page, clockwise = true)
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Xoay", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        val legacyCount = pages.count { it.isLegacyBakedStampOnly() }
                                                        if (legacyCount > 0) {
                                                            pendingStampedAction =
                                                                PendingStampedOverwriteAction.ApplyFilterAll(
                                                                    filter = activeFilter,
                                                                    stampedCount = legacyCount
                                                                )
                                                        } else {
                                                            viewModel.applyFilterToAll(activeFilter)
                                                        }
                                                    },
                                                    enabled = pages.size > 1,
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.AutoFixHigh,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Áp hết", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = { openAnnotationStudioFor(page) },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Draw,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    val label = if (pageAnnotationCount > 0) {
                                                        "Chú thích ($pageAnnotationCount)"
                                                    } else {
                                                        "Ký/Chú thích"
                                                    }
                                                    Text(label, maxLines = 1)
                                                }
                                            }
                                            if ((page.hasAnyAnnotationsOrBakedStamp() || page.adjustmentsJson.isNotBlank()) &&
                                                page.originalImagePath.isNotBlank() &&
                                                page.originalImagePath != page.imagePath
                                            ) {
                                                item {
                                                    TextButton(
                                                        onClick = { viewModel.restoreOriginalPage(page) },
                                                        contentPadding = PaddingValues(horizontal = 6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Restore,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("Bỏ dấu", maxLines = 1)
                                                    }
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = { startRetakePage(page) },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CameraAlt,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Thay trang", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = { showInsertSheet = true },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.PostAdd,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Chèn", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        if (pages.size <= 1) {
                                                            viewModel.notifyMessage(
                                                                "Tài liệu cần ít nhất 2 trang để sắp xếp thứ tự."
                                                            )
                                                        } else {
                                                            showReorderSheet = true
                                                        }
                                                    },
                                                    enabled = pages.size > 1,
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.SwapVert,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Sắp xếp", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        if (page.hasAnyAnnotationsOrBakedStamp()) {
                                                            pendingStampedAction =
                                                                PendingStampedOverwriteAction.BookSplit(page)
                                                        } else {
                                                            bookSplitTargetPage = page
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.AutoStories,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Tách sách", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = { showSplitDialog = true },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CallSplit,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Tách PDF", maxLines = 1)
                                                }
                                            }
                                            item {
                                                TextButton(
                                                    onClick = {
                                                        if (pages.size <= 1) {
                                                            viewModel.notifyMessage(
                                                                "Không thể xóa trang cuối cùng. Hãy chọn \"Xóa tài liệu\" ở menu góc trên."
                                                            )
                                                        } else {
                                                            pageToDelete = page
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DeleteOutline,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Xóa", color = MaterialTheme.colorScheme.error, maxLines = 1)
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
        }
    }

    // BottomSheet khi chạm vào 1 khổ văn trong Chế độ Tương tác (Overlay)
    val overlayTargetPair = state.overlayParagraphId?.let { targetId ->
        val idx = state.currentPageParagraphs.indexOfFirst { it.paragraph.id == targetId }
        if (idx >= 0) idx to state.currentPageParagraphs[idx] else null
    }
    overlayTargetPair?.let { (idx, target) ->
        ParagraphOverlaySheet(
            paragraphIndex = idx,
            item = target,
            isTranslating = state.learningState.translatingParagraphIds.contains(target.paragraph.id),
            ttsState = state.ttsState,
            englishStudyAddonEnabled = state.settings.englishStudyAddonEnabled,
            onDismiss = { viewModel.dismissOverlaySheet() },
            onTranslateParagraph = { forceRefresh ->
                viewModel.translateParagraph(
                    paragraphId = target.paragraph.id,
                    text = target.paragraph.text,
                    forceRefresh = forceRefresh
                )
            },
            onToggleSpeakParagraph = { viewModel.toggleSpeakParagraph(target) },
            onSpeakSentence = { sentence ->
                viewModel.speakSentence(sentence, target.paragraph.id, slow = false)
            },
            onStopTts = { viewModel.stopTts() },
            onCopyText = { label, text, msg ->
                copyPlainText(context, label, text)
                viewModel.notifyMessage(msg)
            },
            onOpenSentenceAnalysis = { sentence, autoExplain ->
                viewModel.openSentenceFromOverlay(sentence, target, autoExplain)
            }
        )
    }

    // SentenceActionSheet dùng chung cho cả tab Reader và chế độ Overlay
    state.learningState.sentenceSheet?.let { activeSheet ->
        SentenceActionSheet(
            sheetState = activeSheet,
            ttsState = state.ttsState,
            savedWordsLower = state.learningState.savedWordsLower,
            hasGeminiApiKey = state.settings.hasAnyTextAiProvider,
            englishStudyAddonEnabled = state.settings.englishStudyAddonEnabled,
            onDismiss = { viewModel.dismissSentenceSheet() },
            onCopyOriginal = { text ->
                copyPlainText(context, "Câu tiếng Anh", text)
                viewModel.notifyMessage("Đã copy câu tiếng Anh")
            },
            onCopyTranslation = { vi ->
                copyPlainText(context, "Bản dịch tiếng Việt", vi)
                viewModel.notifyMessage("Đã copy bản dịch tiếng Việt")
            },
            onCopyBilingual = { en, vi ->
                copyPlainText(context, "Song ngữ Anh - Việt", "$en\n$vi")
                viewModel.notifyMessage("Đã copy song ngữ Anh – Việt")
            },
            onRetryTranslate = { viewModel.translateSelectedSentence(forceRefresh = true) },
            onExplainSentence = { viewModel.explainSelectedSentence(forceRefresh = false) },
            onWordClick = { word -> viewModel.lookupWordInSelectedSentence(word) },
            onClearWordLookup = { viewModel.clearWordLookup() },
            onSpeakSentence = { slow ->
                viewModel.speakSentence(activeSheet.sentence, activeSheet.paragraphId, slow)
            },
            onSpeakWord = { word -> viewModel.speakWord(word) },
            onStopTts = { viewModel.stopTts() },
            onSelectAccent = { accent -> viewModel.setTtsAccent(accent) },
            onSelectRepeatCount = viewModel::setShadowingRepeat,
            onSelectShadowingPause = viewModel::setShadowingPause,
            onSaveVocab = { word, meaning, ipa, contextSentence ->
                viewModel.saveVocabWord(word, meaning, ipa, contextSentence)
            },
            onSaveAllVocab = { suggestions, contextSentence ->
                viewModel.saveAllSuggestedVocab(suggestions, contextSentence)
            },
            onPreviousSentence = { viewModel.navigateSentenceSheet(-1) },
            onNextSentence = { viewModel.navigateSentenceSheet(1) }
        )
    }

    if (showQualityWarningSheet && flaggedQualityPages.isNotEmpty()) {
        QualityWarningSheet(
            flaggedPages = flaggedQualityPages,
            onRetakePage = { target ->
                showQualityWarningSheet = false
                activePageIndex = target.pageIndex.coerceIn(0, pages.lastIndex)
                pendingPagerSync = true
                startRetakePage(target)
            },
            onAutoSharpenPage = { target ->
                viewModel.applyFilter(target, PageFilter.SHARP_TEXT, reanalyzeQuality = true)
            },
            onAutoSharpenAll = {
                showQualityWarningSheet = false
                dismissedQualityWarning = true
                viewModel.autoSharpenPages(flaggedQualityPages)
            },
            onKeepAsIs = {
                showQualityWarningSheet = false
                dismissedQualityWarning = true
            }
        )
    }

    if (showReorderSheet && pages.size > 1) {
        ReorderPagesSheet(
            pages = pages,
            documentTitle = state.document?.title ?: "Tài liệu",
            onConfirm = { orderedIds ->
                showReorderSheet = false
                viewModel.reorderPages(orderedIds)
            },
            onBatchRotatePages = { selectedIds ->
                showReorderSheet = false
                viewModel.rotateSelectedPages(selectedIds)
            },
            onBatchSplitPages = { indices, newTitle, removeFromSource ->
                showReorderSheet = false
                viewModel.splitDocument(indices, newTitle, removeFromSource)
            },
            onBatchDeletePages = { selectedIds ->
                showReorderSheet = false
                viewModel.deleteSelectedPages(selectedIds)
            },
            onDismiss = { showReorderSheet = false }
        )
    }

    state.extractedTableSheet?.let { sheet ->
        AiTablePreviewSheet(
            table = sheet.table,
            providerLabel = sheet.providerLabel,
            pageNumber = sheet.pageNumber,
            onExportAndShareCsv = { table ->
                viewModel.exportAndShareTableCsv(table)
            },
            onCopyTsv = { table ->
                copyPlainText(context, "Bảng trích xuất AI", AiTableExtractor.buildTsvContent(table))
                viewModel.notifyMessage("Đã copy dữ liệu bảng (có thể dán thẳng vào Excel / Google Sheets)")
            },
            onDismiss = { viewModel.dismissExtractedTableSheet() }
        )
    }

    state.extractedCardSheet?.let { sheet ->
        AiBusinessCardSheet(
            initialCard = sheet.card,
            providerLabel = sheet.providerLabel,
            onSaveToContacts = { editedCard ->
                val intent = BusinessCardVcardBuilder.buildInsertContactIntent(editedCard)
                runCatching {
                    context.startActivity(intent)
                    viewModel.dismissExtractedCardSheet()
                }.onFailure {
                    viewModel.notifyMessage("Thiết bị không có ứng dụng Danh bạ mặc định. Hãy dùng nút Chia sẻ .vcf!")
                }
            },
            onShareVcard = { editedCard ->
                viewModel.shareBusinessCardVcf(editedCard)
            },
            onDismiss = { viewModel.dismissExtractedCardSheet() }
        )
    }

    if (showSplitDialog && state.document != null && pages.isNotEmpty()) {
        SplitDocumentDialog(
            sourceTitle = state.document!!.title,
            pages = pages,
            currentPageIndex = safeCurrentIndex,
            onConfirm = { indices, newTitle, removeFromSource ->
                showSplitDialog = false
                viewModel.splitDocument(indices, newTitle, removeFromSource)
            },
            onDismiss = { showSplitDialog = false }
        )
    }

    if (showInsertSheet && pages.isNotEmpty()) {
        InsertPagesSheet(
            currentPageIndex = safeCurrentIndex,
            totalPages = pages.size,
            onSelectSource = { insertIdx, source, cropAfterInsert ->
                showInsertSheet = false
                when (source) {
                    InsertPageSource.GALLERY_IMAGES -> {
                        viewModel.pendingInsertIndex = insertIdx
                        viewModel.pendingCropAfterInsert = cropAfterInsert
                        insertGalleryImagesLauncher.launch(arrayOf("image/*"))
                    }
                    InsertPageSource.CAMERA_SCAN -> {
                        startScanForInsertOrAppend(insertIdx)
                    }
                    InsertPageSource.OTHER_PDF -> {
                        viewModel.pendingInsertIndex = insertIdx
                        insertOtherPdfLauncher.launch(arrayOf("application/pdf"))
                    }
                }
            },
            onDismiss = { showInsertSheet = false }
        )
    }

    cropTargetPage?.let { target ->
        val srcFile = File(target.originalImagePath.ifEmpty { target.imagePath })
        if (srcFile.exists() && srcFile.length() > 0L) {
            val queueTotal = pendingCropQueueIds.size
            PerspectiveCropDialog(
                sourceFile = srcFile,
                title = "Cắt 4 góc • Trang ${target.pageIndex + 1}",
                subtitle = if (queueTotal > 1) {
                    "Ảnh vừa chèn (còn $queueTotal trang cần căn góc)"
                } else {
                    "Kéo 4 góc hoặc cạnh • Giữ góc để phóng đại kính lúp 2.5×"
                },
                autoDetectOnOpen = true,
                onConfirm = { quad, rotTurns ->
                    cropTargetPage = null
                    if (pendingCropQueueIds.firstOrNull() == target.id) {
                        pendingCropQueueIds = pendingCropQueueIds.drop(1)
                    }
                    viewModel.cropPagePerspective(
                        page = target,
                        quad = quad,
                        rotationQuarterTurns = rotTurns
                    )
                },
                onDismiss = {
                    cropTargetPage = null
                    pendingCropQueueIds = emptyList()
                }
            )
        } else {
            cropTargetPage = null
        }
    }

    bookSplitTargetPage?.let { target ->
        val previewFile = File(target.imagePath.ifEmpty { target.originalImagePath })
        if (previewFile.exists() && previewFile.length() > 0L) {
            BookSplitDialog(
                previewImageFile = previewFile,
                spreadCount = 1,
                onConfirm = { options ->
                    bookSplitTargetPage = null
                    viewModel.splitPageIntoTwo(page = target, options = options)
                },
                onDismiss = { bookSplitTargetPage = null }
            )
        } else {
            bookSplitTargetPage = null
        }
    }

    if (showTextBoxDialog && currentPage != null) {
        TextBoxAnnotationDialog(
            initial = editingTextBoxTarget,
            onConfirm = { text, colorArgb, align, bold ->
                val targetEdit = editingTextBoxTarget
                showTextBoxDialog = false
                editingTextBoxTarget = null
                if (targetEdit != null) {
                    studioUndoStack = (studioUndoStack + listOf(studioAnnotations)).takeLast(30)
                    studioAnnotations = studioAnnotations.map {
                        if (it.id == targetEdit.id && it is PageAnnotation.TextBox) {
                            it.copy(text = text, colorArgb = colorArgb, alignment = align, bold = bold)
                        } else {
                            it
                        }
                    }
                    studioSelectedId = targetEdit.id
                } else {
                    val step = (studioAnnotations.size % 5) * 0.04f
                    addAnnotationToStudio(
                        currentPage,
                        PageAnnotation.TextBox(
                            text = text,
                            normCenterX = (0.48f + step).coerceIn(0.2f, 0.8f),
                            normCenterY = (0.48f + step).coerceIn(0.2f, 0.8f),
                            colorArgb = colorArgb,
                            alignment = align,
                            bold = bold
                        )
                    )
                }
            },
            onDismiss = {
                showTextBoxDialog = false
                editingTextBoxTarget = null
            }
        )
    }

    if (showSignatureSheet && currentPage != null) {
        SignatureStampSheet(
            savedSignatures = savedSignatures,
            initialTab = signatureSheetInitialTab,
            onCapturePaperSignatureCamera = {
                startCapturePaperSignatureCamera()
            },
            onPickPaperSignatureGallery = {
                paperSignatureGalleryLauncher.launch(arrayOf("image/*"))
            },
            extractedPaperSignaturePng = extractedPaperSigPng,
            isExtractingPaperSignature = isExtractingPaperSig,
            paperSignatureError = paperSigError,
            onClearExtractedPaperSignature = {
                extractedPaperSigPng = null
                paperSigError = null
            },
            onSaveNewSignature = { pngBytes ->
                showSignatureSheet = false
                extractedPaperSigPng = null
                paperSigError = null
                scope.launch {
                    viewModel.saveSignaturePng(pngBytes)
                        .onSuccess { savedFile ->
                            savedSignatures = viewModel.listSavedSignatures()
                            val size = withContext(Dispatchers.IO) {
                                runCatching { ImageFilterProcessor.readImageSize(savedFile) }.getOrNull()
                            }
                            val aspect = if (size != null && size.width > 0 && size.height > 0) {
                                size.width.toFloat() / size.height.toFloat()
                            } else {
                                2.4f
                            }
                            val step = (studioAnnotations.size % 4) * 0.04f
                            addAnnotationToStudio(
                                currentPage,
                                PageAnnotation.ImageStamp(
                                    imagePath = savedFile.absolutePath,
                                    normCenterX = (0.70f - step).coerceIn(0.2f, 0.85f),
                                    normCenterY = (0.78f - step).coerceIn(0.2f, 0.88f),
                                    normWidth = 0.30f,
                                    aspectRatio = aspect
                                )
                            )
                        }
                        .onFailure { err ->
                            viewModel.notifyMessage(err.message ?: "Không thể lưu chữ ký.")
                        }
                }
            },
            onSelectSignatureFile = { file ->
                showSignatureSheet = false
                scope.launch {
                    val size = withContext(Dispatchers.IO) {
                        runCatching { ImageFilterProcessor.readImageSize(file) }.getOrNull()
                    }
                    val aspect = if (size != null && size.width > 0 && size.height > 0) {
                        size.width.toFloat() / size.height.toFloat()
                    } else {
                        2.4f
                    }
                    val step = (studioAnnotations.size % 4) * 0.04f
                    addAnnotationToStudio(
                        currentPage,
                        PageAnnotation.ImageStamp(
                            imagePath = file.absolutePath,
                            normCenterX = (0.70f - step).coerceIn(0.2f, 0.85f),
                            normCenterY = (0.78f - step).coerceIn(0.2f, 0.88f),
                            normWidth = 0.30f,
                            aspectRatio = aspect
                        )
                    )
                }
            },
            onDeleteSignatureFile = { file ->
                if (viewModel.deleteSignatureFile(file)) {
                    savedSignatures = viewModel.listSavedSignatures()
                }
            },
            onCreateDateStamp = { pngBytes ->
                showSignatureSheet = false
                scope.launch {
                    viewModel.writeTempDateStampPng(pngBytes)
                        .onSuccess { tempFile ->
                            val size = withContext(Dispatchers.IO) {
                                runCatching { ImageFilterProcessor.readImageSize(tempFile) }.getOrNull()
                            }
                            val aspect = if (size != null && size.width > 0 && size.height > 0) {
                                size.width.toFloat() / size.height.toFloat()
                            } else {
                                2.4f
                            }
                            val step = (studioAnnotations.size % 4) * 0.04f
                            addAnnotationToStudio(
                                currentPage,
                                PageAnnotation.ImageStamp(
                                    imagePath = tempFile.absolutePath,
                                    normCenterX = (0.68f - step).coerceIn(0.2f, 0.85f),
                                    normCenterY = (0.76f - step).coerceIn(0.2f, 0.88f),
                                    normWidth = 0.28f,
                                    aspectRatio = aspect
                                )
                            )
                        }
                        .onFailure { err ->
                            viewModel.notifyMessage(err.message ?: "Không thể tạo con dấu ngày.")
                        }
                }
            },
            onDismiss = {
                showSignatureSheet = false
                extractedPaperSigPng = null
                paperSigError = null
            }
        )
    }

    if (showExportSheet && state.document != null) {
        val hasAnyOcr = state.pages.any { it.ocrStatus == OcrStatus.DONE } ||
            state.currentPageParagraphs.isNotEmpty()
        ExportDocumentSheet(
            documentTitle = state.document!!.title,
            hasAnyOcr = hasAnyOcr,
            pageCount = pages.size,
            currentPageNumber = safeCurrentIndex + 1,
            englishStudyAddonEnabled = state.settings.englishStudyAddonEnabled,
            defaultQualityPreset = state.settings.pdfQualityPreset,
            safDefaultFolderLabel = state.settings.safDefaultFolderLabel,
            hasSafDefaultFolder = state.settings.safDefaultTreeUri.isNotBlank(),
            cloudAccounts = state.settings.cloudAccounts,
            hasBuildConfigCloudClientId = hasBuildConfigCloudClientId,
            isCloudLoginBusy = isCloudLoginBusy,
            onStartCloudOAuth = onStartCloudOAuth,
            onSaveWebDavAccount = onSaveWebDavAccount,
            onSelectFormat = { format ->
                showExportSheet = false
                viewModel.exportDocument(format, state.settings.pdfQualityPreset)
            },
            onSelectFormatWithPreset = { format, preset ->
                showExportSheet = false
                viewModel.exportDocument(format, preset)
            },
            onSelectFormatWithOptions = { format, preset, options ->
                showExportSheet = false
                viewModel.exportDocument(format, preset, options)
            },
            onSaveToSafDefault = { preset, options ->
                showExportSheet = false
                viewModel.saveDocumentToDefaultSaf(preset, options)
            },
            onSaveViaSafPicker = { preset, options ->
                showExportSheet = false
                viewModel.prepareSafPickerExport(preset, options)
            },
            onUploadToCloud = { provider, preset, options ->
                showExportSheet = false
                viewModel.uploadDocumentToCloud(provider, preset, options)
            },
            onSaveCurrentPageToGallery = currentPage?.let { target ->
                {
                    showExportSheet = false
                    viewModel.savePageToGallery(target)
                }
            },
            onSaveAllPagesToGallery = {
                showExportSheet = false
                viewModel.saveAllPagesToGallery()
            },
            onShareLongImage = { preset ->
                showExportSheet = false
                viewModel.exportLongImage(qualityPreset = preset, saveToGallery = false)
            },
            onSaveLongImageToGallery = { preset ->
                showExportSheet = false
                viewModel.exportLongImage(qualityPreset = preset, saveToGallery = true)
            },
            onDismiss = { showExportSheet = false }
        )
    }

    pendingStampedAction?.let { action ->
        val (dialogTitle, dialogMessage) = when (action) {
            is PendingStampedOverwriteAction.ApplyFilter -> {
                "Trang đã có chữ ký / con dấu" to
                    "Đổi bộ lọc sang \"${action.filter.shortLabel}\" sẽ vẽ lại trang ${action.page.pageIndex + 1} từ ảnh gốc và làm mất chữ ký / con dấu hiện tại. Bạn có chắc muốn tiếp tục?"
            }
            is PendingStampedOverwriteAction.ApplyFilterAll -> {
                "Cảnh báo mất chữ ký / con dấu" to
                    "Có ${action.stampedCount} trang đã đóng dấu hoặc ký tên. Áp dụng bộ lọc \"${action.filter.shortLabel}\" cho tất cả sẽ làm mất chữ ký / con dấu trên các trang đó. Bạn có chắc muốn tiếp tục?"
            }
            is PendingStampedOverwriteAction.Rotate -> {
                "Trang đã có chữ ký / con dấu" to
                    "Xoay trang ${action.page.pageIndex + 1} sẽ vẽ lại từ ảnh gốc và làm mất chữ ký / con dấu hiện tại. Bạn có chắc muốn tiếp tục?"
            }
            is PendingStampedOverwriteAction.Crop -> {
                "Trang đã có chữ ký / con dấu" to
                    "Cắt 4 góc trang ${action.page.pageIndex + 1} sẽ nắn lại từ ảnh gốc và làm mất chữ ký / con dấu hiện tại. Bạn có chắc muốn tiếp tục?"
            }
            is PendingStampedOverwriteAction.BookSplit -> {
                "Trang đã có chữ ký / con dấu" to
                    "Tách đôi trang ${action.page.pageIndex + 1} sẽ tách từ ảnh gốc thành 2 trang đơn và làm mất chữ ký / con dấu hiện tại. Bạn có chắc muốn tiếp tục?"
            }
        }
        AlertDialog(
            onDismissRequest = { pendingStampedAction = null },
            title = { Text(dialogTitle) },
            text = { Text(dialogMessage) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val confirmed = action
                        pendingStampedAction = null
                        when (confirmed) {
                            is PendingStampedOverwriteAction.ApplyFilter ->
                                viewModel.applyFilter(confirmed.page, confirmed.filter)
                            is PendingStampedOverwriteAction.ApplyFilterAll ->
                                viewModel.applyFilterToAll(confirmed.filter)
                            is PendingStampedOverwriteAction.Rotate ->
                                viewModel.rotatePage(confirmed.page, confirmed.clockwise)
                            is PendingStampedOverwriteAction.Crop ->
                                cropTargetPage = confirmed.page
                            is PendingStampedOverwriteAction.BookSplit ->
                                bookSplitTargetPage = confirmed.page
                        }
                    }
                ) {
                    Text("Tiếp tục", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingStampedAction = null }) {
                    Text("Hủy")
                }
            }
        )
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
            title = "Chuyển vào Thùng rác?",
            message = "Tài liệu \"${state.document!!.title}\" sẽ được chuyển vào Thùng rác (có thể khôi phục trong 30 ngày).",
            confirmLabel = "Chuyển vào Thùng rác",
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

    state.ttsErrorDialogMessage?.let { message ->
        TtsFixDialog(
            ttsState = state.ttsState,
            message = message,
            onSelectEngine = { pkg -> viewModel.selectTtsEngineFromDialog(pkg) },
            onDismiss = { viewModel.dismissTtsErrorDialog() },
            onNotify = { viewModel.notifyMessage(it) }
        )
    }
}

@Composable
private fun ZoomablePageImage(
    imagePath: String,
    rotationDegrees: Int = 0,
    contentDescription: String,
    isCurrentPage: Boolean,
    knownImageWidth: Int,
    knownImageHeight: Int,
    overlayEnabled: Boolean,
    paragraphs: List<ParagraphEntity>,
    selectedParagraphId: String?,
    highlightAsSpeaking: Boolean = false,
    onParagraphTap: (ParagraphEntity) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val paddingDp = 8.dp
    val paddingPx = with(density) { paddingDp.toPx() }
    val hitSlopPx = with(density) { 6.dp.toPx() }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var loadedImageWidth by remember(imagePath) { mutableFloatStateOf(knownImageWidth.toFloat()) }
    var loadedImageHeight by remember(imagePath) { mutableFloatStateOf(knownImageHeight.toFloat()) }

    val latestOverlayEnabled by rememberUpdatedState(overlayEnabled)
    val latestParagraphs by rememberUpdatedState(paragraphs)
    val latestImgW by rememberUpdatedState(loadedImageWidth)
    val latestImgH by rememberUpdatedState(loadedImageHeight)
    val latestOnParagraphTap by rememberUpdatedState(onParagraphTap)

    val overlayFillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val overlayBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    val overlayTranslatedFill = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
    val overlayTranslatedBorder = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f)
    val overlaySelectedFill = if (highlightAsSpeaking) {
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.34f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
    }
    val overlaySelectedBorder = if (highlightAsSpeaking) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.primary
    }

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
                    },
                    onTap = { tapOffset ->
                        if (!latestOverlayEnabled || containerSize.width <= 0 || containerSize.height <= 0) {
                            return@detectTapGestures
                        }
                        val hit = OverlayCoordinateCalculator.hitTestParagraph(
                            screenX = tapOffset.x,
                            screenY = tapOffset.y,
                            containerWidth = containerSize.width.toFloat(),
                            containerHeight = containerSize.height.toFloat(),
                            imageWidth = latestImgW,
                            imageHeight = latestImgH,
                            paragraphs = latestParagraphs,
                            transform = ZoomTransform(
                                scale = scale,
                                offsetX = offset.x,
                                offsetY = offset.y
                            ),
                            paddingPx = paddingPx,
                            hitSlopPx = hitSlopPx
                        )
                        if (hit != null) {
                            latestOnParagraphTap(hit.paragraph)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var totalDrag = 0f
                    var isGestureTransforming = false
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.size
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        totalDrag += panChange.getDistance()

                        if (pointerCount >= 2 || (scale > 1.01f && (totalDrag > touchSlop || abs(zoomChange - 1f) > 0.01f))) {
                            isGestureTransforming = true
                        }
                        if (isGestureTransforming && (pointerCount >= 2 || scale > 1.01f)) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            val (clampedX, clampedY) = OverlayCoordinateCalculator.clampOffset(
                                offsetX = offset.x + panChange.x,
                                offsetY = offset.y + panChange.y,
                                containerWidth = containerSize.width.toFloat(),
                                containerHeight = containerSize.height.toFloat(),
                                scale = newScale
                            )
                            scale = newScale
                            offset = Offset(clampedX, clampedY)
                            // Chỉ consume khi thực sự pinch 2 ngón hoặc kéo vượt touchSlop để tap/double-tap vẫn đi tới detectTapGestures.
                            event.changes.forEach { change -> change.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingDp)
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        ) {
            val imageFile = remember(imagePath) { File(imagePath) }
            val imageCacheKey = "${imagePath}_r${rotationDegrees}_${imageFile.lastModified()}"
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(imageFile)
                    .memoryCacheKey(imageCacheKey)
                    .diskCacheKey(imageCacheKey)
                    .crossfade(true)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                onSuccess = { success ->
                    val intrinsic = success.painter.intrinsicSize
                    if (intrinsic.width > 0f && intrinsic.height > 0f &&
                        intrinsic.width.isFinite() && intrinsic.height.isFinite()
                    ) {
                        loadedImageWidth = intrinsic.width
                        loadedImageHeight = intrinsic.height
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (overlayEnabled && paragraphs.isNotEmpty()) {
                val cornerRadiusPx = with(density) { 4.dp.toPx() }
                val strokeNormalPx = with(density) { 1.25.dp.toPx() }
                val strokeSelectedPx = with(density) { 2.25.dp.toPx() }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val regions = OverlayCoordinateCalculator.computeRegions(
                        containerWidth = size.width,
                        containerHeight = size.height,
                        imageWidth = loadedImageWidth,
                        imageHeight = loadedImageHeight,
                        paragraphs = paragraphs,
                        paddingPx = 0f
                    )
                    val radius = CornerRadius(cornerRadiusPx / scale.coerceAtLeast(1f))
                    regions.forEach { region ->
                        val isSelected = region.paragraph.id == selectedParagraphId
                        val fill = when {
                            isSelected -> overlaySelectedFill
                            region.hasTranslation -> overlayTranslatedFill
                            else -> overlayFillColor
                        }
                        val border = when {
                            isSelected -> overlaySelectedBorder
                            region.hasTranslation -> overlayTranslatedBorder
                            else -> overlayBorderColor
                        }
                        val strokeWidth = (if (isSelected) strokeSelectedPx else strokeNormalPx) /
                            scale.coerceAtLeast(1f)
                        val topLeft = Offset(region.rect.left, region.rect.top)
                        val boxSize = Size(region.rect.width, region.rect.height)
                        drawRoundRect(
                            color = fill,
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = radius
                        )
                        drawRoundRect(
                            color = border,
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = radius,
                            style = Stroke(width = strokeWidth)
                        )
                    }
                }
            }
        }
    }
}

private fun copyPlainText(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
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
