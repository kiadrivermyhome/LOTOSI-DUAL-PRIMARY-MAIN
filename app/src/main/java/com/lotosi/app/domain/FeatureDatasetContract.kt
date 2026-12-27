package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

/** Stable, ordered feature-field identity. Actual feature semantics are supplied by a separately reviewed feature builder. */
data class FeatureFieldDefinition(val fieldId: String)

/** Immutable product/training-stream schema. Lotto's ALL_SESSIONS scope includes both daily draw sessions. */
class FeatureSchemaDefinition internal constructor(
    val schemaId: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val schemaVersion: String,
    fields: List<FeatureFieldDefinition>
) {
    val fields: List<FeatureFieldDefinition> = fields.toList()
}

/** Creates and verifies schema identities using canonical ordered-field encoding. */
object FeatureSchemaCodec {
    private const val MAGIC = 0x4C544653
    private const val FORMAT_VERSION = 1
    const val MAX_FEATURE_FIELDS = 4_096
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val FIELD_ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")

    fun create(
        productId: String,
        poolId: String,
        drawSlot: String,
        schemaVersion: String,
        fields: List<FeatureFieldDefinition>
    ): FeatureSchemaDefinition {
        validateMetadata(productId, poolId, drawSlot, schemaVersion, fields)?.let { error(it) }
        val bytes = encodeDefinition(productId, poolId, drawSlot, schemaVersion, fields)
        return FeatureSchemaDefinition(
            schemaId = sha256(bytes),
            productId = productId,
            poolId = poolId,
            drawSlot = drawSlot,
            schemaVersion = schemaVersion,
            fields = fields.toList()
        )
    }

    fun validate(schema: FeatureSchemaDefinition): String? {
        if (!schema.schemaId.matches(SHA256)) return "Feature schema ID is malformed."
        validateMetadata(
            schema.productId, schema.poolId, schema.drawSlot,
            schema.schemaVersion, schema.fields
        )?.let { return it }
        val expected = sha256(
            encodeDefinition(
                schema.productId, schema.poolId, schema.drawSlot,
                schema.schemaVersion, schema.fields
            )
        )
        if (expected != schema.schemaId) return "Feature schema ID does not match its ordered definitions."
        return null
    }

    private fun validateMetadata(
        productId: String,
        poolId: String,
        drawSlot: String,
        schemaVersion: String,
        fields: List<FeatureFieldDefinition>
    ): String? {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return "Feature schema product is unknown or not implemented."
        val expectedPool = LotteryDataPool.forProduct(productId)
            ?: return "Feature schema product has no configured data pool."
        if (poolId != expectedPool.poolId) return "Feature schema pool does not match its product."
        val validScope = DatasetSnapshotScope.isUnifiedLotto(productId, drawSlot) ||
            product.drawSlots.any { it.slotId == drawSlot }
        if (!validScope) {
            return "Feature schema training scope is not configured for its product."
        }
        if (!schemaVersion.matches(VERSION)) return "Feature schema version is malformed."
        if (fields.isEmpty() || fields.size > MAX_FEATURE_FIELDS) {
            return "Feature schema must define between 1 and $MAX_FEATURE_FIELDS fields."
        }
        if (fields.any { !it.fieldId.matches(FIELD_ID) }) {
            return "Feature schema contains an invalid field ID."
        }
        if (fields.map { it.fieldId }.distinct().size != fields.size) {
            return "Feature schema contains duplicate field IDs."
        }
        return null
    }

    private fun encodeDefinition(
        productId: String,
        poolId: String,
        drawSlot: String,
        schemaVersion: String,
        fields: List<FeatureFieldDefinition>
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(productId)
            output.writeUTF(poolId)
            output.writeUTF(drawSlot)
            output.writeUTF(schemaVersion)
            output.writeInt(fields.size)
            fields.forEach { output.writeUTF(it.fieldId) }
        }
    }.toByteArray()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/**
 * Per-lookback field lineage. A group may contain multiple field IDs only when
 * those fields were calculated from the same exact immutable source-draw set.
 */
class FeatureFieldSourceLineage(
    fieldIds: List<String>,
    sourceDraws: List<DrawIdentity>
) {
    val fieldIds: List<String> = fieldIds.toList()
    val sourceDraws: List<DrawIdentity> = sourceDraws.toList()
}

