package com.lotosi.app.domain

private val ClassicalAdapterSha256 = Regex("[a-f0-9]{64}")
private val ThreeDigitPrizeOrder = listOf("SPECIAL", "FIRST", "SECOND", "THIRD")

data class BuildArimaSeriesRequest(
    val modelId: String,
    val targetIdentity: DrawIdentity,
    val threeDigitScope: ThreeDigitTrainingScope? = null
)

data class ArimaSeriesObservation(
    val identity: DrawIdentity,
    val hit: Boolean,
    val occurrenceCount: Int,
    val prizeGroupCounts: Map<String, Int> = emptyMap()
) {
    init {
        require(occurrenceCount >= 0)
        require(hit == (occurrenceCount > 0))
        require(prizeGroupCounts.values.all { it >= 0 })
        if (prizeGroupCounts.isNotEmpty()) require(prizeGroupCounts.values.sum() == occurrenceCount)
    }
}

data class ArimaCandidateSeries(
    val modelId: String,
    val productId: String,
    val candidateId: String,
    val channelId: String,
    val scopeId: String?,
    val targetIdentity: DrawIdentity,
    val priorHistory: List<ArimaSeriesObservation>,
    val target: ArimaSeriesObservation,
    val snapshotId: String,
    val historyFingerprint: String
) {
    init {
        require(modelId.isNotBlank() && candidateId.isNotBlank() && channelId.isNotBlank())
        require(productId == targetIdentity.productId && target.identity == targetIdentity)
        require(priorHistory.all { it.identity.productId == productId })
        require(priorHistory.all { it.identity.drawAt.isBefore(targetIdentity.drawAt) })
        require(priorHistory == priorHistory.sortedWith(ArimaObservationOrder))
        require(snapshotId.matches(ClassicalAdapterSha256))
        require(historyFingerprint.matches(ClassicalAdapterSha256))
    }
}

sealed interface ArimaSeriesResult {
    data class BUILT(val series: List<ArimaCandidateSeries>) : ArimaSeriesResult
    data class REJECTED(val reason: String) : ArimaSeriesResult
}

