package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

/**
 * Semantic metadata for one ordered FeatureSchema field.
 *
 * This contract describes a feature; it deliberately does not calculate it.
 * No production catalog entries are registered until their definitions and
 * approval evidence are supplied independently.
 */
data class FeatureSemanticDefinition(
    val fieldId: String,
    val displayName: String,
    val description: String,
    val formulaId: String,
    val formulaVersion: String,
    val formulaExpression: String,
    val valueType: FeatureSemanticValueType,
    val unit: String,
    val sourcePolicy: FeatureSemanticSourcePolicy,
    val lookback: FeatureLookbackWindow,
    val cutoffPolicy: FeatureCutoffPolicy,
    val missingValuePolicy: FeatureMissingValuePolicy,
    val minimumInclusive: Double? = null,
    val maximumInclusive: Double? = null,
    val approvalStatus: FeatureDefinitionApproval = FeatureDefinitionApproval.DRAFT,
    val approvalReference: String? = null,
    val approvedBy: String? = null,
    val approvedAt: Instant? = null
)

enum class FeatureSemanticValueType {
    FLOAT64
}

enum class FeatureSemanticSourcePolicy {
    VERIFIED_CANONICAL_SNAPSHOT_DRAWS
}

enum class FeatureCutoffPolicy {
    /** Legacy metadata retained for decoding; new builders must not use timestamp ordering. */
    SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
    /** Current policy: every source draw has a natural ID strictly below its target ID. */
    SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET
}

enum class FeatureMissingValuePolicy {
    REJECT_SAMPLE
}

enum class FeatureDefinitionApproval {
    DRAFT,
    APPROVED
}

enum class FeatureLookbackDurationUnit {
    HOURS,
    DAYS,
    WEEKS,
    MONTHS
}

sealed interface FeatureLookbackWindow {
    data class DrawCount(val count: Int) : FeatureLookbackWindow
    data class CalendarDuration(
        val amount: Long,
        val unit: FeatureLookbackDurationUnit
    ) : FeatureLookbackWindow
    /** All source draws in this exact snapshot strictly before the target draw. */
    data object AllAvailablePriorHistory : FeatureLookbackWindow
}

/**
 * Product/slot-scoped semantic catalog tied to one exact storage schema.
 * Catalog identity includes ordered field semantics and approval metadata.
 */
class FeatureSemanticCatalog internal constructor(
    val catalogId: String,
    val catalogVersion: String,
    val schemaId: String,
    definitions: List<FeatureSemanticDefinition>,
    internal val formatVersion: Int
) {
    val definitions: List<FeatureSemanticDefinition> = definitions.toList()
}

/**
 * Versioned, deterministic metadata contract for P3.1.
 *
 * This codec only validates and fingerprints definitions. It does not persist
 * them, generate feature values, or make a DRAFT catalog eligible for building.
 */
object FeatureSemanticCatalogCodec {
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val FIELD_ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
    private val TOKEN = Regex("[A-Za-z][A-Za-z0-9._-]{0,63}")
    private const val MAX_DEFINITIONS = FeatureSchemaCodec.MAX_FEATURE_FIELDS
    private const val CATALOG_MAGIC = 0x4C544643
    private const val CATALOG_FORMAT_VERSION = 2
    const val MAX_CATALOG_BYTES = 8 * 1024 * 1024

    fun create(
        schema: FeatureSchemaDefinition,
        catalogVersion: String,
        definitions: List<FeatureSemanticDefinition>
    ): FeatureSemanticCatalog {
        validateContent(schema, catalogVersion, definitions)?.let { error(it) }
        val id = sha256(encodeContent(catalogVersion, schema.schemaId, definitions))
        return FeatureSemanticCatalog(id, catalogVersion, schema.schemaId, definitions, CATALOG_FORMAT_VERSION)
    }

