package com.smartscan.reader.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.ai.ImportInspection
import kotlinx.coroutines.launch

/**
 * Dialog xuất bộ cấu hình đa AI API (.json qua SAF hoặc sao chép chuỗi JSON),
 * tùy chọn đặt mật khẩu mã hóa AES-256-GCM (PBKDF2WithHmacSHA256).
 */
@Composable
fun ExportAiConfigDialog(
    onExportFile: (password: String?) -> Unit,
    onCopyJson: (password: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var usePassword by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    fun validatePassword(): String? {
        if (!usePassword) return null
        if (password.length < 4) {
            errorText = "Mật khẩu mã hóa nên dài tối thiểu 4 ký tự."
            return "__INVALID__"
        }
        if (password != confirmPassword) {
            errorText = "Mật khẩu xác nhận không khớp."
            return "__INVALID__"
        }
        errorText = null
        return password
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Xuất bộ API Key") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Chuyển toàn bộ danh sách AI Provider & Key sang máy khác dạng file .json hoặc chuỗi văn bản.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(checked = usePassword, onCheckedChange = { usePassword = it })
                    Text(
                        text = "Mã hóa bằng mật khẩu (AES-256-GCM)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (usePassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorText = null
                        },
                        label = { Text("Mật khẩu bảo vệ") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            errorText = null
                        },
                        label = { Text("Nhập lại mật khẩu") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        text = "Cảnh báo: JSON không mã hóa sẽ chứa trực tiếp API Key — chỉ lưu ở nơi an toàn!",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val pw = validatePassword()
                    if (pw != "__INVALID__") onExportFile(pw)
                }
            ) {
                Text("Lưu .json")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val pw = validatePassword()
                        if (pw != "__INVALID__") onCopyJson(pw)
                    }
                ) {
                    Text("Sao chép")
                }
                TextButton(onClick = onDismiss) {
                    Text("Đóng")
                }
            }
        }
    )
}

/**
 * Dialog nhập bộ cấu hình AI API từ file .json (SAF) hoặc dán trực tiếp chuỗi JSON.
 * Tự nhận diện gói mã hóa AES-256 để hỏi mật khẩu giải mã, hỗ trợ Gộp hoặc Thay thế.
 */
@Composable
fun ImportAiConfigDialog(
    initialRawJson: String,
    onPickFile: () -> Unit,
    onInspect: (String) -> Result<ImportInspection>,
    onImportConfirm: suspend (rawJson: String, password: String?, replaceExisting: Boolean) -> Result<String>,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var jsonDraft by remember(initialRawJson) { mutableStateOf(initialRawJson) }
    var password by remember { mutableStateOf("") }
    var replaceExisting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    val inspection = remember(jsonDraft) {
        if (jsonDraft.isBlank()) null else onInspect(jsonDraft).getOrNull()
    }
    val requiresPassword = inspection?.isEncrypted == true

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text("Nhập bộ API Key") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPickFile,
                    enabled = !isImporting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Chọn file .json từ thiết bị")
                }
                OutlinedTextField(
                    value = jsonDraft,
                    onValueChange = {
                        jsonDraft = it
                        errorText = null
                    },
                    label = { Text("Hoặc dán chuỗi JSON cấu hình tại đây") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                if (inspection != null) {
                    Text(
                        text = if (requiresPassword) {
                            "Đã phát hiện gói cấu hình mã hóa AES-256-GCM — vui lòng nhập mật khẩu."
                        } else {
                            "Đã nhận diện JSON gồm ${inspection.providerCount ?: 0} AI Provider."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (requiresPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorText = null
                        },
                        label = { Text("Mật khẩu giải mã") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                ) {
                    Checkbox(checked = replaceExisting, onCheckedChange = { replaceExisting = it })
                    Text(
                        text = if (replaceExisting) {
                            "Thay thế toàn bộ danh sách hiện có"
                        } else {
                            "Gộp thêm (giữ nguyên các key cũ)"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isImporting) return@Button
                    errorText = null
                    isImporting = true
                    scope.launch {
                        val res = onImportConfirm(
                            jsonDraft,
                            if (requiresPassword) password else null,
                            replaceExisting
                        )
                        isImporting = false
                        res.onSuccess { onDismiss() }
                            .onFailure { err -> errorText = err.message ?: "Nhập cấu hình thất bại." }
                    }
                },
                enabled = jsonDraft.isNotBlank() && !isImporting
            ) {
                if (isImporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Đang nhập...")
                } else {
                    Text("Nhập ngay")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isImporting) {
                Text("Đóng")
            }
        }
    )
}
