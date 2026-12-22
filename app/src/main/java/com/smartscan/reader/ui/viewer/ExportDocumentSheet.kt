package com.smartscan.reader.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.export.ExportFormat
import com.smartscan.reader.domain.export.LongImageLayoutCalculator
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfMarginPreset
import com.smartscan.reader.domain.scanner.PdfPageSizeMode
import com.smartscan.reader.domain.scanner.PdfQualityPreset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportDocumentSheet(
    documentTitle: String,
    hasAnyOcr: Boolean,
    pageCount: Int = 1,
    currentPageNumber: Int = 1,
    englishStudyAddonEnabled: Boolean = true,
    defaultQualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
    safDefaultFolderLabel: String = "",
    hasSafDefaultFolder: Boolean = false,
    cloudAccounts: List<CloudAccountConfig> = emptyList(),
    onSelectFormat: (ExportFormat) -> Unit,
    onSelectFormatWithPreset: ((ExportFormat, PdfQualityPreset) -> Unit)? = null,
    onSelectFormatWithOptions: ((ExportFormat, PdfQualityPreset, PdfExportOptions) -> Unit)? = null,
    onSaveToSafDefault: ((PdfQualityPreset, PdfExportOptions) -> Unit)? = null,
    onSaveViaSafPicker: ((PdfQualityPreset, PdfExportOptions) -> Unit)? = null,
    onUploadToCloud: ((CloudProviderType, PdfQualityPreset, PdfExportOptions) -> Unit)? = null,
    onSaveCurrentPageToGallery: (() -> Unit)? = null,
    onSaveAllPagesToGallery: (() -> Unit)? = null,
    onShareLongImage: ((PdfQualityPreset) -> Unit)? = null,
    onSaveLongImageToGallery: ((PdfQualityPreset) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var qualityPreset by remember(defaultQualityPreset) { mutableStateOf(defaultQualityPreset) }
    var pdfOptions by remember { mutableStateOf(PdfExportOptions()) }
    var advancedPdfExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = modalState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Xuất / Chia sẻ / Lưu Cloud",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = documentTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                }
            }

            // Chọn mức nén PDF khi xuất / đẩy Cloud
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Mức nén PDF & Ảnh",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PdfQualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = qualityPreset == preset,
                            onClick = { qualityPreset = preset },
                            label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            // Mục mở rộng gọn: Tùy chọn trang & Watermark bảo mật
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { advancedPdfExpanded = !advancedPdfExpanded }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                tint = if (pdfOptions.isDefaultLayout) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Tùy chọn trang & Watermark bảo mật",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val summary = buildPdfOptionsSummary(pdfOptions)
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (pdfOptions.isDefaultLayout) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                        Icon(
                            imageVector = if (advancedPdfExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (advancedPdfExpanded) "Thu gọn" else "Mở rộng"
                        )
                    }

                    AnimatedVisibility(visible = advancedPdfExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                            Text(
                                text = "Khổ giấy PDF",
                                style = MaterialTheme.typography.labelMedium
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PdfPageSizeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = pdfOptions.pageSizeMode == mode,
                                        onClick = { pdfOptions = pdfOptions.copy(pageSizeMode = mode) },
                                        label = { Text(mode.shortLabel, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Text(
                                text = "Lề trắng",
                                style = MaterialTheme.typography.labelMedium
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PdfMarginPreset.entries.forEach { margin ->
                                    FilterChip(
                                        selected = pdfOptions.marginPreset == margin,
                                        onClick = { pdfOptions = pdfOptions.copy(marginPreset = margin) },
                                        label = { Text(margin.shortLabel, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Đánh số trang chân trang",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        text = "In số trang gọn gàng dạng 1 / $pageCount ở mép dưới.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = pdfOptions.showPageNumbers,
                                    onCheckedChange = { pdfOptions = pdfOptions.copy(showPageNumbers = it) }
                                )
                            }

                            Text(
                                text = "Watermark bảo mật chéo (-35°)",
                                style = MaterialTheme.typography.labelMedium
                            )
                            OutlinedTextField(
                                value = pdfOptions.watermarkText,
                                onValueChange = { pdfOptions = pdfOptions.copy(watermarkText = it.take(64)) },
                                placeholder = { Text("VD: CHỈ DÙNG ĐỂ ĐỐI CHIẾU") },
                                singleLine = true,
                                trailingIcon = if (pdfOptions.watermarkText.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { pdfOptions = pdfOptions.copy(watermarkText = "") }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Xóa watermark")
                                        }
                                    }
                                } else null,
                                modifier = Modifier.fillMaxWidth()
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PdfExportOptions.WATERMARK_PRESETS.forEach { presetText ->
                                    AssistChip(
                                        onClick = { pdfOptions = pdfOptions.copy(watermarkText = presetText) },
                                        label = { Text(presetText, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                                AssistChip(
                                    onClick = {
                                        pdfOptions = pdfOptions.copy(
                                            watermarkText = PdfExportOptions.appendTodayDate(
                                                pdfOptions.watermarkText.ifBlank { "CHỈ DÙNG ĐỂ ĐỐI CHIẾU" }
                                            )
                                        )
                                    },
                                    label = { Text("+ Ngày hôm nay", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }

            if (onSaveToSafDefault != null || onSaveViaSafPicker != null || onUploadToCloud != null) {
                HorizontalDivider()
                Text(
                    text = "Lưu lên Cloud / Thư mục máy",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                onSaveToSafDefault?.let { callback ->
                    ExportOptionCard(
                        icon = Icons.Rounded.FolderOpen,
                        title = "Lưu vào thư mục máy (SAF)",
                        description = if (hasSafDefaultFolder) {
                            "Lưu thẳng vào \"${safDefaultFolderLabel.ifBlank { "Thư mục đã chọn" }}\" — không hỏi lại."
                        } else {
                            "Chưa chọn thư mục mặc định trong Cài đặt."
                        },
                        enabled = true,
                        onClick = { callback(qualityPreset, pdfOptions) }
                    )
                }
                onSaveViaSafPicker?.let { callback ->
                    ExportOptionCard(
                        icon = Icons.Rounded.CreateNewFolder,
                        title = "Lưu qua bộ chọn tệp (Drive / OneDrive / Dropbox / Máy)",
                        description = "Lớp 1 SAF — chọn thư mục bất kỳ trên máy hoặc app Cloud đã cài, không cần OAuth.",
                        enabled = true,
                        onClick = { callback(qualityPreset, pdfOptions) }
                    )
                }
                onUploadToCloud?.let { callback ->
                    val connected = cloudAccounts.filter { it.isConnected }
                    if (connected.isNotEmpty()) {
                        connected.forEach { account ->
                            ExportOptionCard(
                                icon = Icons.Rounded.CloudDone,
                                title = "Đẩy lên ${account.provider.displayName}",
                                description = "Lớp 2 API • Tải nền vào \"${account.displayFolderLabel}\" (${qualityPreset.shortLabel}).",
                                enabled = true,
                                onClick = { callback(account.provider, qualityPreset, pdfOptions) }
                            )
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Mẹo: Vào Cài đặt → Liên kết Cloud để bật đẩy thẳng 1 chạm lên Google Drive / OneDrive / Dropbox.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (onSaveCurrentPageToGallery != null || onSaveAllPagesToGallery != null ||
                onShareLongImage != null || onSaveLongImageToGallery != null
            ) {
                HorizontalDivider()
                Text(
                    text = "Xuất ảnh JPG & Ảnh dài (Zalo)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                onSaveCurrentPageToGallery?.let { callback ->
                    ExportOptionCard(
                        icon = Icons.Rounded.Image,
                        title = "Lưu trang $currentPageNumber vào Thư viện ảnh (JPG)",
                        description = "Lưu ảnh sắc nét vào Pictures/SmartScanReader trên điện thoại.",
                        enabled = pageCount > 0,
                        onClick = callback
                    )
                }
                if (pageCount > 1) {
                    onSaveAllPagesToGallery?.let { callback ->
                        ExportOptionCard(
                            icon = Icons.Rounded.Collections,
                            title = "Lưu toàn bộ $pageCount trang vào Thư viện ảnh",
                            description = "Xuất lần lượt tất cả trang dạng JPG vào Pictures/SmartScanReader.",
                            enabled = true,
                            onClick = callback
                        )
                    }
                }
                onShareLongImage?.let { callback ->
                    val effectivePages = pageCount.coerceAtMost(LongImageLayoutCalculator.MAX_PAGES_PER_LONG_IMAGE)
                    val capNote = if (pageCount > LongImageLayoutCalculator.MAX_PAGES_PER_LONG_IMAGE) {
                        " (gộp $effectivePages trang đầu)"
                    } else {
                        " ($effectivePages trang)"
                    }
                    ExportOptionCard(
                        icon = Icons.Rounded.ViewAgenda,
                        title = "Chia sẻ Ảnh dài (Zalo / Tin nhắn)",
                        description = "Nối dọc các trang thành 1 ảnh JPG duy nhất có đường ngăn rõ$capNote — tiện gửi Zalo.",
                        enabled = pageCount > 0,
                        onClick = { callback(qualityPreset) }
                    )
                }
                if (pageCount > 1) {
                    onSaveLongImageToGallery?.let { callback ->
                        ExportOptionCard(
                            icon = Icons.Rounded.SaveAlt,
                            title = "Lưu Ảnh dài vào Thư viện ảnh",
                            description = "Ghép dọc thành 1 ảnh JPG an toàn bộ nhớ và lưu vào Pictures/SmartScanReader.",
                            enabled = true,
                            onClick = { callback(qualityPreset) }
                        )
                    }
                }
            }

            HorizontalDivider()
            Text(
                text = "Chia sẻ tài liệu (PDF / Văn bản)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (!hasAnyOcr) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (englishStudyAddonEnabled) {
                            "Lưu ý: Tài liệu chưa có kết quả OCR. Hãy chạy OCR để mở khóa Searchable PDF, PDF Song ngữ và File Text (.txt)."
                        } else {
                            "Lưu ý: Tài liệu chưa có kết quả OCR. Hãy chạy OCR để mở khóa Searchable PDF và File Text (.txt)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            val availableFormats = remember(englishStudyAddonEnabled) {
                ExportFormat.entries.filter { englishStudyAddonEnabled || it != ExportFormat.BILINGUAL_PDF }
            }
            availableFormats.forEach { format ->
                val enabled = !format.requiresOcr || hasAnyOcr
                ExportOptionCard(
                    icon = when (format) {
                        ExportFormat.ORIGINAL_PDF -> Icons.Rounded.PictureAsPdf
                        ExportFormat.SEARCHABLE_PDF -> Icons.Rounded.FindInPage
                        ExportFormat.BILINGUAL_PDF -> Icons.Rounded.Translate
                        ExportFormat.PLAIN_TEXT -> Icons.Rounded.Description
                    },
                    title = format.displayName,
                    description = format.description,
                    enabled = enabled,
                    onClick = {
                        when {
                            onSelectFormatWithOptions != null ->
                                onSelectFormatWithOptions(format, qualityPreset, pdfOptions)
                            onSelectFormatWithPreset != null ->
                                onSelectFormatWithPreset(format, qualityPreset)
                            else -> onSelectFormat(format)
                        }
                    }
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

private fun buildPdfOptionsSummary(options: PdfExportOptions): String {
    if (options.isDefaultLayout) {
        return "A4 • Lề 0 pt • Không watermark"
    }
    val parts = buildList {
        add(options.pageSizeMode.shortLabel)
        add("Lề ${options.marginPreset.shortLabel}")
        if (options.showPageNumbers) add("Số trang")
        if (options.hasWatermark) add("Watermark")
    }
    return parts.joinToString(" • ")
}

@Composable
private fun ExportOptionCard(
    icon: ImageVector,
    title: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (enabled) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.5f)
        },
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (enabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (enabled) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f)
            )
        }
    }
}
