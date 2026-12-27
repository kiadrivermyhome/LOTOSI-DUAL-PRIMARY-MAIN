package com.lotosi.app.domain

import com.lotosi.app.data.FileFeatureArtifactRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant

class FeatureDatasetContractTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val firstAt = Instant.parse("2026-12-01T11:00:00Z")
    private val secondAt = Instant.parse("2026-12-02T11:00:00Z")
    private val thirdAt = Instant.parse("2026-12-03T11:00:00Z")
    private val sourceCutoff = Instant.parse("2026-12-04T11:00:00Z")

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun snapshot(): DatasetSnapshot = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = sourceCutoff,
        draws = listOf(
            snapshotDraw("01001", firstAt, listOf("1", "2", "3", "4", "5", "6")),
            snapshotDraw("01002", secondAt, listOf("7", "8", "9", "10", "11", "12")),
            snapshotDraw("01003", thirdAt, listOf("13", "14", "15", "16", "17", "18"))
        )
    )

    private fun snapshotDraw(
        id: String,
        at: Instant,
        numbers: List<String>
    ) = DatasetSnapshotDraw(
        identity = DrawIdentity("MEGA_6_45", id, at, "EVENING"),
        payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers),
        evidenceRecordIdsBySource = mapOf(
            "XSKT_COM_VN" to sha256("XSKT:$id"),
            "MINH_CHINH" to sha256("MINH_CHINH:$id")
        )
    )

    private fun lottoSnapshot(): DatasetSnapshot {
        val lottoDraws = listOf(
            Triple("01041", Instant.parse("2026-12-01T06:00:00Z"), "DAY_13"),
            Triple("01042", Instant.parse("2026-12-01T14:00:00Z"), "NIGHT_21"),
            Triple("01043", Instant.parse("2026-12-02T06:00:00Z"), "DAY_13"),
            Triple("01044", Instant.parse("2026-12-02T14:00:00Z"), "NIGHT_21")
        )
        val draws = lottoDraws.mapIndexed { index, (id, at, slot) ->
            DatasetSnapshotDraw(
                DrawIdentity("LOTTO_5_35", id, at, slot),
                LotteryResultPayload.NumberDraw(
                    "LOTTO_5_35",
                    listOf((index + 1).toString(), (index + 8).toString(), (index + 15).toString(),
                        (index + 22).toString(), (index + 29).toString()),
                    "4"
                ),
                mapOf(
                    "XSKT_COM_VN" to sha256("XSKT:$id"),
                    "MINH_CHINH" to sha256("MINH_CHINH:$id")
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = "LOTTO_5_35",
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = sourceCutoff,
            draws = draws
        )
    }

    private fun lottoSchema() = FeatureSchemaCodec.create(
        productId = "LOTTO_5_35",
        poolId = LotteryDataPool.LOTTO_POOL.poolId,
        drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
        schemaVersion = "lotto-unified-v1",
        fields = listOf("feature.alpha", "feature.beta").map(::FeatureFieldDefinition)
    )

    private fun schema(
        fields: List<String> = listOf("feature.alpha", "feature.beta"),
        productId: String = "MEGA_6_45",
        poolId: String = LotteryDataPool.MEGA_POOL.poolId,
        slot: String = "EVENING",
        version: String = "numeric-v1"
    ) = FeatureSchemaCodec.create(
        productId = productId,
        poolId = poolId,
        drawSlot = slot,
        schemaVersion = version,
        fields = fields.map(::FeatureFieldDefinition)
    )

    private fun samples(
        inputValues: List<Double> = listOf(1.25, 2.5)
    ) = listOf(
        FeatureSample(
            targetIdentity = DrawIdentity("MEGA_6_45", "01002", secondAt, "EVENING"),
            featureCutoffAt = firstAt,
            sourceDraws = listOf(DrawIdentity("MEGA_6_45", "01001", firstAt, "EVENING")),
            values = inputValues
        ),
        FeatureSample(
            targetIdentity = DrawIdentity("MEGA_6_45", "01003", thirdAt, "EVENING"),
            featureCutoffAt = secondAt,
            sourceDraws = listOf(
                DrawIdentity("MEGA_6_45", "01001", firstAt, "EVENING"),
                DrawIdentity("MEGA_6_45", "01002", secondAt, "EVENING")
            ),
            values = inputValues
        )
    )

    @Test
    fun legacyFeatureArtifactIsNormalizedOnlyInTheInMemoryTrainingView() {
        val source = snapshot()
        val legacyDataset = FeatureDataset(
            datasetId = "",
            schema = schema(),
            sourceSnapshotId = source.snapshotId,
            sourceHistoryFingerprint = source.historyFingerprint,
            cutoffAt = source.cutoffAt,
            samples = listOf(
                FeatureSample(
                    targetIdentity = DrawIdentity("MEGA_6_45", "1002", secondAt, "EVENING"),
                    featureCutoffAt = firstAt,
                    sourceDraws = listOf(
                        DrawIdentity("MEGA_6_45", "1001", firstAt, "EVENING")
                    ),
                    values = listOf(1.25, 2.5)
                )
            ),
            semanticCatalogId = null,
            formatVersion = 1
        )

        val trainingView = FeatureDatasetCodec.canonicalizeForTraining(source, legacyDataset)

        assertEquals(1, legacyDataset.formatVersion)
        assertEquals("1002", legacyDataset.samples.single().targetIdentity.drawId)
        assertEquals("01002", trainingView.samples.single().targetIdentity.drawId)
        assertEquals("01001", trainingView.samples.single().sourceDraws.single().drawId)
        assertEquals(FeatureDatasetCodec.FORMAT_VERSION, trainingView.formatVersion)
    }

    @Test
    fun featureDatasetAndArtifactPayloadLimitsAreAligned() {
        assertEquals(
            FeatureDatasetCodec.MAX_FEATURE_DATASET_BYTES,
            FeatureArtifactCodec.MAX_FEATURE_PAYLOAD_BYTES
        )
    }

    @Test
    fun schemaIdentityIncludesProductPoolSlotVersionAndOrderedFieldIds() {
        val first = schema()
        val reordered = schema(fields = listOf("feature.beta", "feature.alpha"))
        val otherVersion = schema(version = "numeric-v2")
        val otherSlot = schema(
            productId = "LOTTO_5_35",
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            slot = "DAY_13"
        )

        assertNotEquals(first.schemaId, reordered.schemaId)
        assertNotEquals(first.schemaId, otherVersion.schemaId)
        assertNotEquals(first.schemaId, otherSlot.schemaId)
        assertTrue(FeatureSchemaCodec.validate(first) == null)
    }

    @Test
    fun rejectsUnknownProductWrongPoolSlotDuplicateOrInvalidFieldDefinitions() {
        assertTrue(runCatching { schema(productId = "UNKNOWN") }.isFailure)
        assertTrue(runCatching { schema(poolId = LotteryDataPool.POWER_POOL.poolId) }.isFailure)
        assertTrue(runCatching {
            schema(fields = listOf("feature.alpha", "feature.alpha"))
        }.isFailure)
        assertTrue(runCatching { schema(fields = listOf("bad field")) }.isFailure)
        assertTrue(runCatching { schema(fields = emptyList()) }.isFailure)
        assertTrue(runCatching { schema(version = "../v1") }.isFailure)
    }

    @Test
    fun newFeatureDatasetCanonicalizesTargetAndEverySourceLineageIdentity() {
        val source = snapshot()
        val nonCanonicalSamples = listOf(
            FeatureSample(
                targetIdentity = DrawIdentity("MEGA_6_45", "1002", secondAt, "EVENING"),
                featureCutoffAt = firstAt,
                sourceDraws = listOf(
                    DrawIdentity("MEGA_6_45", "1001", firstAt, "EVENING")
                ),
                values = listOf(1.25, 2.5),
                fieldLineage = listOf(
                    FeatureFieldSourceLineage(
                        listOf("feature.alpha", "feature.beta"),
                        listOf(DrawIdentity("MEGA_6_45", "1001", firstAt, "EVENING"))
                    )
                )
            )
        )

        val dataset = FeatureDatasetCodec.create(source, schema(), nonCanonicalSamples)
        val sample = dataset.samples.single()
        assertEquals("01002", sample.targetIdentity.drawId)
        assertEquals("01001", sample.sourceDraws.single().drawId)
        assertEquals("01001", sample.fieldLineage.single().sourceDraws.single().drawId)
    }

    @Test
    fun validatesCanonicalDatasetEncodingAndExactSnapshotLineage() {
        val source = snapshot()
        val dataset = FeatureDatasetCodec.create(source, schema(), samples())
        val encoded = FeatureDatasetCodec.encode(dataset)
        val decoded = FeatureDatasetCodec.decode(encoded)

        assertEquals(dataset.datasetId, decoded.datasetId)
        assertEquals(dataset.schema.schemaId, decoded.schema.schemaId)
        assertEquals(source.snapshotId, decoded.sourceSnapshotId)
        assertEquals(source.historyFingerprint, decoded.sourceHistoryFingerprint)
        assertEquals(2, decoded.samples.size)
        assertEquals(listOf("01002", "01003"),
            decoded.samples.map { it.targetIdentity.drawId })
        assertEquals(null, FeatureDatasetCodec.validateAgainst(source, decoded))
    }

    @Test
    fun schemaFieldCountMustMatchEveryFiniteNumericVector() {
        assertTrue(runCatching {
            FeatureDatasetCodec.create(snapshot(), schema(), samples(inputValues = listOf(1.0)))
        }.isFailure)
        assertTrue(runCatching {
            FeatureDatasetCodec.create(snapshot(), schema(), samples(inputValues = listOf(1.0, Double.NaN)))
        }.isFailure)
        assertTrue(runCatching {
            FeatureDatasetCodec.create(snapshot(), schema(),
                samples(inputValues = listOf(1.0, Double.POSITIVE_INFINITY)))
        }.isFailure)
    }

    @Test
    fun rejectsEmptySamplesAndDuplicateOrUnsortedTargets() {
        val source = snapshot()
        assertTrue(runCatching { FeatureDatasetCodec.create(source, schema(), emptyList()) }.isFailure)
        val rows = samples()
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(rows.first(), rows.first()))
        }.isFailure)
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), rows.reversed())
        }.isFailure)
    }

    @Test
    fun featureSourceBoundaryUsesNaturalIDsNotTimestamps() {
        val base = snapshot()
        val source = DatasetSnapshotCodec.create(
            productId = base.productId,
            poolId = base.poolId,
            drawSlot = base.drawSlot,
            cutoffAt = base.cutoffAt,
            draws = base.draws.map { draw ->
                val time = when (draw.identity.drawId) {
                    "01001" -> thirdAt
                    "01002" -> secondAt
                    "01003" -> firstAt
                    else -> draw.identity.drawAt
                }
                draw.copy(identity = draw.identity.copy(drawAt = time))
            }
        )
        val target = source.draws[1].identity
        val lowerIdSource = source.draws[0].identity
        val higherIdSource = source.draws[2].identity

        // Timestamp metadata may be later than the target or appear out of
        // chronological order. A lower provider ID remains a valid source.
        val validDespiteTimestamp = FeatureSample(
            target, featureCutoffAt = thirdAt,
            sourceDraws = listOf(lowerIdSource), values = listOf(1.0, 2.0)
        )
        assertEquals(
            null,
            FeatureDatasetCodec.validateStructure(
                FeatureDatasetCodec.create(source, schema(), listOf(validDespiteTimestamp))
            )
        )

        // A greater natural ID is future data even when its timestamp appears earlier.
        val higherIdSourceSample = FeatureSample(
            target, featureCutoffAt = firstAt,
            sourceDraws = listOf(higherIdSource), values = listOf(1.0, 2.0)
        )
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(higherIdSourceSample))
        }.isFailure)
    }

    @Test
    fun everyTargetAndSourceIdentityMustExistInTheExactSnapshot() {
        val source = snapshot()
        val absentTarget = FeatureSample(
            DrawIdentity("MEGA_6_45", "01004", thirdAt, "EVENING"),
            secondAt,
            listOf(DrawIdentity("MEGA_6_45", "01001", firstAt, "EVENING")),
            listOf(1.0, 2.0)
        )
        val absentSource = FeatureSample(
            DrawIdentity("MEGA_6_45", "01002", secondAt, "EVENING"),
            firstAt,
            listOf(DrawIdentity("MEGA_6_45", "01004", firstAt, "EVENING")),
            listOf(1.0, 2.0)
        )

        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(absentTarget))
        }.isFailure)
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(absentSource))
        }.isFailure)
    }

    @Test
    fun lottoFeatureDatasetUsesOneSchemaAcrossDayAndNightSessions() {
        val source = lottoSnapshot()
        val ordered = source.draws
        val dataset = FeatureDatasetCodec.create(
            source,
            lottoSchema(),
            listOf(
                FeatureSample(
                    targetIdentity = ordered[1].identity,
                    featureCutoffAt = ordered[0].identity.drawAt,
                    sourceDraws = listOf(ordered[0].identity),
                    values = listOf(1.0, 2.0)
                ),
                FeatureSample(
                    targetIdentity = ordered[2].identity,
                    featureCutoffAt = ordered[1].identity.drawAt,
                    sourceDraws = listOf(ordered[0].identity, ordered[1].identity),
                    values = listOf(1.5, 2.5)
                ),
                FeatureSample(
                    targetIdentity = ordered[3].identity,
                    featureCutoffAt = ordered[2].identity.drawAt,
                    sourceDraws = ordered.take(3).map { it.identity },
                    values = listOf(2.0, 3.0)
                )
            )
        )
        val decoded = FeatureDatasetCodec.decode(FeatureDatasetCodec.encode(dataset))

        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, decoded.schema.drawSlot)
        assertEquals(listOf("NIGHT_21", "DAY_13", "NIGHT_21"),
            decoded.samples.map { it.targetIdentity.drawSlot })
        assertEquals(
            setOf("DAY_13", "NIGHT_21"),
            decoded.samples.flatMap { it.sourceDraws }.map { it.drawSlot }.toSet()
        )
        assertEquals(null, FeatureDatasetCodec.validateAgainst(source, decoded))
    }

    @Test
    fun crossProductOrCrossSlotLineageIsRejected() {
        val source = snapshot()
        val crossProduct = FeatureSample(
            DrawIdentity("MEGA_6_45", "01002", secondAt, "EVENING"),
            firstAt,
            listOf(DrawIdentity("POWER_6_55", "01101", firstAt, "EVENING")),
            listOf(1.0, 2.0)
        )
        val crossSlot = FeatureSample(
            DrawIdentity("MEGA_6_45", "01002", secondAt, "EVENING"),
            firstAt,
            listOf(DrawIdentity("MEGA_6_45", "01001", firstAt, "DAY_13")),
            listOf(1.0, 2.0)
        )
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(crossProduct))
        }.isFailure)
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(crossSlot))
        }.isFailure)
    }

    @Test
    fun structuredFeatureArtifactPersistsAndPassesTheReadAdmissionGate() {
        val source = snapshot()
        val snapshotStore = MemorySnapshots(source)
        val directory = temporaryFolder.newFolder("structured-feature-store")
        val featureStore = FileFeatureArtifactRepository(directory)
        val create = CreateValidatedFeatureArtifactUseCase(snapshotStore, featureStore)
        val created = create.execute(
            CreateValidatedFeatureArtifactRequest(source.snapshotId, schema(), samples())
        )
        assertTrue(created is FeatureArtifactCreateResult.CREATED)
        val artifact = (created as FeatureArtifactCreateResult.CREATED).artifact

        // Reopen storage to verify the feature artifact is durable and read-back validated.
        val reopenedStore = FileFeatureArtifactRepository(directory)
        val read = ReadValidatedFeatureDatasetUseCase(snapshotStore, reopenedStore)
        val schemaId = FeatureDatasetCodec.decode(artifact.payloadBytes()).schema.schemaId
        val accepted = read.execute(
            ReadValidatedFeatureDatasetRequest(artifact.artifactId, "MEGA_6_45", schemaId)
        )
        assertTrue(accepted is ReadValidatedFeatureDatasetResult.VALID)
        assertEquals(2, (accepted as ReadValidatedFeatureDatasetResult.VALID).dataset.samples.size)

        val wrongProduct = read.execute(
            ReadValidatedFeatureDatasetRequest(artifact.artifactId, "POWER_6_55", schemaId)
        )
        assertTrue(wrongProduct is ReadValidatedFeatureDatasetResult.REJECTED)

        val wrongSchema = read.execute(
            ReadValidatedFeatureDatasetRequest(artifact.artifactId, "MEGA_6_45", "f".repeat(64))
        )
        assertTrue(wrongSchema is ReadValidatedFeatureDatasetResult.REJECTED)
    }

    @Test
    fun catalogBoundDatasetPersistsCatalogIdAndPerFieldLookbackLineage() {
        val source = snapshot()
        val first = source.draws[0].identity
        val second = source.draws[1].identity
        val target = source.draws[2].identity
        val catalogId = sha256("catalog-v1")
        val sample = FeatureSample(
            targetIdentity = target,
            featureCutoffAt = second.drawAt,
            sourceDraws = listOf(first, second),
            values = listOf(2.0, 3.0),
            fieldLineage = listOf(
                FeatureFieldSourceLineage(listOf("feature.alpha"), listOf(second)),
                FeatureFieldSourceLineage(listOf("feature.beta"), listOf(first, second))
            )
        )
        val dataset = FeatureDatasetCodec.create(
            source, schema(), listOf(sample), semanticCatalogId = catalogId
        )
        val decoded = FeatureDatasetCodec.decode(FeatureDatasetCodec.encode(dataset))

        assertEquals(catalogId, decoded.semanticCatalogId)
        assertEquals(
            listOf(listOf("feature.alpha"), listOf("feature.beta")),
            decoded.samples.single().fieldLineage.map { it.fieldIds }
        )
        assertEquals(
            listOf(listOf("01002"), listOf("01001", "01002")),
            decoded.samples.single().fieldLineage.map { group ->
                group.sourceDraws.map { it.drawId }
            }
        )
        assertEquals(null, FeatureDatasetCodec.validateAgainst(source, decoded))

        val directory = temporaryFolder.newFolder("catalog-bound-feature-store")
        val store = FileFeatureArtifactRepository(directory)
        val artifact = FeatureArtifactCodec.create(
            source, schema().schemaVersion, FeatureDatasetCodec.encode(decoded), catalogId
        )
        assertEquals(FeatureArtifactWriteResult.INSERTED, store.append(artifact))

        val reader = ReadValidatedFeatureDatasetUseCase(MemorySnapshots(source), store)
        val accepted = reader.execute(
            ReadValidatedFeatureDatasetRequest(
                artifactId = artifact.artifactId,
                expectedProductId = source.productId,
                expectedSchemaId = schema().schemaId,
                expectedCatalogId = catalogId
            )
        )
        assertTrue(accepted is ReadValidatedFeatureDatasetResult.VALID)
        val wrongCatalog = reader.execute(
            ReadValidatedFeatureDatasetRequest(
                artifactId = artifact.artifactId,
                expectedProductId = source.productId,
                expectedSchemaId = schema().schemaId,
                expectedCatalogId = "f".repeat(64)
            )
        )
        assertTrue(wrongCatalog is ReadValidatedFeatureDatasetResult.REJECTED)
    }

    @Test
    fun catalogBoundDatasetRejectsMissingOrMisassignedFieldLineage() {
        val source = snapshot()
        val first = source.draws[0].identity
        val second = source.draws[1].identity
        val target = source.draws[2].identity
        val catalogId = sha256("catalog-v1")

        val missingLineage = FeatureSample(
            targetIdentity = target,
            featureCutoffAt = second.drawAt,
            sourceDraws = listOf(first, second),
            values = listOf(2.0, 3.0)
        )
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(missingLineage), catalogId)
        }.isFailure)

        val wrongField = FeatureSample(
            targetIdentity = target,
            featureCutoffAt = second.drawAt,
            sourceDraws = listOf(first, second),
            values = listOf(2.0, 3.0),
            fieldLineage = listOf(
                FeatureFieldSourceLineage(listOf("feature.beta"), listOf(first)),
                FeatureFieldSourceLineage(listOf("feature.alpha"), listOf(first, second))
            )
        )
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(wrongField), catalogId)
        }.isFailure)

        val omittedSource = FeatureSample(
            targetIdentity = target,
            featureCutoffAt = second.drawAt,
            sourceDraws = listOf(first, second),
            values = listOf(2.0, 3.0),
            fieldLineage = listOf(
                FeatureFieldSourceLineage(listOf("feature.alpha"), listOf(first)),
                FeatureFieldSourceLineage(listOf("feature.beta"), listOf(first))
            )
        )
        assertTrue(runCatching {
            FeatureDatasetCodec.create(source, schema(), listOf(omittedSource), catalogId)
        }.isFailure)
    }

    @Test
    fun fileRepositoryRejectsOpaqueUnstructuredFeaturePayloadsAtWriteBoundary() {
        val source = snapshot()
        val rawArtifact = FeatureArtifactCodec.create(
            source, "numeric-v1", byteArrayOf(1, 2, 3, 4)
        )
        val featureStore = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("opaque-feature-store")
        )
        assertTrue(featureStore.append(rawArtifact) is FeatureArtifactWriteResult.REJECTED)
        assertTrue(featureStore.listArtifactIds().isEmpty())
        val result = ReadValidatedFeatureDatasetUseCase(
            MemorySnapshots(source), featureStore
        ).execute(
            ReadValidatedFeatureDatasetRequest(
                rawArtifact.artifactId, source.productId, "a".repeat(64)
            )
        )
        assertTrue(result is ReadValidatedFeatureDatasetResult.REJECTED)
    }

    private class MemorySnapshots(
        private val snapshot: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(value: DatasetSnapshot) = DatasetSnapshotWriteResult.INSERTED
        override fun read(snapshotId: String) = snapshot.takeIf { it.snapshotId == snapshotId }
    }
}
