package com.smartscan.reader.domain.share

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.smartscan.reader.domain.scanner.DefaultPageQualityAnalyzer
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageQualityResult
import com.smartscan.reader.domain.scanner.PageQualityAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

data class SharedImageItem(
    val id: String,
    val file: File,
    val displayName: String,
    val rotationDegrees: Int = 0,
    val quality: ImageQualityResult? = null
)

sealed interface IncomingSharePayload {
    data class Images(
        val sessionId: String,
        val items: List<SharedImageItem>,
        val skippedCount: Int = 0
    ) : IncomingSharePayload

    data class Pdf(
        val sessionId: String,
        val file: File,
        val title: String
    ) : IncomingSharePayload

    data class Error(val message: String) : IncomingSharePayload
}

/**
 * Các hàm thuần Kotlin kiểm tra, làm sạch tên file & chống xử lý trùng Share Intent (dễ unit test trên JVM).
 */
object IncomingShareValidator {
    const val MAX_FILE_BYTES: Long = 100L * 1024L * 1024L // 100 MB
    const val MAX_IMAGE_COUNT: Int = 50

    private val SUPPORTED_ACTIONS = setOf(
        Intent.ACTION_SEND,
        Intent.ACTION_SEND_MULTIPLE,
        Intent.ACTION_VIEW
    )

    fun isShareAction(action: String?): Boolean {
        return action in SUPPORTED_ACTIONS
    }

    fun isPdfMimeOrName(mimeType: String?, fileName: String?): Boolean {
        if (mimeType?.equals("application/pdf", ignoreCase = true) == true) return true
        return fileName?.endsWith(".pdf", ignoreCase = true) == true
    }

