package com.lotosi.app.data

import com.lotosi.app.domain.CreateFeatureArtifactRequest
import com.lotosi.app.domain.CreateFeatureArtifactUseCase
import com.lotosi.app.domain.CreateDatasetSnapshotRequest
import com.lotosi.app.domain.CreateDatasetSnapshotUseCase
import com.lotosi.app.domain.DatasetSnapshot
import com.lotosi.app.domain.DatasetSnapshotCodec
import com.lotosi.app.domain.DatasetSnapshotCreateResult
import com.lotosi.app.domain.DatasetSnapshotDraw
import com.lotosi.app.domain.DatasetSnapshotStore
import com.lotosi.app.domain.DatasetSnapshotWriteResult
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.FeatureArtifactCodec
import com.lotosi.app.domain.FeatureArtifactCreateResult
import com.lotosi.app.domain.FeatureArtifactStore
import com.lotosi.app.domain.FeatureArtifactWriteResult
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class FileFeatureArtifactRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sourceSnapshot(): DatasetSnapshot = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-04T11:00:00Z"),
        draws = listOf(
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    "MEGA_6_45",
                    "mega-feature-001",
                    Instant.parse("2026-12-02T11:00:00Z"),
                    "EVENING"
                ),
                payload = LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("4", "15", "29", "36", "39", "40")
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to "a".repeat(64),
                    "MINH_CHINH" to "b".repeat(64)
                )
            ),
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    "MEGA_6_45",
                    "mega-feature-002",
                    Instant.parse("2026-12-03T11:00:00Z"),
                    "EVENING"
                ),
                payload = LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("5", "16", "27", "32", "38", "44")
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to "c".repeat(64),
                    "MINH_CHINH" to "d".repeat(64)
                )
            )
        )
    )

    private fun artifact(
        snapshot: DatasetSnapshot = sourceSnapshot(),
        schema: String = "baseline-v1",
        payload: ByteArray? = null
    ): com.lotosi.app.domain.FeatureArtifact {
        val source = snapshot.draws.first()
        val target = snapshot.draws.last()
        val featureSchema = com.lotosi.app.domain.FeatureSchemaCodec.create(
            productId = snapshot.productId,
            poolId = snapshot.poolId,
            drawSlot = snapshot.drawSlot,
            schemaVersion = schema,
            fields = listOf(
                com.lotosi.app.domain.FeatureFieldDefinition("feature.alpha"),
                com.lotosi.app.domain.FeatureFieldDefinition("feature.beta")
            )
        )
        val dataset = com.lotosi.app.domain.FeatureDatasetCodec.create(
            snapshot,
            featureSchema,
            listOf(
                com.lotosi.app.domain.FeatureSample(
                    target.identity,
                    source.identity.drawAt,
                    listOf(source.identity),
                    listOf(1.0, 2.0)
                )
            )
        )
        val canonicalPayload = payload ?: com.lotosi.app.domain.FeatureDatasetCodec.encode(dataset)
        return FeatureArtifactCodec.create(snapshot, schema, canonicalPayload)
    }

    @Test
    fun contentAddressBindsSourceSnapshotHistoryProductSlotSchemaAndPayload() {
        val source = sourceSnapshot()
        val original = artifact(source)
        val otherSchema = artifact(source, schema = "baseline-v2")
        val otherPayload = artifact(source, payload = byteArrayOf(4, 3, 2, 1))

        assertEquals(source.snapshotId, original.sourceSnapshotId)
        assertEquals(source.historyFingerprint, original.sourceHistoryFingerprint)
        assertEquals(source.productId, original.productId)
        assertEquals(source.poolId, original.poolId)
        assertEquals(source.drawSlot, original.drawSlot)
        assertEquals(source.cutoffAt, original.cutoffAt)
        assertNotEquals(original.artifactId, otherSchema.artifactId)
        assertNotEquals(original.artifactId, otherPayload.artifactId)
        assertEquals(original, FeatureArtifactCodec.decode(FeatureArtifactCodec.encode(original)))
    }

    @Test
    fun featurePayloadIsDefensivelyCopied() {
        val source = sourceSnapshot()
        val input = byteArrayOf(10, 20, 30)
        val feature = FeatureArtifactCodec.create(source, "baseline-v1", input)
        input[0] = 99
        val returned = feature.payloadBytes()
        assertArrayEquals(byteArrayOf(10, 20, 30), returned)
        returned[1] = 88
        assertArrayEquals(byteArrayOf(10, 20, 30), feature.payloadBytes())
    }

    @Test
    fun appendReadBackAndRepeatAppendAreIdempotent() {
        val directory = temporaryFolder.newFolder("feature-store")
        val repository = FileFeatureArtifactRepository(directory)
        val expected = artifact()

        assertEquals(FeatureArtifactWriteResult.INSERTED, repository.append(expected))
        assertEquals(expected, repository.read(expected.artifactId))
        assertEquals(FeatureArtifactWriteResult.ALREADY_IDENTICAL, repository.append(expected))
        assertEquals(listOf(expected.artifactId), repository.listArtifactIds())
        assertEquals(listOf("${expected.artifactId}.feature"), directory.list()?.toList())
    }

    @Test
    fun corruptArtifactIsNotReadOrSilentlyOverwritten() {
        val directory = temporaryFolder.newFolder("corrupt-feature-store")
        val repository = FileFeatureArtifactRepository(directory)
        val expected = artifact()

        assertEquals(FeatureArtifactWriteResult.INSERTED, repository.append(expected))
        File(directory, "${expected.artifactId}.feature").writeBytes(byteArrayOf(0, 1, 2))
        assertNull(repository.read(expected.artifactId))
        assertTrue(repository.append(expected) is FeatureArtifactWriteResult.REJECTED)
    }

    @Test
    fun malformedArtifactIdCannotEscapeStorageDirectory() {
        val repository = FileFeatureArtifactRepository(temporaryFolder.newFolder("invalid-feature-id"))
        assertNull(repository.read("../artifact"))
        assertNull(repository.read("z".repeat(64)))
    }

    // This test intentionally exercises the deprecated, fail-closed compatibility API.
    @Suppress("DEPRECATION")
    @Test
    fun legacyOpaquePayloadWriterIsDisabledAndCannotCreateAnUnvalidatedArtifact() {
        val source = sourceSnapshot()
        val snapshotStore = object : DatasetSnapshotStore {
            override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.INSERTED
            override fun read(snapshotId: String) = source.takeIf { it.snapshotId == snapshotId }
        }
        val featureStore = InMemoryFeatureStore()
        val useCase = CreateFeatureArtifactUseCase(snapshotStore, featureStore)

        val result = useCase.execute(
            CreateFeatureArtifactRequest(source.snapshotId, "baseline-v1", byteArrayOf(7, 8, 9))
        )
        assertTrue(result is FeatureArtifactCreateResult.REJECTED)
        assertTrue(featureStore.listArtifactIds().isEmpty())
    }

    @Test
    fun invalidSchemaVersionAndEmptyPayloadAreRejected() {
        val source = sourceSnapshot()
        assertTrue(runCatching {
            FeatureArtifactCodec.create(source, "../v1", byteArrayOf(1))
        }.isFailure)
        assertTrue(runCatching {
            FeatureArtifactCodec.create(source, "baseline-v1", byteArrayOf())
        }.isFailure)
    }

    private class InMemoryFeatureStore : FeatureArtifactStore {
        private val records = linkedMapOf<String, com.lotosi.app.domain.FeatureArtifact>()

        override fun append(artifact: com.lotosi.app.domain.FeatureArtifact): FeatureArtifactWriteResult {
            val previous = records[artifact.artifactId]
            if (previous != null) {
                return if (previous == artifact) FeatureArtifactWriteResult.ALREADY_IDENTICAL
                else FeatureArtifactWriteResult.REJECTED("Identity conflict.")
            }
            records[artifact.artifactId] = artifact
            return FeatureArtifactWriteResult.INSERTED
        }

        override fun read(artifactId: String) = records[artifactId]
        override fun listArtifactIds() = records.keys.toList()
    }
}
