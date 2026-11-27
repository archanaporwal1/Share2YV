package `in`.share.yourview.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import `in`.share.yourview.R
import `in`.share.yourview.data.AppDatabase
import `in`.share.yourview.data.TransferStatus
import `in`.share.yourview.network.UploadRepository
import `in`.share.yourview.network.UploadResult
import java.io.File

class UploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val transferId = inputData.getString(KEY_TRANSFER_ID) ?: return Result.failure()
        val pin = inputData.getString(KEY_PIN) ?: return Result.failure()
        val filePath = inputData.getString(KEY_FILE_PATH) ?: return Result.failure()
        val displayName = inputData.getString(KEY_DISPLAY_NAME) ?: "file"
        val mimeType = inputData.getString(KEY_MIME_TYPE) ?: "application/octet-stream"
        val sizeBytes = inputData.getLong(KEY_SIZE_BYTES, -1L)

        val dao = AppDatabase.getInstance(applicationContext).transferDao()
        val repository = UploadRepository(applicationContext)

        dao.updateStatus(
            id = transferId,
            status = TransferStatus.UPLOADING,
            serverFilePath = null,
            errorMessage = null
        )

        runCatching {
            setForeground(createForegroundInfo(transferId.hashCode(), displayName))
        }

        return when (
            val result = repository.uploadFileStreaming(
                rawPin = pin,
                localFilePathOrUri = filePath,
                displayName = displayName,
                mimeType = mimeType,
                declaredSizeBytes = sizeBytes
            )
        ) {
            is UploadResult.Success -> {
                dao.updateStatus(
                    id = transferId,
                    status = TransferStatus.SENT,
                    serverFilePath = result.serverFile,
                    errorMessage = null
                )
                // Clean up temporary staged file after successful transfer
                runCatching {
                    val f = File(filePath)
                    if (f.exists() && f.absolutePath.contains(applicationContext.cacheDir.absolutePath)) {
                        f.delete()
                    }
                }
                Result.success()
            }
            is UploadResult.Failure -> {
                dao.updateStatus(
                    id = transferId,
                    status = TransferStatus.FAILED,
                    serverFilePath = null,
                    errorMessage = result.errorMessage
                )
                Result.failure(
                    Data.Builder().putString(KEY_ERROR, result.errorMessage).build()
                )
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val transferId = inputData.getString(KEY_TRANSFER_ID) ?: "upload"
        val displayName = inputData.getString(KEY_DISPLAY_NAME) ?: "file"
        return createForegroundInfo(transferId.hashCode(), displayName)
    }

    private fun createForegroundInfo(notificationId: Int, fileName: String): ForegroundInfo {
        ensureNotificationChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(applicationContext.getString(R.string.upload_notification_title))
            .setContentText(fileName)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                applicationContext.getString(R.string.upload_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = applicationContext.getString(R.string.upload_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "share2yv_upload_transfers"
        const val KEY_TRANSFER_ID = "transfer_id"
        const val KEY_PIN = "pin"
        const val KEY_FILE_PATH = "file_path"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_SIZE_BYTES = "size_bytes"
        const val KEY_ERROR = "error"

        fun enqueue(
            context: Context,
            transferId: String,
            pin: String,
            localFilePath: String,
            displayName: String,
            mimeType: String,
            sizeBytes: Long
        ) {
            val inputData = Data.Builder()
                .putString(KEY_TRANSFER_ID, transferId)
                .putString(KEY_PIN, pin)
                .putString(KEY_FILE_PATH, localFilePath)
                .putString(KEY_DISPLAY_NAME, displayName)
                .putString(KEY_MIME_TYPE, mimeType)
                .putLong(KEY_SIZE_BYTES, sizeBytes)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(inputData)
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .addTag("upload_$transferId")
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "upload_$transferId",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
