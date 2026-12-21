package com.smartscan.reader.domain.cloud

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SafSaveResult(
    val uriString: String,
    val fileName: String,
    val folderLabel: String,
    val sizeBytes: Long
)

/**
 * Lớp 1 — Lưu trữ ngoài qua Android Storage Access Framework (SAF):
 * - Lưu bền vững quyền thư mục mặc định (`ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission`)
 *   để xuất PDF 1 chạm mà không cần hỏi lại.
 * - Ghi file qua `ACTION_CREATE_DOCUMENT` vào bất kỳ DocumentProvider nào đã cài trên máy
 *   (Google Drive, OneDrive, Dropbox, bộ nhớ máy) mà không cần OAuth.
 */
class SafStorageConnector(
    private val context: Context
) {
    fun takePersistableTreePermission(treeUri: Uri): Result<String> = runCatching {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, flags)
        getTreeDisplayName(treeUri)
    }

    fun releasePersistableTreePermission(treeUriString: String) {
        if (treeUriString.isBlank()) return
        runCatching {
            val uri = Uri.parse(treeUriString)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(uri, flags)
        }
    }

    fun hasValidTreePermission(treeUriString: String): Boolean {
        if (treeUriString.isBlank()) return false
        val target = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == target && perm.isWritePermission
        }
    }

    fun getTreeDisplayName(treeUri: Uri): String {
        val resolver = context.contentResolver
        runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            resolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        val last = treeUri.lastPathSegment.orEmpty().substringAfter(':').substringAfterLast('/')
        return last.ifBlank { "Thư mục đã chọn" }
    }

    suspend fun saveFileToTreeUri(
        treeUriString: String,
        sourceFile: File,
        desiredFileName: String,
        mimeType: String = "application/pdf"
    ): Result<SafSaveResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(treeUriString.isNotBlank()) { "Chưa chọn thư mục lưu mặc định trên thiết bị." }
            require(sourceFile.exists() && sourceFile.length() > 0L) {
                "Không tìm thấy tệp PDF nguồn để lưu."
            }
            val treeUri = Uri.parse(treeUriString)
            require(hasValidTreePermission(treeUriString)) {
                "Quyền ghi vào thư mục mặc định đã hết hạn. Vui lòng chọn lại thư mục trong Cài đặt."
            }

            val resolver = context.contentResolver
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val existingNames = listChildDisplayNames(treeUri, treeDocId)
            val safeDesired = if (mimeType.equals("application/pdf", ignoreCase = true)) {
                CloudFileNameHelper.buildSafePdfFileName(desiredFileName)
            } else {
                CloudFileNameHelper.buildSafeFileName(desiredFileName)
            }
            val uniqueName = CloudFileNameHelper.resolveUniqueFileName(safeDesired, existingNames)

            val createdUri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, uniqueName)
                ?: error("Không thể tạo tệp \"$uniqueName\" trong thư mục đã chọn.")

            try {
                resolver.openOutputStream(createdUri, "w")?.use { output ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    output.flush()
                } ?: error("Không mở được luồng ghi cho \"$uniqueName\".")
            } catch (e: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
                throw e
            }

            SafSaveResult(
                uriString = createdUri.toString(),
                fileName = uniqueName,
                folderLabel = getTreeDisplayName(treeUri),
                sizeBytes = sourceFile.length()
            )
        }
    }

    suspend fun writeFileToDocumentUri(
        targetUri: Uri,
        sourceFile: File
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourceFile.exists() && sourceFile.length() > 0L) {
                "Không tìm thấy tệp nguồn để lưu."
            }
            val resolver = context.contentResolver
            val wroteWithRwt = try {
                resolver.openOutputStream(targetUri, "rwt")?.use { output ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    output.flush()
                    true
                } ?: false
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: UnsupportedOperationException) {
                false
            }
            if (!wroteWithRwt) {
                val pfd = resolver.openFileDescriptor(targetUri, "w")
                    ?: error("Không thể ghi dữ liệu vào tệp đã chọn.")
                pfd.use { descriptor ->
                    java.io.FileOutputStream(descriptor.fileDescriptor).use { output ->
                        runCatching { output.channel.truncate(0L) }
                        sourceFile.inputStream().use { input ->
                            input.copyTo(output)
                        }
                        output.flush()
                    }
                }
            }
            sourceFile.length()
        }
    }

    private fun listChildDisplayNames(treeUri: Uri, treeDocId: String): Set<String> {
        val names = mutableSetOf<String>()
        runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { names += it }
                }
            }
        }
        return names
    }
}