/**
 * One supervised sample: features are computed only from listed source draws
 * whose natural draw IDs are strictly below targetIdentity.drawId. Timestamp
 * fields are source provenance metadata and do not define sample ordering.
 */
class FeatureSample internal constructor(
    val targetIdentity: DrawIdentity,
    val featureCutoffAt: Instant,
    sourceDraws: List<DrawIdentity>,
    values: List<Double>,
    fieldLineage: List<FeatureFieldSourceLineage> = emptyList()
) {
    val sourceDraws: List<DrawIdentity> = sourceDraws.toList()
    val values: List<Double> = values.toList()
    val fieldLineage: List<FeatureFieldSourceLineage> = fieldLineage.map {
        FeatureFieldSourceLineage(it.fieldIds, it.sourceDraws)
    }
}

/** Immutable, schema-bound feature data for one persisted Dataset Snapshot. */
class FeatureDataset internal constructor(
    val datasetId: String,
    val schema: FeatureSchemaDefinition,
    val sourceSnapshotId: String,
    val sourceHistoryFingerprint: String,
    val cutoffAt: Instant,
    samples: List<FeatureSample>,
    val semanticCatalogId: String? = null,
    internal val formatVersion: Int = 2
) {
    val samples: List<FeatureSample> = samples.toList()
}

/**
 * Canonical feature dataset contract. Version 2 binds the semantic Catalog ID
 * and preserves source lineage for each field/lookback group. Version 1 remains
 * readable for legacy artifacts but is never accepted as a catalog-bound build.
 */
object FeatureDatasetCodec {
    private const val MAGIC = 0x4C544644
    private const val LEGACY_FORMAT_VERSION = 1
    private const val FORMAT_VERSION = 2
    const val MAX_SAMPLES = 100_000
    const val MAX_SOURCE_DRAWS_PER_SAMPLE = 10_000
    const val MAX_FEATURE_DATASET_BYTES = 64 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")

    fun create(
        snapshot: DatasetSnapshot,
        schema: FeatureSchemaDefinition,
        samples: List<FeatureSample>,
        semanticCatalogId: String? = null
    ): FeatureDataset {
        DatasetSnapshotCodec.validate(snapshot)?.let { error("Feature source snapshot is invalid: $it") }
        FeatureSchemaCodec.validate(schema)?.let { error(it) }
        require(semanticCatalogId == null || semanticCatalogId.matches(SHA256)) {
            "Feature semantic Catalog ID is malformed."
        }
        val dataset = FeatureDataset(
            datasetId = "",
            schema = schema,
            sourceSnapshotId = snapshot.snapshotId,
            sourceHistoryFingerprint = snapshot.historyFingerprint,
            cutoffAt = snapshot.cutoffAt,
            samples = samples.map { sample ->
                FeatureSample(
                    targetIdentity = sample.targetIdentity.canonicalized(),
                    featureCutoffAt = sample.featureCutoffAt,
                    sourceDraws = sample.sourceDraws.map { it.canonicalized() },
                    values = sample.values,
                    fieldLineage = sample.fieldLineage.map { lineage ->
                        FeatureFieldSourceLineage(
                            fieldIds = lineage.fieldIds,
                            sourceDraws = lineage.sourceDraws.map { it.canonicalized() }
                        )
                    }
                )
            },
            semanticCatalogId = semanticCatalogId,
            formatVersion = FORMAT_VERSION
        )
        validateAgainst(snapshot, dataset)?.let { error(it) }
        val bytes = encodeContent(dataset)
        require(bytes.size <= MAX_FEATURE_DATASET_BYTES) { "Feature dataset exceeds the storage limit." }
        return FeatureDataset(
            datasetId = sha256(bytes),
            schema = schema,
            sourceSnapshotId = snapshot.snapshotId,
            sourceHistoryFingerprint = snapshot.historyFingerprint,
            cutoffAt = snapshot.cutoffAt,
            samples = dataset.samples,
            semanticCatalogId = semanticCatalogId,
            formatVersion = FORMAT_VERSION
        )
    }

    /**
     * Produces the canonical in-memory training view of a validated immutable
     * artifact. Older artifact bytes remain untouched; only identity strings
     * are normalized when rebuilding the runtime dataset.
     */
    fun canonicalizeForTraining(
        snapshot: DatasetSnapshot,
        dataset: FeatureDataset
    ): FeatureDataset {
        validateAgainst(snapshot, dataset)?.let {
            error("Cannot canonicalize an invalid Feature Dataset for Training: $it")
        }
        return create(
            snapshot = snapshot,
            schema = dataset.schema,
            samples = dataset.samples,
            semanticCatalogId = dataset.semanticCatalogId
        )
    }

