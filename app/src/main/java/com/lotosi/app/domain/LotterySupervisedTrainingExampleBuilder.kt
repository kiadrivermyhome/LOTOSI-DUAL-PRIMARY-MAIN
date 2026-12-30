package com.lotosi.app.domain

private val MODEL_TRAINING_SHA256 = Regex("[a-f0-9]{64}")

data class BuildLotterySupervisedTrainingExampleRequest(
    val modelId: String,
    val targetIdentity: DrawIdentity,
    val windowLength: Int,
    val expectedSchemaId: String,
    val expectedCatalogId: String,
    val threeDigitScope: ThreeDigitTrainingScope? = null
)

/**
 * One fully joined supervised sequence example. The target is read from the
 * same immutable snapshot as the FeatureDataset target identity; it is never
 * accepted as an unrelated caller-supplied payload.
 */
data class LotterySupervisedSequenceTrainingExample(
    val modelId: String,
    val productId: String,
    val targetIdentity: DrawIdentity,
    val sequenceTensor: LotteryFeatureSequenceTensor,
    val target: EncodedLotteryTrainingTarget,
    val sourceSnapshotId: String,
    val sourceHistoryFingerprint: String,
    val schemaId: String,
    val semanticCatalogId: String
) {
    init {
        require(modelId.isNotBlank())
        require(productId == targetIdentity.productId)
        require(productId == sequenceTensor.productId)
        require(modelId == sequenceTensor.modelId)
        require(targetIdentity == sequenceTensor.targetIdentity)
        require(target.productId == productId)
        require(sequenceTensor.sourceSnapshotId == sourceSnapshotId)
        require(sequenceTensor.sourceHistoryFingerprint == sourceHistoryFingerprint)
        require(sequenceTensor.schemaId == schemaId)
        require(sequenceTensor.semanticCatalogId == semanticCatalogId)
        require(sourceSnapshotId.matches(MODEL_TRAINING_SHA256))
        require(sourceHistoryFingerprint.matches(MODEL_TRAINING_SHA256))
        require(schemaId.matches(MODEL_TRAINING_SHA256))
        require(semanticCatalogId.matches(MODEL_TRAINING_SHA256))
    }
}

sealed interface LotterySupervisedTrainingExampleResult {
    data class BUILT(val example: LotterySupervisedSequenceTrainingExample) :
        LotterySupervisedTrainingExampleResult
    data class REJECTED(val reason: String) : LotterySupervisedTrainingExampleResult
}

/**
 * Joins an approved semantic Catalog, a validated FeatureDataset and the exact
 * target draw from the same immutable DatasetSnapshot. This creates data only:
 * it does not invoke an executor, fit a model, or enable Training/Resume.
 */
object LotterySupervisedTrainingExampleBuilder {
    fun build(
        snapshot: DatasetSnapshot,
        dataset: FeatureDataset,
        catalog: FeatureSemanticCatalog,
        request: BuildLotterySupervisedTrainingExampleRequest
    ): LotterySupervisedTrainingExampleResult {
        if (request.windowLength <= 0) {
            return rejected("Sequence window length must be positive.")
        }
        if (!request.expectedSchemaId.matches(MODEL_TRAINING_SHA256) ||
            !request.expectedCatalogId.matches(MODEL_TRAINING_SHA256)
        ) return rejected("Expected schema or semantic Catalog identity is malformed.")

        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Dataset snapshot is invalid: $it")
        }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return rejected(historyWindow.reason)
        FeatureDatasetCodec.validateAgainst(snapshot, dataset)?.let {
            return rejected("Feature Dataset is invalid against the exact snapshot: $it")
        }

        if (dataset.sourceSnapshotId != snapshot.snapshotId ||
            dataset.sourceHistoryFingerprint != snapshot.historyFingerprint
        ) return rejected("Feature Dataset is not bound to the supplied snapshot.")
        if (dataset.schema.schemaId != request.expectedSchemaId ||
            catalog.schemaId != request.expectedSchemaId ||
            catalog.catalogId != request.expectedCatalogId ||
            dataset.semanticCatalogId != request.expectedCatalogId
        ) return rejected("Dataset, schema and semantic Catalog identities do not match.")

        if (!FeatureSemanticCatalogCodec.isApprovedForBuild(dataset.schema, catalog)) {
            return rejected("Semantic Catalog is not approved for model input.")
        }
        StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(
            dataset.schema, catalog
        )?.let { return rejected("Standard feature semantics are invalid: $it") }

        val model = LOTOSIModelRegistry.streams.singleOrNull {
            it.modelId == request.modelId
        } ?: return rejected("Unknown LOTOSI model stream.")

