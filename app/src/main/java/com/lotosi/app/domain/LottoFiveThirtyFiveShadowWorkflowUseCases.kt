package com.lotosi.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class LottoFiveThirtyFiveShadowDiagnosticRequest(
    val cutoffAt: Instant,
    val targetDrawSlot: String,
    val ticketCount: Int = 5,
    val randomSeed: Long? = null
)

sealed interface LottoFiveThirtyFiveShadowDiagnosticResult {
    data class COMPLETED(
        val snapshotId: String,
        val historyFingerprint: String,
        val output: LottoFiveThirtyFiveOnlineLogisticShadowOutput,
        val ticketSelection: LottoFiveThirtyFiveShadowTicketSelection
    ) : LottoFiveThirtyFiveShadowDiagnosticResult

    data class REJECTED(val reason: String) : LottoFiveThirtyFiveShadowDiagnosticResult
}

/** Creates one pooled ALL_SESSIONS snapshot, then runs the MAIN and BONUS scorers. */
class RunLottoFiveThirtyFiveShadowDiagnosticUseCase(
    private val snapshotCreator: DatasetSnapshotCreator
) {
    fun execute(
        request: LottoFiveThirtyFiveShadowDiagnosticRequest
    ): LottoFiveThirtyFiveShadowDiagnosticResult {
        if (request.cutoffAt.nano % 1_000_000 != 0) {
            return rejected("LOTTO 5/35 SHADOW cutoff must use exact millisecond precision.")
        }
        if (request.ticketCount !in 1..100) {
            return rejected("LOTTO 5/35 ticket count must be between 1 and 100.")
        }
        if (LotteryProduct.LOTTO_5_35.drawSlots.none { it.slotId == request.targetDrawSlot }) {
            return rejected("Requested LOTTO 5/35 target slot is not configured.")
        }

        val created = snapshotCreator.execute(
            CreateDatasetSnapshotRequest(
                productId = LotteryProduct.LOTTO_5_35.productId,
                cutoffAt = request.cutoffAt
            )
        )
        if (created !is DatasetSnapshotCreateResult.CREATED) {
            return rejected((created as DatasetSnapshotCreateResult.REJECTED).reason)
        }
        val snapshot = created.snapshot
        if (snapshot.productId != LotteryProduct.LOTTO_5_35.productId ||
            snapshot.poolId != LotteryDataPool.LOTTO_POOL.poolId ||
            snapshot.drawSlot != DatasetSnapshotScope.ALL_SESSIONS ||
            snapshot.cutoffAt != request.cutoffAt ||
            DatasetSnapshotCodec.validate(snapshot) != null
        ) return rejected("Created LOTTO 5/35 snapshot does not match the canonical ALL_SESSIONS input contract.")

        val scored = when (val result = LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(snapshot)) {
            is LottoFiveThirtyFiveOnlineLogisticShadowResult.READY -> result.output
            is LottoFiveThirtyFiveOnlineLogisticShadowResult.REJECTED -> return rejected(result.reason)
        }
        val seed = request.randomSeed ?: java.security.SecureRandom().nextLong()
        val selected = when (val result = LottoFiveThirtyFiveWeightedTicketSelector.select(
            snapshot = snapshot,
            scored = scored,
            request = LottoFiveThirtyFiveShadowTicketRequest(
                targetDrawSlot = request.targetDrawSlot,
                ticketCount = request.ticketCount,
                randomSeed = seed
            )
        )) {
            is LottoFiveThirtyFiveShadowTicketResult.READY -> result.selection
            is LottoFiveThirtyFiveShadowTicketResult.REJECTED ->
                return rejected("LOTTO 5/35 weighted ticket selector rejected the snapshot: " + result.reason)
        }
        return LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED(
            snapshotId = snapshot.snapshotId,
            historyFingerprint = snapshot.historyFingerprint,
            output = scored,
            ticketSelection = selected
        )
    }

    private fun rejected(reason: String) =
        LottoFiveThirtyFiveShadowDiagnosticResult.REJECTED(reason)
}

