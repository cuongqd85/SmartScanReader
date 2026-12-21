package com.smartscan.reader.ui.settings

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
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.branding.AppIconManager
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.scanner.PageFilter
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
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var apiKeyDraft by remember { mutableStateOf("") }
    var modelDraft by remember { mutableStateOf(SettingsDataStore.DEFAULT_GEMINI_MODEL) }
    var aiVoiceModelDraft by remember { mutableStateOf(SettingsDataStore.DEFAULT_AI_VOICE_MODEL) }
    var aiVoiceEndpointDraft by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var includeApiKeyInBackup by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(
                outputStreamProvider = { context.contentResolver.openOutputStream(uri) },
                includeApiKey = includeApiKeyInBackup
            )
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackup(
                inputStreamProvider = { context.contentResolver.openInputStream(uri) }
            )
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats()
        viewModel.refreshOfflineModelStatus()
        viewModel.refreshTtsStatus()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshTtsStatus()
    }

    LaunchedEffect(
        state.settings.geminiApiKey,
        state.settings.geminiModel,
        state.settings.aiVoiceModel,
        state.settings.aiVoiceEndpoint
    ) {
        apiKeyDraft = state.settings.geminiApiKey
        modelDraft = state.settings.geminiModel
        aiVoiceModelDraft = state.settings.aiVoiceModel
        aiVoiceEndpointDraft = state.settings.aiVoiceEndpoint
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeStatusMessage()
    }

    val hasUnsavedChanges = apiKeyDraft.trim() != state.settings.geminiApiKey ||
        SettingsDataStore.sanitizeModelName(modelDraft) != state.settings.geminiModel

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
                                        val res = AppIconManager.applyIcon(context, iconOption)
                                        viewModel.setAppIconOption(
                                            option = iconOption,
                                            appliedOk = res.isSuccess,
                                            errorMessage = res.exceptionOrNull()?.message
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

            // 1. OCR & Gemini API (BYOK)
            SettingsCard(
                icon = Icons.Rounded.AutoAwesome,
                title = "OCR & Gemini API (BYOK)",
                subtitle = "API Key được lưu cục bộ trên máy, không gửi đi nơi nào khác ngoài Gemini API."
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
                        RadioButton(
                            selected = selected,
                            onClick = null
                        )
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (state.settings.defaultOcrMode == OcrMode.GEMINI_PRO && !state.settings.hasGeminiApiKey) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Bạn đang chọn AI OCR Pro nhưng chưa lưu Gemini API Key. Hãy nhập key bên dưới.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    label = { Text("Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (showApiKey) "Ẩn API Key" else "Hiện API Key"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        label = { Text("Gemini Model") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { viewModel.loadAvailableModels(apiKeyDraft) },
                    enabled = !state.isLoadingModels && apiKeyDraft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isLoadingModels) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang tải danh sách Model...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Tải danh sách Model")
                    }
                }

                state.modelsLoadError?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
                    StatusBanner(isError = true, message = err)
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (state.availableModels.isNotEmpty()) {
                    Text(
                        text = "Model còn hoạt động của Key (${state.availableModels.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.availableModels.take(12).forEach { modelInfo ->
                            FilterChip(
                                selected = SettingsDataStore.sanitizeModelName(modelDraft) == modelInfo.id,
                                onClick = { modelDraft = modelInfo.id },
                                label = {
                                    Text(
                                        text = modelInfo.id,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Gợi ý mặc định (bấm \"Tải danh sách Model\" để lấy danh sách sống từ Key)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SettingsDataStore.PRESET_GEMINI_MODELS.forEach { preset ->
                            FilterChip(
                                selected = SettingsDataStore.sanitizeModelName(modelDraft) == preset,
                                onClick = { modelDraft = preset },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.saveGeminiConfig(apiKeyDraft, modelDraft) },
                        enabled = hasUnsavedChanges || apiKeyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Lưu cấu hình")
                    }
                    OutlinedButton(
                        onClick = { viewModel.testGeminiConnection(apiKeyDraft, modelDraft) },
                        enabled = state.keyCheckStatus !is KeyCheckStatus.Checking && apiKeyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (state.keyCheckStatus is KeyCheckStatus.Checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Đang thử...")
                        } else {
                            Text("Kiểm tra Key")
                        }
                    }
                }

                if (state.settings.hasGeminiApiKey) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                apiKeyDraft = ""
                                viewModel.clearGeminiApiKey()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Xóa API Key", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                when (val status = state.keyCheckStatus) {
                    is KeyCheckStatus.Success -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(
                            isError = false,
                            message = status.message
                        )
                    }
                    is KeyCheckStatus.Error -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(
                            isError = true,
                            message = status.message
                        )
                    }
                    else -> Unit
                }
            }

            // 2. Reader & TTS (hỗ trợ chọn Engine trên Android 11-16 / HyperOS)
            SettingsCard(
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                title = "Hiển thị Reader & Đọc TTS",
                subtitle = "Cỡ chữ mặc định, tốc độ, giọng tiếng Anh và quản lý TTS Engine hệ thống"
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
                    if (!state.settings.hasGeminiApiKey && state.settings.aiVoiceEndpoint.isBlank()) {
                        StatusBanner(
                            isError = true,
                            message = "Chưa nhập Gemini API Key. Các câu đã lưu cache vẫn phát offline; câu mới sẽ tự về giọng đọc thiết bị."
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
                            text = "Tự động đặt tên file sau khi quét",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Đọc dòng tiêu đề trang 1 kèm ngày tháng (dd-MM-yyyy), có thể đổi tên lại nhanh.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.autoNameAfterScan,
                        onCheckedChange = viewModel::setAutoNameAfterScan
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

            // 3. Dịch Offline Anh – Việt (ML Kit)
            SettingsCard(
                icon = Icons.Rounded.Translate,
                title = "Dịch Offline Anh – Việt (ML Kit)",
                subtitle = "Tự động dùng khi không có Gemini API Key hoặc mất kết nối mạng (~30 MB)."
            ) {
                val modelStatusLabel = when (state.offlineModelState) {
                    OfflineModelState.DOWNLOADED -> "Đã tải sẵn sàng trên máy"
                    OfflineModelState.NOT_DOWNLOADED -> "Chưa tải gói ngôn ngữ"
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

            // 4b. Sao lưu & Khôi phục dữ liệu (.zip)
            SettingsCard(
                icon = Icons.Rounded.Backup,
                title = "Sao lưu & Khôi phục",
                subtitle = "Xuất/nhập gói .zip gồm từ vựng Flashcard, lịch ôn tập, cache bản dịch và cài đặt"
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
                            text = "Bao gồm Gemini API Key",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = if (includeApiKeyInBackup) {
                                "Cảnh báo: file sao lưu sẽ chứa API Key của bạn — hãy giữ file riêng tư."
                            } else {
                                "Mặc định tắt để đảm bảo bảo mật khi lưu trữ hoặc chia sẻ file .zip."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (includeApiKeyInBackup) {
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

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            exportBackupLauncher.launch(BackupRestoreManager.buildBackupFileName())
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
                subtitle = "SmartScan Reader — Công cụ quét tài liệu & đọc tiếng Anh"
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
                InfoRow(label = "Phiên bản", value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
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
            onDismiss = { viewModel.dismissUpdateDialog() },
            onShowMessage = { viewModel.showStatusMessage(it) }
        )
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
private fun SettingsCard(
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
