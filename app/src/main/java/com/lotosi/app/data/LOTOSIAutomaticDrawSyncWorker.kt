package com.lotosi.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lotosi.app.LOTOSIApplication
import com.lotosi.app.domain.G3SessionWorkflowResult
import com.lotosi.app.domain.LOTOSITime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Persistent background draw-sync and post-result evaluation.
 *
 * It never creates forecasts, trains a model or promotes a candidate. It
 * admits results through the existing 2-of-4 canonical pipeline, evaluates
 * frozen forecasts, dispatches complete G3 OOS banks and builds a read-only
 * feedback replay projection.
 */
class LOTOSIAutomaticDrawSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    companion object {
        const val KEY_SKIP_GITHUB_DATA_POOL = "skip_github_data_pool"
    }

    override suspend fun doWork(): Result {
        val application = applicationContext.applicationContext as? LOTOSIApplication
            ?: return Result.failure()
        val container = runCatching { application.container }.getOrNull()
        if (container == null) {
            runCatching { LOTOSIAutomaticDrawSyncScheduler.scheduleNext(applicationContext) }
            return Result.retry()
        }

        return try {
            // Prefer a verified GitHub pool when available. If no pool is published
            // or GitHub is unreachable, continue with the local checkpoint and approved
            // provider intake. GitHub sync must never block local source reconciliation.
            if (!inputData.getBoolean(KEY_SKIP_GITHUB_DATA_POOL, false)) {
                try {
                    withContext(Dispatchers.IO) {
                        val mutex = LOTOSIGitHubDataSyncLock.mutex
                        mutex.lock()
                        try {
                            val token = container.githubDeviceAuthRepository.getValidAccessToken()
                            container.githubDataPoolBootstrapper.synchronizeLatestFromGitHub(token)
                        } finally {
                            mutex.unlock()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // GitHub network/auth problems must not block the approved 2-of-4 intake.
                }
            }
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
                                "automatic_training_history_policy" to "NATURAL_DRAW_ID_SEQUENCE_ONLY",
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
        } finally {
            // Do not resurrect the unique chain when WorkManager or a test fixture
            // explicitly cancels this worker. Normal completion still schedules
            // the next post-result slot; source gates keep it idempotent.
            if (!isStopped) {
                runCatching { LOTOSIAutomaticDrawSyncScheduler.scheduleNext(applicationContext) }
            }
        }
    }
}

/** Stable, side-effect-free contract for two local daily provider polling windows. */
internal data class LOTOSIAutomaticDrawSyncWorkContract(
    val uniqueName: String,
    val tag: String,
    val firstPollTime: LocalTime,
    val secondPollTime: LocalTime,
    val requiredNetworkType: NetworkType,
    val backoffPolicy: BackoffPolicy,
    val backoffDelayMinutes: Long
) {
    fun validate() {
        require(uniqueName.isNotBlank())
        require(tag.isNotBlank())
        require(firstPollTime == LocalTime.of(13, 20))
        require(secondPollTime == LocalTime.of(21, 20))
        require(secondPollTime.isAfter(firstPollTime))
        require(requiredNetworkType == NetworkType.CONNECTED)
        require(backoffPolicy == BackoffPolicy.EXPONENTIAL)
        require(backoffDelayMinutes >= 15L)
    }
}

/**
 * Single recurring chain: 13:20 and 21:20 Asia/Ho_Chi_Minh.
 * The persistent source gate allows non-Lotto products once per draw-day and
 * Lotto 5/35 once in each DAY_13/NIGHT_21 window.
 */
object LOTOSIAutomaticDrawSyncScheduler {
    const val MANUAL_PROVIDER_SYNC_WORK_NAME = "lotosi-manual-provider-sync-v1"
    const val LEGACY_UNIQUE_WORK_NAME = "lotosi-automatic-draw-sync-v1"
    const val UNIQUE_WORK_NAME = "lotosi-automatic-draw-sync-daily-v2"
    const val WORK_TAG = "lotosi-automatic-draw-sync-daily"
    val FIRST_POLL_TIME: LocalTime = LocalTime.of(13, 20)
    val SECOND_POLL_TIME: LocalTime = LocalTime.of(21, 20)

    internal fun workContract() = LOTOSIAutomaticDrawSyncWorkContract(
        uniqueName = UNIQUE_WORK_NAME,
        tag = WORK_TAG,
        firstPollTime = FIRST_POLL_TIME,
        secondPollTime = SECOND_POLL_TIME,
        requiredNetworkType = NetworkType.CONNECTED,
        backoffPolicy = BackoffPolicy.EXPONENTIAL,
        backoffDelayMinutes = 15L
    ).also { it.validate() }

    /** Returns the next post-result slot in the configured LOTOSI timezone. */
    internal fun nextRunAt(now: Instant): Instant {
        val zone = LOTOSITime.zoneId
        val localNow = now.atZone(zone)
        val today = localNow.toLocalDate()
        val first = today.atTime(FIRST_POLL_TIME).atZone(zone)
        val second = today.atTime(SECOND_POLL_TIME).atZone(zone)
        return when {
            localNow.isBefore(first) -> first.toInstant()
            localNow.isBefore(second) -> second.toInstant()
            else -> today.plusDays(1).atTime(FIRST_POLL_TIME).atZone(zone).toInstant()
        }
    }

    internal fun buildRequest(now: Instant): OneTimeWorkRequest {
        val contract = workContract()
        val delay = Duration.between(now, nextRunAt(now)).toMillis().coerceAtLeast(1L)
        return OneTimeWorkRequestBuilder<LOTOSIAutomaticDrawSyncWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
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

    /** Called on app start; a new/empty phone gets one immediate bootstrap. */
    fun ensureScheduled(context: Context, initialBootstrapRequired: Boolean = false) {
        val manager = WorkManager.getInstance(context.applicationContext)
        // Remove the former 15-minute periodic poll installed by older APK builds.
        manager.cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME)
        val request = if (initialBootstrapRequired) buildImmediateRequest() else buildRequest(Instant.now())
        manager.enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    internal fun buildImmediateRequest(): OneTimeWorkRequest {
        val contract = workContract()
        return OneTimeWorkRequestBuilder<LOTOSIAutomaticDrawSyncWorker>()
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

    /** Runs approved provider intake immediately without attempting GitHub Data Pool. */
    fun syncApprovedProvidersNow(context: Context) {
        val contract = workContract()
        val request = OneTimeWorkRequestBuilder<LOTOSIAutomaticDrawSyncWorker>()
            .setInputData(workDataOf(LOTOSIAutomaticDrawSyncWorker.KEY_SKIP_GITHUB_DATA_POOL to true))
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
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            MANUAL_PROVIDER_SYNC_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /** Called by the running worker to append exactly one next daily time slot. */
    fun scheduleNext(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            buildRequest(Instant.now())
        )
    }
}
