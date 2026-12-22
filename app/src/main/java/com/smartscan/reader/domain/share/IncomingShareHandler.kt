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
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageQualityAnalyzer
import com.smartscan.reader.domain.scanner.PerspectiveCropEngine
import com.smartscan.reader.domain.study.TextLessonPlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

data class SharedImageItem(
    val id: String,
    val file: File,
    val displayName: String,
    val rotationDegrees: Int = 0,
    val editVersion: Int = 0,
    val quality: ImageQualityResult? = null
)

data class SharedPdfItem(
    val id: String,
    val file: File,
    val title: String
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

    data class Batch(
        val sessionId: String,
        val pdfs: List<SharedPdfItem>,
        val images: List<SharedImageItem>,
        val skippedCount: Int = 0
    ) : IncomingSharePayload

    data class TextLesson(
        val sessionId: String,
        val title: String,
        val content: String,
        val sourceFileName: String? = null,
        val isFromFile: Boolean = false
    ) : IncomingSharePayload

    data class Error(val message: String) : IncomingSharePayload
}

/**
 * Các hàm thuần Kotlin kiểm tra, sniff magic bytes, làm sạch tên file & chống xử lý trùng Share Intent.
 */
object IncomingShareValidator {
    const val MAX_FILE_BYTES: Long = 100L * 1024L * 1024L // 100 MB
    const val MAX_IMAGE_COUNT: Int = 50
    private val PDF_MAGIC_BYTES = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // "%PDF-"

    private val SUPPORTED_ACTIONS = setOf(
        Intent.ACTION_SEND,
        Intent.ACTION_SEND_MULTIPLE,
        Intent.ACTION_VIEW
    )

    fun isShareAction(action: String?): Boolean {
        return action in SUPPORTED_ACTIONS
    }

    fun isPdfMagicBytes(header: ByteArray): Boolean {
        if (header.size < PDF_MAGIC_BYTES.size) return false
        for (i in PDF_MAGIC_BYTES.indices) {
            if (header[i] != PDF_MAGIC_BYTES[i]) return false
        }
        return true
    }

