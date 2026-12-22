package com.smartscan.reader.ui.viewer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

enum class InsertPageSource {
    GALLERY_IMAGES,
    CAMERA_SCAN,
    OTHER_PDF
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsertPagesSheet(
    currentPageIndex: Int,
    totalPages: Int,
    onSelectSource: (insertIndex: Int, source: InsertPageSource, cropAfterInsert: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var insertBefore by remember { mutableStateOf(false) }
    var cropAfterGalleryInsert by remember { mutableStateOf(true) }
    val safePageNum = (currentPageIndex + 1).coerceIn(1, totalPages.coerceAtLeast(1))
    val targetInsertIndex = if (insertBefore) {
        currentPageIndex.coerceIn(0, totalPages)
    } else {
        (currentPageIndex + 1).coerceIn(0, totalPages)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Chèn trang vào tài liệu",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Chọn vị trí so với trang đang xem (Trang $safePageNum / $totalPages):",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = insertBefore,
                    onClick = { insertBefore = true },
                    label = { Text("Trước trang $safePageNum") },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = !insertBefore,
                    onClick = { insertBefore = false },
                    label = { Text("Sau trang $safePageNum") },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { cropAfterGalleryInsert = !cropAfterGalleryInsert }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Crop,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cắt 4 góc ngay sau khi chèn ảnh thư viện",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Mở nhanh trình cắt phối cảnh cho ảnh mới chèn (hoặc cắt lại bất kỳ lúc nào)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cropAfterGalleryInsert,
                        onCheckedChange = { cropAfterGalleryInsert = it }
                    )
                }
            }

            InsertOptionRow(
                icon = Icons.Rounded.PhotoLibrary,
                title = "Chọn ảnh từ thư viện",
                subtitle = "Chèn 1 hoặc nhiều ảnh vào đúng vị trí đã chọn",
                onClick = { onSelectSource(targetInsertIndex, InsertPageSource.GALLERY_IMAGES, cropAfterGalleryInsert) }
            )
            InsertOptionRow(
                icon = Icons.Rounded.CameraAlt,
                title = "Quét trang mới",
                subtitle = "Mở máy quét ML Kit để chụp và chèn ngay",
                onClick = { onSelectSource(targetInsertIndex, InsertPageSource.CAMERA_SCAN, false) }
            )
            InsertOptionRow(
                icon = Icons.Rounded.PictureAsPdf,
                title = "Chèn từ file PDF khác",
                subtitle = "Tự chuyển toàn bộ trang của file PDF được chọn",
                onClick = { onSelectSource(targetInsertIndex, InsertPageSource.OTHER_PDF, false) }
            )
        }
    }
}

@Composable
private fun InsertOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
