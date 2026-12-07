package com.lotosi.app.domain

data class FeatureCatalogInventoryEntry(
    val catalogId: String,
    val productId: String,
    val drawSlot: String,
    val catalogVersion: String,
    val definitionCount: Int,
    val approvedDefinitionCount: Int,
    val missingCalculatorFormulaCount: Int,
    val isFullyApproved: Boolean,
    val isBuildReady: Boolean
)

data class FeatureArtifactInventoryEntry(
    val artifactId: String,
    val productId: String?,
    val drawSlot: String?,
    val schemaVersion: String?,
    val isValid: Boolean,
    val detail: String?
)

data class FeatureStoreInventoryReport(
    val catalogFileCount: Int,
    val readableCatalogCount: Int,
    val unresolvedCatalogCount: Int,
    val fullyApprovedCatalogCount: Int,
    val buildReadyCatalogCount: Int,
    val artifactFileCount: Int,
    val validArtifactCount: Int,
    val invalidArtifactCount: Int,
    val registeredCalculatorCount: Int,
    val duplicateCalculatorIdentityCount: Int,
    val catalogs: List<FeatureCatalogInventoryEntry>,
    val artifacts: List<FeatureArtifactInventoryEntry>
)

/**
 * Read-only inspection of P3 local Feature Store state.
 *
 * A catalog can only be decoded against its exact schema. Schemas are discovered
 * from independently validated FeatureDataset payloads inside existing artifacts.
 * Catalogs with no discoverable matching schema remain unresolved; they are never
 * assumed approved. This use case does not create snapshots, catalogs, feature
 * values, artifacts or training state.
 */
