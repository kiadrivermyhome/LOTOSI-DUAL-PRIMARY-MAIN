package com.lotosi.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lotosi.app.LOTOSIApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * One-time first-install bootstrap. This worker downloads only the immutable
 * GitHub Release bundle; it never contacts lottery provider websites.
 */
class LOTOSIDataPoolBootstrapWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val application = applicationContext.applicationContext as? LOTOSIApplication
            ?: return Result.failure()
        val container = runCatching { application.container }.getOrNull()
            ?: return Result.retry()

        return try {
            withContext(Dispatchers.IO) {
                val accessToken = container.githubDeviceAuthRepository.getValidAccessToken()
                when (val result = container.githubDataPoolBootstrapper.installIfLocalStoreIsEmpty(accessToken)) {
                    is GitHubDataPoolInstallResult.Installed -> {
                        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(applicationContext)
                        Result.success(
                            workDataOf(
                                "data_pool_status" to "INSTALLED",
                                "canonical_record_count" to result.recordCount,
                                "archive_sha256" to result.archiveSha256
                            )
                        )
                    }
                    GitHubDataPoolInstallResult.AlreadyHasLocalData -> {
                        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(applicationContext)
                        Result.success(
                            workDataOf("data_pool_status" to "SKIPPED_LOCAL_DATA_EXISTS")
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** Schedules exactly one immediate, network-constrained first-install bootstrap. */
object LOTOSIDataPoolBootstrapScheduler {
    const val UNIQUE_WORK_NAME = "lotosi-github-data-pool-first-install-v1"
    const val WORK_TAG = "lotosi-github-data-pool-bootstrap"

    fun ensureScheduled(context: Context) {
        enqueue(context, ExistingWorkPolicy.KEEP)
    }

    /** Replaces an unauthenticated retry after the user completes GitHub Device Flow. */
    fun retryAfterAuthorization(context: Context) {
        enqueue(context, ExistingWorkPolicy.REPLACE)
    }

    private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<LOTOSIDataPoolBootstrapWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30L,
                TimeUnit.MINUTES
            )
            .addTag(WORK_TAG)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            policy,
            request
        )
    }
}
