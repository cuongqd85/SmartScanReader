package com.smartscan.reader.ui.viewer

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.domain.scanner.PageRangeParser

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitDocumentDialog(
    sourceTitle: String,
    pages: List<PageEntity>,
    currentPageIndex: Int,
    onConfirm: (selectedIndices: List<Int>, newTitle: String, removeFromSource: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val totalPages = pages.size
    var selectedIndices by remember(pages.size, currentPageIndex) {
        mutableStateOf(setOf(currentPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))))
    }
    var rangeInput by remember(pages.size, currentPageIndex) {
        mutableStateOf(PageRangeParser.formatZeroBasedIndices(selectedIndices))
    }
    var rangeError by remember { mutableStateOf<String?>(null) }
    var newTitle by remember(sourceTitle) {
        mutableStateOf("$sourceTitle (Tách)")
    }
    var removeFromSource by remember { mutableStateOf(false) }

    val canRemoveFromSource = totalPages > 1 && selectedIndices.size < totalPages

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tách trang PDF") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Chọn các trang cần tách hoặc nhập khoảng trang (ví dụ: 1-3, 5).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = rangeInput,
                    onValueChange = { raw ->
                        rangeInput = raw
                        if (raw.isBlank()) {
                            selectedIndices = emptySet()
                            rangeError = null
                        } else {
                            PageRangeParser.parseToZeroBasedIndices(raw, totalPages)
                                .onSuccess { parsed ->
                                    selectedIndices = parsed.toSet()
                                    rangeError = null
                                }
                                .onFailure { err ->
                                    rangeError = err.message
                                }
                        }
                    },
                    label = { Text("Khoảng trang (1–$totalPages)") },
                    singleLine = true,
                    isError = rangeError != null,
                    supportingText = rangeError?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth()
                )

                if (totalPages <= 30) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        for (idx in pages.indices) {
                            val checked = idx in selectedIndices
                            FilterChip(
                                selected = checked,
                                onClick = {
                                    val next = if (checked) {
                                        selectedIndices - idx
                                    } else {
                                        selectedIndices + idx
                                    }
                                    selectedIndices = next
                                    rangeInput = PageRangeParser.formatZeroBasedIndices(next)
                                    rangeError = null
                                },
                                label = { Text("${idx + 1}") }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("Tên tài liệu mới") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Xóa trang đã tách khỏi bản gốc",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = if (totalPages <= 1) {
                                "Cần ít nhất 2 trang để xóa khỏi tài liệu gốc."
                            } else if (selectedIndices.size >= totalPages && selectedIndices.isNotEmpty()) {
                                "Phải chừa lại ít nhất 1 trang ở bản gốc."
                            } else {
                                "Mặc định giữ nguyên bản gốc."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = removeFromSource && canRemoveFromSource,
                        enabled = canRemoveFromSource,
                        onCheckedChange = { removeFromSource = it }
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Đã chọn ${selectedIndices.size} / $totalPages trang.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            Button(
                enabled = rangeError == null && selectedIndices.isNotEmpty(),
                onClick = {
                    onConfirm(
                        selectedIndices.sorted(),
                        newTitle.trim(),
                        removeFromSource && canRemoveFromSource
                    )
                }
            ) {
                Text("Tách PDF")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}
