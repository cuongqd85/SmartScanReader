package com.smartscan.reader.domain.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : UpdateDownloadState
    data class ReadyToInstall(
        val apkFile: File,
        val versionTag: String
    ) : UpdateDownloadState
    data class Error(val message: String) : UpdateDownloadState
}

/**
 * Tải APK cập nhật về `cacheDir/updates/`, xác thực độ dài đầy đủ & SHA-256 (nếu GitHub cung cấp),
 * bảo vệ thư mục bằng [updatesMutex], hỗ trợ hủy OkHttp Call gọn và mở trình cài đặt đè.
 */
class AppUpdateDownloader(
    private val updatesDir: File,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val updatesMutex = Mutex()

    /**
     * Dọn các file `.apk` / `.part` cũ còn sót lại trong `cacheDir/updates/`.
     * @return số file đã xóa thành công.
     */
    suspend fun cleanupStaleUpdateApks(): Int = updatesMutex.withLock {
        cleanupStaleUpdateApksInternal()
    }

    private fun cleanupStaleUpdateApksInternal(): Int {
        if (!updatesDir.exists() || !updatesDir.isDirectory) return 0
        var deleted = 0
        updatesDir.listFiles()?.forEach { file ->
            val isUpdateArtifact = file.isFile && (
                file.name.endsWith(".apk", ignoreCase = true) ||
                    file.name.endsWith(".part", ignoreCase = true)
                )
            if (isUpdateArtifact && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }

    fun downloadApk(
        asset: UpdateAssetInfo,
        versionTag: String
    ): Flow<UpdateDownloadState> = flow {
        emit(UpdateDownloadState.Downloading(0L, asset.sizeBytes, 0))

        updatesMutex.withLock {
            var activeCall: Call? = null
            var partFile: File? = null
            var committed = false

            try {
                if (!updatesDir.exists()) {
                    updatesDir.mkdirs()
                }
                cleanupStaleUpdateApksInternal()

                val safeName = sanitizeApkFileName(asset.name, versionTag)
                val localPartFile = File(updatesDir, "$safeName.part")
                partFile = localPartFile
                val finalFile = File(updatesDir, safeName)

                val request = Request.Builder()
                    .url(asset.downloadUrl)
                    .header("Accept", "application/octet-stream")
                    .header("User-Agent", "SmartScanReader-Updater")
                    .get()
                    .build()

                val call = httpClient.newCall(request)
                activeCall = call
                val response = awaitCall(call)

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var totalBytes = asset.sizeBytes.coerceAtLeast(0L)
                var responseContentLength: Long? = null

                response.use { resp ->
                    if (!resp.isSuccessful) {
                        emit(UpdateDownloadState.Error("Tải bản cập nhật thất bại (HTTP ${resp.code})."))
                        return@withLock
                    }
                    val body = resp.body
                        ?: run {
                            emit(UpdateDownloadState.Error("Không nhận được dữ liệu APK từ máy chủ."))
                            return@withLock
                        }
                    responseContentLength = body.contentLength().takeIf { it > 0L }
                    totalBytes = when {
                        asset.sizeBytes > 0L && responseContentLength != null ->
                            maxOf(asset.sizeBytes, responseContentLength)
                        responseContentLength != null -> responseContentLength
                        else -> asset.sizeBytes.coerceAtLeast(0L)
                    }
                    val buffer = ByteArray(16 * 1024)
                    var lastEmitPercent = -1
                    var lastEmitTimeMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(localPartFile).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                val percent = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                } else {
                                    -1
                                }
                                if (now - lastEmitTimeMs >= 80L ||
                                    (percent != lastEmitPercent && percent == 99)
                                ) {
                                    lastEmitPercent = percent
                                    lastEmitTimeMs = now
                                    emit(
                                        UpdateDownloadState.Downloading(
                                            downloadedBytes = downloaded,
                                            totalBytes = totalBytes,
                                            progressPercent = percent.coerceAtLeast(0)
                                        )
                                    )
                                }
                            }
                            output.flush()
                            runCatching { output.fd.sync() }
                        }
                    }
                }

                currentCoroutineContext().ensureActive()

                if (downloaded <= 0L || !localPartFile.exists()) {
                    emit(UpdateDownloadState.Error("File APK tải về bị trống."))
                    return@withLock
                }

                val contentMismatch = responseContentLength != null && downloaded != responseContentLength
                val assetSizeMismatch = asset.sizeBytes > 0L && downloaded != asset.sizeBytes
                if (contentMismatch || assetSizeMismatch) {
                    val expected = when {
                        assetSizeMismatch -> asset.sizeBytes
                        else -> responseContentLength ?: totalBytes
                    }
                    emit(
                        UpdateDownloadState.Error(
                            "File APK tải về chưa đầy đủ ($downloaded / $expected byte). Vui lòng thử tải lại."
                        )
                    )
                    return@withLock
                }

                val expectedSha = asset.sha256Digest
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = digest.digest().toHexString()
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        emit(
                            UpdateDownloadState.Error(
                                "Kiểm tra toàn vẹn SHA-256 không khớp. Vui lòng thử tải lại."
                            )
                        )
                        return@withLock
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                if (!localPartFile.renameTo(finalFile)) {
                    localPartFile.copyTo(finalFile, overwrite = true)
                    localPartFile.delete()
                }
                committed = true

                emit(UpdateDownloadState.ReadyToInstall(apkFile = finalFile, versionTag = versionTag))
            } catch (ce: CancellationException) {
                activeCall?.cancel()
                throw ce
            } catch (_: IOException) {
                emit(UpdateDownloadState.Error("Mất kết nối mạng khi tải bản cập nhật."))
            } catch (e: Exception) {
                emit(UpdateDownloadState.Error("Lỗi tải bản cập nhật: ${e.message ?: "Không rõ"}"))
            } finally {
                if (!committed) {
                    activeCall?.cancel()
                    partFile?.let { file ->
                        if (file.exists()) {
                            runCatching { file.delete() }
                        }
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun awaitCall(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }

    companion object {
        private val UNSAFE_FILE_CHARS = Regex("""[^A-Za-z0-9._\-]""")

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun sanitizeApkFileName(rawName: String, versionTag: String): String {
            val base = rawName.ifBlank { "SmartScanReader-$versionTag.apk" }
            val cleaned = UNSAFE_FILE_CHARS.replace(base, "_")
            return if (cleaned.endsWith(".apk", ignoreCase = true)) cleaned else "$cleaned.apk"
        }

        internal fun verifySha256Hex(file: File, expectedHex: String?): Boolean {
            if (expectedHex.isNullOrBlank()) return true
            if (!file.exists() || !file.isFile) return false
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHexString().equals(expectedHex.trim(), ignoreCase = true)
        }

        private fun ByteArray.toHexString(): String = joinToString(separator = "") { b ->
            "%02x".format(b)
        }

        fun canRequestPackageInstalls(context: Context): Boolean {
            return context.packageManager.canRequestPackageInstalls()
        }

        fun openUnknownAppSourcesSettings(context: Context): Result<Unit> = runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.recoverCatching { err ->
            if (err is ActivityNotFoundException) {
                throw IllegalStateException(
                    "Thiết bị không hỗ trợ mở nhanh trang cấp quyền cài đặt. Hãy vào Cài đặt → Quyền đặc biệt → Cài đặt ứng dụng không xác định."
                )
            }
            throw err
        }

        fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
            require(apkFile.exists() && apkFile.length() > 0L) {
                "Không tìm thấy file APK cập nhật để cài đặt."
            }
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.recoverCatching { err ->
            when (err) {
                is ActivityNotFoundException -> throw IllegalStateException(
                    "Không tìm thấy trình cài đặt APK trên thiết bị."
                )
                is SecurityException -> throw IllegalStateException(
                    "Hãy cấp quyền \"Cài đặt ứng dụng không xác định\" cho SmartScan Reader rồi thử lại."
                )
                else -> throw err
            }
        }
    }
}