    fun validateAgainst(snapshot: DatasetSnapshot, dataset: FeatureDataset): String? {
        validateStructure(dataset)?.let { return it }
        DatasetSnapshotCodec.validate(snapshot)?.let { return "Source snapshot is invalid: $it" }
        if (dataset.sourceSnapshotId != snapshot.snapshotId ||
            dataset.sourceHistoryFingerprint != snapshot.historyFingerprint ||
            dataset.cutoffAt != snapshot.cutoffAt
        ) return "Feature dataset lineage does not match the source snapshot."
        if (dataset.schema.productId != snapshot.productId ||
            dataset.schema.poolId != snapshot.poolId ||
            dataset.schema.drawSlot != snapshot.drawSlot
        ) return "Feature schema product, pool or slot does not match the source snapshot."

        val snapshotIdentities = snapshot.draws.map { it.identity }
        for (sample in dataset.samples) {
            if (snapshotIdentities.count { it.identifiesSameScheduledDraw(sample.targetIdentity) } != 1) {
                return "Feature sample target official mã kỳ/date/slot is absent or ambiguous in its source snapshot."
            }
            if (sample.sourceDraws.any { source ->
                    snapshotIdentities.count { it.identifiesSameScheduledDraw(source) } != 1
                }
            ) {
                return "Feature sample references a source official mã kỳ/date/slot absent or ambiguous in its source snapshot."
            }
        }
        return null
    }