    fun validate(
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog
    ): String? {
        if (!catalog.catalogId.matches(SHA256)) return "Feature semantic catalog ID is malformed."
        if (catalog.schemaId != schema.schemaId) {
            return "Feature semantic catalog is bound to a different storage schema."
        }
        if (catalog.formatVersion !in 1..CATALOG_FORMAT_VERSION) {
            return "Feature semantic catalog format is unsupported."
        }
        if (catalog.formatVersion == 1 &&
            catalog.definitions.any { it.lookback == FeatureLookbackWindow.AllAvailablePriorHistory }
        ) return "Legacy catalog format cannot encode expanding prior-history windows."
        validateContent(schema, catalog.catalogVersion, catalog.definitions)?.let { return it }
        val expected = sha256(
            encodeContent(catalog.catalogVersion, catalog.schemaId, catalog.definitions, catalog.formatVersion)
        )
        if (catalog.catalogId != expected) {
            return "Feature semantic catalog ID does not match its metadata."
        }
        return null
    }

    /** Canonical, integrity-checked bytes for durable catalog storage. */
    fun encode(schema: FeatureSchemaDefinition, catalog: FeatureSemanticCatalog): ByteArray {
        validate(schema, catalog)?.let { error(it) }
        return encodeContent(catalog.catalogVersion, catalog.schemaId, catalog.definitions, catalog.formatVersion)
    }

