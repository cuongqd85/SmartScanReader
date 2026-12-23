package com.smartscan.reader.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.PdfQualityPreset

enum class PostScanOutputFormat(val label: String, val subtitle: String) {
    ORIGINAL_PDF("PDF gốc", "Nhanh, giữ nguyên ảnh trang"),
    SEARCHABLE_PDF("Searchable PDF", "Kèm lớp chữ tìm kiếm được (tự OCR Offline nếu chưa có)")
}

sealed interface PostScanDestination {
    data object AppOnly : PostScanDestination
    data object SafDefaultFolder : PostScanDestination
    data object SafCreateDocument : PostScanDestination
    data class DirectCloud(val provider: CloudProviderType) : PostScanDestination
    data object ShareNow : PostScanDestination
}

data class PostScanSaveDraft(
    val document: DocumentEntity,
    val suggestedTitles: List<String> = emptyList(),
    val suggestedFolder: String = "",
    val autoTitled: Boolean = false,
    val initialQualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
)

data class PostScanSaveRequest(
    val document: DocumentEntity,
    val finalTitle: String,
    val finalFolder: String,
    val outputFormat: PostScanOutputFormat,
    val qualityPreset: PdfQualityPreset,
    val destination: PostScanDestination,
    val autoTitled: Boolean,
    val initialQualityPreset: PdfQualityPreset = qualityPreset,
    val pdfPassword: String = ""
)

