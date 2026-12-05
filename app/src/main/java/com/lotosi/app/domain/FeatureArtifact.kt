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
    payload: ByteArray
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
    private const val FORMAT_VERSION = 1
    const val MAX_FEATURE_PAYLOAD_BYTES = 16 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val SCHEMA_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    fun create(
        snapshot: DatasetSnapshot,
        featureSchemaVersion: String,
        payload: ByteArray
    ): FeatureArtifact {
        DatasetSnapshotCodec.validate(snapshot)?.let { error("Source dataset snapshot is invalid: $it") }
        require(featureSchemaVersion.matches(SCHEMA_VERSION)) {
            "Feature schema version must be a stable non-empty version token."
        }
        require(payload.isNotEmpty() && payload.size <= MAX_FEATURE_PAYLOAD_BYTES) {
            "Feature payload size is invalid."
        }
        val bytes = encodeContent(
            sourceSnapshotId = snapshot.snapshotId,
            sourceHistoryFingerprint = snapshot.historyFingerprint,
            productId = snapshot.productId,
            poolId = snapshot.poolId,
            drawSlot = snapshot.drawSlot,
            featureSchemaVersion = featureSchemaVersion,
            cutoffAt = snapshot.cutoffAt,
            payload = payload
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
            payload = payload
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
                payload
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
            artifact.payloadBytes()
        )
    }

    fun decode(bytes: ByteArray): FeatureArtifact {
        require(bytes.isNotEmpty() && bytes.size <= MAX_FEATURE_PAYLOAD_BYTES + 16_384) {
            "Feature artifact file size is invalid."
        }
        val artifact = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Feature artifact magic is invalid." }
            require(input.readInt() == FORMAT_VERSION) { "Feature artifact format is unsupported." }
            val sourceSnapshotId = input.readUTF()
            val sourceHistoryFingerprint = input.readUTF()
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val schemaVersion = input.readUTF()
            val cutoffAt = Instant.ofEpochMilli(input.readLong())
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
                payload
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
        payload: ByteArray
    ): FeatureArtifact {
        require(sourceSnapshotId.matches(SHA256))
        require(sourceHistoryFingerprint.matches(SHA256))
        require(productId.isNotBlank() && poolId.isNotBlank() && drawSlot.isNotBlank())
        require(schemaVersion.matches(SCHEMA_VERSION))
        require(payload.isNotEmpty() && payload.size <= MAX_FEATURE_PAYLOAD_BYTES)
        val bytes = encodeContent(
            sourceSnapshotId, sourceHistoryFingerprint, productId, poolId,
            drawSlot, schemaVersion, cutoffAt, payload
        )
        return FeatureArtifact(
            sha256(bytes), sourceSnapshotId, sourceHistoryFingerprint,
            productId, poolId, drawSlot, schemaVersion, cutoffAt, payload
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
        payload: ByteArray
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(sourceSnapshotId)
            output.writeUTF(sourceHistoryFingerprint)
            output.writeUTF(productId)
            output.writeUTF(poolId)
            output.writeUTF(drawSlot)
            output.writeUTF(featureSchemaVersion)
            output.writeLong(cutoffAt.toEpochMilli())
            output.writeInt(payload.size)
            output.write(payload)
        }
    }.toByteArray()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** Creates an immutable feature artifact only from a persisted valid snapshot. */
class CreateFeatureArtifactUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val featureStore: FeatureArtifactStore
) {
    fun execute(request: CreateFeatureArtifactRequest): FeatureArtifactCreateResult {
        val snapshot = snapshotStore.read(request.sourceSnapshotId)
            ?: return rejected("Feature creation requires an existing readable dataset snapshot.")
        if (snapshot.snapshotId != request.sourceSnapshotId ||
            DatasetSnapshotCodec.validate(snapshot) != null
        ) {
            return rejected("Feature source snapshot identity or integrity validation failed.")
        }
        val artifact = runCatching {
            FeatureArtifactCodec.create(
                snapshot = snapshot,
                featureSchemaVersion = request.featureSchemaVersion,
                payload = request.payload
            )
        }.getOrElse { error ->
            return rejected(error.message ?: "Feature artifact validation failed.")
        }
        return when (val saved = featureStore.append(artifact)) {
            FeatureArtifactWriteResult.INSERTED,
            FeatureArtifactWriteResult.ALREADY_IDENTICAL ->
                FeatureArtifactCreateResult.CREATED(artifact, saved)
            is FeatureArtifactWriteResult.REJECTED -> rejected(saved.reason)
        }
    }

    private fun rejected(reason: String) = FeatureArtifactCreateResult.REJECTED(reason)
}

data class CreateFeatureArtifactRequest(
    val sourceSnapshotId: String,
    val featureSchemaVersion: String,
    val payload: ByteArray
)
