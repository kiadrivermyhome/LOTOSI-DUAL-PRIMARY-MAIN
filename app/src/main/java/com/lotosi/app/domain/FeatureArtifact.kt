package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

/**
 * Immutable feature payload derived from exactly one persisted, validated dataset
 * snapshot. The payload is intentionally opaque: this storage contract does not
 * define or modify LOTOSI prediction features or algorithms.
 */
class FeatureArtifact internal constructor(
    val artifactId: String,
    val sourceSnapshotId: String,
    val sourceHistoryFingerprint: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val featureSchemaVersion: String,
    val cutoffAt: Instant,
    payload: ByteArray,
    val semanticCatalogId: String? = null,
    internal val formatVersion: Int = 2
) {
    private val content = payload.copyOf()

    fun payloadBytes(): ByteArray = content.copyOf()

    override fun equals(other: Any?): Boolean =
        other is FeatureArtifact &&
            artifactId == other.artifactId &&
            sourceSnapshotId == other.sourceSnapshotId &&
            sourceHistoryFingerprint == other.sourceHistoryFingerprint &&
            productId == other.productId &&
            poolId == other.poolId &&
            drawSlot == other.drawSlot &&
            featureSchemaVersion == other.featureSchemaVersion &&
            cutoffAt == other.cutoffAt &&
            semanticCatalogId == other.semanticCatalogId &&
            formatVersion == other.formatVersion &&
            content.contentEquals(other.content)

    override fun hashCode(): Int =
        31 * artifactId.hashCode() + content.contentHashCode()
}

sealed interface FeatureArtifactWriteResult {
    data object INSERTED : FeatureArtifactWriteResult
    data object ALREADY_IDENTICAL : FeatureArtifactWriteResult
    data class REJECTED(val reason: String) : FeatureArtifactWriteResult
}

interface FeatureArtifactStore {
    fun append(artifact: FeatureArtifact): FeatureArtifactWriteResult
    fun read(artifactId: String): FeatureArtifact?
    fun listArtifactIds(): List<String>
}

sealed interface FeatureArtifactCreateResult {
    data class CREATED(
        val artifact: FeatureArtifact,
        val persistence: FeatureArtifactWriteResult
    ) : FeatureArtifactCreateResult

    data class REJECTED(val reason: String) : FeatureArtifactCreateResult
}

/**
 * Canonical content-addressed feature artifact encoding.
 *
 * It binds each feature payload to the exact source snapshot and history
 * fingerprint. It does not calculate feature values or feed a trainer.
 */
object FeatureArtifactCodec {
    private const val MAGIC = 0x4C544653
    private const val LEGACY_FORMAT_VERSION = 1
    private const val FORMAT_VERSION = 2
    const val MAX_FEATURE_PAYLOAD_BYTES = 64 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val SCHEMA_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    fun create(
        snapshot: DatasetSnapshot,
        featureSchemaVersion: String,
        payload: ByteArray,
        semanticCatalogId: String? = null
    ): FeatureArtifact {
        DatasetSnapshotCodec.validate(snapshot)?.let { error("Source dataset snapshot is invalid: $it") }
        require(featureSchemaVersion.matches(SCHEMA_VERSION)) {
            "Feature schema version must be a stable non-empty version token."
        }
        require(payload.isNotEmpty() && payload.size <= MAX_FEATURE_PAYLOAD_BYTES) {
            "Feature payload size is invalid."
        }
        require(semanticCatalogId == null || semanticCatalogId.matches(SHA256)) {
            "Feature artifact semantic Catalog ID is malformed."
        }
        val bytes = encodeContent(
            sourceSnapshotId = snapshot.snapshotId,
            sourceHistoryFingerprint = snapshot.historyFingerprint,
            productId = snapshot.productId,
            poolId = snapshot.poolId,
            drawSlot = snapshot.drawSlot,
            featureSchemaVersion = featureSchemaVersion,
            cutoffAt = snapshot.cutoffAt,
            payload = payload,
            semanticCatalogId = semanticCatalogId,
            formatVersion = FORMAT_VERSION
        )
        return FeatureArtifact(
            artifactId = sha256(bytes),
            sourceSnapshotId = snapshot.snapshotId,
            sourceHistoryFingerprint = snapshot.historyFingerprint,
            productId = snapshot.productId,
            poolId = snapshot.poolId,
            drawSlot = snapshot.drawSlot,
            featureSchemaVersion = featureSchemaVersion,
            cutoffAt = snapshot.cutoffAt,
            payload = payload,
            semanticCatalogId = semanticCatalogId,
            formatVersion = FORMAT_VERSION
        )
    }

