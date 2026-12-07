package com.lotosi.app.domain

data class FeatureCatalogSeedRejection(
    val productId: String,
    val featureScope: String,
    val reason: String
)

data class FeatureCatalogSeedReport(
    val catalogCount: Int,
    val insertedCount: Int,
    val alreadyIdenticalCount: Int,
    val rejections: List<FeatureCatalogSeedRejection>
)

/**
 * Persists the standard immutable DRAFT semantic catalogs only when explicitly invoked.
 * Supply catalogs lazily so generating thousands of field definitions never blocks app startup.
 */
class SeedStandardFeatureCatalogsUseCase(
    private val catalogStore: FeatureSemanticCatalogStore,
    private val catalogs: () -> List<StandardFeatureModelCatalog>
) {
    fun execute(): FeatureCatalogSeedReport {
        var inserted = 0
        var identical = 0
        val rejections = mutableListOf<FeatureCatalogSeedRejection>()
        val models = catalogs()

        models.forEach { model ->
            val schemaError = FeatureSchemaCodec.validate(model.schema)
            val catalogError = FeatureSemanticCatalogCodec.validate(model.schema, model.catalog)
            val scopeMatches = model.productId == model.schema.productId &&
                model.poolId == model.schema.poolId &&
                model.trainingScope == model.schema.drawSlot
            when {
                schemaError != null -> rejections += FeatureCatalogSeedRejection(
                    model.productId, model.featureScope, "Invalid feature schema: " + schemaError
                )
                catalogError != null -> rejections += FeatureCatalogSeedRejection(
                    model.productId, model.featureScope, "Invalid semantic catalog: " + catalogError
                )
                !scopeMatches -> rejections += FeatureCatalogSeedRejection(
                    model.productId, model.featureScope,
                    "Catalog product, pool or training scope differs from its registered model."
                )
                model.catalog.definitions.any { it.approvalStatus != FeatureDefinitionApproval.DRAFT } ->
                    rejections += FeatureCatalogSeedRejection(
                        model.productId, model.featureScope,
                        "Bootstrap accepts only DRAFT metadata; approval cannot be self-issued."
                    )
                else -> when (val result = catalogStore.append(model.schema, model.catalog)) {
                    FeatureSemanticCatalogWriteResult.INSERTED -> inserted++
                    FeatureSemanticCatalogWriteResult.ALREADY_IDENTICAL -> identical++
                    is FeatureSemanticCatalogWriteResult.REJECTED -> rejections +=
                        FeatureCatalogSeedRejection(model.productId, model.featureScope, result.reason)
                }
            }
        }

        return FeatureCatalogSeedReport(
            catalogCount = models.size,
            insertedCount = inserted,
            alreadyIdenticalCount = identical,
            rejections = rejections.toList()
        )
    }
}