    fun validateStructure(dataset: FeatureDataset): String? {
        if (!dataset.datasetId.isEmpty() && !dataset.datasetId.matches(SHA256)) {
            return "Feature dataset ID is malformed."
        }
        FeatureSchemaCodec.validate(dataset.schema)?.let { return it }
        if (!dataset.sourceSnapshotId.matches(SHA256) ||
            !dataset.sourceHistoryFingerprint.matches(SHA256)
        ) return "Feature dataset snapshot or history fingerprint is malformed."
        if (dataset.schema.productId.isBlank() || dataset.schema.poolId.isBlank() ||
            dataset.schema.drawSlot.isBlank()
        ) return "Feature dataset product, pool or slot metadata is missing."
        if (dataset.formatVersion !in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
            return "Feature dataset format version is unsupported."
        }
        if (dataset.semanticCatalogId != null && !dataset.semanticCatalogId.matches(SHA256)) {
            return "Feature dataset semantic Catalog ID is malformed."
        }
        if (dataset.formatVersion == LEGACY_FORMAT_VERSION &&
            (dataset.semanticCatalogId != null || dataset.samples.any { it.fieldLineage.isNotEmpty() })
        ) return "Legacy FeatureDataset format cannot encode semantic Catalog or field lineage metadata."
        if (dataset.cutoffAt.nano % 1_000_000 != 0) {
            return "Feature dataset cutoff must use exact millisecond precision."
        }
        if (dataset.samples.isEmpty() || dataset.samples.size > MAX_SAMPLES) {
            return "Feature dataset sample count is invalid."
        }

        val targetIdentities = dataset.samples.map { it.targetIdentity }
        if (targetIdentities.any { !DrawIdSequenceAuditor.isNaturalDrawId(it.drawId) }) {
            return "Feature dataset contains a non-natural target draw ID."
        }
        if (targetIdentities.map { it.drawId.toBigInteger() }.distinct().size != targetIdentities.size) {
            return "Feature dataset contains duplicate numeric target draw IDs."
        }
        if (dataset.samples != dataset.samples.sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    first.targetIdentity.drawId,
                    second.targetIdentity.drawId
                )
            }
        ) return "Feature samples are not in ascending natural draw-ID order."

        for (sample in dataset.samples) {
            val target = sample.targetIdentity
            if (target.productId != dataset.schema.productId ||
                !DatasetSnapshotScope.acceptsDrawSlot(
                    dataset.schema.productId, dataset.schema.drawSlot, target.drawSlot
                )
            ) return "Feature sample target product or training scope differs from its schema."
            if (!DrawIdSequenceAuditor.isNaturalDrawId(target.drawId)) {
                return "Feature sample target ID is not a positive natural number."
            }
            // Timestamp is retained for provenance/display. ID order, not a
            // timestamp comparison, defines the target boundary.
            if (sample.featureCutoffAt.nano % 1_000_000 != 0) {
                return "Feature sample provenance timestamp must use exact millisecond precision."
            }
            if (sample.sourceDraws.isEmpty() ||
                sample.sourceDraws.size > MAX_SOURCE_DRAWS_PER_SAMPLE
            ) return "Feature sample source-draw lineage is missing or oversized."
            if (sample.sourceDraws.any { !DrawIdSequenceAuditor.isNaturalDrawId(it.drawId) }) {
                return "Feature sample contains a non-natural source draw ID."
            }
            if (sample.sourceDraws.map { it.drawId.toBigInteger() }.distinct().size != sample.sourceDraws.size) {
                return "Feature sample contains duplicate numeric source draw IDs."
            }
            if (sample.sourceDraws != sample.sourceDraws.sortedWith { first, second ->
                    DrawIdSequenceAuditor.compareNaturalDrawIds(first.drawId, second.drawId)
                }
            ) return "Feature source draws are not in ascending natural draw-ID order."
            val sampleSequence = DrawIdSequenceAuditor.audit(
                dataset.schema.productId,
                sample.sourceDraws.map { it.drawId } + target.drawId
            )
            if (!sampleSequence.isContiguous) {
                return "Feature sample source and target IDs are not one continuous natural sequence: ${sampleSequence.reason}"
            }
            for (source in sample.sourceDraws) {
                if (source.productId != dataset.schema.productId ||
                    !DatasetSnapshotScope.acceptsDrawSlot(
                        dataset.schema.productId, dataset.schema.drawSlot, source.drawSlot
                    )
                ) return "Feature sample references a source draw outside its product/training scope."
                if (DrawIdSequenceAuditor.compareNaturalDrawIds(source.drawId, target.drawId) >= 0) {
                    return "Feature sample uses a source draw ID that is not strictly below its target ID."
                }
            }
            if (sample.values.size != dataset.schema.fields.size) {
                return "Feature sample value count does not match the ordered schema fields."
            }
            if (sample.values.any { !it.isFinite() }) {
                return "Feature sample contains NaN or infinite numeric values."
            }

            if (dataset.semanticCatalogId != null && sample.fieldLineage.isEmpty()) {
                return "Catalog-bound feature sample is missing per-field lookback lineage."
            }
            if (sample.fieldLineage.isNotEmpty()) {
                val schemaFieldIds = dataset.schema.fields.map { it.fieldId }
                val schemaFieldOrder = schemaFieldIds.withIndex().associate { it.value to it.index }
                val lineageFieldIds = sample.fieldLineage.flatMap { it.fieldIds }
                if (lineageFieldIds.size != schemaFieldIds.size ||
                    lineageFieldIds.distinct().size != schemaFieldIds.size ||
                    lineageFieldIds.toSet() != schemaFieldIds.toSet()
                ) return "Per-field lineage must cover every schema field exactly once."

                val lineageSourceUnion = linkedSetOf<DrawIdentity>()
                var previousGroupFirstFieldIndex = -1
                sample.fieldLineage.forEach { group ->
                    if (group.fieldIds.isEmpty() || group.sourceDraws.isEmpty() ||
                        group.sourceDraws.size > MAX_SOURCE_DRAWS_PER_SAMPLE
                    ) return "Per-field lineage group is empty or oversized."
                    val groupFieldIndices = group.fieldIds.mapNotNull { schemaFieldOrder[it] }
                    if (groupFieldIndices.size != group.fieldIds.size ||
                        groupFieldIndices != groupFieldIndices.sorted() ||
                        groupFieldIndices.first() <= previousGroupFirstFieldIndex
                    ) return "Per-field lineage groups/fields are not in canonical schema order."
                    previousGroupFirstFieldIndex = groupFieldIndices.first()
                    if (group.sourceDraws.any { !DrawIdSequenceAuditor.isNaturalDrawId(it.drawId) } ||
                        group.sourceDraws.map { it.drawId.toBigInteger() }.distinct().size != group.sourceDraws.size ||
                        group.sourceDraws != group.sourceDraws.sortedWith { first, second ->
                            DrawIdSequenceAuditor.compareNaturalDrawIds(first.drawId, second.drawId)
                        }
                    ) return "Per-field lineage source draws must have unique ascending natural IDs."
                    val groupSequence = DrawIdSequenceAuditor.audit(
                        dataset.schema.productId,
                        group.sourceDraws.map { it.drawId } + target.drawId
                    )
                    if (!groupSequence.isContiguous) {
                        return "Per-field source and target IDs are not one continuous natural sequence: ${groupSequence.reason}"
                    }
                    for (source in group.sourceDraws) {
                        if (source !in sample.sourceDraws) {
                            return "Per-field lineage references a draw absent from sample lineage."
                        }
                        if (source.productId != dataset.schema.productId ||
                            !DatasetSnapshotScope.acceptsDrawSlot(
                                dataset.schema.productId, dataset.schema.drawSlot, source.drawSlot
                            )
                        ) return "Per-field source draw is outside its product/training scope."
                        if (DrawIdSequenceAuditor.compareNaturalDrawIds(source.drawId, target.drawId) >= 0) {
                            return "Per-field source draw ID is not strictly below its target ID."
                        }
                        lineageSourceUnion += source
                    }
                }
                if (lineageSourceUnion != sample.sourceDraws.toSet()) {
                    return "Per-field lineage union does not match the sample source-draw lineage."
                }
            }
        }
        return null
    }

    fun encode(dataset: FeatureDataset): ByteArray {
        validateStructure(dataset)?.let { error(it) }
        val bytes = encodeContent(dataset)
        if (bytes.size > MAX_FEATURE_DATASET_BYTES) error("Feature dataset exceeds the storage limit.")
        if (dataset.datasetId.isNotEmpty() && sha256(bytes) != dataset.datasetId) {
            error("Feature dataset ID does not match its content.")
        }
        return bytes
    }

    fun decode(bytes: ByteArray): FeatureDataset {
        require(bytes.isNotEmpty() && bytes.size <= MAX_FEATURE_DATASET_BYTES) {
            "Feature dataset file size is invalid."
        }
        val decoded = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Feature dataset magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
                "Feature dataset format is unsupported."
            }
            val storedSchemaId = input.readUTF()
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val schemaVersion = input.readUTF()
            val fieldCount = input.readInt()
            require(fieldCount in 1..FeatureSchemaCodec.MAX_FEATURE_FIELDS) {
                "Feature schema field count is invalid."
            }
            val fields = List(fieldCount) { FeatureFieldDefinition(input.readUTF()) }
            val schema = FeatureSchemaCodec.create(productId, poolId, drawSlot, schemaVersion, fields)
            require(schema.schemaId == storedSchemaId) { "Feature schema digest does not match its definition." }

            val snapshotId = input.readUTF()
            val historyFingerprint = input.readUTF()
            val cutoffAt = Instant.ofEpochMilli(input.readLong())
            val semanticCatalogId = if (formatVersion >= FORMAT_VERSION && input.readBoolean()) {
                input.readUTF()
            } else null
            val sampleCount = input.readInt()
            require(sampleCount in 1..MAX_SAMPLES) { "Feature sample count is invalid." }
            val samples = List(sampleCount) {
                val target = readIdentity(input)
                val featureCutoffAt = Instant.ofEpochMilli(input.readLong())
                val sourceCount = input.readInt()
                require(sourceCount in 1..MAX_SOURCE_DRAWS_PER_SAMPLE) {
                    "Feature sample source-draw count is invalid."
                }
                val sources = List(sourceCount) { readIdentity(input) }
                val valueCount = input.readInt()
                require(valueCount == fieldCount) {
                    "Feature sample value count does not match schema field count."
                }
                val values = List(valueCount) { Double.fromBits(input.readLong()) }
                val fieldLineage = if (formatVersion >= FORMAT_VERSION) {
                    val groupCount = input.readInt()
                    require(groupCount in 0..fieldCount) { "Feature field-lineage group count is invalid." }
                    List(groupCount) {
                        val lineageFieldCount = input.readInt()
                        require(lineageFieldCount in 1..fieldCount) {
                            "Feature field-lineage field count is invalid."
                        }
                        val fieldIds = List(lineageFieldCount) { input.readUTF() }
                        val lineageSourceCount = input.readInt()
                        require(lineageSourceCount in 1..MAX_SOURCE_DRAWS_PER_SAMPLE) {
                            "Feature field-lineage source count is invalid."
                        }
                        val lineageSources = List(lineageSourceCount) { readIdentity(input) }
                        FeatureFieldSourceLineage(fieldIds, lineageSources)
                    }
                } else emptyList()
                FeatureSample(target, featureCutoffAt, sources, values, fieldLineage)
            }
            require(input.read() == -1) { "Trailing bytes in feature dataset." }
            FeatureDataset(
                datasetId = sha256(bytes),
                schema = schema,
                sourceSnapshotId = snapshotId,
                sourceHistoryFingerprint = historyFingerprint,
                cutoffAt = cutoffAt,
                samples = samples,
                semanticCatalogId = semanticCatalogId,
                formatVersion = formatVersion
            )
        }
        validateStructure(decoded)?.let { error(it) }
        require(encodeContent(decoded).contentEquals(bytes)) {
            "Feature dataset encoding is not canonical."
        }
        return decoded
    }

    private fun encodeContent(dataset: FeatureDataset): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(dataset.formatVersion)
                output.writeUTF(dataset.schema.schemaId)
                output.writeUTF(dataset.schema.productId)
                output.writeUTF(dataset.schema.poolId)
                output.writeUTF(dataset.schema.drawSlot)
                output.writeUTF(dataset.schema.schemaVersion)
                output.writeInt(dataset.schema.fields.size)
                dataset.schema.fields.forEach { output.writeUTF(it.fieldId) }
                output.writeUTF(dataset.sourceSnapshotId)
                output.writeUTF(dataset.sourceHistoryFingerprint)
                output.writeLong(dataset.cutoffAt.toEpochMilli())
                if (dataset.formatVersion >= FORMAT_VERSION) {
                    output.writeBoolean(dataset.semanticCatalogId != null)
                    dataset.semanticCatalogId?.let(output::writeUTF)
                }
                output.writeInt(dataset.samples.size)
                dataset.samples.forEach { sample ->
                    writeIdentity(output, sample.targetIdentity)
                    output.writeLong(sample.featureCutoffAt.toEpochMilli())
                    output.writeInt(sample.sourceDraws.size)
                    sample.sourceDraws.forEach { writeIdentity(output, it) }
                    output.writeInt(sample.values.size)
                    sample.values.forEach { output.writeLong(java.lang.Double.doubleToLongBits(it)) }
                    if (dataset.formatVersion >= FORMAT_VERSION) {
                        output.writeInt(sample.fieldLineage.size)
                        sample.fieldLineage.forEach { group ->
                            output.writeInt(group.fieldIds.size)
                            group.fieldIds.forEach(output::writeUTF)
                            output.writeInt(group.sourceDraws.size)
                            group.sourceDraws.forEach { writeIdentity(output, it) }
                        }
                    }
                }
            }
        }.toByteArray()

    private fun writeIdentity(output: DataOutputStream, identity: DrawIdentity) {
        output.writeUTF(identity.productId)
        output.writeUTF(identity.drawId)
        output.writeLong(identity.drawAt.toEpochMilli())
        output.writeUTF(identity.drawSlot)
    }

    private fun readIdentity(input: DataInputStream) = DrawIdentity(
        productId = input.readUTF(),
        drawId = input.readUTF(),
        drawAt = Instant.ofEpochMilli(input.readLong()),
        drawSlot = input.readUTF()
    )

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

