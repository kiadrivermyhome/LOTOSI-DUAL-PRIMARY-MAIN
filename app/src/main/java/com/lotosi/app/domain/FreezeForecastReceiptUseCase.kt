package com.lotosi.app.domain

/**
 * Result of admitting externally supplied candidates into the immutable
 * pre-draw Forecast Receipt journal.
 */
sealed interface FreezeForecastReceiptResult {
    data class FROZEN(val receipt: ForecastReceipt) : FreezeForecastReceiptResult
    data object ALREADY_FROZEN : FreezeForecastReceiptResult
    data class REJECTED(val reason: String) : FreezeForecastReceiptResult
}

/**
 * Production freeze boundary for a source-backed predictor.
 *
 * This use case does not generate candidates, rank tickets, calculate scores,
 * or invoke training. It proves that the receipt refers to the exact persisted
 * snapshot and, when present, an independently validated Feature Artifact.
 */
class FreezeForecastReceiptUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val forecastReceiptStore: ForecastReceiptStore,
    private val featureDatasetReader: ReadValidatedFeatureDatasetUseCase? = null
) {
    fun execute(request: ForecastReceiptRequest): FreezeForecastReceiptResult {
        val snapshot = snapshotStore.read(request.inputSnapshotId)
            ?: return rejected("Forecast freeze requires the exact persisted input snapshot.")

        val snapshotValidation = DatasetSnapshotCodec.validate(snapshot)
        if (snapshotValidation != null) {
            return rejected("Forecast input snapshot failed integrity validation: $snapshotValidation")
        }
        if (snapshot.snapshotId != request.inputSnapshotId ||
            snapshot.historyFingerprint != request.historyFingerprint
        ) return rejected("Forecast input snapshot ID or history fingerprint does not match the request.")
        val unifiedLottoStream = DatasetSnapshotScope.isUnifiedLotto(
            snapshot.productId, snapshot.drawSlot
        )
        if (snapshot.productId == "LOTTO_5_35" && !unifiedLottoStream) {
            return rejected("LOTTO_5_35 forecasts must read the shared ALL_SESSIONS model input snapshot.")
        }
        if (snapshot.productId != request.productId ||
            (!unifiedLottoStream && snapshot.drawSlot != request.drawSlot)
        ) return rejected("Forecast input snapshot product or model-training scope differs from the forecast track.")
        if (snapshot.cutoffAt != request.inputCutoffAt) {
            return rejected("Forecast input cutoff must exactly equal the persisted snapshot cutoff.")
        }

        // Source history is bounded only by natural Draw ID. The target must
        // be the immediate next ID after the selected input window; timestamps
        // remain provenance/scheduling metadata and never select source rows.
        val inputSequence = DrawIdSequenceAuditor.audit(
            request.productId,
            snapshot.draws.map { it.identity.drawId }
        )
        if (!inputSequence.isContiguous) {
            return rejected("Forecast input snapshot is not a continuous natural Draw ID sequence: ${inputSequence.reason}")
        }
        val latestInputId = snapshot.draws.lastOrNull()?.identity?.drawId
            ?: return rejected("Forecast input snapshot contains no source Draw ID.")
        val expectedTargetId = DrawIdSequenceAuditor.nextNaturalDrawId(latestInputId)
        val suppliedTargetId = request.targetDrawId?.let {
            DrawIdSequenceAuditor.parseDrawIdInput(it)
                ?: return rejected("Forecast target must be an official mã kỳ in #xxxxx form.")
        }
        if (suppliedTargetId != null &&
            DrawIdSequenceAuditor.compareNaturalDrawIds(suppliedTargetId, expectedTargetId) != 0
        ) return rejected(
            "Forecast target mã kỳ must be the immediate next ID: " +
                (DrawIdSequenceAuditor.displayDrawId(expectedTargetId) ?: expectedTargetId) + "."
        )
        if (snapshot.draws.any { draw ->
                draw.identity.productId != request.productId ||
                    !DatasetSnapshotScope.acceptsDrawSlot(
                        snapshot.productId, snapshot.drawSlot, draw.identity.drawSlot
                    ) ||
                    (!unifiedLottoStream && draw.identity.drawSlot != request.drawSlot) ||
                    DrawIdSequenceAuditor.compareNaturalDrawIds(draw.identity.drawId, expectedTargetId) >= 0
            }
        ) return rejected("Forecast input contains an out-of-scope draw or a Draw ID at/after its target.")

        if ((request.featureArtifactId == null) != (request.featureSchemaId == null)) {
            return rejected("Feature artifact and schema lineage must be supplied together.")
        }
        if (request.featureArtifactId != null) {
            val reader = featureDatasetReader
                ?: return rejected("Feature artifact was supplied but no validated feature reader is configured.")
            val read = reader.execute(
                ReadValidatedFeatureDatasetRequest(
                    artifactId = request.featureArtifactId,
                    expectedProductId = request.productId,
                    expectedSchemaId = requireNotNull(request.featureSchemaId)
                )
            )
            if (read !is ReadValidatedFeatureDatasetResult.VALID) {
                return rejected(
                    (read as? ReadValidatedFeatureDatasetResult.REJECTED)?.reason
                        ?: "Feature artifact failed validated-reader admission."
                )
            }
            if (read.artifact.artifactId != request.featureArtifactId ||
                read.artifact.sourceSnapshotId != snapshot.snapshotId ||
                read.artifact.sourceHistoryFingerprint != snapshot.historyFingerprint ||
                read.artifact.productId != snapshot.productId ||
                read.artifact.poolId != snapshot.poolId ||
                read.artifact.drawSlot != snapshot.drawSlot ||
                read.artifact.cutoffAt != snapshot.cutoffAt ||
                read.dataset.schema.schemaId != request.featureSchemaId
            ) return rejected("Feature artifact does not belong to the exact forecast input snapshot/schema.")
        }

        val receipt = runCatching { ForecastReceiptCodec.create(request) }.getOrElse { error ->
            return rejected(error.message ?: "Forecast receipt failed its pre-freeze contract.")
        }

        return when (val stored = forecastReceiptStore.append(receipt)) {
            ForecastReceiptWriteResult.INSERTED -> {
                val readBack = forecastReceiptStore.read(receipt.forecastRunId)
                if (readBack == null || readBack.receiptSha256 != receipt.receiptSha256) {
                    rejected("Newly frozen forecast receipt failed immutable read-back verification.")
                } else {
                    FreezeForecastReceiptResult.FROZEN(receipt)
                }
            }
            ForecastReceiptWriteResult.ALREADY_IDENTICAL -> {
                val readBack = forecastReceiptStore.read(receipt.forecastRunId)
                if (readBack == null || readBack.receiptSha256 != receipt.receiptSha256) {
                    rejected("Existing frozen forecast receipt failed read-back verification.")
                } else {
                    FreezeForecastReceiptResult.ALREADY_FROZEN
                }
            }
            is ForecastReceiptWriteResult.REJECTED -> rejected(stored.reason)
        }
    }

    private fun rejected(reason: String) = FreezeForecastReceiptResult.REJECTED(reason)
}
