package com.lotosi.app.domain

import java.time.Instant

data class SixNumberShadowDiagnosticRequest(
    val productId: String,
    val cutoffAt: Instant,
    val ticketCount: Int = 5,
    /** Optional explicit seed for replay; null generates a fresh random seed. */
    val randomSeed: Long? = null,
    /** Exact configured session requested by the user; null is retained only for legacy single-slot callers. */
    val drawSlot: String? = null
)

sealed interface SixNumberShadowDiagnosticResult {
    data class COMPLETED(
        val snapshotId: String,
        val historyFingerprint: String,
        val output: SixNumberOnlineLogisticShadowOutput,
        val ticketSelection: SixNumberWeightedTicketSelection
    ) : SixNumberShadowDiagnosticResult

    data class REJECTED(val reason: String) : SixNumberShadowDiagnosticResult
}

/**
 * App-triggered diagnostic path for the existing six-number SHADOW engine.
 *
 * It creates one evidence-validated immutable snapshot and invokes the
 * source-matched scorer and the isolated hot/cold weighted ticket selector.
 * It does not freeze Forecast Receipts, append Evaluation receipts, persist
 * learned weights, or start neural training.
 */
class RunSixNumberShadowDiagnosticUseCase(
    private val snapshotCreator: DatasetSnapshotCreator
) {
    fun execute(request: SixNumberShadowDiagnosticRequest): SixNumberShadowDiagnosticResult {
        val product = LotteryProduct.entries.singleOrNull { it.productId == request.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MEGA_6_45 && product != LotteryProduct.POWER_6_55) {
            return rejected("Six-number SHADOW is limited to Mega 6/45 and Power 6/55.")
        }
        val slot = if (request.drawSlot == null) {
            product.drawSlots.singleOrNull()
        } else {
            product.drawSlots.singleOrNull { it.slotId == request.drawSlot }
        } ?: return rejected("Requested draw slot is not configured for the six-number product.")
        if (request.cutoffAt.nano % 1_000_000 != 0) {
            return rejected("SHADOW snapshot cutoff must use exact millisecond precision.")
        }
        if (request.ticketCount !in 1..100) {
            return rejected("Weighted SHADOW ticket count must be between 1 and 100.")
        }

        val created = snapshotCreator.execute(
            CreateDatasetSnapshotRequest(
                productId = product.productId,
                cutoffAt = request.cutoffAt,
                drawSlot = slot.slotId
            )
        )
        if (created !is DatasetSnapshotCreateResult.CREATED) {
            return rejected((created as DatasetSnapshotCreateResult.REJECTED).reason)
        }

        val snapshot = created.snapshot
        val expectedPool = LotteryDataPool.forProduct(product.productId)
            ?: return rejected("Six-number product has no configured canonical pool.")
        if (snapshot.productId != product.productId ||
            snapshot.poolId != expectedPool.poolId ||
            snapshot.drawSlot != slot.slotId ||
            snapshot.cutoffAt != request.cutoffAt ||
            DatasetSnapshotCodec.validate(snapshot) != null
        ) {
            return rejected("Created snapshot failed product, pool, slot, cutoff or integrity verification.")
        }

        return when (val scored = SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)) {
            is SixNumberOnlineLogisticShadowResult.READY -> {
                val seed = request.randomSeed ?: java.security.SecureRandom().nextLong()
                when (val selection = SixNumberHotColdWeightedTicketSelector.select(
                    snapshot = snapshot,
                    scored = scored.output,
                    request = SixNumberWeightedTicketRequest(
                        ticketCount = request.ticketCount,
                        randomSeed = seed
                    )
                )) {
                    is SixNumberWeightedTicketResult.READY ->
                        SixNumberShadowDiagnosticResult.COMPLETED(
                            snapshotId = snapshot.snapshotId,
                            historyFingerprint = snapshot.historyFingerprint,
                            output = scored.output,
                            ticketSelection = selection.selection
                        )
                    is SixNumberWeightedTicketResult.REJECTED ->
                        rejected("Weighted ticket selector rejected the scored snapshot: " + selection.reason)
                }
            }
            is SixNumberOnlineLogisticShadowResult.REJECTED ->
                rejected(scored.reason)
        }
    }

    private fun rejected(reason: String) = SixNumberShadowDiagnosticResult.REJECTED(reason)
}
