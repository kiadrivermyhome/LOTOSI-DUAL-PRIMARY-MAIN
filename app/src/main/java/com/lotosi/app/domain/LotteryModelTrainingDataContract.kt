package com.lotosi.app.domain

/**
 * Product-specific supervised target encoding. Candidate positions are 1-based:
 * values[0] represents candidate 1. Targets are labels only; they do not select
 * an architecture, loss, optimizer or forecast policy.
 */
class CandidateHitVector(
    val channelId: String,
    val candidateMax: Int,
    val requiredHitCount: Int,
    values: List<Int>
) {
    val values: List<Int> = values.toList()

    init {
        require(channelId.isNotBlank())
        require(candidateMax > 0)
        require(requiredHitCount in 1..candidateMax)
        require(this.values.size == candidateMax)
        require(this.values.all { it == 0 || it == 1 })
        require(this.values.sum() == requiredHitCount)
    }
}

/** Common target identity used by the supervised sample assembler. */
sealed interface EncodedLotteryTrainingTarget {
    val productId: String
}

/** Binary candidate labels for the exact MAIN and optional SPECIAL/BONUS channels. */
class NumberDrawTrainingTarget(
    override val productId: String,
    val main: CandidateHitVector,
    val special: CandidateHitVector?
) : EncodedLotteryTrainingTarget {
    init {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: error("Unknown training-target product.")
        val expectedMainMax = requireNotNull(product.mainNumberMax) {
            "Three-digit products require a prize-group target."
        }
        val expectedMainCount = requireNotNull(product.mainNumberCount) {
            "Three-digit products require a prize-group target."
        }
        require(main.channelId == "MAIN")
        require(main.candidateMax == expectedMainMax)
        require(main.requiredHitCount == expectedMainCount)

        when (product) {
            LotteryProduct.MEGA_6_45 -> require(special == null) {
                "MEGA 6/45 does not have a special target channel."
            }
            LotteryProduct.POWER_6_55 -> {
                val specialTarget = requireNotNull(special)
                require(specialTarget.channelId == "SPECIAL")
                require(specialTarget.candidateMax == 55 && specialTarget.requiredHitCount == 1)
            }
            LotteryProduct.LOTTO_5_35 -> {
                val bonusTarget = requireNotNull(special)
                require(bonusTarget.channelId == "BONUS")
                require(bonusTarget.candidateMax == 12 && bonusTarget.requiredHitCount == 1)
            }
            else -> error("Three-digit products require a prize-group target.")
        }
    }
}

enum class ThreeDigitTrainingScope {
    ALL_PRIZES,
    SPECIAL_ONLY
}

/**
 * Count target for one 3D prize group. Counts, rather than a binary set, retain
 * repeated tokens in the canonical result payload.
 */
class ThreeDigitGroupCountVector(
    val groupId: String,
    val requiredTokenCount: Int,
    counts: List<Int>
) {
    val counts: List<Int> = counts.toList()

    init {
        require(groupId in THREE_DIGIT_PRIZE_GROUP_ORDER)
        require(requiredTokenCount > 0)
        require(this.counts.size == THREE_DIGIT_TOKEN_DOMAIN_SIZE)
        require(this.counts.all { it >= 0 })
        require(this.counts.sum() == requiredTokenCount)
    }
}

/** Prize-group-preserving count target for MAX 3D and MAX 3D PRO. */
class ThreeDigitTrainingTarget(
    override val productId: String,
    val scope: ThreeDigitTrainingScope,
    groups: List<ThreeDigitGroupCountVector>
) : EncodedLotteryTrainingTarget {
    val groups: List<ThreeDigitGroupCountVector> = groups.toList()

    init {
        require(productId == LotteryProduct.MAX_3D.productId ||
            productId == LotteryProduct.MAX_3D_PRO.productId)
        val expectedGroups = when (scope) {
            ThreeDigitTrainingScope.SPECIAL_ONLY -> listOf("SPECIAL")
            ThreeDigitTrainingScope.ALL_PRIZES -> THREE_DIGIT_PRIZE_GROUP_ORDER
        }
        require(this.groups.map { it.groupId } == expectedGroups)
        val expectedCounts = when (scope) {
            ThreeDigitTrainingScope.SPECIAL_ONLY -> listOf(2)
            ThreeDigitTrainingScope.ALL_PRIZES -> listOf(2, 4, 6, 8)
        }
        require(this.groups.map { it.requiredTokenCount } == expectedCounts)
    }
}

object LotteryModelTrainingTargetEncoder {
    private val groupTokenCounts = linkedMapOf(
        "SPECIAL" to 2,
        "FIRST" to 4,
        "SECOND" to 6,
        "THIRD" to 8
    )