    /** Decodes only the exact schema-bound, canonical catalog encoding. */
    fun decode(schema: FeatureSchemaDefinition, bytes: ByteArray): FeatureSemanticCatalog {
        require(bytes.isNotEmpty() && bytes.size <= MAX_CATALOG_BYTES) {
            "Feature semantic catalog file size is invalid."
        }
        val catalog = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == CATALOG_MAGIC) {
                "Feature semantic catalog magic is invalid."
            }
            val formatVersion = input.readInt()
            require(formatVersion in 1..CATALOG_FORMAT_VERSION) {
                "Feature semantic catalog format is unsupported."
            }
            val catalogVersion = input.readUTF()
            val schemaId = input.readUTF()
            require(schemaId == schema.schemaId) {
                "Feature semantic catalog is bound to a different schema."
            }
            val count = input.readInt()
            require(count in 1..MAX_DEFINITIONS) {
                "Feature semantic definition count is invalid."
            }
            val definitions = List(count) {
                val fieldId = input.readUTF()
                val displayName = input.readUTF()
                val description = input.readUTF()
                val formulaId = input.readUTF()
                val formulaVersion = input.readUTF()
                val formulaExpression = input.readUTF()
                val valueType = FeatureSemanticValueType.valueOf(input.readUTF())
                val unit = input.readUTF()
                val sourcePolicy = FeatureSemanticSourcePolicy.valueOf(input.readUTF())
                val lookback = when (input.readUnsignedByte()) {
                    1 -> FeatureLookbackWindow.DrawCount(input.readInt())
                    2 -> FeatureLookbackWindow.CalendarDuration(
                        input.readLong(),
                        FeatureLookbackDurationUnit.valueOf(input.readUTF())
                    )
                    3 -> {
                        require(formatVersion >= 2) {
                            "Expanding prior-history lookback requires catalog format v2."
                        }
                        FeatureLookbackWindow.AllAvailablePriorHistory
                    }
                    else -> error("Feature semantic lookback encoding is invalid.")
                }
                val cutoffPolicy = FeatureCutoffPolicy.valueOf(input.readUTF())
                val missingPolicy = FeatureMissingValuePolicy.valueOf(input.readUTF())
                val minimum = readOptionalDouble(input)
                val maximum = readOptionalDouble(input)
                val approvalStatus = FeatureDefinitionApproval.valueOf(input.readUTF())
                val approvalReference = readOptionalString(input)
                val approvedBy = readOptionalString(input)
                val approvedAt = if (input.readBoolean()) {
                    Instant.ofEpochMilli(input.readLong())
                } else {
                    null
                }
                FeatureSemanticDefinition(
                    fieldId = fieldId,
                    displayName = displayName,
                    description = description,
                    formulaId = formulaId,
                    formulaVersion = formulaVersion,
                    formulaExpression = formulaExpression,
                    valueType = valueType,
                    unit = unit,
                    sourcePolicy = sourcePolicy,
                    lookback = lookback,
                    cutoffPolicy = cutoffPolicy,
                    missingValuePolicy = missingPolicy,
                    minimumInclusive = minimum,
                    maximumInclusive = maximum,
                    approvalStatus = approvalStatus,
                    approvalReference = approvalReference,
                    approvedBy = approvedBy,
                    approvedAt = approvedAt
                )
            }
            require(input.read() == -1) {
                "Trailing bytes in feature semantic catalog."
            }
            val id = sha256(encodeContent(catalogVersion, schemaId, definitions, formatVersion))
            FeatureSemanticCatalog(id, catalogVersion, schemaId, definitions, formatVersion)
        }
        validate(schema, catalog)?.let { error(it) }
        require(encode(schema, catalog).contentEquals(bytes)) {
            "Feature semantic catalog encoding is not canonical."
        }
        return catalog
    }

    private fun readOptionalDouble(input: DataInputStream): Double? =
        if (input.readBoolean()) Double.fromBits(input.readLong()) else null

    private fun readOptionalString(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null

    /**
     * Only a complete, integrity-valid catalog with approval evidence on every
     * field may be used by a future builder. No builder is connected by P3.1.
     */
    fun isApprovedForBuild(
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog
    ): Boolean =
        validate(schema, catalog) == null &&
            catalog.definitions.all { it.approvalStatus == FeatureDefinitionApproval.APPROVED }

    private fun validateContent(
        schema: FeatureSchemaDefinition,
        catalogVersion: String,
        definitions: List<FeatureSemanticDefinition>
    ): String? {
        FeatureSchemaCodec.validate(schema)?.let { return "Feature storage schema is invalid: $it" }
        if (!catalogVersion.matches(VERSION)) return "Feature semantic catalog version is malformed."
        if (definitions.isEmpty() || definitions.size > MAX_DEFINITIONS) {
            return "Feature semantic catalog definition count is invalid."
        }
        val schemaFieldIds = schema.fields.map { it.fieldId }
        val definitionFieldIds = definitions.map { it.fieldId }
        if (definitionFieldIds != schemaFieldIds) {
            return "Feature semantic definitions must exactly match storage schema fields in order."
        }
        if (definitionFieldIds.distinct().size != definitionFieldIds.size ||
            definitionFieldIds.any { !it.matches(FIELD_ID) }
        ) return "Feature semantic catalog contains duplicate or invalid field identities."

        definitions.forEach { definition ->
            validateDefinition(definition)?.let { return it }
        }
        return null
    }

    private fun validateDefinition(definition: FeatureSemanticDefinition): String? {
        if (definition.displayName.isBlank() || definition.displayName.length > 120) {
            return "Feature display name is missing or oversized."
        }
        if (definition.description.isBlank() || definition.description.length > 1_024) {
            return "Feature semantic description is missing or oversized."
        }
        if (!definition.formulaId.matches(TOKEN) || !definition.formulaVersion.matches(VERSION)) {
            return "Feature formula identity or version is malformed."
        }
        if (definition.formulaExpression.isBlank() || definition.formulaExpression.length > 2_048) {
            return "Feature formula expression is missing or oversized."
        }
        if (!definition.unit.matches(TOKEN)) return "Feature unit is missing or malformed."
        when (val lookback = definition.lookback) {
            is FeatureLookbackWindow.DrawCount ->
                if (lookback.count !in 1..1_000_000) return "Feature draw-count lookback is invalid."
            is FeatureLookbackWindow.CalendarDuration ->
                if (lookback.amount <= 0L) return "Feature calendar-duration lookback is invalid."
            FeatureLookbackWindow.AllAvailablePriorHistory -> Unit
        }
        val minimum = definition.minimumInclusive
        val maximum = definition.maximumInclusive
        if (minimum != null && !minimum.isFinite()) return "Feature minimum range is not finite."
        if (maximum != null && !maximum.isFinite()) return "Feature maximum range is not finite."
        if (minimum != null && maximum != null && minimum > maximum) {
            return "Feature minimum range exceeds its maximum."
        }
        when (definition.approvalStatus) {
            FeatureDefinitionApproval.DRAFT -> {
                if (definition.approvalReference != null ||
                    definition.approvedBy != null ||
                    definition.approvedAt != null
                ) return "Draft feature definitions cannot carry approval evidence."
            }
            FeatureDefinitionApproval.APPROVED -> {
                if (definition.approvalReference.isNullOrBlank() ||
                    definition.approvedBy.isNullOrBlank() ||
                    definition.approvedAt == null
                ) return "Approved feature definitions require reference, reviewer and timestamp."
                if (definition.approvalReference.length > 256 || definition.approvedBy.length > 128) {
                    return "Feature approval evidence metadata is oversized."
                }
                if (definition.approvedAt.nano % 1_000_000 != 0) {
                    return "Feature approval timestamp must use exact millisecond precision."
                }
            }
        }
        return null
    }

    private fun encodeContent(
        catalogVersion: String,
        schemaId: String,
        definitions: List<FeatureSemanticDefinition>,
        formatVersion: Int = CATALOG_FORMAT_VERSION
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(0x4C544643) // LTFC
            output.writeInt(formatVersion)
            output.writeUTF(catalogVersion)
            output.writeUTF(schemaId)
            output.writeInt(definitions.size)
            definitions.forEach { definition ->
                output.writeUTF(definition.fieldId)
                output.writeUTF(definition.displayName)
                output.writeUTF(definition.description)
                output.writeUTF(definition.formulaId)
                output.writeUTF(definition.formulaVersion)
                output.writeUTF(definition.formulaExpression)
                output.writeUTF(definition.valueType.name)
                output.writeUTF(definition.unit)
                output.writeUTF(definition.sourcePolicy.name)
                when (val lookback = definition.lookback) {
                    is FeatureLookbackWindow.DrawCount -> {
                        output.writeByte(1)
                        output.writeInt(lookback.count)
                    }
                    is FeatureLookbackWindow.CalendarDuration -> {
                        output.writeByte(2)
                        output.writeLong(lookback.amount)
                        output.writeUTF(lookback.unit.name)
                    }
                    FeatureLookbackWindow.AllAvailablePriorHistory -> {
                        require(formatVersion >= 2) {
                            "Expanding prior-history lookback requires catalog format v2."
                        }
                        output.writeByte(3)
                    }
                }
                output.writeUTF(definition.cutoffPolicy.name)
                output.writeUTF(definition.missingValuePolicy.name)
                writeOptionalDouble(output, definition.minimumInclusive)
                writeOptionalDouble(output, definition.maximumInclusive)
                output.writeUTF(definition.approvalStatus.name)
                writeOptionalString(output, definition.approvalReference)
                writeOptionalString(output, definition.approvedBy)
                output.writeBoolean(definition.approvedAt != null)
                definition.approvedAt?.let { output.writeLong(it.toEpochMilli()) }
            }
        }
    }.toByteArray()

    private fun writeOptionalDouble(output: DataOutputStream, value: Double?) {
        output.writeBoolean(value != null)
        value?.let { output.writeLong(java.lang.Double.doubleToLongBits(it)) }
    }

    private fun writeOptionalString(output: DataOutputStream, value: String?) {
        output.writeBoolean(value != null)
        value?.let(output::writeUTF)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** Persistence boundary for immutable, schema-bound feature semantic catalogs. */
interface FeatureSemanticCatalogStore {
    fun append(
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog
    ): FeatureSemanticCatalogWriteResult

    fun read(
        schema: FeatureSchemaDefinition,
        catalogId: String
    ): FeatureSemanticCatalog?
    fun listCatalogIds(): List<String>
}

sealed interface FeatureSemanticCatalogWriteResult {
    data object INSERTED : FeatureSemanticCatalogWriteResult
    data object ALREADY_IDENTICAL : FeatureSemanticCatalogWriteResult
    data class REJECTED(val reason: String) : FeatureSemanticCatalogWriteResult
}
