package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A formula implementation is injected by an independently reviewed adapter.
 * Formula identity must exactly match the approved semantic catalog entry.
 *
 * Implementations must be pure and deterministic: no clock, random source,
 * network, mutable global state, or access to draws outside the supplied context.
 */
interface FeatureValueCalculator {
    val formulaId: String
    val formulaVersion: String

    /** Null means the current target sample is rejected by its missing-value policy. */
    fun calculate(
        definition: FeatureSemanticDefinition,
        context: FeatureCalculationContext
    ): Double?
}

data class FeatureFormulaIdentity(
    val formulaId: String,
    val formulaVersion: String
)

/**
 * Manual feature builds retain explicit Catalog approval.
 * Automatic preparation is permitted only after the product-wide natural draw-ID
 * sequence/evidence gate; it does not rewrite Catalog approval metadata.
 */
enum class FeatureDatasetBuildMode {
    MANUAL_APPROVED_ONLY,
    AUTOMATIC_AFTER_HISTORY_GATE
}

/**
 * Read-only, field-specific input window. Payload collections are defensively
 * copied so a calculator cannot mutate the source snapshot or another field's input.
 */
class FeatureCalculationContext internal constructor(
    val targetIdentity: DrawIdentity,
    val featureCutoffAt: Instant,
    inputDraws: List<DatasetSnapshotDraw>,
    val calendarZone: ZoneId
) {
    val inputDraws: List<DatasetSnapshotDraw> = inputDraws.map(::copyDraw)
    private val candidateStatistics = CandidateFeatureStatisticsIndex.build(this.inputDraws)

    fun candidateStatistics(subjectId: String): CandidateFeatureStatistics? =
        candidateStatistics[subjectId]

    private fun copyDraw(draw: DatasetSnapshotDraw): DatasetSnapshotDraw {
        val payload = when (val value = draw.payload) {
            is LotteryResultPayload.NumberDraw -> value.copy(mainNumbers = value.mainNumbers.toList())
            is LotteryResultPayload.ThreeDigitDraw -> value.copy(
                prizeGroups = value.prizeGroups.toSortedMap().mapValues { (_, values) -> values.toList() }
            )
        }
        return draw.copy(
            payload = payload,
            evidenceRecordIdsBySource = draw.evidenceRecordIdsBySource.toSortedMap()
        )
    }
}

data class FeatureDatasetBuildSkip(
    val targetIdentity: DrawIdentity,
    val reason: String
)

sealed interface FeatureDatasetBuildResult {
    data class BUILT(
        val dataset: FeatureDataset,
        val skippedTargets: List<FeatureDatasetBuildSkip>
    ) : FeatureDatasetBuildResult

    data class REJECTED(val reason: String) : FeatureDatasetBuildResult
}

/**
 * Deterministic feature dataset builder.
 *
 * The builder has no embedded production formula. It requires:
 *  - an immutable, integrity-valid DatasetSnapshot;
 *  - a matching semantic catalog with approval evidence for every field;
 *  - an injected calculator for every formulaId + formulaVersion pair.
 *
 * It only passes pre-target, cutoff-bounded field windows to calculators. A null
 * value rejects that target sample; invalid numeric/range outputs reject the
 * complete build. This class never persists artifacts or starts training.
 */
