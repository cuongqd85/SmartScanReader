package com.smartscan.reader.domain.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.CloudSyncStatus
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

fun interface NetworkChecker {
    fun isOnline(): Boolean
}

fun interface CloudUploadWorkScheduler {
    fun schedule(replaceExisting: Boolean)
}

object NoOpCloudUploadWorkScheduler : CloudUploadWorkScheduler {
    override fun schedule(replaceExisting: Boolean) = Unit
}

data class CloudQueueRunSummary(
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val pendingRetryCount: Int = 0,
    val wentOffline: Boolean = false
)

class AndroidNetworkChecker(
    private val context: Context
) : NetworkChecker {
    override fun isOnline(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    fun registerOnAvailableCallback(onAvailable: () -> Unit): ConnectivityManager.NetworkCallback? {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onAvailable()
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            callback
        }.getOrNull()
    }
}

sealed interface CloudUploadEvent {
    data class Succeeded(val documentId: String, val provider: CloudProviderType, val remotePath: String) : CloudUploadEvent
    data class Failed(val documentId: String, val provider: CloudProviderType, val message: String) : CloudUploadEvent
    data class QueuedOffline(val documentId: String, val provider: CloudProviderType) : CloudUploadEvent
}

fun interface CloudUploader {
    suspend fun upload(
        provider: CloudProviderType,
        pdfFile: File,
        remoteFileName: String,
        targetFolder: CloudFolder?
    ): Result<CloudUploadResult>
}

fun interface CloudSyncStatusUpdater {
    suspend fun update(documentId: String, syncStatus: String, remotePath: String)
}

/**
 * Hàng đợi tải lên nền bền vững lưu trong `SettingsDataStore` + file tạm bền vững `filesDir/pending_uploads/`:
 * - Mọi thao tác read-modify-write hàng đợi đều được bảo vệ bằng [queueMutex] + `dataStore.edit` nguyên tử.
 * - Tự động dọn file tạm cũ khi thay thế tác vụ trùng `(documentId, provider)`.
 * - Tự đặt lại mọi tác vụ kẹt ở `STATUS_UPLOADING` về `STATUS_PENDING` khi mở lại app sau crash/kill.
 * - Lập lịch [CloudUploadWorker] (WorkManager, `NetworkType.CONNECTED`, exponential backoff) để tải lên tin cậy khi thoát app.
 */
