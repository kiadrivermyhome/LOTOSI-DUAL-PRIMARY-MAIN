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
class LOTOSIDataPoolBootstrapWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        Result.success(workDataOf("data_pool_status" to "DISABLED_BY_LOCAL_POOL_POLICY"))
}