        if (snapshot.productId != model.productId ||
            snapshot.poolId != model.poolId ||
            dataset.schema.productId != model.productId ||
            dataset.schema.poolId != model.poolId
        ) return rejected("Snapshot or Feature Dataset does not match the requested model stream.")

        val expectedInputScope = when (model.trainingInputScope) {
            LOTOSIModelTrainingInputScope.ALL_SESSIONS -> DatasetSnapshotScope.ALL_SESSIONS
            LOTOSIModelTrainingInputScope.PRODUCT_HISTORY ->
                model.drawSlots.singleOrNull()
                    ?: return rejected("Model stream has no unambiguous product-history slot.")
        }
        if (snapshot.drawSlot != expectedInputScope ||
            dataset.schema.drawSlot != expectedInputScope
        ) return rejected("Snapshot or Feature Dataset scope does not match the model stream.")
        if (!DatasetSnapshotScope.acceptsDrawSlot(
                model.productId, expectedInputScope, request.targetIdentity.drawSlot
            )
        ) return rejected("Target draw slot is outside the requested model stream.")

        val standardCatalog = StandardFeatureModelCatalogRegistry.models.singleOrNull {
            it.productId == model.productId &&
                it.catalog.catalogVersion == catalog.catalogVersion &&
                it.schema.schemaId == dataset.schema.schemaId
        } ?: return rejected("Feature Catalog does not match the exact registered product/scope.")

        val targetMatches = snapshot.draws.filter {
            it.identity.identifiesSameScheduledDraw(request.targetIdentity)
        }
        val targetDraw = targetMatches.singleOrNull()
            ?: return rejected("Exact target official mã kỳ/date/slot is absent or ambiguous in the source snapshot.")
        if (request.targetIdentity.productId != model.productId) {
            return rejected("Target identity belongs to another product.")
        }
        if (dataset.samples.count {
                it.targetIdentity.identifiesSameScheduledDraw(request.targetIdentity)
            } != 1
        ) {
            return rejected("Target has no unique corresponding pre-target FeatureSample.")
        }
        val canonicalTargetIdentity = targetDraw.identity.canonicalized()

        val tensorResult = LotteryFeatureSequenceTensorBuilder.build(
            dataset,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = request.modelId,
                targetIdentity = canonicalTargetIdentity,
                windowLength = request.windowLength,
                expectedSchemaId = request.expectedSchemaId,
                expectedCatalogId = request.expectedCatalogId
            )
        )
        if (tensorResult is LotteryFeatureSequenceTensorResult.REJECTED) {
            return rejected(tensorResult.reason)
        }
        val tensor = (tensorResult as LotteryFeatureSequenceTensorResult.BUILT).tensor

        val target = when (val payload = targetDraw.payload) {
            is LotteryResultPayload.NumberDraw -> {
                if (request.threeDigitScope != null ||
                    standardCatalog.featureScope != "NUMBER_CHANNELS"
                ) return rejected("Number-draw model cannot use a three-digit target scope.")
                runCatching { LotteryModelTrainingTargetEncoder.encodeNumber(payload) }
                    .getOrElse { return rejected(it.message ?: "Number target encoding failed.") }
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                val expectedThreeDigitScope = when (standardCatalog.featureScope) {
                    "ALL_PRIZES" -> ThreeDigitTrainingScope.ALL_PRIZES
                    "SPECIAL_ONLY" -> ThreeDigitTrainingScope.SPECIAL_ONLY
                    else -> return rejected("Three-digit Catalog scope is unsupported.")
                }
                if (request.threeDigitScope != expectedThreeDigitScope) {
                    return rejected("Requested 3D target scope does not match the approved feature Catalog.")
                }
                runCatching {
                    LotteryModelTrainingTargetEncoder.encodeThreeDigit(
                        payload, expectedThreeDigitScope
                    )
                }.getOrElse { return rejected(it.message ?: "Three-digit target encoding failed.") }
            }
        }

        return LotterySupervisedTrainingExampleResult.BUILT(
            LotterySupervisedSequenceTrainingExample(
                modelId = model.modelId,
                productId = model.productId,
                targetIdentity = canonicalTargetIdentity,
                sequenceTensor = tensor,
                target = target,
                sourceSnapshotId = snapshot.snapshotId,
                sourceHistoryFingerprint = snapshot.historyFingerprint,
                schemaId = dataset.schema.schemaId,
                semanticCatalogId = catalog.catalogId
            )
        )
    }

    private fun rejected(reason: String) =
        LotterySupervisedTrainingExampleResult.REJECTED(reason)
}
