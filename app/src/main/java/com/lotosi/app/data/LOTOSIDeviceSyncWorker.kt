package com.lotosi.app.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.workDataOf

/**
 * Legacy compatibility shim. The APK no longer pulls or pushes Data Pool
 * snapshots through GitHub. Provider ingestion remains a separate local flow.
 */
class LOTOSIDeviceSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        Result.success(workDataOf("device_sync_status" to "DISABLED_BY_LOCAL_POOL_POLICY"))
}

/** Cancels legacy WorkManager jobs so an upgraded APK does not keep syncing. */
object LOTOSIDeviceSyncScheduler {
    const val UNIQUE_PERIODIC_WORK_NAME = "lotosi-github-device-sync-periodic-v1"
    const val UNIQUE_IMMEDIATE_WORK_NAME = "lotosi-github-device-sync-now-v1"
    const val WORK_TAG = "lotosi-github-device-sync"

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_IMMEDIATE_WORK_NAME)
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(WORK_TAG)
    }

    fun ensurePeriodic(context: Context) = cancel(context)
    fun syncNow(context: Context) = cancel(context)
}
