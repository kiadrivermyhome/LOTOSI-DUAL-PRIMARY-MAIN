package com.lotosi.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SixNumberShadowForecastTarget(
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawAt: Instant,
    val requestedAt: Instant
)

/**
 * Resolves the next configured target at the instant the user requests a forecast.
 * The resolved target is immutable for that request; processing must never move it
 * to a later draw when the original target cutoff has passed.
 */
object SixNumberShadowForecastTargetResolver {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    fun resolve(
        productId: String,
        drawSlot: String,
        requestedAt: Instant
    ): SixNumberShadowForecastTarget? {
        if (requestedAt.nano % 1_000_000 != 0) return null
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return null
        if (product != LotteryProduct.MEGA_6_45 && product != LotteryProduct.POWER_6_55) {
            return null
        }
        val slot = product.drawSlots.singleOrNull { it.slotId == drawSlot } ?: return null

        var date = requestedAt.atZone(zone).toLocalDate()
        repeat(15) {
            val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
            if (!date.isBefore(product.firstDrawDate) &&
                product.isScheduled(date.dayOfWeek, slot.slotId) &&
                drawAt.isAfter(requestedAt)
            ) {
                return SixNumberShadowForecastTarget(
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

sealed interface SixNumberShadowForecastFreezeResult {
    data class FROZEN(val receipt: ForecastReceipt) : SixNumberShadowForecastFreezeResult
    data class ALREADY_FROZEN(val receipt: ForecastReceipt) : SixNumberShadowForecastFreezeResult
    data class REJECTED(val reason: String) : SixNumberShadowForecastFreezeResult
}

/**
 * Adapts the existing G2 SHADOW ticket selection into the shared immutable
 * P5 Forecast Receipt journal. It does not modify the G2 scorer, recalculate
 * weights, create additional tickets or enable production forecast routing.
 *
 * The exact product/slot/date is resolved when the user requests the forecast
 * and passed in here. If scoring finishes after that target draw time, freeze
 * is rejected; this adapter never silently advances to the following draw.
 *
 * Power Jackpot 2 is explicitly not predicted by this six-main-number model;
 * the candidate stores specialNumber=null. Actual-result validation remains
 * strict and continues to require the real Jackpot 2 value.
 */
class FreezeSixNumberShadowForecastUseCase(
    private val freezeForecastReceipt: FreezeForecastReceiptUseCase
) {
    fun execute(
        diagnostic: SixNumberShadowDiagnosticResult.COMPLETED,
        forecastCreatedAt: Instant,
        target: SixNumberShadowForecastTarget
    ): SixNumberShadowForecastFreezeResult {
        if (forecastCreatedAt.nano % 1_000_000 != 0 ||
            target.requestedAt.nano % 1_000_000 != 0 ||
            target.targetDrawAt.nano % 1_000_000 != 0
        ) {
            return rejected("Forecast request, creation and target times must use exact millisecond precision.")
        }
        if (forecastCreatedAt.isBefore(target.requestedAt)) {
            return rejected("Forecast creation precedes the user's request time.")
        }
        if (!forecastCreatedAt.isBefore(target.targetDrawAt)) {
            return rejected(
                "The locked target draw cutoff passed while the forecast was being prepared. " +
                    "No later draw was substituted; request a new forecast explicitly."
            )
        }
        if (SixNumberShadowForecastTargetResolver.resolve(
                target.productId,
                target.drawSlot,
                target.requestedAt
            ) != target
        ) {
            return rejected("Forecast target does not match the next configured draw at request time.")
        }

        val output = diagnostic.output
        val selection = diagnostic.ticketSelection
        if (output.mode != SixNumberOnlineLogisticShadowEngine.MODE ||
            selection.mode != SixNumberHotColdWeightedTicketSelector.MODE
        ) return rejected("Only a G2 SHADOW result can enter this freeze adapter.")

        if (output.productId != selection.productId ||
            output.poolId != selection.poolId ||
            output.drawSlot != selection.drawSlot ||
            output.inputSnapshotId != diagnostic.snapshotId ||
            selection.inputSnapshotId != diagnostic.snapshotId ||
            output.historyFingerprint != diagnostic.historyFingerprint ||
            selection.historyFingerprint != diagnostic.historyFingerprint
        ) return rejected("G2 scorer, selector and diagnostic snapshot lineage do not match.")

        if (output.productId != target.productId || output.drawSlot != target.drawSlot) {
            return rejected("G2 result product/slot differs from the exact user-requested target.")
        }
        if (output.inputCutoffAt != target.requestedAt) {
            return rejected("G2 snapshot cutoff does not equal the original forecast request time.")
        }

        val product = LotteryProduct.entries.singleOrNull { it.productId == output.productId }
            ?: return rejected("G2 forecast product is not configured.")
        if (product != LotteryProduct.MEGA_6_45 && product != LotteryProduct.POWER_6_55) {
            return rejected("G2 six-number forecast freeze supports Mega 6/45 and Power 6/55 only.")
        }
        val slot = product.drawSlots.singleOrNull { it.slotId == output.drawSlot }
            ?: return rejected("G2 forecast slot is not configured for the product.")
        val scheduledTargetAt = target.targetDrawDate.atTime(slot.windowStart).atZone(LOTOSI_ZONE).toInstant()
        if (target.targetDrawAt != scheduledTargetAt ||
            target.targetDrawDate.isBefore(product.firstDrawDate) ||
            !product.isScheduled(target.targetDrawDate.dayOfWeek, target.drawSlot)
        ) return rejected("Locked forecast target does not match the configured product/slot schedule.")

        val mainCount = product.mainNumberCount
            ?: return rejected("Product main-number count is missing.")
        val maxNumber = product.mainNumberMax
            ?: return rejected("Product main-number range is missing.")
        if (selection.tickets.isEmpty() || selection.tickets.size > 100) {
            return rejected("G2 ticket selection is empty or exceeds the 100-ticket limit.")
        }
        if (forecastCreatedAt.isBefore(output.inputCutoffAt)) {
            return rejected("Forecast creation precedes the G2 input snapshot cutoff.")
        }

        val candidates = selection.tickets.mapIndexed { index, ticket ->
            if (ticket.numbers.size != mainCount ||
                ticket.numbers.distinct().size != mainCount ||
                ticket.numbers.any { it !in 1..maxNumber } ||
                ticket.profiles.map { it.number } != ticket.numbers ||
                !ticket.totalModelScore.isFinite()
            ) return rejected("G2 ticket " + (index + 1) + " violates the product ticket schema.")

            ForecastCandidate(
                rank = index + 1,
                score = ticket.totalModelScore,
                payload = LotteryResultPayload.NumberDraw(
                    productId = product.productId,
                    mainNumbers = ticket.numbers.map(Int::toString),
                    specialNumber = null
                )
            )
        }

        val runId = buildString {
            append("G2_")
            append(product.productId)
            append("_")
            append(target.targetDrawDate.toString().replace("-", ""))
            append("_")
            append(forecastCreatedAt.toEpochMilli())
            append("_")
            append(java.lang.Long.toHexString(selection.randomSeed))
        }

        val request = ForecastReceiptRequest(
            forecastRunId = runId,
            forecastCreatedAt = forecastCreatedAt,
            productId = product.productId,
            drawSlot = slot.slotId,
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
            modelVersion = "g2-online-logistic-v1",
            scorePolicyVersion = selection.strategyVersion,
            ticketBudget = candidates.size,
            candidates = candidates
        )

        val expectedReceipt = runCatching { ForecastReceiptCodec.create(request) }
            .getOrElse { error ->
                return rejected(error.message ?: "G2 forecast receipt failed schema validation.")
            }

        return when (val frozen = freezeForecastReceipt.execute(request)) {
            is FreezeForecastReceiptResult.FROZEN ->
                SixNumberShadowForecastFreezeResult.FROZEN(frozen.receipt)
            FreezeForecastReceiptResult.ALREADY_FROZEN ->
                SixNumberShadowForecastFreezeResult.ALREADY_FROZEN(expectedReceipt)
            is FreezeForecastReceiptResult.REJECTED ->
                rejected(frozen.reason)
        }
    }

    private fun rejected(reason: String) =
        SixNumberShadowForecastFreezeResult.REJECTED(reason)

    private companion object {
        val LOTOSI_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}
