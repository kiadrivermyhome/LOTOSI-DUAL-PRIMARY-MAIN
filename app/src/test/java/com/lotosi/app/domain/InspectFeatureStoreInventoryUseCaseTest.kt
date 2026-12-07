package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InspectFeatureStoreInventoryUseCaseTest {
    private val snapshot = DatasetSnapshotCodec.create(
        productId = LotteryProduct.MEGA_6_45.productId,
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-04T12:00:00Z"),
        draws = listOf(
            draw("draw-1", "2026-12-01T11:00:00Z"),
            draw("draw-2", "2026-12-02T11:00:00Z")
        )
    )

    private fun draw(id: String, at: String) = DatasetSnapshotDraw(
        identity = DrawIdentity(
            LotteryProduct.MEGA_6_45.productId,
            id,
            Instant.parse(at),
            "EVENING"
        ),
        payload = LotteryResultPayload.NumberDraw(
            LotteryProduct.MEGA_6_45.productId,
            listOf("1", "2", "3", "4", "5", "6")
        ),
        evidenceRecordIdsBySource = mapOf(
            "XSKT_COM_VN" to sha("xskt:$id"),
            "MINH_CHINH" to sha("minhchinh:$id")
        )
    )

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private val schema = FeatureSchemaCodec.create(
        productId = snapshot.productId,
        poolId = snapshot.poolId,
        drawSlot = snapshot.drawSlot,
        schemaVersion = "feature-audit-v1",
        fields = listOf(FeatureFieldDefinition("feature.audit"))
    )

    private fun definition(status: FeatureDefinitionApproval) = FeatureSemanticDefinition(
        fieldId = "feature.audit",
        displayName = "Audit test field",
        description = "Test-only catalog definition; not a production feature.",
        formulaId = "test.audit",
        formulaVersion = "test-v1",
        formulaExpression = "TEST_ONLY",
        valueType = FeatureSemanticValueType.FLOAT64,
        unit = "unitless",
        sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
        lookback = FeatureLookbackWindow.DrawCount(1),
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
        missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
        approvalStatus = status,
        approvalReference = if (status == FeatureDefinitionApproval.APPROVED) "TEST-ONLY" else null,
        approvedBy = if (status == FeatureDefinitionApproval.APPROVED) "isolated-test" else null,
        approvedAt = if (status == FeatureDefinitionApproval.APPROVED) Instant.parse("2026-12-05T10:00:00Z") else null
    )

    private class MemorySnapshots(private val rows: Map<String, DatasetSnapshot>) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.INSERTED
        override fun read(snapshotId: String) = rows[snapshotId]
    }

    private class MemoryArtifacts(private val rows: Map<String, FeatureArtifact>) : FeatureArtifactStore {
        override fun append(artifact: FeatureArtifact) = FeatureArtifactWriteResult.INSERTED
        override fun read(artifactId: String) = rows[artifactId]
        override fun listArtifactIds() = rows.keys.sorted()
    }

    private class MemoryCatalogs(
        private val rows: Map<String, FeatureSemanticCatalog>
    ) : FeatureSemanticCatalogStore {
        override fun append(schema: FeatureSchemaDefinition, catalog: FeatureSemanticCatalog) =
            FeatureSemanticCatalogWriteResult.INSERTED
        override fun read(schema: FeatureSchemaDefinition, catalogId: String) =
            rows[catalogId]?.takeIf { it.schemaId == schema.schemaId }
        override fun listCatalogIds() = rows.keys.sorted()
    }

    private fun artifact(): FeatureArtifact {
        val source = snapshot.draws.first()
        val target = snapshot.draws.last()
        val dataset = FeatureDatasetCodec.create(
            snapshot = snapshot,
            schema = schema,
            samples = listOf(
                FeatureSample(
                    targetIdentity = target.identity,
                    featureCutoffAt = source.identity.drawAt,
                    sourceDraws = listOf(source.identity),
                    values = listOf(0.5)
                )
            )
        )
        return FeatureArtifactCodec.create(
            snapshot,
            schema.schemaVersion,
            FeatureDatasetCodec.encode(dataset)
        )
    }

    private class TestCalculator : FeatureValueCalculator {
        override val formulaId = "test.audit"
        override val formulaVersion = "test-v1"
        override fun calculate(
            definition: FeatureSemanticDefinition,
            context: FeatureCalculationContext
        ) = 0.5
    }

    private fun useCase(
        catalogs: Map<String, FeatureSemanticCatalog> = emptyMap(),
        artifacts: Map<String, FeatureArtifact> = emptyMap(),
        snapshots: Map<String, DatasetSnapshot> = mapOf(snapshot.snapshotId to snapshot),
        calculators: List<FeatureValueCalculator> = emptyList(),
        knownSchemas: List<FeatureSchemaDefinition> = emptyList()
    ): InspectFeatureStoreInventoryUseCase {
        val snapshotStore = MemorySnapshots(snapshots)
        val artifactStore = MemoryArtifacts(artifacts)
        return InspectFeatureStoreInventoryUseCase(
            catalogStore = MemoryCatalogs(catalogs),
            artifactStore = artifactStore,
            snapshotStore = snapshotStore,
            featureDatasetReader = ReadValidatedFeatureDatasetUseCase(snapshotStore, artifactStore),
            calculators = calculators,
            knownSchemas = knownSchemas
        )
    }

    @Test
    fun noDeviceRecordsAreReportedAsEmptyWithoutClaimingBuildReadiness() {
        val report = useCase().execute()

        assertEquals(0, report.catalogFileCount)
        assertEquals(0, report.artifactFileCount)
        assertEquals(0, report.buildReadyCatalogCount)
        assertTrue(report.catalogs.isEmpty())
        assertTrue(report.artifacts.isEmpty())
    }

    @Test
    fun approvedCatalogAndValidatedArtifactBecomeBuildReadyOnlyWithMatchingCalculator() {
        val catalog = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-test-v1",
            listOf(definition(FeatureDefinitionApproval.APPROVED))
        )
        val artifact = artifact()
        val withoutCalculator = useCase(
            catalogs = mapOf(catalog.catalogId to catalog),
            artifacts = mapOf(artifact.artifactId to artifact)
        ).execute()

        assertEquals(1, withoutCalculator.validArtifactCount)
        assertEquals(1, withoutCalculator.readableCatalogCount)
        assertEquals(1, withoutCalculator.fullyApprovedCatalogCount)
        assertEquals(0, withoutCalculator.buildReadyCatalogCount)
        assertEquals(1, withoutCalculator.catalogs.single().missingCalculatorFormulaCount)

        val withCalculator = useCase(
            catalogs = mapOf(catalog.catalogId to catalog),
            artifacts = mapOf(artifact.artifactId to artifact),
            calculators = listOf(TestCalculator())
        ).execute()

        assertEquals(1, withCalculator.buildReadyCatalogCount)
        assertTrue(withCalculator.catalogs.single().isBuildReady)
    }

    @Test
    fun draftCatalogRemainsBlockedEvenWhenCalculatorExists() {
        val catalog = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-draft-v1",
            listOf(definition(FeatureDefinitionApproval.DRAFT))
        )
        val artifact = artifact()
        val report = useCase(
            catalogs = mapOf(catalog.catalogId to catalog),
            artifacts = mapOf(artifact.artifactId to artifact),
            calculators = listOf(TestCalculator())
        ).execute()

        assertEquals(0, report.fullyApprovedCatalogCount)
        assertEquals(0, report.buildReadyCatalogCount)
        assertFalse(report.catalogs.single().isFullyApproved)
        assertFalse(report.catalogs.single().isBuildReady)
    }

    @Test
    fun catalogWithoutDiscoverableSchemaRemainsUnresolved() {
        val catalog = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-unresolved-v1",
            listOf(definition(FeatureDefinitionApproval.APPROVED))
        )
        val report = useCase(catalogs = mapOf(catalog.catalogId to catalog)).execute()

        assertEquals(1, report.catalogFileCount)
        assertEquals(0, report.readableCatalogCount)
        assertEquals(1, report.unresolvedCatalogCount)
        assertEquals(0, report.fullyApprovedCatalogCount)
        assertEquals(0, report.buildReadyCatalogCount)
    }


    @Test
    fun catalogCanBeResolvedFromRegisteredModelSchemaBeforeAnyFeatureArtifactExists() {
        val catalog = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-known-schema-v1",
            listOf(definition(FeatureDefinitionApproval.DRAFT))
        )
        val report = useCase(
            catalogs = mapOf(catalog.catalogId to catalog),
            knownSchemas = listOf(schema)
        ).execute()

        assertEquals(1, report.catalogFileCount)
        assertEquals(1, report.readableCatalogCount)
        assertEquals(0, report.unresolvedCatalogCount)
        assertEquals(0, report.artifactFileCount)
        assertEquals(0, report.fullyApprovedCatalogCount)
        assertEquals(0, report.buildReadyCatalogCount)
    }

    @Test
    fun artifactWithoutExactSourceSnapshotIsRejectedFromInventory() {
        val artifact = artifact()
        val report = useCase(
            artifacts = mapOf(artifact.artifactId to artifact),
            snapshots = emptyMap()
        ).execute()

        assertEquals(0, report.validArtifactCount)
        assertEquals(1, report.invalidArtifactCount)
        assertTrue(report.artifacts.single().detail?.contains("snapshot", ignoreCase = true) == true)
    }
}
