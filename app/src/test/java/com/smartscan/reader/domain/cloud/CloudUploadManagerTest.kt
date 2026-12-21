package com.smartscan.reader.domain.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.CloudSyncStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class CloudUploadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class MemoryDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(flow.value)
            flow.value = next
            return next
        }
    }

    @Test
    fun enqueueSuccessUpdatesRoomAndDeletesTempFile() = runTest {
        val ds = SettingsDataStore(MemoryDataStore())
        val statusLog = mutableListOf<Triple<String, String, String>>()
        val tempPdf = tempFolder.newFile("temp_export.pdf").apply { writeText("PDF") }

        val manager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { provider, file, fileName, folder ->
                Result.success(
                    CloudUploadResult(
                        provider = provider,
                        remoteId = "r1",
                        remotePath = "${folder?.name}/$fileName",
                        fileName = fileName,
                        sizeBytes = file.length()
                    )
                )
            },
            statusUpdater = { docId, status, path ->
                statusLog += Triple(docId, status, path)
            },
            networkChecker = { true },
            scope = this,
            retryDelayMsProvider = { 0L }
        )

        manager.enqueueUpload(
            documentId = "doc-1",
            documentTitle = "261221_QD_125_Phe duyet du an",
            filePath = tempPdf.absolutePath,
            provider = CloudProviderType.GOOGLE_DRIVE,
            folder = CloudFolder("f1", "SmartScan Reader"),
            deleteFileAfterUpload = true,
            autoStartProcessing = false
        )
        manager.processQueue()

        assertTrue(manager.queue.value.isEmpty())
        assertFalse(tempPdf.exists())
        assertEquals(CloudSyncStatus.SYNCED, statusLog.last().second)
        assertTrue(statusLog.last().third.startsWith("Drive:SmartScan Reader/261221_QD_125_Phe duyet du an.pdf"))
    }

    @Test
    fun offlineQueueRetriesAutomaticallyWhenNetworkReturns() = runTest {
        val ds = SettingsDataStore(MemoryDataStore())
        var online = false
        val statusMap = mutableMapOf<String, String>()
        val pdf = tempFolder.newFile("offline.pdf").apply { writeText("PDF") }

        val manager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { provider, file, fileName, _ ->
                Result.success(CloudUploadResult(provider, "id1", "/SmartScan/$fileName", fileName, file.length()))
            },
            statusUpdater = { docId, status, _ -> statusMap[docId] = status },
            networkChecker = { online },
            scope = this,
            retryDelayMsProvider = { 0L }
        )

        manager.enqueueUpload(
            documentId = "doc-off",
            documentTitle = "261221_Hoa don",
            filePath = pdf.absolutePath,
            provider = CloudProviderType.DROPBOX,
            folder = CloudFolder("/SmartScan", "SmartScan", "/SmartScan"),
            deleteFileAfterUpload = false,
            autoStartProcessing = false
        )
        manager.processQueue()
        assertEquals(1, manager.queue.value.size)
        assertEquals(CloudSyncStatus.UPLOADING, statusMap["doc-off"])

        online = true
        manager.onNetworkAvailable()
        assertTrue(manager.queue.value.isEmpty())
        assertEquals(CloudSyncStatus.SYNCED, statusMap["doc-off"])
        assertTrue(pdf.exists())
    }

    @Test
    fun retryableErrorsRetryUpToSuccessAndNonRetryableMarksFailed() = runTest {
        val ds = SettingsDataStore(MemoryDataStore())
        val statusMap = mutableMapOf<String, String>()
        var attempts = 0
        val pdf = tempFolder.newFile("flaky.pdf").apply { writeText("PDF") }

        val manager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { provider, file, fileName, _ ->
                attempts++
                if (attempts < 3) {
                    Result.failure(IOException("Timeout"))
                } else {
                    Result.success(CloudUploadResult(provider, "ok", "OneDrive/$fileName", fileName, file.length()))
                }
            },
            statusUpdater = { docId, status, _ -> statusMap[docId] = status },
            networkChecker = { true },
            scope = this,
            retryDelayMsProvider = { 0L }
        )

        manager.enqueueUpload(
            documentId = "doc-flaky",
            documentTitle = "Flaky Doc",
            filePath = pdf.absolutePath,
            provider = CloudProviderType.ONEDRIVE,
            folder = CloudFolder("od1", "SmartScan"),
            autoStartProcessing = false
        )
        manager.processQueue()
        assertEquals(3, attempts)
        assertEquals(CloudSyncStatus.SYNCED, statusMap["doc-flaky"])

        // Permanent 400 error fails immediately without wasting retries
        var permanentAttempts = 0
        val failingManager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { _, _, _, _ ->
                permanentAttempts++
                Result.failure(CloudApiException(400, "Bad request", isRetryable = false))
            },
            statusUpdater = { docId, status, _ -> statusMap[docId] = status },
            networkChecker = { true },
            scope = this,
            retryDelayMsProvider = { 0L }
        )
        failingManager.enqueueUpload(
            documentId = "doc-bad",
            documentTitle = "Bad Doc",
            filePath = pdf.absolutePath,
            provider = CloudProviderType.GOOGLE_DRIVE,
            folder = null,
            autoStartProcessing = false
        )
        failingManager.processQueue()
        assertEquals(1, permanentAttempts)
        assertEquals(CloudSyncStatus.FAILED, statusMap["doc-bad"])
        assertEquals(CloudUploadTask.STATUS_FAILED, failingManager.queue.value.first().status)
    }

    @Test
    fun resetsStuckUploadingTasksOnStartupAndStagesTempFilesDurably() = runTest {
        val ds = SettingsDataStore(MemoryDataStore())
        val pendingDir = tempFolder.newFolder("pending_uploads")
        val cacheExport1 = tempFolder.newFile("cache_export_1.pdf").apply { writeText("OLD-PDF") }
        val cacheExport2 = tempFolder.newFile("cache_export_2.pdf").apply { writeText("NEW-PDF") }
        var scheduledCalls = 0

        // Seed task stuck at STATUS_UPLOADING after simulated crash/kill
        ds.setCloudUploadQueue(
            listOf(
                CloudUploadTask(
                    id = "stuck-1",
                    documentId = "doc-stuck",
                    documentTitle = "Stuck Doc",
                    filePath = cacheExport1.absolutePath,
                    fileName = "Stuck Doc.pdf",
                    provider = CloudProviderType.ONEDRIVE,
                    status = CloudUploadTask.STATUS_UPLOADING
                )
            )
        )

        val manager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { provider, file, fileName, _ ->
                Result.success(CloudUploadResult(provider, "ok", "Drive/$fileName", fileName, file.length()))
            },
            statusUpdater = { _, _, _ -> },
            networkChecker = { true },
            scope = this,
            retryDelayMsProvider = { 0L },
            pendingUploadsDir = pendingDir,
            workScheduler = CloudUploadWorkScheduler { scheduledCalls++ }
        )

        manager.loadInitialQueue(resetStuckUploading = true)
        assertEquals(CloudUploadTask.STATUS_PENDING, manager.queue.value.first().status)
        assertTrue(scheduledCalls >= 1)

        // Stage first temp file -> moved into pendingUploadsDir
        val task1 = manager.enqueueUpload(
            documentId = "doc-stage",
            documentTitle = "Stage Doc",
            filePath = cacheExport1.absolutePath,
            provider = CloudProviderType.GOOGLE_DRIVE,
            folder = null,
            deleteFileAfterUpload = true,
            autoStartProcessing = false
        )
        assertFalse(cacheExport1.exists())
        assertTrue(File(task1.filePath).parentFile?.canonicalPath == pendingDir.canonicalPath)
        assertTrue(File(task1.filePath).exists())

        // Replace same (documentId, provider) -> old temp file cleaned up
        val task2 = manager.enqueueUpload(
            documentId = "doc-stage",
            documentTitle = "Stage Doc",
            filePath = cacheExport2.absolutePath,
            provider = CloudProviderType.GOOGLE_DRIVE,
            folder = null,
            deleteFileAfterUpload = true,
            autoStartProcessing = false
        )
        assertFalse("Old replaced temp file must be deleted", File(task1.filePath).exists())
        assertTrue(File(task2.filePath).exists())
    }

    @Test
    fun concurrentEnqueuePreservesAllDistinctTasksAtomically() = runTest {
        val ds = SettingsDataStore(MemoryDataStore())
        val pdf = tempFolder.newFile("concurrent.pdf").apply { writeText("PDF") }
        val manager = CloudUploadManager(
            settingsDataStore = ds,
            uploader = { provider, file, fileName, _ ->
                Result.success(CloudUploadResult(provider, "ok", "$fileName", fileName, file.length()))
            },
            statusUpdater = { _, _, _ -> },
            networkChecker = { false },
            scope = this,
            retryDelayMsProvider = { 0L }
        )

        (1..12).map { idx ->
            async {
                manager.enqueueUpload(
                    documentId = "doc-$idx",
                    documentTitle = "Doc $idx",
                    filePath = pdf.absolutePath,
                    provider = CloudProviderType.GOOGLE_DRIVE,
                    folder = null,
                    deleteFileAfterUpload = false,
                    autoStartProcessing = false
                )
            }
        }.awaitAll()

        assertEquals(12, manager.queue.value.size)
        assertEquals(12, ds.getSettings().cloudUploadQueue.size)
    }
}