    fun encodeNumber(payload: LotteryResultPayload.NumberDraw): NumberDrawTrainingTarget {
        require(LotteryResultPayloadValidator.validate(payload) == PayloadValidation.Valid) {
            "Cannot encode an invalid number-draw payload."
        }
        val product = LotteryProduct.entries.single { it.productId == payload.productId }
        val mainMax = requireNotNull(product.mainNumberMax)
        val mainCount = requireNotNull(product.mainNumberCount)
        val main = binaryVector("MAIN", mainMax, mainCount, payload.mainNumbers)

        val special = when (product) {
            LotteryProduct.MEGA_6_45 -> null
            LotteryProduct.POWER_6_55 -> binaryVector(
                "SPECIAL", 55, 1, listOf(requireNotNull(payload.specialNumber))
            )
            LotteryProduct.LOTTO_5_35 -> binaryVector(
                "BONUS", 12, 1, listOf(requireNotNull(payload.specialNumber))
            )
            else -> error("Three-digit products require a prize-group target.")
        }
        return NumberDrawTrainingTarget(payload.productId, main, special)
    }

    fun encodeThreeDigit(
        payload: LotteryResultPayload.ThreeDigitDraw,
        scope: ThreeDigitTrainingScope
    ): ThreeDigitTrainingTarget {
        require(LotteryResultPayloadValidator.validate(payload) == PayloadValidation.Valid) {
            "Cannot encode an invalid three-digit payload."
        }
        require(payload.productId == LotteryProduct.MAX_3D.productId ||
            payload.productId == LotteryProduct.MAX_3D_PRO.productId
        ) { "Number-draw products do not use three-digit targets." }

        val selectedGroups = when (scope) {
            ThreeDigitTrainingScope.SPECIAL_ONLY -> listOf("SPECIAL")
            ThreeDigitTrainingScope.ALL_PRIZES -> THREE_DIGIT_PRIZE_GROUP_ORDER
        }
        val vectors = selectedGroups.map { groupId ->
            val counts = MutableList(THREE_DIGIT_TOKEN_DOMAIN_SIZE) { 0 }
            payload.prizeGroups.getValue(groupId).forEach { token ->
                // Validator guarantees exactly three decimal digits; toInt preserves 000 as index 0.
                counts[token.toInt()] = counts[token.toInt()] + 1
            }
            ThreeDigitGroupCountVector(
                groupId = groupId,
                requiredTokenCount = groupTokenCounts.getValue(groupId),
                counts = counts
            )
        }
        return ThreeDigitTrainingTarget(payload.productId, scope, vectors)
    }

    private fun binaryVector(
        channelId: String,
        candidateMax: Int,
        requiredHitCount: Int,
        selected: List<String>
    ): CandidateHitVector {
        val values = MutableList(candidateMax) { 0 }
        selected.forEach { candidate ->
            val index = candidate.toInt() - 1
            values[index] = 1
        }
        return CandidateHitVector(channelId, candidateMax, requiredHitCount, values)
    }
}

/** In-memory LSTM input contract: row-major [timeStep, orderedFeature] values. */
class LotteryFeatureSequenceTensor(
    val modelId: String,
    val productId: String,
    val poolId: String,
    val inputScope: String,
    val schemaId: String,
    val semanticCatalogId: String,
    val sourceSnapshotId: String,
    val sourceHistoryFingerprint: String,
    targetIdentity: DrawIdentity,
    dimensions: List<Int>,
    fieldIds: List<String>,
    windowTargetIdentities: List<DrawIdentity>,
    sourceDrawsByStep: List<List<DrawIdentity>>,
    values: List<Double>
) {
    val targetIdentity: DrawIdentity = targetIdentity.canonicalized()
    val dimensions: List<Int> = dimensions.toList()
    val fieldIds: List<String> = fieldIds.toList()
    val windowTargetIdentities: List<DrawIdentity> =
        windowTargetIdentities.map { it.canonicalized() }
    val sourceDrawsByStep: List<List<DrawIdentity>> =
        sourceDrawsByStep.map { row -> row.map { it.canonicalized() } }
    val values: List<Double> = values.toList()

    init {
        require(this.dimensions.size == 2)
        require(this.dimensions[0] > 0 && this.dimensions[1] > 0)
        require(this.fieldIds.size == this.dimensions[1])
        require(this.windowTargetIdentities.size == this.dimensions[0])
        require(this.sourceDrawsByStep.size == this.dimensions[0])
        require(this.values.size == this.dimensions[0] * this.dimensions[1])
        require(this.values.all { it.isFinite() })
        require(this.windowTargetIdentities.lastOrNull() == targetIdentity)
    }
}

data class BuildLotteryFeatureSequenceTensorRequest(
    val modelId: String,
    val targetIdentity: DrawIdentity,
    val windowLength: Int,
    val expectedSchemaId: String,
    val expectedCatalogId: String
)

sealed interface LotteryFeatureSequenceTensorResult {
    data class BUILT(val tensor: LotteryFeatureSequenceTensor) : LotteryFeatureSequenceTensorResult
    data class REJECTED(val reason: String) : LotteryFeatureSequenceTensorResult
}

/**
 * Stacks only exact, catalog-bound FeatureSample rows ending at the requested
 * target. Each row remains in schema field order and retains its source lineage.
 * This is a data adapter; it does not execute an LSTM or authorize training.
 */
