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
import androidx.work.workDataOf
import com.lotosi.app.LOTOSIApplication
import com.lotosi.app.domain.G3SessionWorkflowResult
import com.lotosi.app.domain.TrainingHistoryWindowPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Persistent background draw-sync and post-result evaluation.
 *
 * It never creates forecasts, trains a model or promotes a candidate. It
 * admits results through the existing 2-of-3 canonical pipeline, evaluates
 * frozen forecasts, dispatches complete G3 OOS banks and builds a read-only
 * feedback replay projection.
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

                        val numericEvaluation =
                            container.evaluateMaturedForecastReceipts.execute(evaluatedAt)

                        var g3Evaluated = 0
                        var g3AlreadyEvaluated = 0
                        var g3Pending = 0
                        var g3Rejected = 0
                        container.g3CandidateBankRepository.listBankIds()
                            .sorted()
                            .forEach { bankId ->
                                val bank = container.g3CandidateBankRepository.read(bankId)
                                if (bank?.formatVersion == 2) {
                                    when (val result = container.evaluateG3CandidateBankForecasts.execute(bankId)) {
                                        is G3SessionWorkflowResult.COMPLETED -> {
                                            g3Evaluated += result.summary.completedCount
                                            g3AlreadyEvaluated += result.summary.alreadyCompletedCount
                                            g3Pending += result.summary.pendingCount
                                            g3Rejected += result.summary.rejectedCount
                                        }
                                        is G3SessionWorkflowResult.REJECTED -> g3Rejected++
                                    }
                                }
                            }

                        // Runs only after all declared sessions have one exact Evaluation version
                        // and the predeclared OOS range has ended. No partial-target scoring.
                        val g3Oos = container.runReadyG3CandidateBankOos.execute(evaluatedAt)

                        // Read-only projection over immutable Forecast/Evaluation journals.
                        // +1 ms includes receipts evaluated at evaluatedAt under strict-before rules.
                        val feedbackReplay = container.inspectFeedbackReplayDataset.execute(
                            evaluatedAt.plusMillis(1)
                        )

                        // Read-only automatic-history gate audit on every successful sync.
                        // This reports eligibility only; it cannot activate the disabled trainer.
                        val trainingHistoryAudit = container.auditCanonicalHistoryCoverage.execute()
                        val automaticFeaturePreparation =
                            container.prepareAutomaticFeatureDatasets.execute(trainingHistoryAudit)
                        val trainingReadinessByProduct = trainingHistoryAudit.slots
                            .groupBy { it.productId }
                        val trainingReadyStreamCount = trainingReadinessByProduct.values.count { slots ->
                            slots.isNotEmpty() && slots.all { it.automaticTrainingEligible }
                        }
                        val trainingWaitingStreamCount =
                            trainingReadinessByProduct.size - trainingReadyStreamCount

                        Result.success(
                            workDataOf(
                                "numeric_evaluated_count" to numericEvaluation.evaluatedCount,
                                "numeric_pending_count" to numericEvaluation.pendingCount,
                                "g3_evaluated_count" to g3Evaluated,
                                "g3_already_evaluated_count" to g3AlreadyEvaluated,
                                "g3_pending_count" to g3Pending,
                                "g3_rejected_count" to g3Rejected,
                                "g3_oos_completed_count" to g3Oos.completedCount,
                                "g3_oos_already_identical_count" to g3Oos.alreadyIdenticalCount,
                                "g3_oos_waiting_count" to g3Oos.waitingCount,
                                "g3_oos_blocked_count" to g3Oos.blockedCount,
                                "feedback_numeric_eligible_count" to feedbackReplay.eligibleSampleCount,
                                "feedback_numeric_attributed_count" to feedbackReplay.attributedNumericSampleCount,
                                "feedback_g3_eligible_count" to feedbackReplay.eligibleG3SampleCount,
                                "automatic_training_history_ready_stream_count" to trainingReadyStreamCount,
                                "automatic_training_history_waiting_stream_count" to trainingWaitingStreamCount,
                                "automatic_training_history_required_days" to
                                    TrainingHistoryWindowPolicy.MINIMUM_HISTORY_DAYS.toInt(),
                                "automatic_feature_dataset_model_stream_count" to
                                    automaticFeaturePreparation.modelStreamCount,
                                "automatic_feature_dataset_built_count" to
                                    automaticFeaturePreparation.builtCount,
                                "automatic_feature_dataset_already_current_count" to
                                    automaticFeaturePreparation.alreadyCurrentCount,
                                "automatic_feature_dataset_waiting_history_count" to
                                    automaticFeaturePreparation.waitingHistoryCount,
                                "automatic_feature_dataset_rejected_count" to
                                    automaticFeaturePreparation.rejectedCount
                            )
                        )
                    }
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

/** Stable, side-effect-free work specification used by CI contract tests. */
internal data class LOTOSIAutomaticDrawSyncWorkContract(
    val uniqueName: String,
    val tag: String,
    val intervalMinutes: Long,
    val requiredNetworkType: NetworkType,
    val backoffPolicy: BackoffPolicy,
    val backoffDelayMinutes: Long
) {
    fun validate() {
        require(uniqueName.isNotBlank())
        require(tag.isNotBlank())
        require(intervalMinutes >= PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS / 60_000L)
        require(requiredNetworkType == NetworkType.CONNECTED)
        require(backoffPolicy == BackoffPolicy.EXPONENTIAL)
        require(backoffDelayMinutes >= 15L)
    }
}

/** Enqueues exactly one durable periodic worker for all configured product/slot streams. */
object LOTOSIAutomaticDrawSyncScheduler {
    const val UNIQUE_WORK_NAME = "lotosi-automatic-draw-sync-v1"
    const val WORK_TAG = "lotosi-automatic-draw-sync"
    const val INTERVAL_MINUTES = 15L

    internal fun workContract() = LOTOSIAutomaticDrawSyncWorkContract(
        uniqueName = UNIQUE_WORK_NAME,
        tag = WORK_TAG,
        intervalMinutes = INTERVAL_MINUTES,
        requiredNetworkType = NetworkType.CONNECTED,
        backoffPolicy = BackoffPolicy.EXPONENTIAL,
        backoffDelayMinutes = 15L
    ).also { it.validate() }

    internal fun buildRequest(): PeriodicWorkRequest {
        val contract = workContract()
        return PeriodicWorkRequestBuilder<LOTOSIAutomaticDrawSyncWorker>(
            contract.intervalMinutes,
            TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(contract.requiredNetworkType)
                    .build()
            )
            .setBackoffCriteria(
                contract.backoffPolicy,
                contract.backoffDelayMinutes,
                TimeUnit.MINUTES
            )
            .addTag(contract.tag)
            .build()
    }

    fun ensureScheduled(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                buildRequest()
            )
    }
}
