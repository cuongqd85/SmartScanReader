package com.smartscan.reader.ui.library

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.domain.scanner.DocumentScannerHelper
import com.smartscan.reader.domain.scanner.IdCardComposeOptions
import com.smartscan.reader.domain.scanner.IdCardLayoutCalculator
import com.smartscan.reader.domain.scanner.IdCardLayoutStyle
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PerspectiveCropEngine
import com.smartscan.reader.ui.viewer.PerspectiveCropDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private enum class IdCardSide(val label: String) {
    FRONT("Mặt trước"),
    BACK("Mặt sau")
}

/**
 * Hộp thoại Quét & Ghép CCCD / Giấy tờ 2 mặt chuẩn CR-80 (`85.6 × 53.98 mm`) lên 1 trang A4 dọc:
 * - Quét bằng ML Kit single-page hoặc chọn từ Thư viện + cắt 4 góc phối cảnh cho từng mặt.
 * - Đổi vị trí Trên/Dưới, chọn khung A4 CR-80, bộ lọc (`ORIGINAL` / `SHARP_TEXT` / `MAGIC_COLOR`),
 *   và bật ngay Watermark bảo mật chéo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IdCardScanDialog(
    scannerHelper: DocumentScannerHelper,
    onConfirmCompose: (
        title: String,
        frontFile: File,
        backFile: File,
        options: IdCardComposeOptions,
        draftDir: File
    ) -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val draftDir = remember {
        File(context.cacheDir, "id_card_drafts/${UUID.randomUUID().toString().take(8)}")
            .apply { mkdirs() }
    }
    val defaultTitle = remember {
        val stamp = SimpleDateFormat("yyMMdd", Locale.ROOT).format(Date())
        "${stamp}_CCCD_2_mat"
    }

    var titleDraft by remember { mutableStateOf(defaultTitle) }
    var frontFile by remember { mutableStateOf<File?>(null) }
    var backFile by remember { mutableStateOf<File?>(null) }
    var frontRevision by remember { mutableIntStateOf(0) }
    var backRevision by remember { mutableIntStateOf(0) }
    var swapSides by remember { mutableStateOf(false) }
    var layoutStyle by remember { mutableStateOf(IdCardLayoutStyle.A4_VERTICAL_CR80_ACTUAL) }
    var selectedFilter by remember { mutableStateOf(PageFilter.SHARP_TEXT) }
    var watermarkEnabled by remember { mutableStateOf(false) }
    var watermarkText by remember {
        mutableStateOf(PdfExportOptions.appendTodayDate(IdCardComposeOptions.DEFAULT_ID_WATERMARK))
    }

    var pendingCaptureSide by remember { mutableStateOf<IdCardSide?>(null) }
    var cropTargetSide by remember { mutableStateOf<IdCardSide?>(null) }
    var isProcessingCard by remember { mutableStateOf(false) }

    val dismissCleanly: () -> Unit = {
        scope.launch(Dispatchers.IO) { runCatching { draftDir.deleteRecursively() } }
        onDismiss()
    }

    val saveUriToSide: (IdCardSide, android.net.Uri, Boolean) -> Unit = { side, uri, openCropAfter ->
        scope.launch {
            isProcessingCard = true
            val target = File(draftDir, "${side.name.lowercase()}_${System.currentTimeMillis()}.jpg")
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { out ->
                            input.copyTo(out)
                            out.flush()
                        }
                    } ?: error("Không thể đọc ảnh đã chọn.")
                    check(target.exists() && target.length() > 0L) { "Tệp ảnh rỗng." }
                    target
                }
            }
            isProcessingCard = false
            copied.onSuccess { file ->
                if (side == IdCardSide.FRONT) {
                    frontFile?.takeIf { it.absolutePath != file.absolutePath }?.delete()
                    frontFile = file
                    frontRevision++
                } else {
                    backFile?.takeIf { it.absolutePath != file.absolutePath }?.delete()
                    backFile = file
                    backRevision++
                }
                if (openCropAfter) {
                    cropTargetSide = side
                }
            }.onFailure { err ->
                target.delete()
                onNotify(err.message ?: "Không thể tải ảnh ${side.label}.")
            }
        }
    }

    val singlePageScanLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val side = pendingCaptureSide
        pendingCaptureSide = null
        if (result.resultCode == Activity.RESULT_OK && side != null) {
            val scanData = scannerHelper.parseScanResult(result.data)
            val uri = scanData?.pageUris?.firstOrNull()
            if (uri != null) {
                saveUriToSide(side, uri, false)
            } else {
                onNotify("Không nhận được ảnh từ máy quét.")
            }
        }
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val side = pendingCaptureSide
        pendingCaptureSide = null
        if (uri != null && side != null) {
            // Ảnh lấy từ Thư viện thường chưa cắt viền -> mở ngay trình cắt 4 góc tiện lợi.
            saveUriToSide(side, uri, true)
        }
    }

    val startScanSide: (IdCardSide) -> Unit = { side ->
        val activity = context.findHostActivity()
        if (activity == null) {
            onNotify("Không thể mở máy quét ở trạng thái hiện tại.")
        } else {
            pendingCaptureSide = side
            scope.launch {
                scannerHelper.getStartSinglePageScanIntentSender(activity)
                    .onSuccess { sender ->
                        singlePageScanLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .onFailure { err ->
                        pendingCaptureSide = null
                        onNotify("Không mở được ML Kit Scanner: ${err.message ?: "Kiểm tra Google Play Services"}")
                    }
            }
        }
    }

    val startGallerySide: (IdCardSide) -> Unit = { side ->
        pendingCaptureSide = side
        galleryPickerLauncher.launch(arrayOf("image/*"))
    }

    val topSide = if (swapSides) IdCardSide.BACK else IdCardSide.FRONT
    val bottomSide = if (swapSides) IdCardSide.FRONT else IdCardSide.BACK

    Dialog(
        onDismissRequest = dismissCleanly,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = dismissCleanly) {
                        Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Badge,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Quét & Ghép CCCD / Thẻ 2 mặt",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Tự ghép 2 mặt chuẩn CR-80 (85.6 × 53.98 mm) trên 1 trang A4",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Nội dung cuộn được
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IdCardSlotCard(
                        positionLabel = "Vị trí Trên • ${topSide.label}",
                        file = if (topSide == IdCardSide.FRONT) frontFile else backFile,
                        revision = if (topSide == IdCardSide.FRONT) frontRevision else backRevision,
                        enabled = !isProcessingCard,
                        onScan = { startScanSide(topSide) },
                        onPickGallery = { startGallerySide(topSide) },
                        onCrop = { cropTargetSide = topSide }
                    )

                    // Nút đổi vị trí Trên / Dưới
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        OutlinedButton(
                            onClick = { swapSides = !swapSides },
                            enabled = !isProcessingCard,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapVert,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Đổi vị trí Trên / Dưới")
                        }
                    }

                    IdCardSlotCard(
                        positionLabel = "Vị trí Dưới • ${bottomSide.label}",
                        file = if (bottomSide == IdCardSide.FRONT) frontFile else backFile,
                        revision = if (bottomSide == IdCardSide.FRONT) frontRevision else backRevision,
                        enabled = !isProcessingCard,
                        onScan = { startScanSide(bottomSide) },
                        onPickGallery = { startGallerySide(bottomSide) },
                        onCrop = { cropTargetSide = bottomSide }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it },
                        label = { Text("Tên tài liệu") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Kiểu khung A4 CR-80
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Kiểu khung A4 dọc (chuẩn tỉ lệ CR-80)",
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IdCardLayoutStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = layoutStyle == style,
                                    onClick = { layoutStyle = style },
                                    label = { Text(style.shortLabel, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Bộ lọc ảnh thẻ
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Bộ lọc hiển thị",
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IdCardComposeOptions.SUPPORTED_FILTERS.forEach { filter ->
                                FilterChip(
                                    selected = selectedFilter == filter,
                                    onClick = { selectedFilter = filter },
                                    label = { Text(filter.shortLabel, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Watermark bảo mật chéo
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Watermark bảo mật chéo",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "In mờ chéo -35° chống lạm dụng ảnh CCCD",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = watermarkEnabled,
                                    onCheckedChange = { watermarkEnabled = it }
                                )
                            }

                            if (watermarkEnabled) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IdCardComposeOptions.WATERMARK_PRESETS.forEach { preset ->
                                        val withDate = PdfExportOptions.appendTodayDate(preset)
                                        FilterChip(
                                            selected = watermarkText.trim() == withDate,
                                            onClick = { watermarkText = withDate },
                                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = watermarkText,
                                    onValueChange = { watermarkText = it },
                                    label = { Text("Nội dung Watermark") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Thanh xác nhận dưới cùng
                Surface(
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = dismissCleanly,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Hủy")
                        }
                        val ready = frontFile != null && backFile != null && !isProcessingCard
                        Button(
                            onClick = {
                                val f = frontFile ?: return@Button
                                val b = backFile ?: return@Button
                                onConfirmCompose(
                                    titleDraft.trim().ifEmpty { defaultTitle },
                                    f,
                                    b,
                                    IdCardComposeOptions(
                                        layoutStyle = layoutStyle,
                                        filter = selectedFilter,
                                        swapFrontAndBack = swapSides,
                                        watermarkEnabled = watermarkEnabled,
                                        watermarkText = watermarkText.trim()
                                    ),
                                    draftDir
                                )
                            },
                            enabled = ready,
                            modifier = Modifier.weight(2f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ghép A4 & Lưu PDF")
                        }
                    }
                }
            }
        }
    }

    // Trình cắt 4 góc phối cảnh trực tiếp cho từng mặt thẻ
    val activeCropSide = cropTargetSide
    val activeCropFile = when (activeCropSide) {
        IdCardSide.FRONT -> frontFile
        IdCardSide.BACK -> backFile
        null -> null
    }
    if (activeCropSide != null && activeCropFile != null && activeCropFile.exists()) {
        PerspectiveCropDialog(
            sourceFile = activeCropFile,
            title = "Cắt 4 góc • ${activeCropSide.label}",
            subtitle = "Căn sát 4 mép thẻ để ghép đúng tỉ lệ CR-80",
            autoDetectOnOpen = true,
            onConfirm = { quad, rotTurns ->
                val side = activeCropSide
                val targetFile = activeCropFile
                cropTargetSide = null
                scope.launch {
                    isProcessingCard = true
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            PerspectiveCropEngine.warpPerspectiveBitmap(
                                sourceFile = targetFile,
                                quad = quad,
                                outputFile = targetFile,
                                maxDimension = 1800,
                                rotationQuarterTurns = rotTurns
                            )
                        }
                    }
                    isProcessingCard = false
                    res.onSuccess {
                        if (side == IdCardSide.FRONT) frontRevision++ else backRevision++
                    }.onFailure { err ->
                        onNotify(err.message ?: "Không thể cắt góc ảnh ${side.label}.")
                    }
                }
            },
            onDismiss = { cropTargetSide = null }
        )
    }
}

@Composable
private fun IdCardSlotCard(
    positionLabel: String,
    file: File?,
    revision: Int,
    enabled: Boolean,
    onScan: () -> Unit,
    onPickGallery: () -> Unit,
    onCrop: () -> Unit
) {
    val context = LocalContext.current
    val hasImage = file != null && file.exists() && file.length() > 0L

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasImage) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = positionLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(IdCardLayoutCalculator.CR80_ASPECT_RATIO)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                if (hasImage && file != null) {
                    val cacheKey = "${file.absolutePath}_rev${revision}_${file.lastModified()}"
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(file)
                            .memoryCacheKey(cacheKey)
                            .diskCacheKey(cacheKey)
                            .build(),
                        contentDescription = positionLabel,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Badge,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Chưa có ảnh • Bấm Quét hoặc chọn từ Thư viện",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onScan,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (hasImage) "Quét lại" else "Quét", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onPickGallery,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Thư viện", maxLines = 1)
                }
                TextButton(
                    onClick = onCrop,
                    enabled = enabled && hasImage,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Cắt góc", maxLines = 1)
                }
            }
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
