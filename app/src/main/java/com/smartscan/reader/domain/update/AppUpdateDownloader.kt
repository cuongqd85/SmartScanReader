package com.smartscan.reader.domain.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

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
 * Tải APK cập nhật về cacheDir/updates/, xác thực SHA-256 (nếu GitHub cung cấp) và mở trình cài đặt đè.
 */
class AppUpdateDownloader(
    private val updatesDir: File,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    /**
     * Dọn các file `.apk` / `.part` cũ còn sót lại trong `cacheDir/updates/`.
     * @return số file đã xóa thành công.
     */
    fun cleanupStaleUpdateApks(): Int {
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

        try {
            if (!updatesDir.exists()) {
                updatesDir.mkdirs()
            }
            // Dọn các file APK cũ để tiết kiệm bộ nhớ cache
            updatesDir.listFiles()?.forEach { old ->
                runCatching { old.delete() }
            }

            val safeName = sanitizeApkFileName(asset.name, versionTag)
            val partFile = File(updatesDir, "$safeName.part")
            val finalFile = File(updatesDir, safeName)

            val request = Request.Builder()
                .url(asset.downloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "SmartScanReader-Updater")
                .get()
                .build()

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    emit(UpdateDownloadState.Error("Tải bản cập nhật thất bại (HTTP ${response.code})."))
                    return@flow
                }
                val body = response.body
                    ?: run {
                        emit(UpdateDownloadState.Error("Không nhận được dữ liệu APK từ máy chủ."))
                        return@flow
                    }
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
                val buffer = ByteArray(16 * 1024)
                var lastEmitPercent = -1
                var lastEmitTimeMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            val percent = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            } else {
                                0
                            }
                            if (percent != lastEmitPercent && (now - lastEmitTimeMs >= 80L || percent == 99)) {
                                lastEmitPercent = percent
                                lastEmitTimeMs = now
                                emit(UpdateDownloadState.Downloading(downloaded, totalBytes, percent))
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (downloaded <= 0L || !partFile.exists()) {
                partFile.delete()
                emit(UpdateDownloadState.Error("File APK tải về bị trống."))
                return@flow
            }

            val expectedSha = asset.sha256Digest
            if (!expectedSha.isNullOrBlank()) {
                val actualSha = digest.digest().toHexString()
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    partFile.delete()
                    emit(
                        UpdateDownloadState.Error(
                            "Kiểm tra toàn vẹn SHA-256 không khớp. Vui lòng thử tải lại."
                        )
                    )
                    return@flow
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            emit(UpdateDownloadState.ReadyToInstall(apkFile = finalFile, versionTag = versionTag))
        } catch (_: IOException) {
            emit(UpdateDownloadState.Error("Mất kết nối mạng khi tải bản cập nhật."))
        } catch (e: Exception) {
            emit(UpdateDownloadState.Error("Lỗi tải bản cập nhật: ${e.message ?: "Không rõ"}"))
        }
    }.flowOn(Dispatchers.IO)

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
