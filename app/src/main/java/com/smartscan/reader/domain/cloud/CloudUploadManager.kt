package com.smartscan.reader.domain.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.CloudSyncStatus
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
import java.io.IOException
import java.util.UUID

fun interface NetworkChecker {
    fun isOnline(): Boolean
}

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
 * Hàng đợi tải lên nền bền vững lưu trong `SettingsDataStore`:
 * - Tự động lưu tác vụ khi mất mạng và thử lại khi có mạng trở lại.
 * - Thử lại có giãn cách với lỗi mạng / HTTP 429 / 5xx (tối đa 3 lần).
 * - Cập nhật trực tiếp `documents.cloudSyncStatus` (`LOCAL_ONLY`, `UPLOADING`, `SYNCED`, `FAILED`)
 *   và `cloudRemotePath` trong Room.
 */
class CloudUploadManager(
    private val settingsDataStore: SettingsDataStore,
    private val uploader: CloudUploader,
    private val statusUpdater: CloudSyncStatusUpdater,
    private val networkChecker: NetworkChecker = NetworkChecker { true },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val retryDelayMsProvider: (attempt: Int) -> Long = { attempt -> attempt * 1500L },
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val processMutex = Mutex()
    private val _queue = MutableStateFlow<List<CloudUploadTask>>(emptyList())
    val queue: StateFlow<List<CloudUploadTask>> = _queue.asStateFlow()

    private val _events = MutableSharedFlow<CloudUploadEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CloudUploadEvent> = _events.asSharedFlow()

    suspend fun loadInitialQueue() {
        _queue.value = settingsDataStore.getSettings().cloudUploadQueue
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
        val current = settingsDataStore.getSettings().cloudUploadQueue.toMutableList()
        val safeFileName = CloudFileNameHelper.buildSafePdfFileName(documentTitle)
        val task = CloudUploadTask(
            id = UUID.randomUUID().toString(),
            documentId = documentId,
            documentTitle = documentTitle,
            filePath = filePath,
            fileName = safeFileName,
            provider = provider,
            folderId = folder?.id.orEmpty(),
            folderName = folder?.name.orEmpty().ifBlank { provider.defaultFolderName },
            deleteFileAfterUpload = deleteFileAfterUpload,
            attemptCount = 0,
            maxAttempts = 3,
            createdAtMs = clock(),
            lastError = "",
            status = CloudUploadTask.STATUS_PENDING
        )
        // Thay thế tác vụ cũ đang chờ/lỗi của cùng cặp (documentId, provider) để tránh tải trùng
        current.removeAll { it.documentId == documentId && it.provider == provider }
        current.add(task)
        persistQueue(current)

        statusUpdater.update(
            documentId = documentId,
            syncStatus = CloudSyncStatus.UPLOADING,
            remotePath = "${provider.shortLabel}:${task.folderName}/$safeFileName"
        )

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
        if (settingsDataStore.getSettings().cloudUploadQueue.any {
                it.status == CloudUploadTask.STATUS_PENDING || it.status == CloudUploadTask.STATUS_FAILED
            }
        ) {
            retryAllPendingAndFailed()
        }
    }

    suspend fun retryAllPendingAndFailed() {
        val current = settingsDataStore.getSettings().cloudUploadQueue
        if (current.isEmpty()) return
        val reset = current.map { task ->
            if (task.status == CloudUploadTask.STATUS_FAILED) {
                task.copy(status = CloudUploadTask.STATUS_PENDING, attemptCount = 0, lastError = "")
            } else {
                task
            }
        }
        persistQueue(reset)
        processQueue()
    }

    suspend fun retryDocument(documentId: String) {
        val current = settingsDataStore.getSettings().cloudUploadQueue
        val updated = current.map { task ->
            if (task.documentId == documentId) {
                task.copy(status = CloudUploadTask.STATUS_PENDING, attemptCount = 0, lastError = "")
            } else {
                task
            }
        }
        persistQueue(updated)
        if (updated.any { it.documentId == documentId }) {
            statusUpdater.update(documentId, CloudSyncStatus.UPLOADING, "")
            processQueue()
        }
    }

    suspend fun clearFailedTasks() {
        val current = settingsDataStore.getSettings().cloudUploadQueue
        val remaining = current.filterNot { it.status == CloudUploadTask.STATUS_FAILED }
        val removed = current.filter { it.status == CloudUploadTask.STATUS_FAILED }
        removed.forEach { task ->
            if (task.deleteFileAfterUpload) {
                runCatching { File(task.filePath).delete() }
            }
        }
        persistQueue(remaining)
    }

    suspend fun processQueue() = processMutex.withLock {
        if (!networkChecker.isOnline()) return@withLock
        while (true) {
            val currentList = settingsDataStore.getSettings().cloudUploadQueue
            val nextTask = currentList.firstOrNull { it.status == CloudUploadTask.STATUS_PENDING }
                ?: break

            val sourceFile = File(nextTask.filePath)
            if (!sourceFile.exists() || sourceFile.length() == 0L) {
                val failedTask = nextTask.copy(
                    status = CloudUploadTask.STATUS_FAILED,
                    attemptCount = nextTask.maxAttempts,
                    lastError = "Không tìm thấy tệp PDF nguồn để tải lên."
                )
                replaceTask(failedTask)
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

            val uploadResult = uploader.upload(
                provider = nextTask.provider,
                pdfFile = sourceFile,
                remoteFileName = nextTask.fileName,
                targetFolder = nextTask.targetFolderOrNull()
            )

            if (uploadResult.isSuccess) {
                val info = uploadResult.getOrThrow()
                removeTask(nextTask.id)
                if (nextTask.deleteFileAfterUpload) {
                    runCatching { sourceFile.delete() }
                }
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
                    val pendingRetry = attempting.copy(
                        status = CloudUploadTask.STATUS_PENDING,
                        lastError = errMsg
                    )
                    replaceTask(pendingRetry)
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
                        _events.tryEmit(
                            CloudUploadEvent.Failed(nextTask.documentId, nextTask.provider, errMsg)
                        )
                    } else {
                        _events.tryEmit(CloudUploadEvent.QueuedOffline(nextTask.documentId, nextTask.provider))
                        break
                    }
                }
            }
        }
    }

    private suspend fun replaceTask(updated: CloudUploadTask) {
        val list = settingsDataStore.getSettings().cloudUploadQueue.map {
            if (it.id == updated.id) updated else it
        }
        persistQueue(list)
    }

    private suspend fun removeTask(taskId: String) {
        val list = settingsDataStore.getSettings().cloudUploadQueue.filterNot { it.id == taskId }
        persistQueue(list)
    }

    private suspend fun persistQueue(list: List<CloudUploadTask>) {
        _queue.value = list
        settingsDataStore.setCloudUploadQueue(list)
    }
}
