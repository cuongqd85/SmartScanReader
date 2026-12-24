package com.smartscan.reader.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiTaskType
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.branding.AppIconManager
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.security.AppLockController
import com.smartscan.reader.ui.security.BiometricAuthHelper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.smartscan.reader.R
import com.smartscan.reader.domain.translate.OfflineModelState
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.TtsIssueType
import com.smartscan.reader.domain.tts.VoiceProviderMode
import com.smartscan.reader.ui.common.FormatUtils
import com.smartscan.reader.ui.common.TtsSettingsHelper
import com.smartscan.reader.ui.common.UpdateAvailableDialog
import com.smartscan.reader.ui.theme.SepiaInkPrimary
import com.smartscan.reader.ui.theme.SepiaPaperBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var aiVoiceModelDraft by remember { mutableStateOf(SettingsDataStore.DEFAULT_AI_VOICE_MODEL) }
    var aiVoiceEndpointDraft by remember { mutableStateOf("") }
    var includeApiKeyInBackup by remember { mutableStateOf(false) }
    var backupSecretsPassword by remember { mutableStateOf("") }
    var backupPasswordVisible by remember { mutableStateOf(false) }
    var includeLibraryInBackup by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<AiProviderConfig?>(null) }
    var showAddProviderSheet by remember { mutableStateOf(false) }
    var keyGuideProviderType by remember { mutableStateOf<AiProviderType?>(null) }
    var showAdvancedRouting by remember { mutableStateOf(false) }
    var showExportAiDialog by remember { mutableStateOf(false) }
    var showImportAiDialog by remember { mutableStateOf(false) }
    var importedJsonDraft by remember { mutableStateOf("") }
    var cloudGuideProvider by remember { mutableStateOf<CloudProviderType?>(null) }
    var authAvailability by remember { mutableStateOf(BiometricAuthHelper.checkAvailability(context)) }

    val pickSafDefaultFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.saveDefaultSafTree(uri)
        }
    }

    val exportAiConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.writePendingAiConfigExportToStream(
                outputStreamProvider = { context.contentResolver.openOutputStream(uri) }
            )
        } else {
            viewModel.clearPendingAiConfigExport()
        }
    }

    val importAiConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            .orEmpty()
                    }
                }
                readResult.onSuccess { content ->
                    if (content.isNotBlank()) {
                        importedJsonDraft = content
                        showImportAiDialog = true
                    } else {
                        viewModel.showStatusMessage("File cấu hình đã chọn đang trống.")
                    }
                }.onFailure { err ->
                    viewModel.showStatusMessage("Không thể đọc file cấu hình: ${err.message ?: "Lỗi"}")
                }
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(
                outputStreamProvider = { context.contentResolver.openOutputStream(uri) },
                includeApiKey = includeApiKeyInBackup,
                secretsPassword = backupSecretsPassword.takeIf { includeApiKeyInBackup && it.isNotEmpty() },
                includeLibrary = includeLibraryInBackup
            )
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.inspectAndStartRestoreBackup(
                uri = uri,
                inputStreamProvider = { targetUri -> context.contentResolver.openInputStream(targetUri) }
            )
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats()
        viewModel.refreshOfflineModelStatus()
        viewModel.refreshTtsStatus()
        viewModel.syncDetectedAppIcon(AppIconManager.detectActiveIcon(context))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshTtsStatus()
        viewModel.syncDetectedAppIcon(AppIconManager.detectActiveIcon(context))
        authAvailability = BiometricAuthHelper.checkAvailability(context)
    }

    LaunchedEffect(
        state.settings.aiVoiceModel,
        state.settings.aiVoiceEndpoint
    ) {
        aiVoiceModelDraft = state.settings.aiVoiceModel
        aiVoiceEndpointDraft = state.settings.aiVoiceEndpoint
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeStatusMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text("Cài đặt") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 0a. Tiện ích mở rộng (Add-ons) — Học Tiếng Anh & Gói Dịch Offline
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                ),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                text = "Tiện ích mở rộng (Add-ons)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Tùy chỉnh chế độ Scan tối giản hoặc mở rộng bộ công cụ học Tiếng Anh",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Công tắc Học Tiếng Anh
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Học Tiếng Anh",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Surface(
                                    color = if (state.settings.englishStudyAddonEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = if (state.settings.englishStudyAddonEnabled) "Đang bật" else "Tắt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (state.settings.englishStudyAddonEnabled) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "0 MB cài thêm — mở khóa tab Học TA, luyện nghe Read-Along, Shadowing, Flashcard & PDF song ngữ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.englishStudyAddonEnabled,
                            onCheckedChange = viewModel::setEnglishStudyAddonEnabled,
                            modifier = Modifier.semantics {
                                contentDescription = "Tiện ích Học Tiếng Anh"
                            }
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    // Gói Dịch Offline (Standard vs Full)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (BuildConfig.HAS_OFFLINE_TRANSLATE) {
                                "Dịch Offline Anh – Việt (ML Kit)"
                            } else {
                                "Gói Dịch Offline"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    if (!BuildConfig.HAS_OFFLINE_TRANSLATE) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Bản Siêu nhẹ (dịch qua AI Online)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Nếu cần dịch không cần mạng, bạn có thể cài đè bản full (Full Offline) từ GitHub Releases — giữ nguyên toàn bộ tài liệu & dữ liệu.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val modelStatusLabel = when (state.offlineModelState) {
                            OfflineModelState.DOWNLOADED -> "Đã tải sẵn sàng trên máy"
                            OfflineModelState.NOT_DOWNLOADED -> "Chưa tải gói ngôn ngữ (~30 MB)"
                            OfflineModelState.DOWNLOADING -> "Đang tải gói Anh – Việt..."
                            OfflineModelState.ERROR -> "Tải thất bại"
                            OfflineModelState.UNKNOWN -> "Đang kiểm tra..."
                        }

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
                                    imageVector = if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                                        Icons.Rounded.CloudDone
                                    } else {
                                        Icons.Rounded.CloudDownload
                                    },
                                    contentDescription = null,
                                    tint = if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = modelStatusLabel,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            IconButton(
                                onClick = { viewModel.refreshOfflineModelStatus() },
                                enabled = state.offlineModelState != OfflineModelState.DOWNLOADING
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Kiểm tra lại trạng thái gói dịch"
                                )
                            }
                        }

                        state.offlineModelError?.let { err ->
                            Spacer(modifier = Modifier.height(8.dp))
                            StatusBanner(isError = true, message = err)
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                            OutlinedButton(
                                onClick = { viewModel.deleteOfflineModel() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Xóa gói dịch Offline", color = MaterialTheme.colorScheme.error)
                            }
                        } else {
                            Button(
                                onClick = { viewModel.downloadOfflineModel() },
                                enabled = state.offlineModelState != OfflineModelState.DOWNLOADING,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (state.offlineModelState == OfflineModelState.DOWNLOADING) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Đang tải gói Anh – Việt...")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Tải gói dịch Offline Anh – Việt")
                                }
                            }
                        }
                    }
                }
            }

            // 0. Giao diện ứng dụng & Nền đọc Reader (Sáng / Tối / Hệ thống / Giấy vàng Sepia)
            SettingsCard(
                icon = Icons.Rounded.Palette,
                title = "Giao diện ứng dụng",
                subtitle = "Chọn chế độ Sáng / Tối và nền giấy vàng Sepia dịu mắt khi đọc sách"
            ) {
                Text(
                    text = "Chủ đề giao diện",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = "Nền đọc sách (Reader)",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { readerTheme ->
                        FilterChip(
                            selected = state.settings.readerTheme == readerTheme,
                            onClick = { viewModel.setReaderTheme(readerTheme) },
                            label = { Text(readerTheme.displayName) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                val isSepiaPreview = state.settings.readerTheme == ReaderTheme.SEPIA
                Surface(
                    color = if (isSepiaPreview) SepiaPaperBackground else MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isSepiaPreview) {
                            "Giấy vàng Sepia (#FBF4E4): \"Warm paper reduces eye strain during long reading sessions.\""
                        } else {
                            "Mặc định: \"Warm paper reduces eye strain during long reading sessions.\""
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Serif
                        ),
                        color = if (isSepiaPreview) SepiaInkPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = "Biểu tượng ứng dụng (App Icon)",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Chọn phong cách biểu tượng hiển thị trên màn hình chính (hỗ trợ Themed Icon Android 13+).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(AppIconOption.entries, key = { it.id }) { iconOption ->
                        val isSelected = state.settings.appIconOption == iconOption
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .width(100.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (!isSelected) {
                                        val previousIcon = state.settings.appIconOption
                                        viewModel.changeAppIcon(
                                            target = iconOption,
                                            previous = previousIcon,
                                            applyAlias = { AppIconManager.applyIcon(context, iconOption) }
                                        )
                                    }
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box {
                                    Image(
                                        painter = painterResource(id = iconOption.previewResId),
                                        contentDescription = iconOption.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(58.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Đang chọn",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(2.dp)
                                                .size(18.dp)
                                                .background(
                                                    color = MaterialTheme.colorScheme.surface,
                                                    shape = RoundedCornerShape(9.dp)
                                                )
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = iconOption.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${state.settings.appIconOption.displayName} — ${state.settings.appIconOption.subtitle}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 0c. Bảo mật & Khóa ứng dụng bằng Sinh trắc học / PIN hệ thống
            SettingsCard(
                icon = Icons.Rounded.Fingerprint,
                title = "Bảo mật & Khóa ứng dụng",
                subtitle = "Bảo vệ hồ sơ riêng tư bằng Vân tay, Khuôn mặt hoặc Mã PIN màn hình thiết bị"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Khóa ứng dụng bằng Sinh trắc học / PIN",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = authAvailability.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (authAvailability.canEnableLock) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    Switch(
                        checked = state.settings.appLockEnabled && authAvailability.canEnableLock,
                        enabled = authAvailability.canEnableLock || state.settings.appLockEnabled,
                        onCheckedChange = { enabled ->
                            val latest = BiometricAuthHelper.checkAvailability(context)
                            authAvailability = latest
                            viewModel.setAppLockEnabled(enabled, latest.canEnableLock)
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "Khóa ứng dụng bảo mật"
                        }
                    )
                }

                if (state.settings.appLockEnabled && authAvailability.canEnableLock) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    Text(
                        text = "Tự động khóa lại sau khi ẩn ứng dụng",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SettingsDataStore.PRESET_APP_LOCK_TIMEOUT_SECONDS.forEach { sec ->
                            FilterChip(
                                selected = state.settings.appLockTimeoutSeconds == sec,
                                onClick = {
                                    viewModel.setAppLockTimeoutSeconds(sec, authAvailability.canEnableLock)
                                },
                                label = {
                                    Text(
                                        text = AppLockController.formatTimeoutLabel(sec),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // 1. Đa AI Provider Mở & OCR (BYOK, mã hóa Android Keystore)
            SettingsCard(
                icon = Icons.Rounded.AutoAwesome,
                title = "Đa AI Provider & OCR (BYOK)",
                subtitle = "Hỗ trợ nhiều hãng AI cùng lúc, tự động dự phòng 404/429. Toàn bộ API Key được mã hóa bằng Android Keystore."
            ) {
                Text(
                    text = "Chế độ OCR mặc định",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))

                OcrMode.entries.forEach { mode ->
                    val selected = state.settings.defaultOcrMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                onClick = { viewModel.setDefaultOcrMode(mode) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(text = mode.displayName, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (state.settings.defaultOcrMode == OcrMode.GEMINI_PRO && !state.settings.hasAnyVisionAiProvider) {
                    Spacer(modifier = Modifier.height(4.dp))
                    StatusBanner(
                        isError = true,
                        message = "Chưa có AI Provider hỗ trợ Vision OCR đang bật. Hãy thêm API Key (Gemini / OpenRouter / OpenAI / Claude...) bên dưới."
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                val effectiveProviders = state.settings.effectiveProviderConfigs().sortedBy { it.priority }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Danh sách AI Provider (${effectiveProviders.size})",
                        style = MaterialTheme.typography.titleSmall
                    )
                    TextButton(
                        onClick = {
                            viewModel.resetProviderEditorState()
                            editingProvider = null
                            showAddProviderSheet = true
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Thêm AI")
                    }
                }

                if (effectiveProviders.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Chưa có API Key nào — app vẫn hoạt động hoàn toàn Offline (ML Kit OCR, Dịch & TTS thiết bị).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Mới bắt đầu? Thử Google Gemini hoặc OpenRouter (có hạn mức miễn phí).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { keyGuideProviderType = AiProviderType.GEMINI },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("? HD Gemini", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { keyGuideProviderType = AiProviderType.OPENROUTER },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("? HD OpenRouter", maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        effectiveProviders.forEachIndexed { idx, provider ->
                            val hasKey = provider.encryptedApiKey.isNotBlank()
                            val credentialLabel = when {
                                hasKey -> "Đã mã hóa Keystore"
                                !provider.type.requiresApiKey -> "Local / Không cần Key"
                                else -> "Chưa có API Key"
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (provider.enabled) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "#${idx + 1} • ${provider.displayName}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = buildString {
                                                    append(provider.type.shortLabel)
                                                    val m = provider.effectiveModel()
                                                    if (m.isNotBlank()) append(" • $m")
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = credentialLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (hasKey || !provider.type.requiresApiKey) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.error
                                                }
                                            )
                                        }
                                        Switch(
                                            checked = provider.enabled,
                                            onCheckedChange = { enabled ->
                                                viewModel.toggleAiProviderEnabled(provider.id, enabled)
                                            }
                                        )
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        TextButton(
                                            onClick = { keyGuideProviderType = provider.type }
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.HelpOutline,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Hướng dẫn lấy Key", style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = {
                                                viewModel.resetProviderEditorState()
                                                editingProvider = provider
                                                showAddProviderSheet = true
                                            }
                                        ) {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Sửa", style = MaterialTheme.typography.labelSmall)
                                        }
                                        if (effectiveProviders.size > 1) {
                                            IconButton(
                                                onClick = { viewModel.moveAiProviderPriority(provider.id, moveUp = true) },
                                                enabled = idx > 0,
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.ArrowUpward,
                                                    contentDescription = "Ưu tiên cao hơn",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.moveAiProviderPriority(provider.id, moveUp = false) },
                                                enabled = idx < effectiveProviders.lastIndex,
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.ArrowDownward,
                                                    contentDescription = "Ưu tiên thấp hơn",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { viewModel.deleteAiProvider(provider.id) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Xóa provider",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Auto-Fallback & Routing nâng cao
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Tự động chuyển dự phòng (Auto-Fallback)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Khi model chính lỗi 404 / hết quota 429, tự thử sang provider kế tiếp (hoặc ML Kit Offline).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.aiTaskRouting.autoFallbackEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateAiTaskRouting(
                                state.settings.aiTaskRouting.copy(autoFallbackEnabled = enabled)
                            )
                        }
                    )
                }

                if (effectiveProviders.size > 1) {
                    TextButton(onClick = { showAdvancedRouting = !showAdvancedRouting }) {
                        Text(
                            if (showAdvancedRouting) "Ẩn Routing nâng cao theo tác vụ"
                            else "Tùy chỉnh Provider riêng cho OCR / Dịch / Giọng đọc"
                        )
                    }
                    if (showAdvancedRouting) {
                        val routing = state.settings.aiTaskRouting
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TaskRoutingSelectorRow(
                                label = "Mặc định",
                                selectedId = routing.defaultProviderId,
                                providers = effectiveProviders,
                                onSelect = { id ->
                                    viewModel.updateAiTaskRouting(routing.copy(defaultProviderId = id))
                                }
                            )
                            TaskRoutingSelectorRow(
                                label = "Vision OCR",
                                selectedId = routing.visionProviderId,
                                providers = effectiveProviders.filter { it.type.supportsTask(AiTaskType.VISION_OCR) },
                                onSelect = { id ->
                                    viewModel.updateAiTaskRouting(routing.copy(visionProviderId = id))
                                }
                            )
                            TaskRoutingSelectorRow(
                                label = "Dịch & Đặt tên",
                                selectedId = routing.textProviderId,
                                providers = effectiveProviders.filter { it.type.supportsTask(AiTaskType.TEXT_TRANSLATE_NAME) },
                                onSelect = { id ->
                                    viewModel.updateAiTaskRouting(routing.copy(textProviderId = id))
                                }
                            )
                            TaskRoutingSelectorRow(
                                label = "Giọng đọc AI",
                                selectedId = routing.audioProviderId,
                                providers = effectiveProviders.filter { it.type.supportsTask(AiTaskType.AUDIO_TTS) },
                                onSelect = { id ->
                                    viewModel.updateAiTaskRouting(routing.copy(audioProviderId = id))
                                }
                            )
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                // Import / Export bộ API riêng biệt
                Text(
                    text = "Chuyển máy / Sao lưu bộ API Key (.json)",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showExportAiDialog = true },
                        enabled = effectiveProviders.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Xuất API", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            importedJsonDraft = ""
                            showImportAiDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Nhập API", maxLines = 1)
                    }
                }
                state.portabilityMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    StatusBanner(isError = state.portabilityIsError, message = msg)
                }
            }

            // 2. Reader & TTS (ẩn cài đặt TTS & Shadowing khi tắt Add-on Học Tiếng Anh)
            SettingsCard(
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                title = if (state.settings.englishStudyAddonEnabled) {
                    "Hiển thị Reader & Đọc TTS"
                } else {
                    "Hiển thị Reader"
                },
                subtitle = if (state.settings.englishStudyAddonEnabled) {
                    "Cỡ chữ mặc định, tốc độ, giọng tiếng Anh và quản lý TTS Engine hệ thống"
                } else {
                    "Cỡ chữ mặc định khi đọc văn bản OCR"
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cỡ chữ Reader",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                viewModel.setReaderFontSize(state.settings.readerFontSizeSp - 1f)
                            },
                            enabled = state.settings.readerFontSizeSp > SettingsDataStore.MIN_READER_FONT_SIZE_SP
                        ) {
                            Text("A-")
                        }
                        Text(
                            text = "${state.settings.readerFontSizeSp.roundToInt()}sp",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.setReaderFontSize(state.settings.readerFontSizeSp + 1f)
                            },
                            enabled = state.settings.readerFontSizeSp < SettingsDataStore.MAX_READER_FONT_SIZE_SP
                        ) {
                            Text("A+")
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Xem trước: \"Reading daily helps learners build vocabulary naturally.\"",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontSize = state.settings.readerFontSizeSp.sp,
                            lineHeight = (state.settings.readerFontSizeSp * 1.45f).sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                if (state.settings.englishStudyAddonEnabled) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                    Text(
                        text = "Tốc độ phát âm mặc định (TTS)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsDataStore.PRESET_TTS_SPEEDS.forEach { speed ->
                        FilterChip(
                            selected = kotlin.math.abs(state.settings.ttsSpeed - speed) < 0.01f,
                            onClick = { viewModel.setTtsSpeed(speed) },
                            label = { Text("${speed}x") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Giọng đọc tiếng Anh mặc định",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TtsAccent.entries.forEach { accent ->
                        FilterChip(
                            selected = state.settings.ttsAccent == accent,
                            onClick = { viewModel.setTtsAccent(accent) },
                            label = { Text(accent.displayName) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                // Nguồn giọng đọc: Thiết bị Offline vs AI Gemini (kèm fallback & cache)
                Text(
                    text = "Nguồn giọng đọc tiếng Anh",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))
                VoiceProviderMode.entries.forEach { provider ->
                    val selected = state.settings.voiceProviderMode == provider
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                onClick = { viewModel.setVoiceProviderMode(provider) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(
                                text = provider.displayName,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = provider.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (state.settings.voiceProviderMode == VoiceProviderMode.AI_PREFERRED) {
                    Spacer(modifier = Modifier.height(6.dp))
                    if (!state.settings.hasAnyAudioAiProvider && state.settings.aiVoiceEndpoint.isBlank()) {
                        StatusBanner(
                            isError = true,
                            message = "Chưa có AI Provider hỗ trợ Audio TTS (Gemini / OpenAI / Groq). Các câu đã lưu cache vẫn phát offline; câu mới sẽ tự về giọng đọc thiết bị."
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = aiVoiceModelDraft,
                        onValueChange = { aiVoiceModelDraft = it },
                        label = { Text("Model giọng đọc AI (TTS)") },
                        placeholder = { Text(SettingsDataStore.DEFAULT_AI_VOICE_MODEL) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = aiVoiceEndpointDraft,
                        onValueChange = { aiVoiceEndpointDraft = it },
                        label = { Text("Endpoint audio tùy chỉnh (tùy chọn)") },
                        placeholder = { Text("Để trống để dùng Gemini API mặc định") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.saveAiVoiceConfig(aiVoiceModelDraft, aiVoiceEndpointDraft) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Lưu cấu hình giọng đọc AI")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                // Trạng thái & chọn TTS Engine
                val tts = state.ttsState
                val hasTtsProblem = tts.issueType != TtsIssueType.NONE && tts.issueType != TtsIssueType.PLAYBACK_ERROR
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TTS Engine trên thiết bị",
                        style = MaterialTheme.typography.titleSmall
                    )
                    IconButton(
                        onClick = { viewModel.refreshTtsStatus() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Làm mới TTS Engine",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                val engineStatusText = buildString {
                    val activeName = tts.activeEngineLabel ?: "Chưa xác định"
                    append("Đang dùng: $activeName")
                    tts.englishAvailabilityLabel?.let { label ->
                        append(" • $label")
                    }
                }
                StatusBanner(
                    isError = hasTtsProblem || !tts.hasEnglishVoice && tts.isReady,
                    message = engineStatusText
                )

                if (tts.availableEngines.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = state.settings.preferredTtsEngine.isBlank(),
                            onClick = { viewModel.setPreferredTtsEngine("") },
                            label = { Text("Tự động chọn") }
                        )
                        tts.availableEngines.forEach { engine ->
                            FilterChip(
                                selected = state.settings.preferredTtsEngine == engine.packageName,
                                onClick = { viewModel.setPreferredTtsEngine(engine.packageName) },
                                label = {
                                    Text(
                                        text = if (engine.isSystemDefault) "${engine.label} (mặc định)" else engine.label,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            TtsSettingsHelper.openSystemTtsSettings(context)
                                .onFailure { viewModel.showStatusMessage(it.message ?: "Không mở được cài đặt TTS") }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Cài đặt TTS", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val targetPkg = state.settings.preferredTtsEngine
                                .ifBlank { tts.activeEnginePackage.orEmpty() }
                                .ifBlank { null }
                            TtsSettingsHelper.openInstallTtsData(context, targetPkg)
                                .onFailure { viewModel.showStatusMessage(it.message ?: "Không mở được tải giọng đọc") }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Tải giọng EN", maxLines = 1)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = { viewModel.testSpeakTts() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Nghe thử giọng tiếng Anh")
                }
                }
            }

            // 2b. Chế độ màu lọc mặc định & tự đặt tên sau scan
            SettingsCard(
                icon = Icons.Rounded.AutoFixHigh,
                title = "Quét tài liệu & Lọc ảnh mặc định",
                subtitle = "Tùy chỉnh hành vi sau khi chụp quét trang mới"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Tự động gợi ý tên file bằng OCR/AI sau khi quét",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Mặc định tắt — sau khi quét app điền sẵn tiền tố YYMMDD- để bạn tự gõ nội dung chính xác. Bật nếu muốn thử đọc tiêu đề trang 1 tự động.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.autoNameAfterScan,
                        onCheckedChange = viewModel::setAutoNameAfterScan
                    )
                }

                if (state.settings.autoNameAfterScan) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Bỏ dấu tiếng Việt khi đặt tên",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Giữ khoảng trắng tự nhiên phần trích yếu sau dấu _ (VD: Phe duyet du an).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.namingStripAccents,
                            onCheckedChange = viewModel::setNamingStripAccents
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Ưu tiên ngày ban hành trên văn bản",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Trích ngày ký trên trang 1 (VD: ngày 15 tháng 12 năm 2026 → 261215), không có thì dùng ngày quét.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.namingPreferDocumentDate,
                            onCheckedChange = viewModel::setNamingPreferDocumentDate
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Dùng AI đặt tên & tóm tắt khi có Key",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Phân tích thông minh cả hồ sơ phi văn bản (hóa đơn, bản vẽ, ảnh chụp) và lưu tóm tắt 1 dòng.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.namingUseAiWhenAvailable,
                            onCheckedChange = viewModel::setNamingUseAiWhenAvailable
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Tự động OCR nền sau Scan / Import PDF",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Tự chạy nhận dạng chữ ML Kit Offline dưới nền để đọc, nghe và tìm kiếm toàn văn ngay khi xong.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.autoOcrAfterImport,
                        onCheckedChange = viewModel::setAutoOcrAfterImport
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Tự làm nét văn bản khi quét / nhận ảnh Share",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Tự động áp dụng bộ lọc \"Sắc nét văn bản\" (USM chống nhiễu + khử bóng nhẹ) & căn thẳng góc nghiêng nhỏ.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.autoEnhanceTextOnImport,
                        onCheckedChange = viewModel::setAutoEnhanceTextOnImport
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = "Bộ lọc màu mặc định cho trang mới quét",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PageFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.settings.defaultPageFilter == filter,
                            onClick = { viewModel.setDefaultPageFilter(filter) },
                            label = { Text(filter.displayName) }
                        )
                    }
                }
            }

            // 2b. Liên kết Cloud & Nơi lưu mặc định (Lớp 1 SAF + Lớp 2 OAuth 2.0 PKCE)
            CloudSettingsCard(
                settings = state.settings,
                hasBuildConfigClientId = viewModel::hasBuildConfigClientId,
                isCheckingCloud = state.cloudBusyProvider,
                onTogglePromptSaveAfterScan = viewModel::setPromptSaveDestinationAfterScan,
                onSelectPdfQualityPreset = viewModel::setPdfQualityPreset,
                onPickSafFolder = { pickSafDefaultFolderLauncher.launch(null) },
                onClearSafFolder = viewModel::clearDefaultSafTree,
                onSaveClientId = viewModel::saveCloudClientId,
                onConnectOAuth = { provider, clientId ->
                    viewModel.startCloudOAuth(context, provider, clientId)
                },
                onSaveWebDavAccount = viewModel::saveWebDavAccount,
                onTestConnection = viewModel::testCloudConnection,
                onDisconnect = viewModel::disconnectCloud,
                onOpenFolderPicker = viewModel::openCloudFolderPicker,
                onOpenGuide = { cloudGuideProvider = it },
                onRetryQueue = viewModel::retryAllCloudUploads,
                onClearFailedQueue = viewModel::clearFailedCloudUploads
            )

            // 4. Bộ nhớ cục bộ & Cache dịch
            SettingsCard(
                icon = Icons.Rounded.FolderCopy,
                title = "Bộ nhớ cục bộ & Cache",
                subtitle = "Lưu trữ trực tiếp trong bộ nhớ riêng của ứng dụng"
            ) {
                InfoRow(label = "Số thư mục tài liệu", value = "${state.storageStats.documentCount}")
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Dung lượng tài liệu",
                    value = FormatUtils.formatBytes(state.storageStats.totalBytes)
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Bản dịch lưu trong Cache",
                    value = "${state.translationCacheCount} mục"
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Cache xuất file PDF/CSV/TXT",
                    value = "${state.storageStats.exportCacheFileCount} file • ${FormatUtils.formatBytes(state.storageStats.exportCacheBytes)}"
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Cache giọng đọc AI",
                    value = "${state.storageStats.audioCacheFileCount} file • ${FormatUtils.formatBytes(state.storageStats.audioCacheBytes)}"
                )
                if (state.translationCacheCount > 0 ||
                    state.storageStats.exportCacheFileCount > 0 ||
                    state.storageStats.audioCacheFileCount > 0
                ) {
                    Spacer(modifier = Modifier.height(10.dp))
                    if (state.translationCacheCount > 0) {
                        OutlinedButton(
                            onClick = { viewModel.clearTranslationCache() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Xóa bộ nhớ đệm bản dịch")
                        }
                    }
                    if (state.storageStats.exportCacheFileCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.clearExportCache() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Dọn cache xuất file")
                        }
                    }
                    if (state.storageStats.audioCacheFileCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.clearAudioCache() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Dọn cache giọng đọc AI")
                        }
                    }
                }
            }

            // 4b. Sao lưu & Khôi phục dữ liệu (.zip Schema v3)
            SettingsCard(
                icon = Icons.Rounded.Backup,
                title = "Sao lưu & Khôi phục",
                subtitle = "Schema v3 (tương thích ngược v1 & v2) • Hỗ trợ mã hóa mật khẩu AES-256-GCM cho secrets & tùy chọn sao lưu đầy đủ Thư viện PDF/OCR"
            ) {
                val backupBusy = state.backupStatus is BackupStatusMessage.Exporting ||
                    state.backupStatus is BackupStatusMessage.Restoring
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Sao lưu đầy đủ Thư viện (PDF, ảnh & OCR)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = if (includeLibraryInBackup) {
                                "Gồm toàn bộ tài liệu PDF, ảnh trang và kết quả OCR. File .zip có thể lớn."
                            } else {
                                "Sao lưu nhẹ: Cài đặt + Từ vựng + Cache dịch (tạo nhanh, rất gọn nhẹ)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = includeLibraryInBackup,
                        onCheckedChange = { includeLibraryInBackup = it },
                        enabled = !backupBusy
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Bao gồm API Key & OAuth Token (nhạy cảm)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = when {
                                includeApiKeyInBackup && backupSecretsPassword.isNotEmpty() ->
                                    "Khối secrets sẽ được mã hóa AES-256-GCM (PBKDF2WithHmacSHA256) bằng mật khẩu bên dưới."
                                includeApiKeyInBackup ->
                                    "Khuyến nghị đặt mật khẩu bên dưới để mã hóa AES-256-GCM; nếu để trống sẽ lưu dạng thường!"
                                else ->
                                    "Mặc định tắt để bảo mật. Danh sách hãng AI & thư mục Cloud vẫn được sao lưu mà không lộ key/token."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (includeApiKeyInBackup && backupSecretsPassword.isEmpty()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = includeApiKeyInBackup,
                        onCheckedChange = { includeApiKeyInBackup = it },
                        enabled = !backupBusy
                    )
                }

                if (includeApiKeyInBackup) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = backupSecretsPassword,
                        onValueChange = { backupSecretsPassword = it },
                        label = { Text("Mật khẩu mã hóa secrets (khuyến nghị)") },
                        placeholder = { Text("AES-256-GCM / PBKDF2") },
                        singleLine = true,
                        enabled = !backupBusy,
                        visualTransformation = if (backupPasswordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { backupPasswordVisible = !backupPasswordVisible }) {
                                Icon(
                                    imageVector = if (backupPasswordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (backupPasswordVisible) "Ẩn mật khẩu" else "Hiện mật khẩu"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Định dạng: Schema v${BackupRestoreManager.CURRENT_SCHEMA_VERSION} • ${BackupRestoreManager.DEFAULT_AUTHOR}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            exportBackupLauncher.launch(
                                BackupRestoreManager.buildBackupFileName(fullLibrary = includeLibraryInBackup)
                            )
                        },
                        enabled = !backupBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (state.backupStatus is BackupStatusMessage.Exporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Đang xuất...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Backup,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Xuất .zip", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            restoreBackupLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                            )
                        },
                        enabled = !backupBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (state.backupStatus is BackupStatusMessage.Restoring) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Đang nhập...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Khôi phục", maxLines = 1)
                        }
                    }
                }

                when (val bStatus = state.backupStatus) {
                    is BackupStatusMessage.Success -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(isError = false, message = bStatus.message)
                    }
                    is BackupStatusMessage.Error -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(isError = true, message = bStatus.message)
                    }
                    else -> Unit
                }
            }

            // 5. Dữ liệu mẫu thử nhanh
            SettingsCard(
                icon = Icons.Rounded.AutoStories,
                title = "Dữ liệu mẫu thử nhanh",
                subtitle = "Tạo tài liệu tiếng Anh mẫu (2 trang PDF sắc nét) để kiểm thử OCR, Overlay, dịch và xuất file khi không có camera."
            ) {
                OutlinedButton(
                    onClick = { viewModel.createSampleDocument() },
                    enabled = !state.isCreatingSample,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isCreatingSample) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang tạo tài liệu mẫu...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Tạo tài liệu tiếng Anh mẫu")
                    }
                }
            }

            // 6. Cập nhật ứng dụng (In-App Update via GitHub Releases)
            SettingsCard(
                icon = Icons.Rounded.SystemUpdate,
                title = "Cập nhật ứng dụng",
                subtitle = "Cập nhật đè trực tiếp từ GitHub Releases — giữ nguyên toàn bộ tài liệu & từ vựng"
            ) {
                InfoRow(label = "Phiên bản hiện tại", value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                Spacer(modifier = Modifier.height(6.dp))
                InfoRow(label = "Cập nhật lúc", value = BuildConfig.BUILD_TIME_LABEL)
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Tự kiểm tra khi mở app",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Giãn cách tối thiểu 12 giờ giữa mỗi lần kiểm tra.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.autoCheckUpdates,
                        onCheckedChange = viewModel::setAutoCheckUpdates
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { viewModel.checkForUpdates() },
                    enabled = state.updateStatus !is UpdateStatusMessage.Checking,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.updateStatus is UpdateStatusMessage.Checking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang kiểm tra cập nhật...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Kiểm tra cập nhật")
                    }
                }

                when (val uStatus = state.updateStatus) {
                    is UpdateStatusMessage.UpToDate -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(isError = false, message = uStatus.message)
                    }
                    is UpdateStatusMessage.Error -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(isError = true, message = uStatus.message)
                    }
                    else -> Unit
                }
            }

            SettingsCard(
                icon = Icons.Rounded.Info,
                title = "Thông tin ứng dụng",
                subtitle = if (state.settings.englishStudyAddonEnabled) {
                    "SmartScan Reader — Công cụ quét tài liệu & học tiếng Anh"
                } else {
                    "SmartScan Reader — Quét, OCR & Quản lý tài liệu thông minh"
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.icon_preview_mrc_study),
                        contentDescription = "MrC PDF Study Icon",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SmartScan Reader",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Designed & Crafted by Nguyen Hoang Cuong",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Personal Edition",
                            style = MaterialTheme.typography.labelSmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                InfoRow(
                    label = "Phiên bản",
                    value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) • ${if (BuildConfig.HAS_OFFLINE_TRANSLATE) "Full Offline" else "Standard"}"
                )
                Spacer(modifier = Modifier.height(6.dp))
                InfoRow(label = "Cập nhật lúc", value = BuildConfig.BUILD_TIME_LABEL)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    state.availableUpdate?.let { updateInfo ->
        UpdateAvailableDialog(
            updateInfo = updateInfo,
            downloadState = state.updateDownloadState,
            onStartDownload = { viewModel.startUpdateDownload() },
            onCancelDownload = { viewModel.cancelUpdateDownload() },
            onDismiss = { viewModel.dismissUpdateDialog() },
            onShowMessage = { viewModel.showStatusMessage(it) }
        )
    }

    state.pendingRestoreInspection?.let { inspection ->
        var restorePasswordDraft by remember(inspection) { mutableStateOf("") }
        var showRestorePw by remember(inspection) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { viewModel.cancelPendingEncryptedRestore() },
            title = { Text("Khôi phục bản sao lưu mã hóa") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = buildString {
                            append("Schema v${inspection.schemaVersion}: ${inspection.vocabCount} từ vựng, ${inspection.translationCacheCount} cache dịch")
                            if (inspection.includesLibrary) {
                                append(", ${inspection.documentCount} tài liệu (${inspection.pageCount} trang)")
                            }
                            append(". Khối API Key/OAuth Token đã được mã hóa AES-256-GCM.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = restorePasswordDraft,
                        onValueChange = { restorePasswordDraft = it },
                        label = { Text("Mật khẩu giải mã") },
                        singleLine = true,
                        visualTransformation = if (showRestorePw) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showRestorePw = !showRestorePw }) {
                                Icon(
                                    imageVector = if (showRestorePw) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showRestorePw) "Ẩn mật khẩu" else "Hiện mật khẩu"
                                )
                            }
                        },
                        isError = !state.pendingRestorePasswordError.isNullOrBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    state.pendingRestorePasswordError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            viewModel.confirmEncryptedRestore(
                                password = null,
                                restoreSecrets = false,
                                inputStreamProvider = { uri -> context.contentResolver.openInputStream(uri) }
                            )
                        }
                    ) {
                        Text("Bỏ qua Key")
                    }
                    TextButton(onClick = { viewModel.cancelPendingEncryptedRestore() }) {
                        Text("Hủy")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmEncryptedRestore(
                            password = restorePasswordDraft,
                            restoreSecrets = true,
                            inputStreamProvider = { uri -> context.contentResolver.openInputStream(uri) }
                        )
                    }
                ) {
                    Text("Giải mã & Khôi phục")
                }
            }
        )
    }

    if (showAddProviderSheet) {
        val currentConfig = editingProvider
        val initialKey by produceState<String?>(
            initialValue = if (currentConfig == null) "" else null,
            key1 = currentConfig?.id,
            key2 = currentConfig?.encryptedApiKey
        ) {
            value = currentConfig?.let { viewModel.decryptProviderKeyAsync(it.encryptedApiKey) }.orEmpty()
        }
        initialKey?.let { resolvedKey ->
            AiProviderEditorSheet(
                initialConfig = currentConfig,
                initialPlainApiKey = resolvedKey,
                loadedModels = state.providerModels,
                isLoadingModels = state.isLoadingProviderModels,
                modelsError = state.providerModelsError,
                checkStatus = state.providerCheckStatus,
                onLoadModels = { cfg, rawKey -> viewModel.loadModelsForProvider(cfg, rawKey) },
                onTestConnection = { cfg, rawKey -> viewModel.testProviderConnection(cfg, rawKey) },
                onOpenKeyGuide = { guideType -> keyGuideProviderType = guideType },
                onProviderTypeChanged = { viewModel.resetProviderEditorState() },
                onSave = { cfg, rawKey ->
                    viewModel.saveAiProvider(cfg, rawKey)
                    showAddProviderSheet = false
                    editingProvider = null
                },
                onDismiss = {
                    showAddProviderSheet = false
                    editingProvider = null
                }
            )
        }
    }

    keyGuideProviderType?.let { guideType ->
        AiKeyGuideSheet(
            providerType = guideType,
            onDismiss = { keyGuideProviderType = null },
            onMessage = { viewModel.showStatusMessage(it) }
        )
    }

    cloudGuideProvider?.let { cloudType ->
        CloudOAuthGuideSheet(
            provider = cloudType,
            onDismiss = { cloudGuideProvider = null },
            onMessage = { viewModel.showStatusMessage(it) }
        )
    }

    state.folderPickerProvider?.let { pickerProvider ->
        CloudFolderPickerDialog(
            provider = pickerProvider,
            folders = state.folderPickerItems,
            currentFolderId = state.settings.cloudAccountFor(pickerProvider).defaultFolderId,
            isLoading = state.isLoadingCloudFolders,
            errorMessage = state.cloudFoldersError,
            onSelectFolder = { folder -> viewModel.selectCloudDefaultFolder(pickerProvider, folder) },
            onCreateFolder = { name -> viewModel.createCloudFolderAndSelect(pickerProvider, name) },
            onRefresh = { viewModel.refreshCloudFolders(pickerProvider) },
            onDismiss = { viewModel.dismissCloudFolderPicker() }
        )
    }

    if (showExportAiDialog) {
        ExportAiConfigDialog(
            onExportFile = { pw ->
                showExportAiDialog = false
                viewModel.prepareAiConfigExportForSaf(pw) { fileName ->
                    exportAiConfigLauncher.launch(fileName)
                }
            },
            onCopyJson = { pw ->
                scope.launch {
                    viewModel.buildExportedAiConfigJsonAsync(pw)
                        .onSuccess { jsonText ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("SmartScan AI Config", jsonText))
                            viewModel.showStatusMessage(
                                if (!pw.isNullOrEmpty()) "Đã sao chép JSON mã hóa AES-256-GCM" else "Đã sao chép JSON cấu hình AI"
                            )
                            showExportAiDialog = false
                        }
                        .onFailure { err ->
                            viewModel.showStatusMessage(err.message ?: "Không thể xuất JSON.")
                        }
                }
            },
            onDismiss = { showExportAiDialog = false }
        )
    }

    if (showImportAiDialog) {
        ImportAiConfigDialog(
            initialRawJson = importedJsonDraft,
            onPickFile = {
                showImportAiDialog = false
                importAiConfigLauncher.launch(
                    arrayOf("application/json", "text/plain", "application/octet-stream")
                )
            },
            onInspect = { raw -> viewModel.inspectAiConfigJson(raw) },
            onImportConfirm = { raw, pw, replace ->
                viewModel.importAiConfigJson(raw, pw, replace)
            },
            onDismiss = { showImportAiDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskRoutingSelectorRow(
    label: String,
    selectedId: String,
    providers: List<AiProviderConfig>,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = selectedId.isBlank(),
                onClick = { onSelect("") },
                label = { Text("Tự động / Mặc định", style = MaterialTheme.typography.labelSmall) }
            )
            providers.forEach { p ->
                FilterChip(
                    selected = selectedId == p.id,
                    onClick = { onSelect(p.id) },
                    label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }
}

@Composable
private fun StatusBanner(
    isError: Boolean,
    message: String
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

@Composable
internal fun SettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: (@Composable () -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (content != null) {
                Spacer(modifier = Modifier.height(14.dp))
                content()
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