data class CreateValidatedFeatureArtifactRequest(
    val sourceSnapshotId: String,
    val schema: FeatureSchemaDefinition,
    val samples: List<FeatureSample>,
    val semanticCatalogId: String? = null
)

/** Persists only schema-bound feature datasets linked to an existing valid snapshot. */
class CreateValidatedFeatureArtifactUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val featureStore: FeatureArtifactStore
) {
    fun execute(request: CreateValidatedFeatureArtifactRequest): FeatureArtifactCreateResult {
        val snapshot = snapshotStore.read(request.sourceSnapshotId)
            ?: return FeatureArtifactCreateResult.REJECTED(
                "Feature creation requires an existing readable dataset snapshot."
            )
        if (snapshot.snapshotId != request.sourceSnapshotId) {
            return FeatureArtifactCreateResult.REJECTED("Feature source snapshot ID mismatch.")
        }
        val dataset = runCatching {
            FeatureDatasetCodec.create(
                snapshot, request.schema, request.samples, request.semanticCatalogId
            )
        }.getOrElse { error ->
            return FeatureArtifactCreateResult.REJECTED(
                error.message ?: "Feature dataset contract validation failed."
            )
        }
        val artifact = runCatching {
            FeatureArtifactCodec.create(
                snapshot = snapshot,
                featureSchemaVersion = request.schema.schemaVersion,
                payload = FeatureDatasetCodec.encode(dataset),
                semanticCatalogId = request.semanticCatalogId
            )
        }.getOrElse { error ->
            return FeatureArtifactCreateResult.REJECTED(
                error.message ?: "Feature artifact encoding failed."
            )
        }
        return when (val saved = featureStore.append(artifact)) {
            FeatureArtifactWriteResult.INSERTED,
            FeatureArtifactWriteResult.ALREADY_IDENTICAL ->
                FeatureArtifactCreateResult.CREATED(artifact, saved)
            is FeatureArtifactWriteResult.REJECTED ->
                FeatureArtifactCreateResult.REJECTED(saved.reason)
        }
    }
}