class InspectFeatureStoreInventoryUseCase(
    private val catalogStore: FeatureSemanticCatalogStore,
    private val artifactStore: FeatureArtifactStore,
    private val snapshotStore: DatasetSnapshotStore,
    private val featureDatasetReader: ReadValidatedFeatureDatasetUseCase,
    private val calculators: List<FeatureValueCalculator>,
    private val knownSchemas: List<FeatureSchemaDefinition> = emptyList(),
    private val knownSchemasProvider: (() -> List<FeatureSchemaDefinition>)? = null
) {
    fun execute(): FeatureStoreInventoryReport {
        val catalogIds = catalogStore.listCatalogIds().distinct().sorted()
        val artifactIds = artifactStore.listArtifactIds().distinct().sorted()
        val calculatorGroups = calculators.groupBy {
            FeatureFormulaIdentity(it.formulaId, it.formulaVersion)
        }
        val usableCalculatorIds = calculatorGroups
            .filter { (identity, registrations) ->
                identity.formulaId.isNotBlank() &&
                    identity.formulaVersion.isNotBlank() &&
                    registrations.size == 1
            }.keys
        val duplicateCalculatorCount = calculatorGroups.values.count { it.size > 1 }

        val artifactEntries = mutableListOf<FeatureArtifactInventoryEntry>()
        val schemasById = linkedMapOf<String, FeatureSchemaDefinition>()
        val resolvedSchemas = knownSchemasProvider?.invoke() ?: knownSchemas
        resolvedSchemas.forEach { schema ->
            if (FeatureSchemaCodec.validate(schema) == null) {
                schemasById[schema.schemaId] = schema
            }
        }

        artifactIds.forEach { artifactId ->
            val artifact = artifactStore.read(artifactId)
            if (artifact == null) {
                artifactEntries += FeatureArtifactInventoryEntry(
                    artifactId = artifactId,
                    productId = null,
                    drawSlot = null,
                    schemaVersion = null,
                    isValid = false,
                    detail = "Artifact is missing or failed repository integrity verification."
                )
                return@forEach
            }

            val artifactError = FeatureArtifactCodec.validate(artifact)
            if (artifactError != null || artifact.artifactId != artifactId) {
                artifactEntries += FeatureArtifactInventoryEntry(
                    artifactId, artifact.productId, artifact.drawSlot,
                    artifact.featureSchemaVersion, false,
                    artifactError ?: "Artifact identity differs from its storage key."
                )
                return@forEach
            }

            val decodedDataset = runCatching {
                FeatureDatasetCodec.decode(artifact.payloadBytes())
            }.getOrElse { error ->
                artifactEntries += FeatureArtifactInventoryEntry(
                    artifactId, artifact.productId, artifact.drawSlot,
                    artifact.featureSchemaVersion, false,
                    error.message ?: "Embedded Feature Dataset could not be decoded."
                )
                return@forEach
            }

            val readBack = featureDatasetReader.execute(
                ReadValidatedFeatureDatasetRequest(
                    artifactId = artifactId,
                    expectedProductId = artifact.productId,
                    expectedSchemaId = decodedDataset.schema.schemaId
                )
            )
            if (readBack !is ReadValidatedFeatureDatasetResult.VALID) {
                val reason = (readBack as? ReadValidatedFeatureDatasetResult.REJECTED)?.reason
                    ?: "Validated Feature Dataset read-back failed."
                artifactEntries += FeatureArtifactInventoryEntry(
                    artifactId, artifact.productId, artifact.drawSlot,
                    artifact.featureSchemaVersion, false, reason
                )
                return@forEach
            }

            val snapshot = snapshotStore.read(artifact.sourceSnapshotId)
            if (snapshot == null ||
                snapshot.snapshotId != artifact.sourceSnapshotId ||
                snapshot.historyFingerprint != artifact.sourceHistoryFingerprint ||
                snapshot.productId != artifact.productId ||
                snapshot.poolId != artifact.poolId ||
                snapshot.drawSlot != artifact.drawSlot ||
                snapshot.cutoffAt != artifact.cutoffAt ||
                readBack.dataset.datasetId != decodedDataset.datasetId
            ) {
                artifactEntries += FeatureArtifactInventoryEntry(
                    artifactId, artifact.productId, artifact.drawSlot,
                    artifact.featureSchemaVersion, false,
                    "Artifact, validated dataset and immutable source snapshot lineage do not match."
                )
                return@forEach
            }

            schemasById[readBack.dataset.schema.schemaId] = readBack.dataset.schema
            artifactEntries += FeatureArtifactInventoryEntry(
                artifactId = artifactId,
                productId = artifact.productId,
                drawSlot = artifact.drawSlot,
                schemaVersion = artifact.featureSchemaVersion,
                isValid = true,
                detail = null
            )
        }

        val catalogEntries = linkedMapOf<String, FeatureCatalogInventoryEntry>()
        schemasById.values.forEach schemaLoop@{ schema ->
            catalogIds.forEach catalogLoop@{ catalogId ->
                if (catalogId in catalogEntries) return@catalogLoop
                val catalog = catalogStore.read(schema, catalogId) ?: return@catalogLoop
                if (FeatureSemanticCatalogCodec.validate(schema, catalog) != null) {
                    return@catalogLoop
                }
                val approvedCount = catalog.definitions.count {
                    it.approvalStatus == FeatureDefinitionApproval.APPROVED
                }
                val requiredCalculatorIds = catalog.definitions.map {
                    FeatureFormulaIdentity(it.formulaId, it.formulaVersion)
                }.toSet()
                val missingCalculatorCount = requiredCalculatorIds.count {
                    it !in usableCalculatorIds
                }
                val fullyApproved = FeatureSemanticCatalogCodec.isApprovedForBuild(schema, catalog)
                val buildReady = fullyApproved &&
                    missingCalculatorCount == 0 &&
                    duplicateCalculatorCount == 0
                catalogEntries[catalogId] = FeatureCatalogInventoryEntry(
                    catalogId = catalog.catalogId,
                    productId = schema.productId,
                    drawSlot = schema.drawSlot,
                    catalogVersion = catalog.catalogVersion,
                    definitionCount = catalog.definitions.size,
                    approvedDefinitionCount = approvedCount,
                    missingCalculatorFormulaCount = missingCalculatorCount,
                    isFullyApproved = fullyApproved,
                    isBuildReady = buildReady
                )
            }
        }

        val catalogRows = catalogEntries.values.sortedWith(
            compareBy<FeatureCatalogInventoryEntry> { it.productId }
                .thenBy { it.drawSlot }
                .thenBy { it.catalogVersion }
                .thenBy { it.catalogId }
        )
        val validArtifacts = artifactEntries.count { it.isValid }
        return FeatureStoreInventoryReport(
            catalogFileCount = catalogIds.size,
            readableCatalogCount = catalogRows.size,
            unresolvedCatalogCount = (catalogIds.size - catalogRows.size).coerceAtLeast(0),
            fullyApprovedCatalogCount = catalogRows.count { it.isFullyApproved },
            buildReadyCatalogCount = catalogRows.count { it.isBuildReady },
            artifactFileCount = artifactIds.size,
            validArtifactCount = validArtifacts,
            invalidArtifactCount = artifactEntries.size - validArtifacts,
            registeredCalculatorCount = calculators.size,
            duplicateCalculatorIdentityCount = duplicateCalculatorCount,
            catalogs = catalogRows,
            artifacts = artifactEntries
        )
    }
}
