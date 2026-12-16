package com.lotosi.app.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf

/**
 * Legacy compatibility shim.
 *
 * GitHub Data Pool bootstrap is intentionally disabled in the Android app.
 * Local provider ingestion and local verified-pool storage are not affected.
 */
object LOTOSIDataPoolBootstrapScheduler {
    const val UNIQUE_WORK_NAME = "lotosi-github-data-pool-first-install-v1"
    const val WORK_TAG = "lotosi-github-data-pool-bootstrap"

    fun cancel(context: Context) {
        androidx.work.WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(UNIQUE_WORK_NAME)
        androidx.work.WorkManager.getInstance(context.applicationContext)
            .cancelAllWorkByTag(WORK_TAG)
    }

    fun ensureScheduled(context: Context) = cancel(context)
    fun retryAfterAuthorization(context: Context) = cancel(context)
}

class LOTOSIDataPoolBootstrapWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        Result.success(workDataOf("data_pool_status" to "DISABLED_BY_LOCAL_POOL_POLICY"))
}