/** Data-only adapter. It does not fit ARIMA or persist any model state. */
object ArimaTrainingSeriesBuilder {
    fun build(snapshot: DatasetSnapshot, request: BuildArimaSeriesRequest): ArimaSeriesResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid snapshot: $it")
        }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return rejected(historyWindow.reason)
        val model = LOTOSIModelRegistry.streams.singleOrNull { it.modelId == request.modelId }
            ?: return rejected("Unknown model stream.")
        if (snapshot.productId != model.productId || snapshot.poolId != model.poolId) {
            return rejected("Snapshot product/pool mismatch.")
        }
        val scope = when (model.trainingInputScope) {
            LOTOSIModelTrainingInputScope.ALL_SESSIONS -> DatasetSnapshotScope.ALL_SESSIONS
            LOTOSIModelTrainingInputScope.PRODUCT_HISTORY ->
                model.drawSlots.singleOrNull() ?: return rejected("Ambiguous model draw-slot scope.")
        }
        if (snapshot.drawSlot != scope ||
            !DatasetSnapshotScope.acceptsDrawSlot(model.productId, scope, request.targetIdentity.drawSlot)
        ) return rejected("Snapshot or target slot mismatch.")
        val targetDraw = snapshot.draws.singleOrNull { it.identity == request.targetIdentity }
            ?: return rejected("Exact target draw is absent or ambiguous.")
        if (request.targetIdentity.productId != model.productId) {
            return rejected("Target product mismatch.")
        }
        val prior = snapshot.draws
            .filter { it.identity.productId == model.productId && it.identity.drawAt.isBefore(request.targetIdentity.drawAt) }
            .sortedWith(compareBy<DatasetSnapshotDraw> { it.identity.drawAt }
                .thenBy { it.identity.drawId }.thenBy { it.identity.drawSlot })
        if (prior.isEmpty()) return rejected("At least one strictly-prior draw is required.")
        if (prior.any { !DatasetSnapshotScope.acceptsDrawSlot(model.productId, scope, it.identity.drawSlot) }) {
            return rejected("Prior history contains a draw outside the model scope.")
        }
        if (prior.map { it.identity }.distinct().size != prior.size) {
            return rejected("Prior history contains duplicate draw identities.")
        }

        return when (val payload = targetDraw.payload) {
            is LotteryResultPayload.NumberDraw -> {
                if (request.threeDigitScope != null) return rejected("Number product cannot use a 3D scope.")
                buildNumber(snapshot, model.modelId, targetDraw, prior, payload)
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                val threeDigitScope = request.threeDigitScope
                    ?: return rejected("3D target requires an explicit prize scope.")
                buildThreeDigit(snapshot, model.modelId, targetDraw, prior, payload, threeDigitScope)
            }
        }
    }

    private fun buildNumber(
        snapshot: DatasetSnapshot,
        modelId: String,
        targetDraw: DatasetSnapshotDraw,
        prior: List<DatasetSnapshotDraw>,
        target: LotteryResultPayload.NumberDraw
    ): ArimaSeriesResult {
        val encoded = runCatching { LotteryModelTrainingTargetEncoder.encodeNumber(target) }
            .getOrElse { return rejected(it.message ?: "Invalid number target.") }
        val product = LotteryProduct.entries.singleOrNull { it.productId == target.productId }
            ?: return rejected("Unknown number product.")
        val channels = mutableListOf("MAIN" to encoded.main)
        encoded.special?.let {
            val channel = when (product) {
                LotteryProduct.POWER_6_55 -> "SPECIAL"
                LotteryProduct.LOTTO_5_35 -> "BONUS"
                else -> null
            }
            if (channel != null) channels += channel to it
        }
        val output = mutableListOf<ArimaCandidateSeries>()
        for ((channel, vector) in channels) {
            for (index in 0 until vector.candidateMax) {
                val candidate = (index + 1).toString()
                val history = prior.map { draw ->
                    val result = draw.payload as? LotteryResultPayload.NumberDraw
                        ?: return rejected("Prior history contains a non-number payload.")
                    val count = countNumber(result, channel, candidate)
                    ArimaSeriesObservation(draw.identity, count > 0, count)
                }
                val targetCount = countNumber(target, channel, candidate)
                output += ArimaCandidateSeries(
                    modelId, target.productId, candidate, channel, null, targetDraw.identity,
                    history, ArimaSeriesObservation(targetDraw.identity, targetCount > 0, targetCount),
                    snapshot.snapshotId, snapshot.historyFingerprint
                )
            }
        }
        return ArimaSeriesResult.BUILT(output)
    }

    private fun buildThreeDigit(
        snapshot: DatasetSnapshot,
        modelId: String,
        targetDraw: DatasetSnapshotDraw,
        prior: List<DatasetSnapshotDraw>,
        target: LotteryResultPayload.ThreeDigitDraw,
        scope: ThreeDigitTrainingScope
    ): ArimaSeriesResult {
        runCatching { LotteryModelTrainingTargetEncoder.encodeThreeDigit(target, scope) }
            .exceptionOrNull()?.let { return rejected(it.message ?: "Invalid 3D target.") }
        val groups = when (scope) {
            ThreeDigitTrainingScope.ALL_PRIZES -> ThreeDigitPrizeOrder
            ThreeDigitTrainingScope.SPECIAL_ONLY -> listOf("SPECIAL")
        }
        fun observation(draw: DatasetSnapshotDraw, candidate: String): ArimaSeriesObservation? {
            val payload = draw.payload as? LotteryResultPayload.ThreeDigitDraw ?: return null
            val counts = groups.associateWith { group ->
                payload.prizeGroups[group].orEmpty().count { it == candidate }
            }
            val total = counts.values.sum()
            return ArimaSeriesObservation(draw.identity, total > 0, total, counts)
        }
        val output = mutableListOf<ArimaCandidateSeries>()
        for (number in 0..999) {
            val candidate = number.toString().padStart(3, '0')
            val history = prior.map { observation(it, candidate) }
            if (history.any { it == null }) return rejected("Prior history contains a non-3D payload.")
            val targetObservation = observation(targetDraw, candidate)
                ?: return rejected("Target contains a non-3D payload.")
            output += ArimaCandidateSeries(
                modelId, target.productId, candidate, "THREE_DIGIT", scope.name,
                targetDraw.identity, history.filterNotNull(), targetObservation,
                snapshot.snapshotId, snapshot.historyFingerprint
            )
        }
        return ArimaSeriesResult.BUILT(output)
    }

    private fun countNumber(payload: LotteryResultPayload.NumberDraw, channel: String, candidate: String): Int =
        when (channel) {
            "MAIN" -> payload.mainNumbers.count { it == candidate }
            "SPECIAL", "BONUS" -> if (payload.specialNumber == candidate) 1 else 0
            else -> 0
        }

    private fun rejected(reason: String) = ArimaSeriesResult.REJECTED(reason)
}