    fun validate(artifact: FeatureArtifact): String? {
        if (!artifact.artifactId.matches(SHA256)) return "Feature artifact ID is malformed."
        if (!artifact.sourceSnapshotId.matches(SHA256)) return "Feature source snapshot ID is malformed."
        if (!artifact.sourceHistoryFingerprint.matches(SHA256)) {
            return "Feature source history fingerprint is malformed."
        }
        if (artifact.featureSchemaVersion.isBlank() ||
            !artifact.featureSchemaVersion.matches(SCHEMA_VERSION)
        ) return "Feature schema version is malformed."
        if (artifact.productId.isBlank() || artifact.poolId.isBlank() || artifact.drawSlot.isBlank()) {
            return "Feature product, pool or draw slot metadata is missing."
        }
        if (artifact.formatVersion !in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
            return "Feature artifact format version is unsupported."
        }
        if (artifact.semanticCatalogId != null && !artifact.semanticCatalogId.matches(SHA256)) {
            return "Feature artifact semantic Catalog ID is malformed."
        }
        if (artifact.formatVersion == LEGACY_FORMAT_VERSION && artifact.semanticCatalogId != null) {
            return "Legacy FeatureArtifact format cannot encode semantic Catalog lineage."
        }
        val payload = artifact.payloadBytes()
        if (payload.isEmpty() || payload.size > MAX_FEATURE_PAYLOAD_BYTES) {
            return "Feature payload size is invalid."
        }
        val expected = sha256(
            encodeContent(
                artifact.sourceSnapshotId,
                artifact.sourceHistoryFingerprint,
                artifact.productId,
                artifact.poolId,
                artifact.drawSlot,
                artifact.featureSchemaVersion,
                artifact.cutoffAt,
                payload,
                artifact.semanticCatalogId,
                artifact.formatVersion
            )
        )
        if (artifact.artifactId != expected) return "Feature artifact digest does not match its content."
        return null
    }

    fun encode(artifact: FeatureArtifact): ByteArray {
        validate(artifact)?.let { error(it) }
        return encodeContent(
            artifact.sourceSnapshotId,
            artifact.sourceHistoryFingerprint,
            artifact.productId,
            artifact.poolId,
            artifact.drawSlot,
            artifact.featureSchemaVersion,
            artifact.cutoffAt,
            artifact.payloadBytes(),
            artifact.semanticCatalogId,
            artifact.formatVersion
        )
    }