data class ReadValidatedFeatureDatasetRequest(
    val artifactId: String,
    val expectedProductId: String,
    val expectedSchemaId: String,
    val expectedCatalogId: String? = null
)

sealed interface ReadValidatedFeatureDatasetResult {
    data class VALID(val artifact: FeatureArtifact, val dataset: FeatureDataset) :
        ReadValidatedFeatureDatasetResult
    data class REJECTED(val reason: String) : ReadValidatedFeatureDatasetResult
}

/**
 * Fail-closed input gate for future training integration. It validates artifact,
 * snapshot, schema, sample lineage and per-target temporal boundaries; it does
 * not invoke a trainer or claim that the feature values themselves are truthful.
 */
class ReadValidatedFeatureDatasetUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val featureStore: FeatureArtifactStore
) {
    fun execute(request: ReadValidatedFeatureDatasetRequest): ReadValidatedFeatureDatasetResult {
        val artifact = featureStore.read(request.artifactId)
            ?: return rejected("Feature artifact is missing or failed integrity verification.")
        if (artifact.artifactId != request.artifactId ||
            FeatureArtifactCodec.validate(artifact) != null
        ) return rejected("Feature artifact identity or digest validation failed.")
        if (artifact.productId != request.expectedProductId) {
            return rejected("Feature artifact belongs to another product.")
        }
        val snapshot = snapshotStore.read(artifact.sourceSnapshotId)
            ?: return rejected("Feature source dataset snapshot is missing or corrupt.")
        if (snapshot.productId != artifact.productId ||
            snapshot.poolId != artifact.poolId ||
            snapshot.drawSlot != artifact.drawSlot ||
            snapshot.cutoffAt != artifact.cutoffAt ||
            snapshot.historyFingerprint != artifact.sourceHistoryFingerprint
        ) return rejected("Feature artifact metadata does not match its source snapshot.")
        val dataset = runCatching { FeatureDatasetCodec.decode(artifact.payloadBytes()) }
            .getOrElse { error -> return rejected(error.message ?: "Feature dataset decoding failed.") }
        val validation = FeatureDatasetCodec.validateAgainst(snapshot, dataset)
        if (validation != null) return rejected(validation)
        if (dataset.schema.schemaId != request.expectedSchemaId ||
            dataset.schema.schemaVersion != artifact.featureSchemaVersion
        ) return rejected("Feature artifact schema does not match the expected model input contract.")
        if (dataset.semanticCatalogId != artifact.semanticCatalogId) {
            return rejected("Feature artifact semantic Catalog lineage does not match its embedded dataset.")
        }
        if (request.expectedCatalogId != null &&
            (request.expectedCatalogId != dataset.semanticCatalogId ||
                request.expectedCatalogId != artifact.semanticCatalogId)
        ) return rejected("Feature artifact does not match the expected semantic Catalog ID.")
        val trainingDataset = runCatching {
            FeatureDatasetCodec.canonicalizeForTraining(snapshot, dataset)
        }.getOrElse { error ->
            return rejected(
                error.message ?: "Feature Dataset could not be canonicalized for Training."
            )
        }
        return ReadValidatedFeatureDatasetResult.VALID(artifact, trainingDataset)
    }

    private fun rejected(reason: String) = ReadValidatedFeatureDatasetResult.REJECTED(reason)
}