class CloudUploadManager(
    private val settingsDataStore: SettingsDataStore,
    private val uploader: CloudUploader,
    private val statusUpdater: CloudSyncStatusUpdater,
    private val networkChecker: NetworkChecker = NetworkChecker { true },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val retryDelayMsProvider: (attempt: Int) -> Long = { attempt -> attempt * 1500L },
    private val clock: () -> Long = System::currentTimeMillis,
    private val pendingUploadsDir: File? = null,
    private val workScheduler: CloudUploadWorkScheduler = NoOpCloudUploadWorkScheduler
) {
    private val queueMutex = Mutex()
    private val processMutex = Mutex()

    private val _queue = MutableStateFlow<List<CloudUploadTask>>(emptyList())
    val queue: StateFlow<List<CloudUploadTask>> = _queue.asStateFlow()

    private val _events = MutableSharedFlow<CloudUploadEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CloudUploadEvent> = _events.asSharedFlow()

    suspend fun loadInitialQueue(resetStuckUploading: Boolean = true) {
        val loaded = queueMutex.withLock {
            val shouldReset = resetStuckUploading && !processMutex.isLocked
            if (shouldReset) {
                var didReset = false
                val updated = settingsDataStore.mutateCloudUploadQueue { current ->
                    val next = current.map { task ->
                        if (task.status == CloudUploadTask.STATUS_UPLOADING) {
                            didReset = true
                            task.copy(status = CloudUploadTask.STATUS_PENDING)
                        } else {
                            task
                        }
                    }
                    if (didReset) next else current
                }
                _queue.value = updated
                updated
            } else {
                val current = settingsDataStore.getSettings().cloudUploadQueue
                _queue.value = current
                current
            }
        }
        if (loaded.any { it.status == CloudUploadTask.STATUS_PENDING }) {
            workScheduler.schedule(replaceExisting = false)
        }
    }

    suspend fun enqueueUpload(
        documentId: String,
        documentTitle: String,
        filePath: String,
        provider: CloudProviderType,
        folder: CloudFolder?,
        deleteFileAfterUpload: Boolean = false,
        autoStartProcessing: Boolean = true
    ): CloudUploadTask {
        val taskId = UUID.randomUUID().toString()
        val safeFileName = CloudFileNameHelper.buildSafePdfFileName(documentTitle)
        val sourceFile = File(filePath)
        val (stagedPath, stagedDeleteAfter) = stageFileIfNeeded(
            sourceFile = sourceFile,
            taskId = taskId,
            safeFileName = safeFileName,
            deleteFileAfterUpload = deleteFileAfterUpload
        )

        val task = CloudUploadTask(
            id = taskId,
            documentId = documentId,
            documentTitle = documentTitle,
            filePath = stagedPath,
            fileName = safeFileName,
            provider = provider,
            folderId = folder?.id.orEmpty(),
            folderName = folder?.name.orEmpty().ifBlank { provider.defaultFolderName },
            deleteFileAfterUpload = stagedDeleteAfter,
            attemptCount = 0,
            maxAttempts = 3,
            createdAtMs = clock(),
            lastError = "",
            status = CloudUploadTask.STATUS_PENDING
        )

        val replacedTasks = mutableListOf<CloudUploadTask>()
        queueMutex.withLock {
            val nextList = settingsDataStore.mutateCloudUploadQueue { current ->
                val toRemove = current.filter { it.documentId == documentId && it.provider == provider }
                replacedTasks += toRemove
                val kept = current.filterNot { it.documentId == documentId && it.provider == provider }
                kept + task
            }
            _queue.value = nextList
        }

        // Tự dọn file tạm của các task cũ bị thay thế để không rò rỉ dung lượng.
        replacedTasks.forEach { oldTask ->
            if (oldTask.deleteFileAfterUpload && oldTask.filePath != task.filePath) {
                runCatching { File(oldTask.filePath).delete() }
            }
        }

        statusUpdater.update(
            documentId = documentId,
            syncStatus = CloudSyncStatus.UPLOADING,
            remotePath = "${provider.shortLabel}:${task.folderName}/$safeFileName"
        )

        workScheduler.schedule(replaceExisting = false)

        if (!networkChecker.isOnline()) {
            _events.tryEmit(CloudUploadEvent.QueuedOffline(documentId, provider))
            return task
        }
        if (autoStartProcessing) {
            scope.launch { processQueue() }
        }
        return task
    }

    suspend fun onNetworkAvailable() {
        val hasPendingOrFailed = settingsDataStore.getSettings().cloudUploadQueue.any {
            it.status == CloudUploadTask.STATUS_PENDING || it.status == CloudUploadTask.STATUS_FAILED
        }
        if (hasPendingOrFailed) {
            retryAllPendingAndFailed()
        }
    }

    suspend fun retryAllPendingAndFailed() {
        val reset = queueMutex.withLock {
            val next = settingsDataStore.mutateCloudUploadQueue { current ->
                if (current.isEmpty()) return@mutateCloudUploadQueue current
                current.map { task ->
                    if (task.status == CloudUploadTask.STATUS_FAILED) {
                        task.copy(status = CloudUploadTask.STATUS_PENDING, attemptCount = 0, lastError = "")
                    } else {
                        task
                    }
                }
            }
            _queue.value = next
            next
        }
        if (reset.isEmpty()) return
        workScheduler.schedule(replaceExisting = true)
        processQueue()
    }

    suspend fun retryDocument(documentId: String) {
        val updated = queueMutex.withLock {
            val next = settingsDataStore.mutateCloudUploadQueue { current ->
                current.map { task ->
                    if (task.documentId == documentId) {
                        task.copy(status = CloudUploadTask.STATUS_PENDING, attemptCount = 0, lastError = "")
                    } else {
                        task
                    }
                }
            }
            _queue.value = next
            next
        }
        if (updated.any { it.documentId == documentId }) {
            statusUpdater.update(documentId, CloudSyncStatus.UPLOADING, "")
            workScheduler.schedule(replaceExisting = true)
            processQueue()
        }
    }

    suspend fun clearFailedTasks() {
        val removed = mutableListOf<CloudUploadTask>()
        queueMutex.withLock {
            val remaining = settingsDataStore.mutateCloudUploadQueue { current ->
                removed.clear()
                removed.addAll(current.filter { it.status == CloudUploadTask.STATUS_FAILED })
                current.filterNot { it.status == CloudUploadTask.STATUS_FAILED }
            }
            _queue.value = remaining
        }
        removed.forEach { task ->
            if (task.deleteFileAfterUpload) {
                runCatching { File(task.filePath).delete() }
            }
        }
    }

    suspend fun processQueue() {
        processQueueWithSummary()
    }

    suspend fun processQueueWithSummary(): CloudQueueRunSummary = processMutex.withLock {
        if (!networkChecker.isOnline()) {
            val hasPending = settingsDataStore.getSettings().cloudUploadQueue.any {
                it.status == CloudUploadTask.STATUS_PENDING
            }
            return@withLock CloudQueueRunSummary(
                pendingRetryCount = if (hasPending) 1 else 0,
                wentOffline = hasPending
            )
        }

        var succeeded = 0
        var failed = 0
        var pendingRetry = 0
        var wentOffline = false

        while (true) {
            val nextTask = settingsDataStore.getSettings().cloudUploadQueue
                .firstOrNull { it.status == CloudUploadTask.STATUS_PENDING }
                ?: break

            val sourceFile = File(nextTask.filePath)
            if (!sourceFile.exists() || sourceFile.length() == 0L) {
                val failedTask = nextTask.copy(
                    status = CloudUploadTask.STATUS_FAILED,
                    attemptCount = nextTask.maxAttempts,
                    lastError = "Không tìm thấy tệp PDF nguồn để tải lên."
                )
                replaceTask(failedTask)
                failed++
                statusUpdater.update(
                    nextTask.documentId,
                    CloudSyncStatus.FAILED,
                    "${nextTask.provider.shortLabel}:Thiếu tệp"
                )
                _events.tryEmit(
                    CloudUploadEvent.Failed(nextTask.documentId, nextTask.provider, failedTask.lastError)
                )
                continue
            }

            val attempting = nextTask.copy(
                status = CloudUploadTask.STATUS_UPLOADING,
                attemptCount = nextTask.attemptCount + 1
            )
            replaceTask(attempting)
            statusUpdater.update(
                nextTask.documentId,
                CloudSyncStatus.UPLOADING,
                "${nextTask.provider.shortLabel}:${nextTask.folderName}/${nextTask.fileName}"
            )

            val uploadResult = try {
                uploader.upload(
                    provider = nextTask.provider,
                    pdfFile = sourceFile,
                    remoteFileName = nextTask.fileName,
                    targetFolder = nextTask.targetFolderOrNull()
                )
            } catch (ce: CancellationException) {
                // Trả task về PENDING để lần chạy Worker kế tiếp không bị kẹt ở UPLOADING.
                replaceTask(attempting.copy(status = CloudUploadTask.STATUS_PENDING))
                throw ce
            }

            if (uploadResult.isSuccess) {
                val info = uploadResult.getOrThrow()
                removeTask(nextTask.id)
                if (nextTask.deleteFileAfterUpload) {
                    runCatching { sourceFile.delete() }
                }
                succeeded++
                statusUpdater.update(
                    documentId = nextTask.documentId,
                    syncStatus = CloudSyncStatus.SYNCED,
                    remotePath = "${nextTask.provider.shortLabel}:${info.remotePath}"
                )
                _events.tryEmit(
                    CloudUploadEvent.Succeeded(nextTask.documentId, nextTask.provider, info.remotePath)
                )
            } else {
                val err = uploadResult.exceptionOrNull()
                val errMsg = err?.message ?: "Tải lên ${nextTask.provider.displayName} thất bại."
                val isRetryable = when (err) {
                    is CloudApiException -> err.isRetryable
                    is IOException -> true
                    else -> false
                }
                if (isRetryable && attempting.attemptCount < attempting.maxAttempts && networkChecker.isOnline()) {
                    val pendingTask = attempting.copy(
                        status = CloudUploadTask.STATUS_PENDING,
                        lastError = errMsg
                    )
                    replaceTask(pendingTask)
                    val delayMs = retryDelayMsProvider(attempting.attemptCount)
                    if (delayMs > 0L) delay(delayMs)
                } else {
                    val failedStatus = if (!networkChecker.isOnline() && isRetryable) {
                        CloudUploadTask.STATUS_PENDING
                    } else {
                        CloudUploadTask.STATUS_FAILED
                    }
                    val updatedTask = attempting.copy(status = failedStatus, lastError = errMsg)
                    replaceTask(updatedTask)
                    statusUpdater.update(
                        documentId = nextTask.documentId,
                        syncStatus = if (failedStatus == CloudUploadTask.STATUS_FAILED) {
                            CloudSyncStatus.FAILED
                        } else {
                            CloudSyncStatus.UPLOADING
                        },
                        remotePath = "${nextTask.provider.shortLabel}:$errMsg"
                    )
                    if (failedStatus == CloudUploadTask.STATUS_FAILED) {
                        failed++
                        _events.tryEmit(
                            CloudUploadEvent.Failed(nextTask.documentId, nextTask.provider, errMsg)
                        )
                    } else {
                        pendingRetry++
                        wentOffline = true
                        _events.tryEmit(CloudUploadEvent.QueuedOffline(nextTask.documentId, nextTask.provider))
                        break
                    }
                }
            }
        }

        if (pendingRetry > 0) {
            workScheduler.schedule(replaceExisting = false)
        }
        CloudQueueRunSummary(
            succeededCount = succeeded,
            failedCount = failed,
            pendingRetryCount = pendingRetry,
            wentOffline = wentOffline
        )
    }

    private suspend fun replaceTask(updated: CloudUploadTask) {
        queueMutex.withLock {
            val next = settingsDataStore.mutateCloudUploadQueue { current ->
                current.map { if (it.id == updated.id) updated else it }
            }
            _queue.value = next
        }
    }

    private suspend fun removeTask(taskId: String) {
        queueMutex.withLock {
            val next = settingsDataStore.mutateCloudUploadQueue { current ->
                current.filterNot { it.id == taskId }
            }
            _queue.value = next
        }
    }

    private fun stageFileIfNeeded(
        sourceFile: File,
        taskId: String,
        safeFileName: String,
        deleteFileAfterUpload: Boolean
    ): Pair<String, Boolean> {
        val targetDir = pendingUploadsDir ?: return sourceFile.absolutePath to deleteFileAfterUpload
        if (!deleteFileAfterUpload) return sourceFile.absolutePath to false
        if (!sourceFile.exists() || !sourceFile.isFile) return sourceFile.absolutePath to true

        return runCatching {
            if (!targetDir.exists()) targetDir.mkdirs()
            val srcCanonical = sourceFile.canonicalPath
            val dirCanonical = targetDir.canonicalPath
            if (srcCanonical.startsWith(dirCanonical + File.separator)) {
                return@runCatching sourceFile.absolutePath to true
            }
            val destFile = File(targetDir, "${taskId}_$safeFileName")
            val tempFile = File.createTempFile("${taskId}_", ".tmp", targetDir)
            try {
                sourceFile.inputStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                        output.flush()
                        runCatching { output.fd.sync() }
                    }
                }
                ImageFilterProcessor.replaceFileAtomically(tempFile, destFile)
                runCatching { sourceFile.delete() }
                destFile.absolutePath to true
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }.getOrElse {
            sourceFile.absolutePath to deleteFileAfterUpload
        }
    }
}
