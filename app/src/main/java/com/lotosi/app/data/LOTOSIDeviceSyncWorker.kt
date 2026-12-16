package com.lotosi.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lotosi.app.LOTOSIApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Bidirectional GitHub synchronization:
 * 1) pull the newest published Data Pool and append-merge it locally;
 * 2) export the resulting complete local history/evidence snapshot to the inbox.
 */
class LOTOSIDeviceSyncWorker(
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
                val syncMutex = LOTOSIGitHubDataSyncLock.mutex
                syncMutex.lock()
                try {
                    val token = container.githubDeviceAuthRepository.getValidAccessToken()
                        ?: return@withContext Result.success(
                            workDataOf("device_sync_status" to "NOT_CONNECTED")
                        )
                    if (token.isBlank()) {
                        return@withContext Result.success(
                            workDataOf("device_sync_status" to "NOT_CONNECTED")
                        )
                    }

                    val pullResult = container.githubDataPoolBootstrapper.synchronizeLatestFromGitHub(token)
                    val local = container.canonicalDrawHistoryRepository.storageStats()
                    if (local.recordCount == 0 || local.evidenceReferenceCount == 0) {
                        return@withContext Result.success(
                            workDataOf(
                                "device_sync_status" to "NO_LOCAL_DATA",
                                "data_pool_sync_status" to when (pullResult) {
                                    is GitHubDataPoolInstallResult.Installed -> "INSTALLED"
                                    is GitHubDataPoolInstallResult.Updated -> "UPDATED"
                                    GitHubDataPoolInstallResult.AlreadyCurrent -> "ALREADY_CURRENT"
                                    GitHubDataPoolInstallResult.NoPublishedPool -> "NO_PUBLISHED_POOL"
                                    GitHubDataPoolInstallResult.AlreadyHasLocalData -> "UNEXPECTED_LEGACY_RESULT"
                                }
                            )
                        )
                    }

                    val snapshot = container.githubDeviceSyncSnapshotExporter.createSnapshot()
                    try {
                        val upload = container.githubDeviceSyncUploader.upload(snapshot)
                        Result.success(
                            workDataOf(
                                "device_sync_status" to if (upload.alreadyUploaded) "ALREADY_CURRENT" else "UPLOADED",
                                "device_sync_asset" to upload.assetName,
                                "device_sync_sha256" to upload.archiveSha256,
                                "canonical_record_count" to snapshot.canonicalRecordCount,
                                "evidence_reference_count" to snapshot.evidenceReferenceCount,
                                "data_pool_sync_status" to when (pullResult) {
                                    is GitHubDataPoolInstallResult.Installed -> "INSTALLED"
                                    is GitHubDataPoolInstallResult.Updated -> "UPDATED"
                                    GitHubDataPoolInstallResult.AlreadyCurrent -> "ALREADY_CURRENT"
                                    GitHubDataPoolInstallResult.NoPublishedPool -> "NO_PUBLISHED_POOL"
                                    GitHubDataPoolInstallResult.AlreadyHasLocalData -> "UNEXPECTED_LEGACY_RESULT"
                                }
                            )
                        )
                    } finally {
                        snapshot.archiveFile.delete()
                    }
                } finally {
                    syncMutex.unlock()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** WorkManager retries the pull-then-push exchange whenever the device has network access. */
object LOTOSIDeviceSyncScheduler {
    const val UNIQUE_PERIODIC_WORK_NAME = "lotosi-github-device-sync-periodic-v1"
    const val UNIQUE_IMMEDIATE_WORK_NAME = "lotosi-github-device-sync-now-v1"
    const val WORK_TAG = "lotosi-github-device-sync"

    fun ensurePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<LOTOSIDeviceSyncWorker>(
            15L,
            TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<LOTOSIDeviceSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
