package com.lotosi.app.data

import com.lotosi.app.domain.FeatureArtifact
import com.lotosi.app.domain.FeatureArtifactCodec
import com.lotosi.app.domain.FeatureArtifactStore
import com.lotosi.app.domain.FeatureArtifactWriteResult
import com.lotosi.app.domain.FeatureDatasetCodec
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Append-only Feature Store.
 *
 * Artifact filenames are SHA-256 content addresses. Each artifact records the
 * exact dataset snapshot, source-history fingerprint, product, pool, slot,
 * cutoff and feature-schema version from which it was created.
 */
class FileFeatureArtifactRepository(
    private val directory: File
) : FeatureArtifactStore {

    override fun append(artifact: FeatureArtifact): FeatureArtifactWriteResult {
        val bytes = runCatching { FeatureArtifactCodec.encode(artifact) }.getOrElse {
            return FeatureArtifactWriteResult.REJECTED(
                it.message ?: "Feature artifact encoding failed."
            )
        }
        val dataset = runCatching {
            FeatureDatasetCodec.decode(artifact.payloadBytes())
        }.getOrElse { error ->
            return FeatureArtifactWriteResult.REJECTED(
                "Feature artifact payload is not a canonical FeatureDataset: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        }
        if (dataset.sourceSnapshotId != artifact.sourceSnapshotId ||
            dataset.sourceHistoryFingerprint != artifact.sourceHistoryFingerprint ||
            dataset.schema.productId != artifact.productId ||
            dataset.schema.poolId != artifact.poolId ||
            dataset.schema.drawSlot != artifact.drawSlot ||
            dataset.schema.schemaVersion != artifact.featureSchemaVersion ||
            dataset.cutoffAt != artifact.cutoffAt ||
            dataset.semanticCatalogId != artifact.semanticCatalogId
        ) {
            return FeatureArtifactWriteResult.REJECTED(
                "Feature artifact metadata does not match its embedded schema-bound dataset."
            )
        }

        val destination = fileFor(artifact.artifactId)
        if (destination.exists()) {
            val existing = read(artifact.artifactId)
                ?: return FeatureArtifactWriteResult.REJECTED(
                    "Existing feature artifact is corrupt; refusing to overwrite it."
                )
            return if (existing == artifact) FeatureArtifactWriteResult.ALREADY_IDENTICAL
            else FeatureArtifactWriteResult.REJECTED(
                "Feature artifact identity already contains different immutable content."
            )
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return FeatureArtifactWriteResult.REJECTED("Cannot create Feature Store directory.")
        }

        val temporary = File(directory, ".${artifact.artifactId}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(artifact.artifactId)
                return if (existing == artifact) FeatureArtifactWriteResult.ALREADY_IDENTICAL
                else FeatureArtifactWriteResult.REJECTED(
                    "Concurrent feature artifact identity conflict."
                )
            }
        } catch (error: Exception) {
            return FeatureArtifactWriteResult.REJECTED(
                error.message ?: "Feature artifact could not be committed."
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }

        val persisted = read(artifact.artifactId)
            ?: return FeatureArtifactWriteResult.REJECTED(
                "Committed feature artifact failed read-back integrity verification."
            )
        return if (persisted == artifact) FeatureArtifactWriteResult.INSERTED
        else FeatureArtifactWriteResult.REJECTED(
            "Committed feature artifact differs from the requested content."
        )
    }

    override fun read(artifactId: String): FeatureArtifact? {
        if (!artifactId.matches(SHA256_PATTERN)) return null
        val file = fileFor(artifactId)
        if (!file.isFile) return null
        val maximumFileBytes = FeatureArtifactCodec.MAX_FEATURE_PAYLOAD_BYTES + 16_384L
        if (file.length() !in 1..maximumFileBytes) return null
        return runCatching {
            val bytes = file.readBytes()
            if (sha256(bytes) != artifactId) return null
            FeatureArtifactCodec.decode(bytes).takeIf { it.artifactId == artifactId }
        }.getOrNull()
    }

    override fun listArtifactIds(): List<String> =
        if (!directory.isDirectory) emptyList()
        else directory.listFiles { file ->
            file.isFile && file.name.endsWith(FEATURE_SUFFIX)
        }.orEmpty().map { it.name.removeSuffix(FEATURE_SUFFIX) }.sorted()

    private fun fileFor(id: String) = File(directory, "$id$FEATURE_SUFFIX")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        const val FEATURE_SUFFIX = ".feature"
    }
}
