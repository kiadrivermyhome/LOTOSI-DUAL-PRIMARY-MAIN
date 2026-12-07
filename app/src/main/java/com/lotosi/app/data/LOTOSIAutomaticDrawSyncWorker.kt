package com.lotosi.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lotosi.app.LOTOSIApplication
import com.lotosi.app.domain.G3SessionWorkflowResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Persistent background draw-sync and post-result evaluation.
 *
 * This worker never creates forecasts and never starts neural training. It only
 * admits results through the existing 2-of-3 canonical pipeline, then reconciles
 * immutable forecast receipts against exact canonical TRUE draws.
 */
class LOTOSIAutomaticDrawSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val application = applicationContext.applicationContext as? LOTOSIApplication
            ?: return Result.failure()
        val container = runCatching { application.container }.getOrNull()
            ?: return Result.retry()

        return try {
            when (container.updateAllGamesCoordinator.run()) {
                is UpdateAllGamesRunResult.Completed -> {
                    withContext(Dispatchers.IO) {
                        val evaluatedAt = container.clock.instant()
                            .truncatedTo(ChronoUnit.MILLIS)

                        // Generic Forecast Receipts: exact product + slot + target identity,
                        // canonical TRUE history only, immutable Evaluation journal.
                        container.evaluateMaturedForecastReceipts.execute(evaluatedAt)

                        // G3 session forecasts use the shared Evaluation journal. Evaluate
                        // each stored v2 bank so result scoring does not depend on an open
                        // Dashboard or a manual "Evaluate" action.
                        container.g3CandidateBankRepository.listBankIds()
                            .sorted()
                            .forEach { bankId ->
                                val bank = container.g3CandidateBankRepository.read(bankId)
                                if (bank?.formatVersion == 2) {
                                    val result = container.evaluateG3CandidateBankForecasts.execute(bankId)
                                    if (result is G3SessionWorkflowResult.REJECTED) {
                                        // Keep the job fail-closed. The immutable Bank is
                                        // left untouched and is inspected again next cycle.
                                    }
                                }
                            }
                    }
                    Result.success()
                }
                UpdateAllGamesRunResult.AlreadyRunning -> Result.retry()
                is UpdateAllGamesRunResult.Rejected -> Result.retry()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** Enqueues exactly one durable periodic worker for all configured product/slot streams. */
object LOTOSIAutomaticDrawSyncScheduler {
    const val UNIQUE_WORK_NAME = "lotosi-automatic-draw-sync-v1"
    const val WORK_TAG = "lotosi-automatic-draw-sync"
    const val INTERVAL_MINUTES = 15L

    internal fun buildRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<LOTOSIAutomaticDrawSyncWorker>(
            INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                15,
                TimeUnit.MINUTES
            )
            .addTag(WORK_TAG)
            .build()

    fun ensureScheduled(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                buildRequest()
            )
    }
}