/**
 * Hộp thoại "Hoàn tất & Đề xuất lưu tùy chọn" hiển thị ngay sau khi Scan / Import / Share.
 * Cho phép chỉnh nhanh tên (kèm chip gợi ý AI), thư mục, định dạng PDF, mức nén và đích lưu 2 lớp.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PostScanSaveSheet(
    draft: PostScanSaveDraft,
    existingFolders: List<String>,
    safDefaultFolderLabel: String,
    hasSafDefaultFolder: Boolean,
    cloudAccounts: List<CloudAccountConfig>,
    onConfirm: (PostScanSaveRequest) -> Unit,
    onPickSafFolderFirst: () -> Unit,
    onDismissOpenViewer: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var titleDraft by remember(draft.document.id) { mutableStateOf(draft.document.title) }
    var selectedFolder by remember(draft.document.id) {
        mutableStateOf(
            draft.document.folderName.ifBlank { draft.suggestedFolder.trim() }
        )
    }
    var outputFormat by remember(draft.document.id) { mutableStateOf(PostScanOutputFormat.ORIGINAL_PDF) }
    var qualityPreset by remember(draft.document.id) { mutableStateOf(draft.initialQualityPreset) }
    var destination by remember(draft.document.id) { mutableStateOf<PostScanDestination>(PostScanDestination.AppOnly) }
    var passwordEnabled by remember(draft.document.id) { mutableStateOf(false) }
    var pdfPassword by remember(draft.document.id) { mutableStateOf("") }
    var confirmPdfPassword by remember(draft.document.id) { mutableStateOf("") }
    var showPdfPassword by remember(draft.document.id) { mutableStateOf(false) }

    val isPasswordValid = !passwordEnabled || (pdfPassword.isNotEmpty() && pdfPassword == confirmPdfPassword)

    val folderOptions = remember(existingFolders, draft.suggestedFolder) {
        buildList {
            if (draft.suggestedFolder.isNotBlank()) add(draft.suggestedFolder.trim())
            addAll(existingFolders.filter { it.isNotBlank() })
        }.distinct()
    }

    val titleSuggestions = remember(draft.suggestedTitles, draft.document.title) {
        draft.suggestedTitles
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(3)
    }

    ModalBottomSheet(
        onDismissRequest = onDismissOpenViewer,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hoàn tất & Chọn nơi lưu",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Đã lưu bản gốc vào App (${draft.document.pageCount} trang). Tùy chọn đặt tên hoặc đẩy ra ngoài:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismissOpenViewer) {
                    Icon(Icons.Rounded.Close, contentDescription = "Bỏ qua và mở xem")
                }
            }

            if (draft.document.aiSummary.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp).padding(top = 1.dp)
                        )
                        Text(
                            text = draft.document.aiSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Tên tài liệu + chip gợi ý AI
            OutlinedTextField(
                value = titleDraft,
                onValueChange = { titleDraft = it },
                label = { Text("Tên tài liệu") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (titleSuggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Gợi ý tên thông minh:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        titleSuggestions.forEach { suggestion ->
                            FilterChip(
                                selected = titleDraft.trim() == suggestion,
                                onClick = { titleDraft = suggestion },
                                label = {
                                    Text(
                                        text = suggestion,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // Thư mục trong App
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Thư mục trong App",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = selectedFolder.isBlank(),
                        onClick = { selectedFolder = "" },
                        label = { Text("Chung", style = MaterialTheme.typography.labelSmall) }
                    )
                    folderOptions.forEach { folder ->
                        FilterChip(
                            selected = selectedFolder.equals(folder, ignoreCase = true),
                            onClick = { selectedFolder = folder },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = { Text(folder, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            HorizontalDivider()

            // Định dạng xuất bổ sung & Mức nén PDF
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Định dạng xuất",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PostScanOutputFormat.entries.forEach { format ->
                        val enabled = !passwordEnabled || format == PostScanOutputFormat.ORIGINAL_PDF
                        FilterChip(
                            selected = outputFormat == format,
                            enabled = enabled,
                            onClick = { outputFormat = format },
                            label = { Text(format.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Text(
                    text = if (passwordEnabled) {
                        "Mã hóa mật khẩu AES-128 áp dụng cho định dạng PDF gốc nén chuẩn."
                    } else {
                        outputFormat.subtitle
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

            // Tùy chọn Đặt mật khẩu bảo vệ PDF (AES-128, mặc định tắt)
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = if (passwordEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Đặt mật khẩu bảo vệ PDF",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Mã hóa AES-128 chuẩn ISO 32000-1",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = passwordEnabled,
                            onCheckedChange = { enabled ->
                                passwordEnabled = enabled
                                if (enabled) {
                                    outputFormat = PostScanOutputFormat.ORIGINAL_PDF
                                } else {
                                    pdfPassword = ""
                                    confirmPdfPassword = ""
                                }
                            }
                        )
                    }

                    AnimatedVisibility(visible = passwordEnabled) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val visualTransformation = if (showPdfPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            }
                            OutlinedTextField(
                                value = pdfPassword,
                                onValueChange = { pdfPassword = it.take(64) },
                                label = { Text("Mật khẩu mở file PDF") },
                                singleLine = true,
                                visualTransformation = visualTransformation,
                                trailingIcon = {
                                    IconButton(onClick = { showPdfPassword = !showPdfPassword }) {
                                        Icon(
                                            imageVector = if (showPdfPassword) {
                                                Icons.Rounded.VisibilityOff
                                            } else {
                                                Icons.Rounded.Visibility
                                            },
                                            contentDescription = if (showPdfPassword) "Ẩn mật khẩu" else "Hiện mật khẩu"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = confirmPdfPassword,
                                onValueChange = { confirmPdfPassword = it.take(64) },
                                label = { Text("Xác nhận mật khẩu") },
                                singleLine = true,
                                visualTransformation = visualTransformation,
                                isError = confirmPdfPassword.isNotEmpty() && pdfPassword != confirmPdfPassword,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (!isPasswordValid) {
                                Text(
                                    text = if (pdfPassword.isEmpty()) {
                                        "Vui lòng nhập mật khẩu mở file PDF."
                                    } else {
                                        "Mật khẩu xác nhận chưa khớp."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Đích lưu bổ sung tùy chọn
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Đích lưu bổ sung (tùy chọn)",
                    style = MaterialTheme.typography.labelLarge
                )

                DestinationRow(
                    icon = Icons.Rounded.PhoneAndroid,
                    title = "Chỉ lưu trong App",
                    subtitle = "Mặc định nhanh — mở xem ngay sau 1 chạm",
                    selected = destination is PostScanDestination.AppOnly,
                    onClick = { destination = PostScanDestination.AppOnly }
                )

                DestinationRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Lưu vào thư mục máy (SAF)",
                    subtitle = if (hasSafDefaultFolder) {
                        "Lưu thẳng vào \"${safDefaultFolderLabel.ifBlank { "Thư mục đã chọn" }}\" — không hỏi lại"
                    } else {
                        "Chưa chọn thư mục mặc định — bấm để chọn 1 lần"
                    },
                    selected = destination is PostScanDestination.SafDefaultFolder,
                    onClick = {
                        if (hasSafDefaultFolder) {
                            destination = PostScanDestination.SafDefaultFolder
                        } else {
                            onPickSafFolderFirst()
                        }
                    }
                )

                DestinationRow(
                    icon = Icons.Rounded.CreateNewFolder,
                    title = "Lưu qua bộ chọn tệp (Drive / OneDrive / Dropbox / Máy)",
                    subtitle = "Lớp 1 SAF — lưu ngay qua app Cloud hệ thống, không cần OAuth",
                    selected = destination is PostScanDestination.SafCreateDocument,
                    onClick = { destination = PostScanDestination.SafCreateDocument }
                )

                CloudProviderType.entries.forEach { provider ->
                    val account = cloudAccounts.firstOrNull { it.provider == provider }
                    val connected = account?.isConnected == true
                    DestinationRow(
                        icon = if (connected) Icons.Rounded.CloudDone else Icons.Rounded.CloudQueue,
                        title = provider.displayName,
                        subtitle = if (connected) {
                            "Lớp 2 API • Đẩy thẳng vào \"${account.displayFolderLabel}\""
                        } else if (provider == CloudProviderType.WEBDAV) {
                            "Chưa cấu hình máy chủ WebDAV — vào Cài đặt để nhập URL & tài khoản"
                        } else {
                            "Chưa liên kết OAuth — vào Cài đặt để bật đẩy 1 chạm"
                        },
                        enabled = connected,
                        selected = (destination as? PostScanDestination.DirectCloud)?.provider == provider,
                        onClick = {
                            if (connected) destination = PostScanDestination.DirectCloud(provider)
                        }
                    )
                }

                DestinationRow(
                    icon = Icons.Rounded.Share,
                    title = "Chia sẻ ngay",
                    subtitle = "Mở bảng chia sẻ hệ thống (Zalo, Gmail, Telegram...)",
                    selected = destination is PostScanDestination.ShareNow,
                    onClick = { destination = PostScanDestination.ShareNow }
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            val confirmLabel = when (val dest = destination) {
                PostScanDestination.AppOnly -> "Lưu & Mở xem"
                PostScanDestination.SafDefaultFolder -> "Lưu & Xuất vào thư mục máy"
                PostScanDestination.SafCreateDocument -> "Chọn nơi lưu PDF..."
                is PostScanDestination.DirectCloud -> "Lưu & Đẩy lên ${dest.provider.shortLabel}"
                PostScanDestination.ShareNow -> "Lưu & Chia sẻ ngay"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismissOpenViewer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Để sau")
                }
                Button(
                    enabled = isPasswordValid,
                    onClick = {
                        val cleanedTitle = titleDraft.trim().ifBlank { draft.document.title }
                        onConfirm(
                            PostScanSaveRequest(
                                document = draft.document,
                                finalTitle = cleanedTitle,
                                finalFolder = selectedFolder.trim(),
                                outputFormat = outputFormat,
                                qualityPreset = qualityPreset,
                                destination = destination,
                                autoTitled = draft.autoTitled,
                                initialQualityPreset = draft.initialQualityPreset,
                                pdfPassword = if (passwordEnabled && isPasswordValid) pdfPassword else ""
                            )
                        )
                    },
                    modifier = Modifier.weight(2f)
                ) {
                    Icon(
                        imageVector = when (destination) {
                            is PostScanDestination.DirectCloud -> Icons.Rounded.CloudUpload
                            PostScanDestination.ShareNow -> Icons.Rounded.Share
                            PostScanDestination.SafDefaultFolder,
                            PostScanDestination.SafCreateDocument -> Icons.Rounded.Description
                            PostScanDestination.AppOnly -> Icons.Rounded.CheckCircle
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(confirmLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DestinationRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        color = when {
            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            enabled -> MaterialTheme.colorScheme.surfaceContainerLow
            else -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f)
        },
        shape = RoundedCornerShape(12.dp),
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                enabled = enabled,
                onClick = onClick
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = when {
                    selected -> MaterialTheme.colorScheme.primary
                    enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
