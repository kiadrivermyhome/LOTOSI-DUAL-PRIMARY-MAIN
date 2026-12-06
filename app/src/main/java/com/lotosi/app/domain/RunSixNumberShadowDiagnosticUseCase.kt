package com.lotosi.app.domain

import java.time.Instant

data class SixNumberShadowDiagnosticRequest(
    val productId: String,
    val cutoffAt: Instant
)

sealed interface SixNumberShadowDiagnosticResult {
    data class COMPLETED(
        val snapshotId: String,
        val historyFingerprint: String,
        val output: SixNumberOnlineLogisticShadowOutput
    ) : SixNumberShadowDiagnosticResult

    data class REJECTED(val reason: String) : SixNumberShadowDiagnosticResult
}

/**
 * App-triggered diagnostic path for the existing six-number SHADOW engine.
 *
 * It creates one evidence-validated immutable snapshot and invokes the
 * source-matched scorer. It deliberately does not select tickets, freeze
 * Forecast Receipts, append Evaluation receipts, persist learned weights,
 * or start neural training.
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
        val slot = product.drawSlots.singleOrNull()
            ?: return rejected("Six-number product must have exactly one configured draw slot.")
        if (request.cutoffAt.nano % 1_000_000 != 0) {
            return rejected("SHADOW snapshot cutoff must use exact millisecond precision.")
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
            is SixNumberOnlineLogisticShadowResult.READY ->
                SixNumberShadowDiagnosticResult.COMPLETED(
                    snapshotId = snapshot.snapshotId,
                    historyFingerprint = snapshot.historyFingerprint,
                    output = scored.output
                )
            is SixNumberOnlineLogisticShadowResult.REJECTED ->
                rejected(scored.reason)
        }
    }

    private fun rejected(reason: String) = SixNumberShadowDiagnosticResult.REJECTED(reason)
}