    fun decode(bytes: ByteArray): FeatureArtifact {
        require(bytes.isNotEmpty() && bytes.size <= MAX_FEATURE_PAYLOAD_BYTES + 16_384) {
            "Feature artifact file size is invalid."
        }
        val artifact = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Feature artifact magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
                "Feature artifact format is unsupported."
            }
            val sourceSnapshotId = input.readUTF()
            val sourceHistoryFingerprint = input.readUTF()
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val schemaVersion = input.readUTF()
            val cutoffAt = Instant.ofEpochMilli(input.readLong())
            val semanticCatalogId = if (formatVersion >= FORMAT_VERSION && input.readBoolean()) {
                input.readUTF()
            } else null
            val payloadSize = input.readInt()
            require(payloadSize in 1..MAX_FEATURE_PAYLOAD_BYTES) {
                "Feature payload size is invalid."
            }
            val payload = ByteArray(payloadSize)
            input.readFully(payload)
            require(input.read() == -1) { "Trailing bytes in feature artifact." }
            createFromMetadata(
                sourceSnapshotId,
                sourceHistoryFingerprint,
                productId,
                poolId,
                drawSlot,
                schemaVersion,
                cutoffAt,
                payload,
                semanticCatalogId,
                formatVersion
            )
        }
        require(encode(artifact).contentEquals(bytes)) {
            "Feature artifact encoding is not canonical."
        }
        return artifact
    }

    private fun createFromMetadata(
        sourceSnapshotId: String,
        sourceHistoryFingerprint: String,
        productId: String,
        poolId: String,
        drawSlot: String,
        schemaVersion: String,
        cutoffAt: Instant,
        payload: ByteArray,
        semanticCatalogId: String?,
        formatVersion: Int
    ): FeatureArtifact {
        require(sourceSnapshotId.matches(SHA256))
        require(sourceHistoryFingerprint.matches(SHA256))
        require(productId.isNotBlank() && poolId.isNotBlank() && drawSlot.isNotBlank())
        require(schemaVersion.matches(SCHEMA_VERSION))
        require(payload.isNotEmpty() && payload.size <= MAX_FEATURE_PAYLOAD_BYTES)
        require(semanticCatalogId == null || semanticCatalogId.matches(SHA256))
        val bytes = encodeContent(
            sourceSnapshotId, sourceHistoryFingerprint, productId, poolId,
            drawSlot, schemaVersion, cutoffAt, payload, semanticCatalogId, formatVersion
        )
        return FeatureArtifact(
            sha256(bytes), sourceSnapshotId, sourceHistoryFingerprint,
            productId, poolId, drawSlot, schemaVersion, cutoffAt, payload,
            semanticCatalogId, formatVersion
        )
    }

    private fun encodeContent(
        sourceSnapshotId: String,
        sourceHistoryFingerprint: String,
        productId: String,
        poolId: String,
        drawSlot: String,
        featureSchemaVersion: String,
        cutoffAt: Instant,
        payload: ByteArray,
        semanticCatalogId: String?,
        formatVersion: Int
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(formatVersion)
            output.writeUTF(sourceSnapshotId)
            output.writeUTF(sourceHistoryFingerprint)
            output.writeUTF(productId)
            output.writeUTF(poolId)
            output.writeUTF(drawSlot)
            output.writeUTF(featureSchemaVersion)
            output.writeLong(cutoffAt.toEpochMilli())
            if (formatVersion >= FORMAT_VERSION) {
                output.writeBoolean(semanticCatalogId != null)
                semanticCatalogId?.let(output::writeUTF)
            }
            output.writeInt(payload.size)
            output.write(payload)
        }
    }.toByteArray()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/**
 * Legacy untyped payload writer retained only for source compatibility.
 *
 * It is deliberately disabled: arbitrary payload bytes cannot establish a
 * FeatureDataset schema/lineage contract and the validated reader rejects them.
 * Production writes must use CreateValidatedFeatureArtifactUseCase.
 */
@Deprecated("Use CreateValidatedFeatureArtifactUseCase; opaque feature payload writes are disabled.")
class CreateFeatureArtifactUseCase(
    @Suppress("UNUSED_PARAMETER") private val snapshotStore: DatasetSnapshotStore,
    @Suppress("UNUSED_PARAMETER") private val featureStore: FeatureArtifactStore
) {
    fun execute(@Suppress("UNUSED_PARAMETER") request: CreateFeatureArtifactRequest): FeatureArtifactCreateResult =
        FeatureArtifactCreateResult.REJECTED(
            "Legacy untyped feature writer is disabled; use the schema-bound validated feature writer."
        )
}
data class CreateFeatureArtifactRequest(
    val sourceSnapshotId: String,
    val featureSchemaVersion: String,
    val payload: ByteArray
)