data class BuildTabularExampleRequest(
    val modelId: String,
    val targetIdentity: DrawIdentity,
    val expectedSchemaId: String,
    val expectedCatalogId: String,
    val threeDigitScope: ThreeDigitTrainingScope? = null
)

data class TabularTrainingLabel(
    val channelOrPrizeGroup: String,
    val hit: Boolean,
    val occurrenceCount: Int
) {
    init {
        require(channelOrPrizeGroup.isNotBlank() && occurrenceCount >= 0)
        require(hit == (occurrenceCount > 0))
    }
}

data class TabularCandidateRow(
    val candidateId: String,
    val channelId: String,
    val featureScope: String,
    val fieldIds: List<String>,
    val featureValues: List<Double>,
    val labels: List<TabularTrainingLabel>,
    val fieldLineage: List<FeatureFieldSourceLineage>
) {
    init {
        require(candidateId.isNotBlank() && channelId.isNotBlank() && featureScope.isNotBlank())
        require(fieldIds.isNotEmpty() && fieldIds.distinct().size == fieldIds.size)
        require(fieldIds.size == featureValues.size && featureValues.all { it.isFinite() })
        require(labels.isNotEmpty() && labels.map { it.channelOrPrizeGroup }.distinct().size == labels.size)
    }
}

data class TabularTrainingExample(
    val modelId: String,
    val productId: String,
    val targetIdentity: DrawIdentity,
    val rows: List<TabularCandidateRow>,
    val snapshotId: String,
    val historyFingerprint: String,
    val schemaId: String,
    val catalogId: String
) {
    init {
        require(modelId.isNotBlank() && productId == targetIdentity.productId && rows.isNotEmpty())
        require(snapshotId.matches(ClassicalAdapterSha256))
        require(historyFingerprint.matches(ClassicalAdapterSha256))
        require(schemaId.matches(ClassicalAdapterSha256) && catalogId.matches(ClassicalAdapterSha256))
    }
}

sealed interface TabularExampleResult {
    data class BUILT(val example: TabularTrainingExample) : TabularExampleResult
    data class REJECTED(val reason: String) : TabularExampleResult
}

/** Data-only candidate table adapter. No estimator is fitted and no probability is calibrated. */
object TabularTrainingExampleBuilder {
    private data class Columns(
        val ids: List<String>,
        val values: List<Double>,
        val lineage: List<FeatureFieldSourceLineage>
    )