    fun isImageMimeOrName(mimeType: String?, fileName: String?): Boolean {
        if (mimeType?.startsWith("image/", ignoreCase = true) == true) return true
        val lower = fileName?.lowercase().orEmpty()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".bmp")
    }

    fun validateCopiedFile(sizeBytes: Long): Result<Unit> = when {
        sizeBytes <= 0L -> Result.failure(IllegalArgumentException("Tệp chia sẻ rỗng hoặc không đọc được."))
        sizeBytes > MAX_FILE_BYTES -> Result.failure(
            IllegalArgumentException("Tệp quá lớn (> 100 MB). Hãy chia nhỏ trước khi nhập.")
        )
        else -> Result.success(Unit)
    }

    fun sanitizeDisplayTitle(rawName: String?, fallback: String = "Tài liệu chia sẻ"): String {
        val cleaned = rawName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.replace(Regex("""\.(pdf|jpe?g|png|webp|bmp)$""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            .orEmpty()
        return cleaned.take(80).ifEmpty { fallback }
    }

    fun copyStreamWithLimit(
        input: InputStream,
        targetFile: File,
        maxBytes: Long = MAX_FILE_BYTES
    ): Result<Long> = runCatching {
        targetFile.parentFile?.mkdirs()
        var total = 0L
        val buffer = ByteArray(16 * 1024)
        FileOutputStream(targetFile).use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Tệp quá lớn (> ${maxBytes / (1024 * 1024)} MB).")
                }
                out.write(buffer, 0, read)
            }
            out.flush()
        }
        validateCopiedFile(total).getOrThrow()
        total
    }.onFailure {
        targetFile.delete()
    }

    fun buildIntentFingerprint(action: String?, mimeType: String?, dataString: String?, clipItems: List<String>): String? {
        if (!isShareAction(action)) return null
        val payload = buildString {
            append(action.orEmpty()).append('|')
            append(mimeType.orEmpty()).append('|')
            append(dataString.orEmpty()).append('|')
            append(clipItems.joinToString(","))
        }
        return if (dataString.isNullOrBlank() && clipItems.isEmpty()) null else payload
    }
}

class IncomingShareHandler(
    private val context: Context,
    private val qualityAnalyzer: PageQualityAnalyzer = DefaultPageQualityAnalyzer
) {
    private val sharesRootDir: File
        get() = File(context.cacheDir, "incoming_shares").apply { mkdirs() }

    suspend fun handleIntent(intent: Intent?): IncomingSharePayload? = withContext(Dispatchers.IO) {
        val safeIntent = intent ?: return@withContext null
        val action = safeIntent.action ?: return@withContext null
        if (!IncomingShareValidator.isShareAction(action)) return@withContext null

        val mimeType = safeIntent.type ?: runCatching {
            safeIntent.data?.let { context.contentResolver.getType(it) }
        }.getOrNull()

        val uris = extractUris(safeIntent)
        if (uris.isEmpty()) {
            return@withContext null
        }

        val sessionId = UUID.randomUUID().toString()
        val sessionDir = File(sharesRootDir, sessionId).apply { mkdirs() }
        val resolver = context.contentResolver

        val firstName = resolveDisplayName(resolver, uris.first())
        val firstMime = mimeType?.takeUnless { it == "*/*" } ?: runCatching {
            resolver.getType(uris.first())
        }.getOrNull()

        if ((action == Intent.ACTION_SEND || action == Intent.ACTION_VIEW) &&
            uris.size == 1 &&
            IncomingShareValidator.isPdfMimeOrName(firstMime, firstName)
        ) {
            val targetPdf = File(sessionDir, "shared.pdf")
            val copyResult = runCatching {
                resolver.openInputStream(uris.first())?.use { input ->
                    IncomingShareValidator.copyStreamWithLimit(input, targetPdf).getOrThrow()
                } ?: error("Không thể mở tệp PDF chia sẻ.")
            }
            return@withContext copyResult.fold(
                onSuccess = {
                    IncomingSharePayload.Pdf(
                        sessionId = sessionId,
                        file = targetPdf,
                        title = IncomingShareValidator.sanitizeDisplayTitle(firstName, "Tài liệu PDF chia sẻ")
                    )
                },
                onFailure = { err ->
                    sessionDir.deleteRecursively()
                    IncomingSharePayload.Error(err.message ?: "Không thể nhận tệp PDF chia sẻ.")
                }
            )
        }

        // Xử lý danh sách ảnh (1 hoặc nhiều ảnh)
        val limitedUris = uris.take(IncomingShareValidator.MAX_IMAGE_COUNT)
        var skipped = (uris.size - limitedUris.size).coerceAtLeast(0)
        val items = mutableListOf<SharedImageItem>()

        limitedUris.forEachIndexed { idx, uri ->
            val name = resolveDisplayName(resolver, uri) ?: "Trang ${idx + 1}"
            val itemMime = runCatching { resolver.getType(uri) }.getOrNull() ?: mimeType
            if (!IncomingShareValidator.isImageMimeOrName(itemMime, name)) {
                skipped++
                return@forEachIndexed
            }
            val itemId = UUID.randomUUID().toString()
            val ext = resolveImageExtension(name, itemMime)
            val targetFile = File(sessionDir, "$itemId.$ext")
            val copied = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    IncomingShareValidator.copyStreamWithLimit(input, targetFile).getOrThrow()
                } ?: error("Không thể đọc ảnh")
            }
            if (copied.isSuccess && targetFile.exists()) {
                val quality = qualityAnalyzer.analyzeFile(targetFile)
                items += SharedImageItem(
                    id = itemId,
                    file = targetFile,
                    displayName = IncomingShareValidator.sanitizeDisplayTitle(name, "Trang ${idx + 1}"),
                    quality = quality
                )
            } else {
                targetFile.delete()
                skipped++
            }
        }

        if (items.isEmpty()) {
            sessionDir.deleteRecursively()
            IncomingSharePayload.Error("Không đọc được hình ảnh hoặc PDF hợp lệ từ nội dung chia sẻ.")
        } else {
            IncomingSharePayload.Images(
                sessionId = sessionId,
                items = items,
                skippedCount = skipped
            )
        }
    }

    suspend fun rotateSharedImage(item: SharedImageItem, clockwise: Boolean = true): SharedImageItem =
        withContext(Dispatchers.IO) {
            runCatching {
                ImageFilterProcessor.rotateImageFile(item.file, item.file, clockwise = clockwise)
                val newRotation = ((item.rotationDegrees + if (clockwise) 90 else -90) % 360 + 360) % 360
                val quality = qualityAnalyzer.analyzeFile(item.file) ?: item.quality
                item.copy(rotationDegrees = newRotation, quality = quality)
            }.getOrDefault(item)
        }

    fun cleanupSession(sessionId: String) {
        if (sessionId.isBlank()) return
        runCatching {
            File(sharesRootDir, sessionId).deleteRecursively()
        }
    }

    fun cleanupStaleSessions(maxAgeMillis: Long = 24L * 60L * 60L * 1000L) {
        runCatching {
            val cutoff = System.currentTimeMillis() - maxAgeMillis
            sharesRootDir.listFiles()?.forEach { dir ->
                if (dir.isDirectory && dir.lastModified() < cutoff) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    private fun extractUris(intent: Intent): List<Uri> {
        val result = linkedSetOf<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { result.add(it) }
            }
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) result.add(streamUri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.filterNotNull()?.forEach { result.add(it) }
            }
        }

        if (result.isEmpty()) {
            val clipData = intent.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i)?.uri?.let { result.add(it) }
                }
            }
        }
        return result.toList()
    }

    private fun resolveDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        } ?: uri.lastPathSegment
    }

    private fun resolveImageExtension(fileName: String?, mimeType: String?): String {
        val lower = fileName?.lowercase().orEmpty()
        return when {
            lower.endsWith(".png") || mimeType.equals("image/png", true) -> "png"
            lower.endsWith(".webp") || mimeType.equals("image/webp", true) -> "webp"
            else -> "jpg"
        }
    }
}
