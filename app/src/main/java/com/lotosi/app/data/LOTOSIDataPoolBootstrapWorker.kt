package com.lotosi.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lotosi.app.LOTOSIApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.TimeUnit

/** Shared in-process gate: pull/merge must finish before a device snapshot is exported. */
object LOTOSIGitHubDataSyncLock {
    val mutex = Mutex()
}

/**
 * Checks the current GitHub Data Pool on startup/after authorization.
 * This worker never contacts lottery-provider websites.
 */
class LOTOSIDataPoolBootstrapWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        setProgress(workDataOf("data_pool_status" to "STARTING"))
        val application = applicationContext.applicationContext as? LOTOSIApplication
            ?: return Result.failure(
                workDataOf(
                    "data_pool_status" to "FAILED",
                    "data_pool_error" to "LOTOSI Application container is unavailable."
                )
            )
        val container = runCatching { application.container }.getOrNull()
            ?: run {
                setProgress(
                    workDataOf(
                        "data_pool_status" to "RETRY",
                        "data_pool_error" to "LOTOSI application container is not initialized yet."
                    )
                )
                return Result.retry()
            }

        return try {
            withContext(Dispatchers.IO) {
                val mutex = LOTOSIGitHubDataSyncLock.mutex
                mutex.lock()
                try {
                    val accessToken = container.githubDeviceAuthRepository.getValidAccessToken()
                    setProgress(
                        workDataOf(
                            "data_pool_status" to "FETCHING_RELEASE",
                            "data_pool_authenticated" to !accessToken.isNullOrBlank()
                        )
                    )
                    when (val result = container.githubDataPoolBootstrapper.synchronizeLatestFromGitHub(accessToken)) {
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
                        is GitHubDataPoolInstallResult.Updated -> {
                            LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(applicationContext)
                            Result.success(
                                workDataOf(
                                    "data_pool_status" to "UPDATED",
                                    "canonical_records_added" to result.canonicalRecordsAdded,
                                    "evidence_references_added" to result.evidenceReferencesAdded,
                                    "canonical_record_count" to result.recordCount,
                                    "archive_sha256" to result.archiveSha256
                                )
                            )
                        }
                        GitHubDataPoolInstallResult.AlreadyCurrent -> {
                            LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(applicationContext)
                            Result.success(workDataOf("data_pool_status" to "ALREADY_CURRENT"))
                        }
                        GitHubDataPoolInstallResult.NoPublishedPool -> {
                            Result.success(
                                workDataOf(
                                    "data_pool_status" to "NO_PUBLISHED_POOL",
                                    "data_pool_message" to "Chưa có Release data-pool-current được công bố."
                                )
                            )
                        }
                        GitHubDataPoolInstallResult.AlreadyHasLocalData -> {
                            Result.failure(
                                workDataOf(
                                    "data_pool_status" to "UNEXPECTED_LEGACY_RESULT",
                                    "data_pool_message" to "Từ chối nhập vì trạng thái kho cục bộ không phù hợp."
                                )
                            )
                        }
                    }
                } finally {
                    mutex.unlock()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // WorkManager Result.retry() does not accept output Data. Persist
            // the diagnostic as progress before asking WorkManager to retry.
            // This keeps retries enabled without silently discarding the cause.
            setProgress(
                workDataOf(
                    "data_pool_status" to "RETRY",
                    "data_pool_error" to (error.message ?: error.javaClass.simpleName).take(500)
                )
            )
            Result.retry()
        }
    }
}

/** Schedules a startup check; the worker performs the HTTPS probe itself. */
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

    /** User-requested manual pull; replaces any stale queued retry and runs now. */
    fun syncNow(context: Context) {
        enqueue(context, ExistingWorkPolicy.REPLACE)
    }

    private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
        // Avoid relying on WorkManager's connectivity callback: some Android
        // emulators can browse GitHub while reporting network constraints as
        // unsatisfied. The worker makes bounded HTTPS requests and reports the
        // actual error; WorkManager retries with exponential backoff.
        val request = OneTimeWorkRequestBuilder<LOTOSIDataPoolBootstrapWorker>()
            // Prefer immediate execution for a user-triggered 30 MB Data Pool
            // pull. If Android's expedited quota is exhausted, fall back to a
            // normal request instead of dropping or failing the synchronization.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(
                workDataOf("data_pool_requested_at_epoch_ms" to System.currentTimeMillis())
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30L,
                TimeUnit.SECONDS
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