data class LottoFiveThirtyFiveShadowForecastTarget(
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawAt: Instant,
    val requestedAt: Instant
)

object LottoFiveThirtyFiveShadowForecastTargetResolver {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    fun resolve(
        drawSlot: String,
        requestedAt: Instant
    ): LottoFiveThirtyFiveShadowForecastTarget? {
        if (requestedAt.nano % 1_000_000 != 0) return null
        val product = LotteryProduct.LOTTO_5_35
        val slot = product.drawSlots.singleOrNull { it.slotId == drawSlot } ?: return null
        var date = requestedAt.atZone(zone).toLocalDate()
        repeat(15) {
            val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
            if (!date.isBefore(product.firstDrawDate) &&
                product.isScheduled(date.dayOfWeek, slot.slotId) &&
                drawAt.isAfter(requestedAt)
            ) {
                return LottoFiveThirtyFiveShadowForecastTarget(
                    productId = product.productId,
                    drawSlot = slot.slotId,
                    targetDrawDate = date,
                    targetDrawAt = drawAt,
                    requestedAt = requestedAt
                )
            }
            date = date.plusDays(1)
        }
        return null
    }
}

sealed interface LottoFiveThirtyFiveShadowForecastFreezeResult {
    data class FROZEN(val receipt: ForecastReceipt) : LottoFiveThirtyFiveShadowForecastFreezeResult
    data class ALREADY_FROZEN(val receipt: ForecastReceipt) : LottoFiveThirtyFiveShadowForecastFreezeResult
    data class REJECTED(val reason: String) : LottoFiveThirtyFiveShadowForecastFreezeResult
}