    fun build(
        snapshot: DatasetSnapshot,
        dataset: FeatureDataset,
        catalog: FeatureSemanticCatalog,
        request: BuildTabularExampleRequest
    ): TabularExampleResult {
        if (!request.expectedSchemaId.matches(ClassicalAdapterSha256) ||
            !request.expectedCatalogId.matches(ClassicalAdapterSha256)
        ) return rejected("Expected schema/catalog identity is malformed.")
        DatasetSnapshotCodec.validate(snapshot)?.let { return rejected("Invalid snapshot: $it") }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return rejected(historyWindow.reason)
        FeatureDatasetCodec.validateAgainst(snapshot, dataset)?.let {
            return rejected("Feature Dataset is invalid against snapshot: $it")
        }
        val model = LOTOSIModelRegistry.streams.singleOrNull { it.modelId == request.modelId }
            ?: return rejected("Unknown model stream.")
        if (snapshot.productId != model.productId || snapshot.poolId != model.poolId ||
            dataset.schema.productId != model.productId || dataset.schema.poolId != model.poolId
        ) return rejected("Product/pool does not match the requested model.")
        val scope = when (model.trainingInputScope) {
            LOTOSIModelTrainingInputScope.ALL_SESSIONS -> DatasetSnapshotScope.ALL_SESSIONS
            LOTOSIModelTrainingInputScope.PRODUCT_HISTORY ->
                model.drawSlots.singleOrNull() ?: return rejected("Ambiguous model draw-slot scope.")
        }
        if (snapshot.drawSlot != scope || dataset.schema.drawSlot != scope ||
            !DatasetSnapshotScope.acceptsDrawSlot(model.productId, scope, request.targetIdentity.drawSlot)
        ) return rejected("Snapshot, feature dataset or target slot mismatch.")
        if (dataset.schema.schemaId != request.expectedSchemaId ||
            catalog.schemaId != request.expectedSchemaId ||
            catalog.catalogId != request.expectedCatalogId ||
            dataset.semanticCatalogId != request.expectedCatalogId
        ) return rejected("Dataset/schema/catalog identities do not match.")
        if (!FeatureSemanticCatalogCodec.isApprovedForBuild(dataset.schema, catalog)) {
            return rejected("Semantic Catalog is not approved for model input.")
        }
        StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(dataset.schema, catalog)?.let {
            return rejected("Standard feature semantics are invalid: $it")
        }
        val standard = StandardFeatureModelCatalogRegistry.models.singleOrNull {
            it.productId == model.productId && it.poolId == model.poolId &&
                it.schema.schemaId == dataset.schema.schemaId &&
                it.catalog.catalogVersion == catalog.catalogVersion
        } ?: return rejected("Feature Catalog is not the exact registered product/scope contract.")
        val targetDraw = snapshot.draws.singleOrNull { it.identity == request.targetIdentity }
            ?: return rejected("Exact target draw is absent or ambiguous.")
        val sample = dataset.samples.singleOrNull { it.targetIdentity == request.targetIdentity }
            ?: return rejected("Exact target FeatureSample is absent or ambiguous.")
        if (!sample.featureCutoffAt.isBefore(request.targetIdentity.drawAt)) {
            return rejected("Feature cutoff must be strictly before target.")
        }
        val rows = when (val payload = targetDraw.payload) {
            is LotteryResultPayload.NumberDraw -> {
                if (request.threeDigitScope != null || standard.featureScope != "NUMBER_CHANNELS") {
                    return rejected("Number-draw product has an incompatible feature scope.")
                }
                numberRows(dataset.schema, sample, payload, standard.featureScope)
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                val required = when (standard.featureScope) {
                    "ALL_PRIZES" -> ThreeDigitTrainingScope.ALL_PRIZES
                    "SPECIAL_ONLY" -> ThreeDigitTrainingScope.SPECIAL_ONLY
                    else -> return rejected("Unsupported 3D feature scope.")
                }
                if (request.threeDigitScope != required) return rejected("3D scope does not match Catalog.")
                threeDigitRows(dataset.schema, sample, payload, standard.featureScope, required)
            }
        }
        if (rows is RowResult.REJECTED) return rejected(rows.reason)
        return TabularExampleResult.BUILT(
            TabularTrainingExample(
                model.modelId, model.productId, request.targetIdentity,
                (rows as RowResult.BUILT).rows, snapshot.snapshotId, snapshot.historyFingerprint,
                dataset.schema.schemaId, catalog.catalogId
            )
        )
    }