object LotteryFeatureSequenceTensorBuilder {
    private val SHA256 = Regex("[a-f0-9]{64}")

    fun build(
        dataset: FeatureDataset,
        request: BuildLotteryFeatureSequenceTensorRequest
    ): LotteryFeatureSequenceTensorResult {
        if (request.windowLength <= 0) return rejected("Sequence window length must be positive.")
        if (!request.expectedSchemaId.matches(SHA256) ||
            !request.expectedCatalogId.matches(SHA256)
        ) return rejected("Expected schema or semantic Catalog identity is malformed.")

        if (!dataset.datasetId.matches(SHA256)) {
            return rejected("Feature dataset must have a content-addressed identity before tensor conversion.")
        }
        val validation = runCatching { FeatureDatasetCodec.encode(dataset) }
            .fold(
                onSuccess = { null },
                onFailure = { it.message ?: "Feature dataset validation failed." }
            )
        if (validation != null) return rejected(validation)

        val model = LOTOSIModelRegistry.streams.singleOrNull { it.modelId == request.modelId }
            ?: return rejected("Unknown LOTOSI model stream.")
        if (dataset.schema.productId != model.productId || dataset.schema.poolId != model.poolId) {
            return rejected("Feature dataset product/pool does not match the requested model stream.")
        }
        if (dataset.schema.schemaId != request.expectedSchemaId) {
            return rejected("Feature dataset schema does not match the expected model input schema.")
        }
        if (dataset.semanticCatalogId != request.expectedCatalogId) {
            return rejected("Feature dataset does not match the expected semantic Catalog.")
        }

        val expectedInputScope = when (model.trainingInputScope) {
            LOTOSIModelTrainingInputScope.ALL_SESSIONS -> DatasetSnapshotScope.ALL_SESSIONS
            LOTOSIModelTrainingInputScope.PRODUCT_HISTORY ->
                model.drawSlots.singleOrNull()
                    ?: return rejected("Model stream has no unambiguous product-history slot.")
        }
        if (dataset.schema.drawSlot != expectedInputScope) {
            return rejected("Feature dataset slot/scope does not match the requested model stream.")
        }
        if (!DatasetSnapshotScope.acceptsDrawSlot(
                model.productId, expectedInputScope, request.targetIdentity.drawSlot
            )
        ) return rejected("Target draw slot is outside the requested model stream.")

        val targetMatches = dataset.samples.withIndex().filter {
            it.value.targetIdentity.identifiesSameScheduledDraw(request.targetIdentity)
        }
        val targetIndex = targetMatches.singleOrNull()?.index
            ?: return rejected("Requested official mã kỳ/date/slot is absent or ambiguous in the validated Feature Dataset.")
        val canonicalTargetIdentity = request.targetIdentity.canonicalized()
        val startIndex = targetIndex - request.windowLength + 1
        if (startIndex < 0) return rejected("Feature Dataset does not contain the complete requested sequence window.")

        val window = dataset.samples.subList(startIndex, targetIndex + 1)
        if (!window.last().targetIdentity.identifiesSameScheduledDraw(canonicalTargetIdentity) ||
            window.any { it.targetIdentity.productId != model.productId }
        ) return rejected("Sequence window does not terminate at the exact official mã kỳ/model identity.")
        val targetSequence = DrawIdSequenceAuditor.audit(
            model.productId,
            window.map { it.targetIdentity.drawId }
        )
        if (!targetSequence.isContiguous) {
            return rejected("Neural input target rows are not one continuous natural Draw ID sequence: ${targetSequence.reason}")
        }

        val featureCount = dataset.schema.fields.size
        if (window.any { it.values.size != featureCount || it.values.any { value -> !value.isFinite() } }) {
            return rejected("Sequence feature rows do not match the ordered schema or contain non-finite values.")
        }

        val tensor = LotteryFeatureSequenceTensor(
            modelId = model.modelId,
            productId = model.productId,
            poolId = model.poolId,
            inputScope = expectedInputScope,
            schemaId = dataset.schema.schemaId,
            semanticCatalogId = requireNotNull(dataset.semanticCatalogId),
            sourceSnapshotId = dataset.sourceSnapshotId,
            sourceHistoryFingerprint = dataset.sourceHistoryFingerprint,
            targetIdentity = canonicalTargetIdentity,
            dimensions = listOf(request.windowLength, featureCount),
            fieldIds = dataset.schema.fields.map { it.fieldId },
            windowTargetIdentities = window.map { it.targetIdentity },
            sourceDrawsByStep = window.map { it.sourceDraws.toList() },
            values = window.flatMap { it.values }
        )
        return LotteryFeatureSequenceTensorResult.BUILT(tensor)
    }

    private fun rejected(reason: String) = LotteryFeatureSequenceTensorResult.REJECTED(reason)
}

private val THREE_DIGIT_PRIZE_GROUP_ORDER = listOf("SPECIAL", "FIRST", "SECOND", "THIRD")
private const val THREE_DIGIT_TOKEN_DOMAIN_SIZE = 1_000
