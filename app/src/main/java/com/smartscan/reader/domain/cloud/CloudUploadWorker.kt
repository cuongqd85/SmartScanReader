package com.smartscan.reader.domain.cloud

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.smartscan.reader.SmartScanApp
import java.util.concurrent.TimeUnit

/**
 * Worker bền vững dùng Android WorkManager để xử lý hàng đợi tải PDF lên Cloud
 * ngay cả khi người dùng thu nhỏ hoặc thoát ứng dụng.
 */
class CloudUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SmartScanApp ?: return Result.failure()
        val manager = app.container.cloudUploadManager
        manager.loadInitialQueue(resetStuckUploading = false)
        val summary = manager.processQueueWithSummary()
        return if (summary.pendingRetryCount > 0 || summary.wentOffline) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "smartscan_cloud_upload_queue"
        private const val INITIAL_BACKOFF_SECONDS = 30L

        fun scheduler(context: Context): CloudUploadWorkScheduler {
            val appContext = context.applicationContext
            return CloudUploadWorkScheduler { replaceExisting ->
                enqueue(appContext, replaceExisting)
            }
        }

        fun enqueue(context: Context, replaceExisting: Boolean = false) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = OneTimeWorkRequestBuilder<CloudUploadWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        INITIAL_BACKOFF_SECONDS,
                        TimeUnit.SECONDS
                    )
                    .build()
                val policy = if (replaceExisting) {
                    ExistingWorkPolicy.REPLACE
                } else {
                    ExistingWorkPolicy.KEEP
                }
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request)
            }
        }
    }
}