    private sealed interface RowResult {
        data class BUILT(val rows: List<TabularCandidateRow>) : RowResult
        data class REJECTED(val reason: String) : RowResult
    }

    private fun numberRows(
        schema: FeatureSchemaDefinition,
        sample: FeatureSample,
        payload: LotteryResultPayload.NumberDraw,
        featureScope: String
    ): RowResult {
        val target = runCatching { LotteryModelTrainingTargetEncoder.encodeNumber(payload) }
            .getOrElse { return RowResult.REJECTED(it.message ?: "Invalid number target.") }
        val product = LotteryProduct.entries.singleOrNull { it.productId == payload.productId }
            ?: return RowResult.REJECTED("Unknown number product.")
        val channels = mutableListOf("MAIN" to target.main)
        target.special?.let {
            val channel = when (product) {
                LotteryProduct.POWER_6_55 -> "SPECIAL"
                LotteryProduct.LOTTO_5_35 -> "BONUS"
                else -> null
            }
            if (channel != null) channels += channel to it
        }
        val rows = mutableListOf<TabularCandidateRow>()
        for ((channel, vector) in channels) {
            for (index in 0 until vector.candidateMax) {
                val candidateId = (index + 1).toString()
                val prefix = channel + "." + candidateId.padStart(2, '0') + "."
                val columns = selectColumns(schema, sample, prefix)
                    ?: return RowResult.REJECTED("Missing or incomplete feature fields for $prefix")
                val count = vector.values[index]
                rows += TabularCandidateRow(
                    candidateId, channel, featureScope, columns.ids, columns.values,
                    listOf(TabularTrainingLabel(channel, count > 0, count)), columns.lineage
                )
            }
        }
        return RowResult.BUILT(rows)
    }

    private fun threeDigitRows(
        schema: FeatureSchemaDefinition,
        sample: FeatureSample,
        payload: LotteryResultPayload.ThreeDigitDraw,
        featureScope: String,
        scope: ThreeDigitTrainingScope
    ): RowResult {
        val target = runCatching { LotteryModelTrainingTargetEncoder.encodeThreeDigit(payload, scope) }
            .getOrElse { return RowResult.REJECTED(it.message ?: "Invalid 3D target.") }
        val rows = mutableListOf<TabularCandidateRow>()
        for (candidate in 0..999) {
            val code = candidate.toString().padStart(3, '0')
            val prefix = "CODE.$code.$featureScope."
            val columns = selectColumns(schema, sample, prefix)
                ?: return RowResult.REJECTED("Missing or incomplete feature fields for $prefix")
            val labels = target.groups.map { group ->
                val count = group.counts[candidate]
                TabularTrainingLabel(group.groupId, count > 0, count)
            }
            rows += TabularCandidateRow(
                code, "THREE_DIGIT", featureScope, columns.ids, columns.values, labels, columns.lineage
            )
        }
        return RowResult.BUILT(rows)
    }

    private fun selectColumns(
        schema: FeatureSchemaDefinition,
        sample: FeatureSample,
        prefix: String
    ): Columns? {
        if (sample.values.size != schema.fields.size) return null
        val selected = schema.fields.mapIndexedNotNull { index, field ->
            if (field.fieldId.startsWith(prefix)) index to field.fieldId else null
        }
        if (selected.isEmpty()) return null
        val ids = selected.map { it.second }
        val selectedSet = ids.toSet()
        val lineage = sample.fieldLineage.filter { source -> source.fieldIds.any { it in selectedSet } }
        val covered = lineage.flatMap { it.fieldIds }.toSet()
        if (!covered.containsAll(selectedSet)) return null
        val values = selected.map { sample.values[it.first] }
        if (values.any { !it.isFinite() }) return null
        return Columns(ids, values, lineage)
    }

    private fun rejected(reason: String) = TabularExampleResult.REJECTED(reason)
}

private val ArimaObservationOrder =
    compareBy<ArimaSeriesObservation> { it.identity.drawAt }
        .thenBy { it.identity.drawId }
        .thenBy { it.identity.drawSlot }
