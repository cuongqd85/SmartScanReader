package com.smartscan.reader.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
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

private enum class SaveOptionGroup {
    DEVICE,
    SHARE,
    APP,
    CLOUD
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
 * Hộp thoại "Hoàn tất & Chọn nơi lưu" hiển thị ngay sau khi Scan / Import / Share.
 * - Tên mặc định `YYMMDD-` đặt sẵn con trỏ ở cuối để người dùng tự gõ nội dung nhanh.
 * - Thứ tự đề xuất lưu rõ ràng: 1. Lưu vào máy → 2. Share → 3. Lưu vào App → 4. Lưu vào Cloud
 *   (ấn vào Cloud sẽ mở danh sách Google Drive, OneDrive, Dropbox, WebDAV kèm đăng nhập 1 lần nhớ phiên).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PostScanSaveSheet(
    draft: PostScanSaveDraft,
    existingFolders: List<String>,
    safDefaultFolderLabel: String,
    hasSafDefaultFolder: Boolean,
    cloudAccounts: List<CloudAccountConfig>,
    hasBuildConfigClientId: (CloudProviderType) -> Boolean = { false },
    isCloudLoginBusy: Boolean = false,
    onStartCloudOAuth: ((CloudProviderType, String) -> Unit)? = null,
    onSaveWebDavAccount: ((serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit)? = null,
    onConfirm: (PostScanSaveRequest) -> Unit,
    onPickSafFolderFirst: () -> Unit,
    onDismissOpenViewer: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var titleFieldValue by remember(draft.document.id) {
        val initial = draft.document.title
        mutableStateOf(
            TextFieldValue(
                text = initial,
                selection = TextRange(initial.length)
            )
        )
    }
    var selectedFolder by remember(draft.document.id) {
        mutableStateOf(
            draft.document.folderName.ifBlank { draft.suggestedFolder.trim() }
        )
    }
    var outputFormat by remember(draft.document.id) { mutableStateOf(PostScanOutputFormat.ORIGINAL_PDF) }
    var qualityPreset by remember(draft.document.id) { mutableStateOf(draft.initialQualityPreset) }
    var destination by remember(draft.document.id) {
        mutableStateOf<PostScanDestination>(
            if (hasSafDefaultFolder) PostScanDestination.SafDefaultFolder else PostScanDestination.AppOnly
        )
    }
    var cloudExpanded by remember(draft.document.id) { mutableStateOf(false) }
    var loginTargetProvider by remember(draft.document.id) { mutableStateOf<CloudProviderType?>(null) }
    var waitingConnectProvider by remember(draft.document.id) { mutableStateOf<CloudProviderType?>(null) }
    var waitingSafPick by remember(draft.document.id) { mutableStateOf(false) }

    var passwordEnabled by remember(draft.document.id) { mutableStateOf(false) }
    var pdfPassword by remember(draft.document.id) { mutableStateOf("") }
    var confirmPdfPassword by remember(draft.document.id) { mutableStateOf("") }
    var showPdfPassword by remember(draft.document.id) { mutableStateOf(false) }

    // Tự động chọn dịch vụ Cloud ngay khi người dùng vừa hoàn tất đăng nhập 1 lần.
    LaunchedEffect(cloudAccounts, waitingConnectProvider) {
        val target = waitingConnectProvider ?: return@LaunchedEffect
        val connected = cloudAccounts.firstOrNull { it.provider == target }?.isConnected == true
        if (connected) {
            destination = PostScanDestination.DirectCloud(target)
            cloudExpanded = true
            loginTargetProvider = null
            waitingConnectProvider = null
        }
    }

    // Tự động chọn "Thư mục đã nhớ" ngay sau khi chọn thư mục máy SAF.
    LaunchedEffect(hasSafDefaultFolder, waitingSafPick) {
        if (waitingSafPick && hasSafDefaultFolder) {
            destination = PostScanDestination.SafDefaultFolder
            waitingSafPick = false
        }
    }

    val activeGroup = when (destination) {
        PostScanDestination.SafDefaultFolder,
        PostScanDestination.SafCreateDocument -> SaveOptionGroup.DEVICE
        PostScanDestination.ShareNow -> SaveOptionGroup.SHARE
        PostScanDestination.AppOnly -> SaveOptionGroup.APP
        is PostScanDestination.DirectCloud -> SaveOptionGroup.CLOUD
    }

    val isPasswordValid = !passwordEnabled || (pdfPassword.isNotEmpty() && pdfPassword == confirmPdfPassword)
    val connectedClouds = remember(cloudAccounts) { cloudAccounts.filter { it.isConnected } }
    val titleText = titleFieldValue.text
    val isBarePrefix = FormatUtils.isBareScanDatePrefix(titleText)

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
                        text = "Đã tạo tài liệu ${draft.document.pageCount} trang. Nhập tên nội dung và chọn nơi lưu:",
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
                            modifier = Modifier
                                .size(16.dp)
                                .padding(top = 1.dp)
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

            // Tên tài liệu mặc định YYMMDD- (đặt sẵn con trỏ ở cuối để gõ tiếp phần nội dung)
            OutlinedTextField(
                value = titleFieldValue,
                onValueChange = { titleFieldValue = it },
                label = { Text("Tên tài liệu (YYMMDD-Nội dung)") },
                placeholder = { Text("VD: 261224-Hop dong mua ban") },
                supportingText = if (isBarePrefix) {
                    {
                        Text(
                            text = "Gõ phần nội dung ngay sau dấu '-' (để trống sẽ tự lưu ${FormatUtils.finalizeScanTitle(titleText, draft.document.createdAt)}).",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                } else {
                    null
                },
                trailingIcon = if (titleText.isNotEmpty() && !isBarePrefix) {
                    {
                        val prefix = FormatUtils.extractScanDatePrefixOrNull(titleText)
                            ?: FormatUtils.formatScanDatePrefix(draft.document.createdAt)
                        IconButton(
                            onClick = {
                                titleFieldValue = TextFieldValue(
                                    text = prefix,
                                    selection = TextRange(prefix.length)
                                )
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                                contentDescription = "Xóa nội dung, giữ tiền tố YYMMDD-",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (titleSuggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Gợi ý tên (tùy chọn):",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        titleSuggestions.forEach { suggestion ->
                            FilterChip(
                                selected = titleText.trim() == suggestion,
                                onClick = {
                                    titleFieldValue = TextFieldValue(
                                        text = suggestion,
                                        selection = TextRange(suggestion.length)
                                    )
                                },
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

            // Đề xuất nơi lưu theo đúng thứ tự: 1. Lưu vào máy → 2. Share → 3. Lưu vào App → 4. Lưu vào Cloud
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Chọn nơi lưu",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )

                // 1. Lưu vào máy
                SaveDestinationCard(
                    icon = Icons.Rounded.SaveAlt,
                    title = "1. Lưu vào máy",
                    subtitle = if (hasSafDefaultFolder) {
                        "Lưu thẳng vào \"${safDefaultFolderLabel.ifBlank { "Thư mục đã nhớ" }}\" (1 chạm)"
                    } else {
                        "Chọn thư mục lưu trên thiết bị (nhớ 1 lần cho các lần sau)"
                    },
                    selected = activeGroup == SaveOptionGroup.DEVICE,
                    onClick = {
                        cloudExpanded = false
                        destination = if (hasSafDefaultFolder) {
                            PostScanDestination.SafDefaultFolder
                        } else {
                            PostScanDestination.SafCreateDocument
                        }
                    }
                ) {
                    AnimatedVisibility(visible = activeGroup == SaveOptionGroup.DEVICE) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 42.dp, end = 10.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (hasSafDefaultFolder) {
                                FilterChip(
                                    selected = destination is PostScanDestination.SafDefaultFolder,
                                    onClick = { destination = PostScanDestination.SafDefaultFolder },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = safDefaultFolderLabel.ifBlank { "Thư mục mặc định" },
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            } else {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        waitingSafPick = true
                                        onPickSafFolderFirst()
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text("Chọn thư mục mặc định", style = MaterialTheme.typography.labelSmall)
                                    }
                                )
                            }
                            FilterChip(
                                selected = destination is PostScanDestination.SafCreateDocument,
                                onClick = { destination = PostScanDestination.SafCreateDocument },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.CreateNewFolder,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = {
                                    Text("Chọn nơi lưu khác...", style = MaterialTheme.typography.labelSmall)
                                }
                            )
                            if (hasSafDefaultFolder) {
                                TextButton(
                                    onClick = {
                                        waitingSafPick = true
                                        onPickSafFolderFirst()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("Đổi thư mục", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                // 2. Share
                SaveDestinationCard(
                    icon = Icons.Rounded.Share,
                    title = "2. Share",
                    subtitle = "Chia sẻ ngay qua Zalo, Gmail, Telegram, Drive...",
                    selected = activeGroup == SaveOptionGroup.SHARE,
                    onClick = {
                        cloudExpanded = false
                        destination = PostScanDestination.ShareNow
                    }
                )

                // 3. Lưu vào App
                SaveDestinationCard(
                    icon = Icons.Rounded.PhoneAndroid,
                    title = "3. Lưu vào App",
                    subtitle = "Lưu gọn trong Thư viện ứng dụng và mở xem ngay",
                    selected = activeGroup == SaveOptionGroup.APP,
                    onClick = {
                        cloudExpanded = false
                        destination = PostScanDestination.AppOnly
                    }
                )

                // 4. Lưu vào Cloud (ấn vào mở danh sách dịch vụ + cơ chế đăng nhập 1 lần nhớ phiên)
                SaveDestinationCard(
                    icon = if (connectedClouds.isNotEmpty()) Icons.Rounded.CloudDone else Icons.Rounded.CloudUpload,
                    title = "4. Lưu vào Cloud",
                    subtitle = if (connectedClouds.isNotEmpty()) {
                        "Đã nhớ đăng nhập: ${connectedClouds.joinToString(", ") { it.provider.shortLabel }} • Bấm để chọn"
                    } else {
                        "Google Drive, OneDrive, Dropbox, WebDAV • Đăng nhập 1 lần nhớ lâu dài"
                    },
                    selected = activeGroup == SaveOptionGroup.CLOUD,
                    trailingIcon = if (cloudExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    onClick = {
                        cloudExpanded = !cloudExpanded
                        if (cloudExpanded && destination !is PostScanDestination.DirectCloud) {
                            connectedClouds.firstOrNull()?.let { first ->
                                destination = PostScanDestination.DirectCloud(first.provider)
                            }
                        }
                    }
                ) {
                    AnimatedVisibility(visible = cloudExpanded || activeGroup == SaveOptionGroup.CLOUD) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(
                                text = "Chọn dịch vụ Cloud (tự nhớ đăng nhập sau lần đầu):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            CloudProviderType.entries.forEach { provider ->
                                val account = cloudAccounts.firstOrNull { it.provider == provider }
                                    ?: CloudAccountConfig(provider = provider)
                                val isConnected = account.isConnected
                                val isSelectedProvider =
                                    (destination as? PostScanDestination.DirectCloud)?.provider == provider
                                val canQuickLogin = if (provider == CloudProviderType.WEBDAV) {
                                    onSaveWebDavAccount != null
                                } else {
                                    onStartCloudOAuth != null
                                }

                                Surface(
                                    color = if (isSelectedProvider) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        width = if (isSelectedProvider) 1.5.dp else 1.dp,
                                        color = if (isSelectedProvider) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (isConnected) {
                                                destination = PostScanDestination.DirectCloud(provider)
                                            } else if (canQuickLogin) {
                                                loginTargetProvider = provider
                                            } else {
                                                destination = PostScanDestination.SafCreateDocument
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = when {
                                                provider == CloudProviderType.WEBDAV -> Icons.Rounded.Storage
                                                isConnected -> Icons.Rounded.CloudDone
                                                else -> Icons.Rounded.CloudQueue
                                            },
                                            contentDescription = null,
                                            tint = if (isConnected || isSelectedProvider) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = provider.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isSelectedProvider || isConnected) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                }
                                            )
                                            Text(
                                                text = if (isConnected) {
                                                    val who = account.accountLabel.ifBlank { provider.shortLabel }
                                                    "Đã nhớ phiên ($who) → ${account.displayFolderLabel}"
                                                } else {
                                                    "Chưa đăng nhập • Bấm để đăng nhập 1 lần"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isConnected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isConnected) {
                                            RadioButton(
                                                selected = isSelectedProvider,
                                                onClick = { destination = PostScanDestination.DirectCloud(provider) }
                                            )
                                        } else if (canQuickLogin) {
                                            FilledTonalButton(
                                                onClick = { loginTargetProvider = provider },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.Login,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Đăng nhập", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }

                            TextButton(
                                onClick = {
                                    cloudExpanded = false
                                    destination = PostScanDestination.SafCreateDocument
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Hoặc lưu nhanh qua app Cloud cài trên máy (SAF)",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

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

            // Định dạng xuất & Mức nén PDF
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Định dạng xuất & Mức nén PDF",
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

            Spacer(modifier = Modifier.height(4.dp))

            val confirmLabel = when (val dest = destination) {
                PostScanDestination.SafDefaultFolder -> "Lưu vào máy"
                PostScanDestination.SafCreateDocument -> "Chọn thư mục lưu..."
                PostScanDestination.ShareNow -> "Lưu & Share ngay"
                PostScanDestination.AppOnly -> "Lưu vào App & Mở xem"
                is PostScanDestination.DirectCloud -> "Lưu & Đẩy lên ${dest.provider.shortLabel}"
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
                        val cleanedTitle = FormatUtils.finalizeScanTitle(
                            rawTitle = titleText.ifBlank { draft.document.title },
                            timestampMillis = draft.document.createdAt
                        )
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

    loginTargetProvider?.let { targetProvider ->
        val account = cloudAccounts.firstOrNull { it.provider == targetProvider }
            ?: CloudAccountConfig(provider = targetProvider)
        CloudQuickLoginDialog(
            provider = targetProvider,
            account = account,
            hasBuildConfigClientId = hasBuildConfigClientId(targetProvider),
            isBusy = isCloudLoginBusy,
            onStartOAuth = { clientId ->
                waitingConnectProvider = targetProvider
                onStartCloudOAuth?.invoke(targetProvider, clientId)
                loginTargetProvider = null
            },
            onSaveWebDav = { url, user, pw, folder ->
                waitingConnectProvider = targetProvider
                onSaveWebDavAccount?.invoke(url, user, pw, folder)
            },
            onFallbackSafCloudPicker = {
                cloudExpanded = false
                destination = PostScanDestination.SafCreateDocument
            },
            onDismiss = { loginTargetProvider = null }
        )
    }
}

@Composable
private fun SaveDestinationCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    trailingIcon: ImageVector? = null,
    onClick: () -> Unit,
    extraContent: @Composable () -> Unit = {}
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = RoundedCornerShape(12.dp),
        border = if (selected) {
            BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = selected,
                    onClick = onClick
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (trailingIcon != null) {
                    Icon(
                        imageVector = trailingIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            extraContent()
        }
    }
}