    fun sniffIsPdf(file: File): Boolean {
        if (!file.exists() || file.length() < PDF_MAGIC_BYTES.size) return false
        return runCatching {
            val header = ByteArray(PDF_MAGIC_BYTES.size)
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < header.size) {
                    val read = input.read(header, offset, header.size - offset)
                    if (read <= 0) break
                    offset += read
                }
                offset == header.size && isPdfMagicBytes(header)
            }
        }.getOrDefault(false)
    }

    fun isPdfMimeOrName(mimeType: String?, fileName: String?): Boolean {
        if (mimeType?.equals("application/pdf", ignoreCase = true) == true) return true
        return fileName?.endsWith(".pdf", ignoreCase = true) == true
    }

    fun isHeifMimeOrName(mimeType: String?, fileName: String?): Boolean {
        val mime = mimeType?.lowercase().orEmpty()
        if (mime == "image/heic" || mime == "image/heif" ||
            mime == "image/heic-sequence" || mime == "image/heif-sequence"
        ) {
            return true
        }
        val lower = fileName?.lowercase().orEmpty()
        return lower.endsWith(".heic") || lower.endsWith(".heif")
    }

    fun isImageMimeOrName(mimeType: String?, fileName: String?): Boolean {
        if (mimeType?.startsWith("image/", ignoreCase = true) == true) return true
        val lower = fileName?.lowercase().orEmpty()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".png") || lower.endsWith(".webp") ||
            lower.endsWith(".bmp") || lower.endsWith(".heic") || lower.endsWith(".heif")
    }

    fun isTextLessonMimeOrName(mimeType: String?, fileName: String?): Boolean {
        val mime = mimeType?.lowercase().orEmpty()
        if (mime == "text/plain" || mime == "text/markdown" || mime == "text/x-markdown") {
            return true
        }
        val lower = fileName?.lowercase().orEmpty()
        return lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".markdown")
    }

    fun resolveImageExtension(fileName: String?, mimeType: String?): String {
        val lower = fileName?.lowercase().orEmpty()
        return when {
            lower.endsWith(".heic") || mimeType.equals("image/heic", true) ||
                mimeType.equals("image/heic-sequence", true) -> "heic"
            lower.endsWith(".heif") || mimeType.equals("image/heif", true) ||
                mimeType.equals("image/heif-sequence", true) -> "heif"
            lower.endsWith(".png") || mimeType.equals("image/png", true) -> "png"
            lower.endsWith(".webp") || mimeType.equals("image/webp", true) -> "webp"
            lower.endsWith(".bmp") || mimeType.equals("image/bmp", true) -> "bmp"
            else -> "jpg"
        }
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
            ?.replace(Regex("""\.(pdf|jpe?g|png|webp|bmp|heic|heif|txt|md|markdown)$""", RegexOption.IGNORE_CASE), "")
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
            runCatching { out.fd.sync() }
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

    suspend fun handleIntent(
        intent: Intent?,
        onProgress: (String) -> Unit = {}
    ): IncomingSharePayload? = withContext(Dispatchers.IO) {
        val safeIntent = intent ?: return@withContext null
        val action = safeIntent.action ?: return@withContext null
        if (!IncomingShareValidator.isShareAction(action)) return@withContext null

        val mimeType = safeIntent.type ?: runCatching {
            safeIntent.data?.let { context.contentResolver.getType(it) }
        }.getOrNull()

        val uris = extractUris(safeIntent)
        if (uris.isEmpty()) {
            // Hỗ trợ chia sẻ đoạn văn bản thuần (ACTION_SEND text/plain) sang bài học StudyHub.
            val sharedText = safeIntent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (action == Intent.ACTION_SEND && sharedText.isNotEmpty() &&
                (mimeType == null || IncomingShareValidator.isTextLessonMimeOrName(mimeType, null) || mimeType == "*/*")
            ) {
                val subject = safeIntent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                val title = IncomingShareValidator.sanitizeDisplayTitle(
                    subject.ifEmpty { sharedText.lineSequence().firstOrNull { it.isNotBlank() }?.take(60) },
                    fallback = "Bài đọc chia sẻ"
                )
                return@withContext IncomingSharePayload.TextLesson(
                    sessionId = UUID.randomUUID().toString(),
                    title = title,
                    content = sharedText,
                    sourceFileName = null,
                    isFromFile = false
                )
            }
            return@withContext null
        }

        val sessionId = UUID.randomUUID().toString()
        val sessionDir = File(sharesRootDir, sessionId).apply { mkdirs() }
        val resolver = context.contentResolver

        val limitedUris = uris.take(IncomingShareValidator.MAX_IMAGE_COUNT)
        var skipped = (uris.size - limitedUris.size).coerceAtLeast(0)
        val pdfItems = mutableListOf<SharedPdfItem>()
        val imageItems = mutableListOf<SharedImageItem>()

        try {
            limitedUris.forEachIndexed { idx, uri ->
                currentCoroutineContext().ensureActive()
                if (limitedUris.size > 1) {
                    onProgress("Đang đọc tệp chia sẻ ${idx + 1}/${limitedUris.size}...")
                } else {
                    onProgress("Đang đọc tệp chia sẻ...")
                }

                val name = resolveDisplayName(resolver, uri) ?: "Tệp ${idx + 1}"
                val itemMime = runCatching { resolver.getType(uri) }.getOrNull()
                    ?.takeUnless { it == "*/*" }
                    ?: mimeType?.takeUnless { it == "*/*" }

                val looksGenericOrPdf = itemMime == null ||
                    itemMime.equals("application/octet-stream", ignoreCase = true) ||
                    IncomingShareValidator.isPdfMimeOrName(itemMime, name)

                val itemId = UUID.randomUUID().toString()
                val isDeclaredText = IncomingShareValidator.isTextLessonMimeOrName(itemMime, name) &&
                    !IncomingShareValidator.isPdfMimeOrName(itemMime, name) &&
                    !IncomingShareValidator.isImageMimeOrName(itemMime, name)

                // Ưu tiên kiểm tra file .txt / .md khi chỉ chia sẻ 1 tệp văn bản
                if (limitedUris.size == 1 && isDeclaredText) {
                    val textResult = runCatching {
                        resolver.openInputStream(uri)?.use { input ->
                            TextLessonPlanner.readUtf8StreamSafely(input)
                        } ?: error("Không thể mở tệp văn bản chia sẻ.")
                    }
                    textResult.onSuccess { content ->
                        if (content.isNotBlank()) {
                            sessionDir.deleteRecursively()
                            return@withContext IncomingSharePayload.TextLesson(
                                sessionId = sessionId,
                                title = IncomingShareValidator.sanitizeDisplayTitle(name, "Bài học văn bản"),
                                content = content,
                                sourceFileName = name,
                                isFromFile = true
                            )
                        }
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                    }
                }

                if (looksGenericOrPdf) {
                    val tempFile = File(sessionDir, "$itemId.bin")
                    val copied = runCatching {
                        resolver.openInputStream(uri)?.use { input ->
                            IncomingShareValidator.copyStreamWithLimit(input, tempFile).getOrThrow()
                        } ?: error("Không thể mở tệp chia sẻ.")
                    }
                    if (copied.isFailure) {
                        val err = copied.exceptionOrNull()
                        if (err is CancellationException) throw err
                        tempFile.delete()
                        skipped++
                        return@forEachIndexed
                    }
                    currentCoroutineContext().ensureActive()

                    if (IncomingShareValidator.sniffIsPdf(tempFile) ||
                        IncomingShareValidator.isPdfMimeOrName(itemMime, name)
                    ) {
                        val pdfFile = File(sessionDir, "$itemId.pdf")
                        if (!tempFile.renameTo(pdfFile)) {
                            ImageFilterProcessor.replaceFileAtomically(tempFile, pdfFile)
                            tempFile.delete()
                        }
                        pdfItems += SharedPdfItem(
                            id = itemId,
                            file = pdfFile,
                            title = IncomingShareValidator.sanitizeDisplayTitle(name, "Tài liệu PDF ${pdfItems.size + 1}")
                        )
                        return@forEachIndexed
                    }

                    // Không phải PDF dù MIME là octet-stream / */*: thử kiểm tra xem có phải ảnh không.
                    if (IncomingShareValidator.isImageMimeOrName(itemMime, name)) {
                        val ext = IncomingShareValidator.resolveImageExtension(name, itemMime)
                        val rawImg = File(sessionDir, "$itemId.$ext")
                        if (!tempFile.renameTo(rawImg)) {
                            ImageFilterProcessor.replaceFileAtomically(tempFile, rawImg)
                            tempFile.delete()
                        }
                        val processed = finalizeSharedImage(sessionDir, itemId, rawImg, name, idx + 1)
                        if (processed != null) {
                            imageItems += processed
                        } else {
                            skipped++
                        }
                        return@forEachIndexed
                    }

                    // Tệp văn bản gửi qua application/octet-stream (1 tệp)
                    if (limitedUris.size == 1 && IncomingShareValidator.isTextLessonMimeOrName(null, name)) {
                        val content = runCatching {
                            FileInputStream(tempFile).use { TextLessonPlanner.readUtf8StreamSafely(it) }
                        }.getOrNull()
                        if (!content.isNullOrBlank()) {
                            sessionDir.deleteRecursively()
                            return@withContext IncomingSharePayload.TextLesson(
                                sessionId = sessionId,
                                title = IncomingShareValidator.sanitizeDisplayTitle(name, "Bài học văn bản"),
                                content = content,
                                sourceFileName = name,
                                isFromFile = true
                            )
                        }
                    }

                    tempFile.delete()
                    skipped++
                    return@forEachIndexed
                }

                // Tệp ảnh chia sẻ thông thường (gồm cả .heic / .heif)
                if (!IncomingShareValidator.isImageMimeOrName(itemMime, name)) {
                    skipped++
                    return@forEachIndexed
                }
                val ext = IncomingShareValidator.resolveImageExtension(name, itemMime)
                val targetFile = File(sessionDir, "$itemId.$ext")
                val copied = runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        IncomingShareValidator.copyStreamWithLimit(input, targetFile).getOrThrow()
                    } ?: error("Không thể đọc ảnh")
                }
                if (copied.isSuccess && targetFile.exists()) {
                    currentCoroutineContext().ensureActive()
                    val processed = finalizeSharedImage(sessionDir, itemId, targetFile, name, idx + 1)
                    if (processed != null) {
                        imageItems += processed
                    } else {
                        skipped++
                    }
                } else {
                    val err = copied.exceptionOrNull()
                    if (err is CancellationException) throw err
                    targetFile.delete()
                    skipped++
                }
            }

            return@withContext when {
                pdfItems.isEmpty() && imageItems.isEmpty() -> {
                    sessionDir.deleteRecursively()
                    IncomingSharePayload.Error(
                        "Không đọc được hình ảnh, PDF hoặc văn bản (.txt/.md) hợp lệ từ nội dung chia sẻ."
                    )
                }
                pdfItems.size == 1 && imageItems.isEmpty() -> {
                    IncomingSharePayload.Pdf(
                        sessionId = sessionId,
                        file = pdfItems.first().file,
                        title = pdfItems.first().title
                    )
                }
                pdfItems.isEmpty() && imageItems.isNotEmpty() -> {
                    IncomingSharePayload.Images(
                        sessionId = sessionId,
                        items = imageItems,
                        skippedCount = skipped
                    )
                }
                else -> {
                    IncomingSharePayload.Batch(
                        sessionId = sessionId,
                        pdfs = pdfItems,
                        images = imageItems,
                        skippedCount = skipped
                    )
                }
            }
        } catch (ce: CancellationException) {
            sessionDir.deleteRecursively()
            throw ce
        } catch (err: Throwable) {
            sessionDir.deleteRecursively()
            return@withContext IncomingSharePayload.Error(
                err.message ?: "Không thể xử lý nội dung chia sẻ."
            )
        }
    }

    private fun finalizeSharedImage(
        sessionDir: File,
        itemId: String,
        rawFile: File,
        displayName: String,
        pageNumber: Int
    ): SharedImageItem? {
        val finalFile = if (rawFile.extension.equals("heic", true) || rawFile.extension.equals("heif", true)) {
            val convertedJpg = File(sessionDir, "${itemId}_conv.jpg")
            val converted = runCatching {
                val bitmap = ImageFilterProcessor.decodeSampledBitmap(
                    file = rawFile,
                    maxDimension = ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION
                )
                try {
                    ImageFilterProcessor.writeBitmapAtomically(bitmap, convertedJpg, jpegQuality = 94)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                convertedJpg
            }
            rawFile.delete()
            converted.getOrElse {
                convertedJpg.delete()
                return null
            }
        } else {
            rawFile
        }
        val quality = qualityAnalyzer.analyzeFile(finalFile)
        return SharedImageItem(
            id = itemId,
            file = finalFile,
            displayName = IncomingShareValidator.sanitizeDisplayTitle(displayName, "Trang $pageNumber"),
            quality = quality
        )
    }

    suspend fun rotateSharedImage(item: SharedImageItem, clockwise: Boolean = true): SharedImageItem =
        withContext(Dispatchers.IO) {
            runCatching {
                ImageFilterProcessor.rotateImageFile(item.file, item.file, clockwise = clockwise)
                val newRotation = ((item.rotationDegrees + if (clockwise) 90 else -90) % 360 + 360) % 360
                val quality = qualityAnalyzer.analyzeFile(item.file) ?: item.quality
                item.copy(
                    rotationDegrees = newRotation,
                    editVersion = item.editVersion + 1,
                    quality = quality
                )
            }.getOrDefault(item)
        }

    suspend fun cropSharedImage(
        item: SharedImageItem,
        quad: NormalizedQuad,
        rotationQuarterTurns: Int = 0
    ): Result<SharedImageItem> = withContext(Dispatchers.IO) {
        runCatching {
            PerspectiveCropEngine.warpPerspectiveBitmap(
                sourceFile = item.file,
                quad = quad,
                outputFile = item.file,
                maxDimension = ImageFilterProcessor.DEFAULT_MAX_DIMENSION,
                rotationQuarterTurns = rotationQuarterTurns
            )
            val quality = qualityAnalyzer.analyzeFile(item.file) ?: item.quality
            item.copy(
                rotationDegrees = 0,
                editVersion = item.editVersion + 1,
                quality = quality
            )
        }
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
}
