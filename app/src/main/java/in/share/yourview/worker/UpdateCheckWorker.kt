package `in`.share.yourview.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import `in`.share.yourview.network.UpdateCheckResult
import `in`.share.yourview.network.UpdateChecker
import `in`.share.yourview.network.UpdateNotifier
import java.util.concurrent.TimeUnit

/**
 * Periodically polls GitHub Releases / manifest URL in the background and posts a system
 * notification whenever a newer signed build of Share2YV is available.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val checker = UpdateChecker()
        return when (val result = checker.checkForUpdateResult(preferFresh = true)) {
            is UpdateCheckResult.UpdateAvailable -> {
                UpdateNotifier.notifyIfNewUpdate(applicationContext, result.info)
                Result.success()
            }
            is UpdateCheckResult.UpToDate -> Result.success()
            is UpdateCheckResult.Error -> {
                if (result.httpCode == 404 || runAttemptCount >= 2) {
                    Result.success()
                } else {
                    Result.retry()
                }
            }
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "share2yv_periodic_update_check"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                4, TimeUnit.HOURS,
                30, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
