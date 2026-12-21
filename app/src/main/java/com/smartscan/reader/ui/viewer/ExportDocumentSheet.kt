package com.smartscan.reader.ui.viewer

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
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import com.smartscan.reader.domain.scanner.PdfQualityPreset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportDocumentSheet(
    documentTitle: String,
    hasAnyOcr: Boolean,
    englishStudyAddonEnabled: Boolean = true,
    defaultQualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
    safDefaultFolderLabel: String = "",
    hasSafDefaultFolder: Boolean = false,
    cloudAccounts: List<CloudAccountConfig> = emptyList(),
    onSelectFormat: (ExportFormat) -> Unit,
    onSelectFormatWithPreset: ((ExportFormat, PdfQualityPreset) -> Unit)? = null,
    onSaveToSafDefault: ((PdfQualityPreset) -> Unit)? = null,
    onSaveViaSafPicker: ((PdfQualityPreset) -> Unit)? = null,
    onUploadToCloud: ((CloudProviderType, PdfQualityPreset) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var qualityPreset by remember(defaultQualityPreset) { mutableStateOf(defaultQualityPreset) }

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
                    text = "Mức nén PDF",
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
                        onClick = { callback(qualityPreset) }
                    )
                }
                onSaveViaSafPicker?.let { callback ->
                    ExportOptionCard(
                        icon = Icons.Rounded.CreateNewFolder,
                        title = "Lưu qua bộ chọn tệp (Drive / OneDrive / Dropbox / Máy)",
                        description = "Lớp 1 SAF — chọn thư mục bất kỳ trên máy hoặc app Cloud đã cài, không cần OAuth.",
                        enabled = true,
                        onClick = { callback(qualityPreset) }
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
                                onClick = { callback(account.provider, qualityPreset) }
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
                HorizontalDivider()
                Text(
                    text = "Chia sẻ qua ứng dụng khác",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }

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
                        if (onSelectFormatWithPreset != null) {
                            onSelectFormatWithPreset(format, qualityPreset)
                        } else {
                            onSelectFormat(format)
                        }
                    }
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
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