/** Converts the validated 5+Bonus SHADOW selection into the shared P5 receipt journal. */
class FreezeLottoFiveThirtyFiveShadowForecastUseCase(
    private val freezeForecastReceipt: FreezeForecastReceiptUseCase
) {
    fun execute(
        diagnostic: LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED,
        forecastCreatedAt: Instant,
        target: LottoFiveThirtyFiveShadowForecastTarget
    ): LottoFiveThirtyFiveShadowForecastFreezeResult {
        if (forecastCreatedAt.nano % 1_000_000 != 0 ||
            target.requestedAt.nano % 1_000_000 != 0 ||
            target.targetDrawAt.nano % 1_000_000 != 0
        ) return rejected("LOTTO 5/35 request, creation and target times must use millisecond precision.")
        if (forecastCreatedAt.isBefore(target.requestedAt)) {
            return rejected("LOTTO 5/35 forecast creation precedes the user's request time.")
        }
        if (!forecastCreatedAt.isBefore(target.targetDrawAt)) {
            return rejected("The locked LOTTO 5/35 target draw passed; no later session was substituted.")
        }
        if (LottoFiveThirtyFiveShadowForecastTargetResolver.resolve(
                target.drawSlot, target.requestedAt
            ) != target
        ) return rejected("LOTTO 5/35 target does not match the next scheduled session at request time.")

        val output = diagnostic.output
        val selection = diagnostic.ticketSelection
        if (output.mode != LottoFiveThirtyFiveOnlineLogisticShadowEngine.MODE ||
            output.predictorId != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID ||
            output.predictorVersion != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION ||
            selection.mode != LottoFiveThirtyFiveWeightedTicketSelector.MODE ||
            selection.strategyId != LottoFiveThirtyFiveWeightedTicketSelector.STRATEGY_ID ||
            selection.strategyVersion != LottoFiveThirtyFiveWeightedTicketSelector.STRATEGY_VERSION
        ) return rejected("Only the registered LOTTO 5/35 SHADOW scorer and selector can be frozen.")

        if (output.productId != selection.productId ||
            output.poolId != selection.poolId ||
            output.trainingInputScope != DatasetSnapshotScope.ALL_SESSIONS ||
            selection.trainingInputScope != DatasetSnapshotScope.ALL_SESSIONS ||
            selection.targetDrawSlot != target.drawSlot ||
            output.inputSnapshotId != diagnostic.snapshotId ||
            selection.inputSnapshotId != diagnostic.snapshotId ||
            output.historyFingerprint != diagnostic.historyFingerprint ||
            selection.historyFingerprint != diagnostic.historyFingerprint ||
            output.inputCutoffAt != target.requestedAt ||
            output.productId != target.productId
        ) return rejected("LOTTO 5/35 scorer, selector, target and snapshot lineage do not match.")

        if (forecastCreatedAt.isBefore(output.inputCutoffAt)) {
            return rejected("LOTTO 5/35 forecast creation precedes the input snapshot cutoff.")
        }
        if (selection.tickets.isEmpty() || selection.tickets.size > 100) {
            return rejected("LOTTO 5/35 ticket selection is empty or exceeds the 100-ticket limit.")
        }

        val candidates = selection.tickets.mapIndexed { index, ticket ->
            if (ticket.mainNumbers.size != 5 ||
                ticket.mainNumbers.distinct().size != 5 ||
                ticket.mainNumbers != ticket.mainNumbers.sorted() ||
                ticket.mainNumbers.any { it !in 1..35 } ||
                ticket.mainProfiles.map { it.number } != ticket.mainNumbers ||
                ticket.bonusNumber !in 1..12 ||
                !ticket.mainModelScore.isFinite() ||
                !ticket.bonusScore.isFinite()
            ) return rejected("LOTTO 5/35 ticket " + (index + 1) + " violates the independent 5+Bonus contract.")

            ForecastCandidate(
                rank = index + 1,
                // Receipt ranking score is MAIN-only. Bonus is scored separately
                // and kept in the typed payload; the two channel scores are not blended.
                score = ticket.mainModelScore,
                payload = LotteryResultPayload.NumberDraw(
                    productId = LotteryProduct.LOTTO_5_35.productId,
                    mainNumbers = ticket.mainNumbers.map(Int::toString),
                    specialNumber = ticket.bonusNumber.toString()
                )
            )
        }

        val runId = buildString {
            append("LOTTO_5_35_")
            append(target.targetDrawDate.toString().replace("-", ""))
            append("_")
            append(target.drawSlot)
            append("_")
            append(forecastCreatedAt.toEpochMilli())
            append("_")
            append(java.lang.Long.toHexString(selection.randomSeed))
        }
        val request = ForecastReceiptRequest(
            forecastRunId = runId,
            forecastCreatedAt = forecastCreatedAt,
            productId = LotteryProduct.LOTTO_5_35.productId,
            drawSlot = target.drawSlot,
            targetDrawDate = target.targetDrawDate,
            targetDrawId = null,
            targetDrawAt = target.targetDrawAt,
            inputCutoffAt = output.inputCutoffAt,
            inputSnapshotId = output.inputSnapshotId,
            historyFingerprint = output.historyFingerprint,
            featureArtifactId = null,
            featureSchemaId = null,
            predictorId = output.predictorId,
            predictorVersion = output.predictorVersion,
            modelVersion = "lotto-online-logistic-v1",
            scorePolicyVersion = selection.strategyVersion,
            ticketBudget = candidates.size,
            candidates = candidates
        )
        val expectedReceipt = runCatching { ForecastReceiptCodec.create(request) }
            .getOrElse { error ->
                return rejected(error.message ?: "LOTTO 5/35 Forecast Receipt failed schema validation.")
            }

        return when (val frozen = freezeForecastReceipt.execute(request)) {
            is FreezeForecastReceiptResult.FROZEN ->
                LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN(frozen.receipt)
            FreezeForecastReceiptResult.ALREADY_FROZEN ->
                LottoFiveThirtyFiveShadowForecastFreezeResult.ALREADY_FROZEN(expectedReceipt)
            is FreezeForecastReceiptResult.REJECTED -> rejected(frozen.reason)
        }
    }

    private fun rejected(reason: String) =
        LottoFiveThirtyFiveShadowForecastFreezeResult.REJECTED(reason)
}