class DeterministicFeatureDatasetBuilder(
    private val calendarZone: ZoneId
) {
    fun build(
        snapshot: DatasetSnapshot,
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog,
        calculators: List<FeatureValueCalculator>,
        buildMode: FeatureDatasetBuildMode = FeatureDatasetBuildMode.MANUAL_APPROVED_ONLY
    ): FeatureDatasetBuildResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return FeatureDatasetBuildResult.REJECTED("Source snapshot is invalid: $it")
        }
        FeatureSchemaCodec.validate(schema)?.let {
            return FeatureDatasetBuildResult.REJECTED("Feature schema is invalid: $it")
        }
        if (schema.productId != snapshot.productId ||
            schema.poolId != snapshot.poolId ||
            schema.drawSlot != snapshot.drawSlot
        ) {
            return FeatureDatasetBuildResult.REJECTED(
                "Feature schema product, pool or training scope does not match the source snapshot."
            )
        }
        if (snapshot.productId == "LOTTO_5_35" &&
            !DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        ) {
            return FeatureDatasetBuildResult.REJECTED(
                "LOTTO_5_35 feature builds must use the single ALL_SESSIONS training stream."
            )
        }
        val catalogError = FeatureSemanticCatalogCodec.validate(schema, catalog)
        if (catalogError != null) {
            return FeatureDatasetBuildResult.REJECTED("Semantic catalog is invalid: $catalogError")
        }
        val standardSemanticError =
            StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(schema, catalog)
        if (standardSemanticError != null) {
            return FeatureDatasetBuildResult.REJECTED(
                "Standard feature semantic crosswalk failed: $standardSemanticError"
            )
        }
        when (buildMode) {
            FeatureDatasetBuildMode.MANUAL_APPROVED_ONLY -> {
                if (!FeatureSemanticCatalogCodec.isApprovedForBuild(schema, catalog)) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Feature semantic catalog is not fully approved; manual build blocked."
                    )
                }
            }
            FeatureDatasetBuildMode.AUTOMATIC_AFTER_HISTORY_GATE -> {
                val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
                if (!historyWindow.eligible) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Automatic feature build requires a continuous natural draw-ID history: ${historyWindow.reason}"
                    )
                }
                val exactRegisteredCatalog = StandardFeatureModelCatalogRegistry.models.singleOrNull {
                    it.productId == schema.productId &&
                        it.poolId == schema.poolId &&
                        it.trainingScope == schema.drawSlot &&
                        it.schema.schemaId == schema.schemaId &&
                        it.catalog.catalogId == catalog.catalogId &&
                        it.catalog.catalogVersion == catalog.catalogVersion
                }
                if (exactRegisteredCatalog == null) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Automatic feature build accepts only an exact registered LOTOSI model Catalog and schema."
                    )
                }
            }
        }

        val legacyTimeWindow = catalog.definitions.firstOrNull {
            it.lookback is FeatureLookbackWindow.CalendarDuration ||
                it.cutoffPolicy != FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET
        }
        if (legacyTimeWindow != null) {
            return FeatureDatasetBuildResult.REJECTED(
                "Feature field ${legacyTimeWindow.fieldId} still uses a calendar window or timestamp-based cutoff; draw-ID windows are mandatory."
            )
        }

        val calculatorMap = linkedMapOf<FeatureFormulaIdentity, FeatureValueCalculator>()
        for (calculator in calculators) {
            if (calculator.formulaId.isBlank() || calculator.formulaVersion.isBlank()) {
                return FeatureDatasetBuildResult.REJECTED("Calculator formula identity is missing.")
            }
            val key = FeatureFormulaIdentity(calculator.formulaId, calculator.formulaVersion)
            if (calculatorMap.put(key, calculator) != null) {
                return FeatureDatasetBuildResult.REJECTED(
                    "Duplicate calculator registration for ${key.formulaId}@${key.formulaVersion}."
                )
            }
        }

        for (definition in catalog.definitions) {
            val key = FeatureFormulaIdentity(definition.formulaId, definition.formulaVersion)
            if (key !in calculatorMap) {
                return FeatureDatasetBuildResult.REJECTED(
                    "No calculator is registered for ${key.formulaId}@${key.formulaVersion}."
                )
            }
        }

        val samples = mutableListOf<FeatureSample>()
        val skipped = mutableListOf<FeatureDatasetBuildSkip>()
        val orderedDraws = snapshot.draws

        for (targetDraw in orderedDraws) {
            val lookbacks = catalog.definitions.map { it.lookback }.distinct()
            val inputsByLookback = lookbacks.associateWith { lookback ->
                selectInputs(
                    orderedDraws = orderedDraws,
                    target = targetDraw,
                    lookback = lookback
                )
            }
            val missingLookback = lookbacks.firstOrNull { inputsByLookback[it].isNullOrEmpty() }
            if (missingLookback != null) {
                val missingField = catalog.definitions.first { it.lookback == missingLookback }
                skipped += FeatureDatasetBuildSkip(
                    targetDraw.identity,
                    "Insufficient pre-target draws for field " + missingField.fieldId + " lookback."
                )
                continue
            }
            val discontinuousLookback = lookbacks.firstOrNull { lookback ->
                val fieldInputs = inputsByLookback.getValue(lookback)
                !DrawIdSequenceAuditor.audit(
                    snapshot.productId,
                    fieldInputs.map { it.identity.drawId } + targetDraw.identity.drawId
                ).isContiguous
            }
            if (discontinuousLookback != null) {
                val missingField = catalog.definitions.first { it.lookback == discontinuousLookback }
                skipped += FeatureDatasetBuildSkip(
                    targetDraw.identity,
                    "Natural Draw ID gap inside the pre-target window for field " + missingField.fieldId + "."
                )
                continue
            }

            val contextsByLookback = inputsByLookback.mapValues { (_, fieldInputs) ->
                FeatureCalculationContext(
                    targetIdentity = targetDraw.identity,
                    // Timestamp is carried as source provenance only; input order
                    // and the target boundary are determined by numeric draw ID.
                    featureCutoffAt = fieldInputs.last().identity.drawAt,
                    inputDraws = fieldInputs,
                    calendarZone = calendarZone
                )
            }
            val fieldValues = ArrayList<Double>(catalog.definitions.size)
            val lineage = linkedMapOf<DrawIdentity, DatasetSnapshotDraw>()
            inputsByLookback.values.flatten().forEach { input -> lineage[input.identity] = input }
            var sampleSkipReason: String? = null

            for (definition in catalog.definitions) {
                val fieldInputs = inputsByLookback.getValue(definition.lookback)
                val context = contextsByLookback.getValue(definition.lookback)
                val key = FeatureFormulaIdentity(definition.formulaId, definition.formulaVersion)
                val value = try {
                    calculatorMap.getValue(key).calculate(definition, context)
                } catch (error: Exception) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Calculator failed for ${definition.fieldId}: ${error.message ?: error.javaClass.simpleName}"
                    )
                }

                if (value == null) {
                    sampleSkipReason = "Missing value for field ${definition.fieldId}; sample rejected."
                    break
                }
                if (!value.isFinite()) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Calculator returned NaN or infinity for field ${definition.fieldId}."
                    )
                }
                if (definition.minimumInclusive?.let { value < it } == true ||
                    definition.maximumInclusive?.let { value > it } == true
                ) {
                    return FeatureDatasetBuildResult.REJECTED(
                        "Calculator output is outside the approved range for field ${definition.fieldId}."
                    )
                }
                fieldValues += value
            }

            if (sampleSkipReason != null) {
                skipped += FeatureDatasetBuildSkip(targetDraw.identity, sampleSkipReason)
                continue
            }

            val sourceDraws = lineage.values.sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    first.identity.drawId,
                    second.identity.drawId
                )
            }
            if (sourceDraws.isEmpty()) {
                skipped += FeatureDatasetBuildSkip(
                    targetDraw.identity,
                    "No source draws remain after applying the semantic lookback windows."
                )
                continue
            }
            // The source window and target boundary are both established by
            // natural ID order. Keep the corresponding source timestamp solely
            // as provenance metadata; do not compare it to the target timestamp.
            val sampleCutoff = sourceDraws.last().identity.drawAt
            val fieldLineage = lookbacks.map { lookback ->
                FeatureFieldSourceLineage(
                    fieldIds = catalog.definitions
                        .filter { it.lookback == lookback }
                        .map { it.fieldId },
                    sourceDraws = inputsByLookback.getValue(lookback)
                        .map { it.identity }
                )
            }
            samples += FeatureSample(
                targetIdentity = targetDraw.identity,
                featureCutoffAt = sampleCutoff,
                sourceDraws = sourceDraws.map { it.identity },
                values = fieldValues,
                fieldLineage = fieldLineage
            )
        }

        if (samples.isEmpty()) {
            return FeatureDatasetBuildResult.REJECTED(
                "No target draw has a complete feature window; no Feature Dataset was created."
            )
        }

        val dataset = try {
            FeatureDatasetCodec.create(
                snapshot, schema, samples, semanticCatalogId = catalog.catalogId
            )
        } catch (error: Exception) {
            return FeatureDatasetBuildResult.REJECTED(
                "Built Feature Dataset failed canonical validation: ${error.message ?: error.javaClass.simpleName}"
            )
        }
        return FeatureDatasetBuildResult.BUILT(dataset, skipped.toList())
    }

    private fun selectInputs(
        orderedDraws: List<DatasetSnapshotDraw>,
        target: DatasetSnapshotDraw,
        lookback: FeatureLookbackWindow
    ): List<DatasetSnapshotDraw> {
        val previous = orderedDraws.filter {
            DrawIdSequenceAuditor.compareNaturalDrawIds(
                it.identity.drawId,
                target.identity.drawId
            ) < 0
        }
        // DatasetSnapshotCodec guarantees numeric ID order. Time metadata is not
        // an input selector and cannot add/remove a draw from a feature window.
        return when (lookback) {
            is FeatureLookbackWindow.DrawCount -> {
                if (previous.size < lookback.count) emptyList()
                else previous.takeLast(lookback.count)
            }
            is FeatureLookbackWindow.CalendarDuration ->
                emptyList()
            FeatureLookbackWindow.AllAvailablePriorHistory -> previous
        }
    }
}
