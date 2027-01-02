package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class LotteryModelTrainingDataContractTest {
    private data class SequenceFixture(
        val dataset: FeatureDataset,
        val targetIdentity: DrawIdentity
    )

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    @Test
    fun numberTargetsPreserveMegaPowerAndLottoChannelSemantics() {
        val mega = LotteryModelTrainingTargetEncoder.encodeNumber(
            LotteryResultPayload.NumberDraw(
                "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
            )
        )
        assertEquals(45, mega.main.candidateMax)
        assertEquals(6, mega.main.values.sum())
        assertEquals(null, mega.special)

        val power = LotteryModelTrainingTargetEncoder.encodeNumber(
            LotteryResultPayload.NumberDraw(
                "POWER_6_55", listOf("1", "2", "3", "4", "5", "6"), "7"
            )
        )
        assertEquals(55, power.main.candidateMax)
        assertEquals(6, power.main.values.sum())
        assertEquals("SPECIAL", power.special?.channelId)
        assertEquals(55, power.special?.candidateMax)
        assertEquals(1, power.special?.values?.sum())
        assertEquals(1, power.special?.values?.get(6))

        // LOTTO BONUS is a separate channel and is allowed to repeat MAIN.
        val lotto = LotteryModelTrainingTargetEncoder.encodeNumber(
            LotteryResultPayload.NumberDraw(
                "LOTTO_5_35", listOf("1", "8", "15", "22", "29"), "1"
            )
        )
        assertEquals(35, lotto.main.candidateMax)
        assertEquals(5, lotto.main.values.sum())
        assertEquals("BONUS", lotto.special?.channelId)
        assertEquals(12, lotto.special?.candidateMax)
        assertEquals(1, lotto.special?.values?.sum())
        assertEquals(1, lotto.main.values[0])
        assertEquals(1, lotto.special?.values?.get(0))
    }

    @Test
    fun invalidNumberPayloadCannotBecomeTrainingTarget() {
        val invalidPower = LotteryResultPayload.NumberDraw(
            "POWER_6_55", listOf("1", "2", "3", "4", "5", "6"), "6"
        )
        assertTrue(runCatching {
            LotteryModelTrainingTargetEncoder.encodeNumber(invalidPower)
        }.isFailure)

        val invalidMega = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6"), "7"
        )
        assertTrue(runCatching {
            LotteryModelTrainingTargetEncoder.encodeNumber(invalidMega)
        }.isFailure)
    }

    private fun threeDigitPayload(productId: String) =
        LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "000"),
                "FIRST" to listOf("000", "007", "007", "008"),
                "SECOND" to listOf("100", "101", "102", "103", "104", "105"),
                "THIRD" to listOf("200", "201", "202", "203", "204", "205", "206", "207")
            )
        )

    @Test
    fun allPrizeThreeDigitTargetPreservesGroupIdentityMultiplicityAndZeroPadding() {
        val target = LotteryModelTrainingTargetEncoder.encodeThreeDigit(
            threeDigitPayload("MAX_3D"), ThreeDigitTrainingScope.ALL_PRIZES
        )
        assertEquals("MAX_3D", target.productId)
        assertEquals(
            listOf("SPECIAL", "FIRST", "SECOND", "THIRD"),
            target.groups.map { it.groupId }
        )
        assertEquals(listOf(2, 4, 6, 8), target.groups.map { it.counts.sum() })
        assertEquals(2, target.groups[0].counts[0]) // 000 appears twice in SPECIAL.
        assertEquals(1, target.groups[1].counts[0]) // 000 remains represented in FIRST.
        assertEquals(2, target.groups[1].counts[7]) // 007 multiplicity is retained.
        assertEquals(1_000, target.groups.single { it.groupId == "SPECIAL" }.counts.size)
    }

    @Test
    fun specialOnlyThreeDigitTargetExcludesOtherPrizeGroupsAndKeepsProductIdentity() {
        val target = LotteryModelTrainingTargetEncoder.encodeThreeDigit(
            threeDigitPayload("MAX_3D_PRO"), ThreeDigitTrainingScope.SPECIAL_ONLY
        )
        assertEquals("MAX_3D_PRO", target.productId)
        assertEquals(listOf("SPECIAL"), target.groups.map { it.groupId })
        assertEquals(2, target.groups.single().counts.sum())
        assertEquals(2, target.groups.single().counts[0])
        assertEquals(1_000, target.groups.single().counts.size)
    }

    private fun payloadFor(productId: String, index: Int): LotteryResultPayload {
        return when (productId) {
            "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
                productId, (1..6).map { (it + index * 6).toString() }
            )
            "POWER_6_55" -> LotteryResultPayload.NumberDraw(
                productId, (1..6).map { it.toString() }, "55"
            )
            "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "8", "15", "22", "29"), "1"
            )
            "MAX_3D", "MAX_3D_PRO" -> threeDigitPayload(productId)
            else -> error("Unknown fixture product.")
        }
    }

    private fun makeSequenceFixture(
        productId: String,
        scope: String,
        draws: List<Pair<String, String>>
    ): SequenceFixture {
        val poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId
        val snapshotDraws = draws.mapIndexed { index, (atText, slot) ->
            val firstId = when (productId) {
                "MEGA_6_45" -> 1594
                "POWER_6_55" -> 1430
                "LOTTO_5_35" -> 1041
                "MAX_3D" -> 1164
                "MAX_3D_PRO" -> 811
                else -> error("Unknown fixture product.")
            }
            val drawId = (firstId + index).toString().padStart(5, '0')
            DatasetSnapshotDraw(
                identity = DrawIdentity(productId, drawId, Instant.parse(atText), slot),
                payload = payloadFor(productId, index),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to sha256("XSKT:$drawId"),
                    "MINH_CHINH" to sha256("MINH_CHINH:$drawId")
                )
            )
        }
        val snapshot = DatasetSnapshotCodec.create(
            productId = productId,
            poolId = poolId,
            drawSlot = scope,
            cutoffAt = snapshotDraws.last().identity.drawAt,
            draws = snapshotDraws
        )
        val fields = listOf(
            FeatureFieldDefinition("FEATURE.Z_LAST"),
            FeatureFieldDefinition("FEATURE.A_FIRST")
        )
        val schema = FeatureSchemaCodec.create(
            productId = productId,
            poolId = poolId,
            drawSlot = scope,
            schemaVersion = "d4-sequence-contract-v1",
            fields = fields
        )
        val samples = snapshotDraws.drop(1).mapIndexed { sampleIndex, targetDraw ->
            val targetIndex = sampleIndex + 1
            val sources = snapshotDraws.take(targetIndex).map { it.identity }
            FeatureSample(
                targetIdentity = targetDraw.identity,
                featureCutoffAt = sources.last().drawAt,
                sourceDraws = sources,
                values = listOf(
                    (sampleIndex * 10 + 1).toDouble(),
                    (sampleIndex * 10 + 2).toDouble()
                ),
                fieldLineage = listOf(
                    FeatureFieldSourceLineage(fields.map { it.fieldId }, sources)
                )
            )
        }
        val catalogId = sha256("catalog:$productId:$scope")
        val dataset = FeatureDatasetCodec.create(snapshot, schema, samples, catalogId)
        return SequenceFixture(dataset, snapshotDraws.last().identity)
    }

    private fun megaFixture() = makeSequenceFixture(
        productId = "MEGA_6_45",
        scope = "EVENING",
        draws = listOf(
            "2026-12-02T11:00:00Z" to "EVENING",
            "2026-12-04T11:00:00Z" to "EVENING",
            "2026-12-06T11:00:00Z" to "EVENING"
        )
    )

    @Test
    fun neuralTensorAcceptsDisplayedMãKỳAndStoresCanonicalTargetSequence() {
        val fixture = megaFixture()
        val displayedTarget = fixture.targetIdentity.copy(
            drawId = fixture.targetIdentity.officialDrawIdLabel!!
        )
        val result = LotteryFeatureSequenceTensorBuilder.build(
            fixture.dataset,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = "AI_MEGA",
                targetIdentity = displayedTarget,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = requireNotNull(fixture.dataset.semanticCatalogId)
            )
        )

        assertTrue(result is LotteryFeatureSequenceTensorResult.BUILT)
        val tensor = (result as LotteryFeatureSequenceTensorResult.BUILT).tensor
        assertEquals(fixture.targetIdentity.officialDrawCode, tensor.targetIdentity.drawId)
        assertEquals(fixture.targetIdentity.officialDrawCode, tensor.windowTargetIdentities.last().drawId)
        assertTrue(tensor.windowTargetIdentities.all {
            it.drawId == it.officialDrawCode
        })
    }

    @Test
    fun lstmSequenceTensorUsesExactOrderedFeatureSchemaAndPreTargetRows() {
        val fixture = megaFixture()
        val result = LotteryFeatureSequenceTensorBuilder.build(
            fixture.dataset,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = "AI_MEGA",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = requireNotNull(fixture.dataset.semanticCatalogId)
            )
        )
        assertTrue(result is LotteryFeatureSequenceTensorResult.BUILT)
        val tensor = (result as LotteryFeatureSequenceTensorResult.BUILT).tensor
        assertEquals(listOf(2, 2), tensor.dimensions)
        assertEquals(listOf("FEATURE.Z_LAST", "FEATURE.A_FIRST"), tensor.fieldIds)
        assertEquals(listOf(1.0, 2.0, 11.0, 12.0), tensor.values)
        assertEquals(fixture.targetIdentity, tensor.windowTargetIdentities.last())
        assertEquals("AI_MEGA", tensor.modelId)
        assertEquals("MEGA_6_45", tensor.productId)
        assertEquals(2, tensor.sourceDrawsByStep.size)
        assertTrue(tensor.sourceDrawsByStep.all { draws -> draws.all { it.drawAt.isBefore(fixture.targetIdentity.drawAt) } })
    }

    @Test
    fun lottoSequenceRetainsAllSessionsAndExactDrawSlotOrder() {
        val fixture = makeSequenceFixture(
            productId = "LOTTO_5_35",
            scope = DatasetSnapshotScope.ALL_SESSIONS,
            draws = listOf(
                "2026-12-01T06:00:00Z" to "DAY_13",
                "2026-12-01T14:00:00Z" to "NIGHT_21",
                "2026-12-02T06:00:00Z" to "DAY_13"
            )
        )
        val result = LotteryFeatureSequenceTensorBuilder.build(
            fixture.dataset,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = "AI_LOTTO",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = requireNotNull(fixture.dataset.semanticCatalogId)
            )
        )
        assertTrue(result is LotteryFeatureSequenceTensorResult.BUILT)
        val tensor = (result as LotteryFeatureSequenceTensorResult.BUILT).tensor
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, tensor.inputScope)
        assertEquals(listOf("NIGHT_21", "DAY_13"), tensor.windowTargetIdentities.map { it.drawSlot })
        assertEquals("LOTTO_POOL", tensor.poolId)
    }

    @Test
    fun sequenceBuilderRejectsCrossStreamSchemaCatalogAndIncompleteWindow() {
        val fixture = megaFixture()
        val expectedCatalog = requireNotNull(fixture.dataset.semanticCatalogId)
        fun build(modelId: String = "AI_MEGA", schemaId: String = fixture.dataset.schema.schemaId,
                  catalogId: String = expectedCatalog, window: Int = 2) =
            LotteryFeatureSequenceTensorBuilder.build(
                fixture.dataset,
                BuildLotteryFeatureSequenceTensorRequest(
                    modelId, fixture.targetIdentity, window, schemaId, catalogId
                )
            )

        assertTrue(build(modelId = "AI_POWER") is LotteryFeatureSequenceTensorResult.REJECTED)
        assertTrue(build(schemaId = "f".repeat(64)) is LotteryFeatureSequenceTensorResult.REJECTED)
        assertTrue(build(catalogId = "e".repeat(64)) is LotteryFeatureSequenceTensorResult.REJECTED)
        assertTrue(build(window = 3) is LotteryFeatureSequenceTensorResult.REJECTED)
    }


    @Test
    fun max3dAndMax3dProSequenceAdaptersRejectCrossProductState() {
        val fixture = makeSequenceFixture(
            productId = "MAX_3D",
            scope = "EVENING",
            draws = listOf(
                "2026-12-02T11:00:00Z" to "EVENING",
                "2026-12-04T11:00:00Z" to "EVENING",
                "2026-12-07T11:00:00Z" to "EVENING"
            )
        )
        val result = LotteryFeatureSequenceTensorBuilder.build(
            fixture.dataset,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = "AI_MAX3D_PRO",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = requireNotNull(fixture.dataset.semanticCatalogId)
            )
        )
        assertTrue(result is LotteryFeatureSequenceTensorResult.REJECTED)
    }

    @Test
    fun sequenceBuilderRejectsFeatureCutoffAtTargetAndDoesNotAdmitFutureLeakage() {
        val fixture = megaFixture()
        val last = fixture.dataset.samples.last()
        val invalidSample = FeatureSample(
            targetIdentity = last.targetIdentity,
            featureCutoffAt = last.targetIdentity.drawAt,
            sourceDraws = last.sourceDraws,
            values = last.values,
            fieldLineage = last.fieldLineage
        )
        val corrupted = FeatureDataset(
            datasetId = fixture.dataset.datasetId,
            schema = fixture.dataset.schema,
            sourceSnapshotId = fixture.dataset.sourceSnapshotId,
            sourceHistoryFingerprint = fixture.dataset.sourceHistoryFingerprint,
            cutoffAt = fixture.dataset.cutoffAt,
            samples = fixture.dataset.samples.dropLast(1) + invalidSample,
            semanticCatalogId = fixture.dataset.semanticCatalogId
        )
        val result = LotteryFeatureSequenceTensorBuilder.build(
            corrupted,
            BuildLotteryFeatureSequenceTensorRequest(
                modelId = "AI_MEGA",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = requireNotNull(fixture.dataset.semanticCatalogId)
            )
        )
        assertTrue(result is LotteryFeatureSequenceTensorResult.REJECTED)
        assertTrue(result is LotteryFeatureSequenceTensorResult.REJECTED)
    }
}
