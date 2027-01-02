package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import com.lotosi.app.data.PrimarySource
import java.security.MessageDigest
import java.time.Instant

/**
 * One canonical, source-verified draw captured by a dataset snapshot.
 * Evidence values are immutable evidence-store record IDs, not raw-result hashes.
 */
data class DatasetSnapshotDraw(
    val identity: DrawIdentity,
    val payload: LotteryResultPayload,
    val evidenceRecordIdsBySource: Map<String, String>
)

/**
 * Immutable training input boundary. The snapshot ID addresses the exact
 * serialized snapshot; historyFingerprint addresses the ordered draw/evidence
 * contents independent of the requested cutoff timestamp.
 */
data class DatasetSnapshot(
    val snapshotId: String,
    val historyFingerprint: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val cutoffAt: Instant,
    val draws: List<DatasetSnapshotDraw>
)

sealed interface DatasetSnapshotWriteResult {
    data object INSERTED : DatasetSnapshotWriteResult
    data object ALREADY_IDENTICAL : DatasetSnapshotWriteResult
    data class REJECTED(val reason: String) : DatasetSnapshotWriteResult
}

interface DatasetSnapshotStore {
    fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult
    fun read(snapshotId: String): DatasetSnapshot?
}

sealed interface DatasetSnapshotCreateResult {
    data class CREATED(
        val snapshot: DatasetSnapshot,
        val persistence: DatasetSnapshotWriteResult
    ) : DatasetSnapshotCreateResult

    data class REJECTED(val reason: String) : DatasetSnapshotCreateResult
}

data class CreateDatasetSnapshotRequest(
    val productId: String,
    /** Evidence/provenance as-of time only; never used to order or select draw history. */
    val cutoffAt: Instant,
    /** Null selects the product's single training stream. Lotto always resolves to ALL_SESSIONS. */
    val drawSlot: String? = null,
    /** Natural provider-issued upper ID boundary. Null selects the largest canonical ID. */
    val throughDrawId: String? = null
)

/**
 * Dataset/model scope is not the same as an individual draw's identity.
 * Lotto keeps DAY_13 and NIGHT_21 on every canonical draw row, but both belong
 * to one shared training snapshot, feature schema and AI_LOTTO model stream.
 */
object DatasetSnapshotScope {
    const val ALL_SESSIONS = "ALL_SESSIONS"
    private const val LOTTO_PRODUCT_ID = "LOTTO_5_35"

    fun isUnifiedLotto(productId: String, scope: String): Boolean =
        productId == LOTTO_PRODUCT_ID && scope == ALL_SESSIONS

    fun acceptsDrawSlot(productId: String, scope: String, actualSlot: String): Boolean {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId } ?: return false
        val configured = product.drawSlots.any { it.slotId == actualSlot }
        return configured && (isUnifiedLotto(productId, scope) || scope == actualSlot)
    }

    /** Returns the one model-training scope for a verified target draw, or null for an invalid slot. */
    fun trainingScope(productId: String, targetDrawSlot: String): String? {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId } ?: return null
        if (product.drawSlots.none { it.slotId == targetDrawSlot }) return null
        return if (productId == LOTTO_PRODUCT_ID) ALL_SESSIONS else targetDrawSlot
    }
}

/**
 * Single canonical encoding for reproducible content fingerprints and durable
 * storage. All maps are sorted before encoding; draw order is canonical
 * ascending natural draw-ID order. Date/time values remain provenance metadata
 * and are never used to establish the history sequence.
 */
object DatasetSnapshotCodec {
    private const val SNAPSHOT_MAGIC = 0x4C4F5453
    private const val HISTORY_MAGIC = 0x4C4F5448
    private const val FORMAT_VERSION = 1
    const val MAX_DRAW_COUNT = 100_000
    const val MAX_SNAPSHOT_BYTES = 64 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")

    fun create(
        productId: String,
        poolId: String,
        drawSlot: String,
        cutoffAt: Instant,
        draws: List<DatasetSnapshotDraw>
    ): DatasetSnapshot {
        val immutableDraws = draws.map { draw ->
            val payload = when (val original = draw.payload) {
                is LotteryResultPayload.NumberDraw -> original.copy(mainNumbers = original.mainNumbers.toList())
                is LotteryResultPayload.ThreeDigitDraw -> original.copy(
                    prizeGroups = original.prizeGroups.toSortedMap().mapValues { (_, values) -> values.toList() }
                )
            }
            draw.copy(
                // Normalize provider input, including a display-only # prefix,
                // before any snapshot selection, validation or persistence.
                identity = draw.identity.canonicalized(),
                payload = payload,
                evidenceRecordIdsBySource = draw.evidenceRecordIdsBySource.toSortedMap()
            )
        }
        validateContent(productId, poolId, drawSlot, cutoffAt, immutableDraws)?.let { error(it) }
        val fingerprint = sha256(encodeHistory(productId, poolId, drawSlot, immutableDraws))
        val snapshotBytes = encodeSnapshotPayload(productId, poolId, drawSlot, cutoffAt, fingerprint, immutableDraws)
        return DatasetSnapshot(
            snapshotId = sha256(snapshotBytes),
            historyFingerprint = fingerprint,
            productId = productId,
            poolId = poolId,
            drawSlot = drawSlot,
            cutoffAt = cutoffAt,
            draws = immutableDraws.toList()
        )
    }

    fun validate(snapshot: DatasetSnapshot): String? {
        validateContent(snapshot.productId, snapshot.poolId, snapshot.drawSlot, snapshot.cutoffAt, snapshot.draws)?.let {
            return it
        }
        if (!snapshot.historyFingerprint.matches(SHA256)) {
            return "Dataset snapshot history fingerprint is malformed."
        }
        if (!snapshot.snapshotId.matches(SHA256)) {
            return "Dataset snapshot ID is malformed."
        }
        val expectedFingerprint = sha256(
            encodeHistory(snapshot.productId, snapshot.poolId, snapshot.drawSlot, snapshot.draws)
        )
        if (snapshot.historyFingerprint != expectedFingerprint) {
            return "Dataset snapshot history fingerprint does not match its draw content."
        }
        val expectedId = sha256(
            encodeSnapshotPayload(
                snapshot.productId,
                snapshot.poolId,
                snapshot.drawSlot,
                snapshot.cutoffAt,
                snapshot.historyFingerprint,
                snapshot.draws
            )
        )
        if (snapshot.snapshotId != expectedId) {
            return "Dataset snapshot ID does not match its immutable content."
        }
        return null
    }

    fun encode(snapshot: DatasetSnapshot): ByteArray {
        validate(snapshot)?.let { error(it) }
        return encodeSnapshotPayload(
            snapshot.productId,
            snapshot.poolId,
            snapshot.drawSlot,
            snapshot.cutoffAt,
            snapshot.historyFingerprint,
            snapshot.draws
        )
    }

    fun decode(bytes: ByteArray): DatasetSnapshot {
        require(bytes.isNotEmpty() && bytes.size <= MAX_SNAPSHOT_BYTES) {
            "Dataset snapshot file size is invalid."
        }
        val decoded = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == SNAPSHOT_MAGIC) { "Dataset snapshot magic is invalid." }
            require(input.readInt() == FORMAT_VERSION) { "Dataset snapshot version is unsupported." }
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val cutoffAt = Instant.ofEpochMilli(input.readLong())
            val storedFingerprint = input.readUTF()
            val count = input.readInt()
            require(count in 1..MAX_DRAW_COUNT) { "Dataset snapshot draw count is invalid." }
            val draws = List(count) { readDraw(input) }
            require(input.read() == -1) { "Trailing bytes in dataset snapshot." }
            val hasLegacyDrawIdPadding = draws.any { draw ->
                draw.identity.drawId != DrawIdSequenceAuditor.canonicalDrawId(draw.identity.drawId)
            }
            if (!hasLegacyDrawIdPadding) {
                create(productId, poolId, drawSlot, cutoffAt, draws).also {
                    require(it.historyFingerprint == storedFingerprint) {
                        "Dataset snapshot history fingerprint failed verification."
                    }
                    require(encode(it).contentEquals(bytes)) {
                        "Dataset snapshot encoding is not canonical."
                    }
                }
            } else {
                // Backward-compatible read of immutable pre-contract snapshots.
                // Verify their exact original bytes/fingerprint and retain the old
                // content address. The next newly-created snapshot is canonical;
                // downstream training adapters canonicalize these legacy identities.
                val legacyFingerprint = sha256(encodeHistory(productId, poolId, drawSlot, draws))
                require(legacyFingerprint == storedFingerprint) {
                    "Legacy dataset snapshot history fingerprint failed verification."
                }
                val legacy = DatasetSnapshot(
                    snapshotId = sha256(encodeSnapshotPayload(
                        productId, poolId, drawSlot, cutoffAt, storedFingerprint, draws
                    )),
                    historyFingerprint = storedFingerprint,
                    productId = productId,
                    poolId = poolId,
                    drawSlot = drawSlot,
                    cutoffAt = cutoffAt,
                    draws = draws.toList()
                )
                require(encode(legacy).contentEquals(bytes)) {
                    "Legacy dataset snapshot bytes are not canonical for their original format."
                }
                legacy
            }
        }
        return decoded
    }

    private fun validateContent(
        productId: String,
        poolId: String,
        drawSlot: String,
        cutoffAt: Instant,
        draws: List<DatasetSnapshotDraw>
    ): String? {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return "Dataset snapshot product is unknown or not implemented."
        val expectedPool = LotteryDataPool.forProduct(productId)
            ?: return "Dataset snapshot product has no configured logical pool."
        if (poolId != expectedPool.poolId) return "Dataset snapshot pool does not match its product."
        val validScope = DatasetSnapshotScope.isUnifiedLotto(productId, drawSlot) ||
            product.drawSlots.any { it.slotId == drawSlot }
        if (drawSlot.isBlank() || !validScope) {
            return "Dataset snapshot scope is not configured for its product."
        }
        if (cutoffAt.nano % 1_000_000 != 0) {
            return "Dataset snapshot cutoff must use exact millisecond precision."
        }
        if (draws.any { it.identity.drawAt.isAfter(cutoffAt) }) {
            return "Dataset snapshot contains a draw after its immutable cutoff."
        }
        if (draws.isEmpty() || draws.size > MAX_DRAW_COUNT) {
            return "Dataset snapshot must contain between 1 and $MAX_DRAW_COUNT draws."
        }
        if (draws.any { !DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }) {
            return "Dataset snapshot contains a non-natural provider draw ID."
        }
        val comparator = drawComparator()
        if (draws != draws.sortedWith(comparator)) {
            return "Dataset snapshot draws are not in canonical ascending draw-ID order."
        }
        if (draws.map { it.identity.drawId.toBigInteger() }.distinct().size != draws.size) {
            return "Dataset snapshot contains duplicate numeric natural Draw IDs."
        }
        if (draws.map { it.identity }.distinct().size != draws.size) {
            return "Dataset snapshot contains duplicate draw identities."
        }
        for (draw in draws) {
            if (draw.identity.productId != product.productId || draw.payload.productId != product.productId) {
                return "Dataset snapshot contains a draw from another product."
            }
            if (!DatasetSnapshotScope.acceptsDrawSlot(product.productId, drawSlot, draw.identity.drawSlot)) {
                return "Dataset snapshot contains a draw outside its declared product/training scope."
            }
            when (val integrity = CanonicalDrawHistoryIntegrityValidator.validate(
                identity = draw.identity,
                poolId = poolId,
                payload = draw.payload,
                verificationStatus = VerificationStatus.TRUE.name,
                evidenceSha256BySource = draw.evidenceRecordIdsBySource
            )) {
                CanonicalDrawHistoryIntegrity.Valid -> Unit
                is CanonicalDrawHistoryIntegrity.Invalid ->
                    return "Dataset snapshot draw failed canonical integrity: ${integrity.reason}"
            }
        }
        return null
    }

    private fun drawComparator(): Comparator<DatasetSnapshotDraw> =
        Comparator { first, second ->
            val idOrder = DrawIdSequenceAuditor.compareNaturalDrawIds(
                first.identity.drawId,
                second.identity.drawId
            )
            if (idOrder != 0) {
                idOrder
            } else {
                compareValuesBy(
                    first,
                    second,
                    { it.identity.productId },
                    { it.identity.drawSlot },
                    { it.identity.drawAt }
                )
            }
        }

    private fun encodeHistory(
        productId: String,
        poolId: String,
        drawSlot: String,
        draws: List<DatasetSnapshotDraw>
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(HISTORY_MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(productId)
            output.writeUTF(poolId)
            output.writeUTF(drawSlot)
            output.writeInt(draws.size)
            draws.forEach { writeDraw(output, it) }
        }
    }.toByteArray()

    private fun encodeSnapshotPayload(
        productId: String,
        poolId: String,
        drawSlot: String,
        cutoffAt: Instant,
        historyFingerprint: String,
        draws: List<DatasetSnapshotDraw>
    ): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(SNAPSHOT_MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(productId)
            output.writeUTF(poolId)
            output.writeUTF(drawSlot)
            output.writeLong(cutoffAt.toEpochMilli())
            output.writeUTF(historyFingerprint)
            output.writeInt(draws.size)
            draws.forEach { writeDraw(output, it) }
        }
    }.toByteArray()

    private fun writeDraw(output: DataOutputStream, draw: DatasetSnapshotDraw) {
        output.writeUTF(draw.identity.productId)
        output.writeUTF(draw.identity.drawId)
        output.writeLong(draw.identity.drawAt.toEpochMilli())
        output.writeUTF(draw.identity.drawSlot)
        when (val payload = draw.payload) {
            is LotteryResultPayload.NumberDraw -> {
                output.writeByte(1)
                output.writeUTF(payload.productId)
                output.writeInt(payload.mainNumbers.size)
                payload.mainNumbers.forEach(output::writeUTF)
                output.writeBoolean(payload.specialNumber != null)
                payload.specialNumber?.let(output::writeUTF)
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                output.writeByte(2)
                output.writeUTF(payload.productId)
                val groups = payload.prizeGroups.toSortedMap()
                output.writeInt(groups.size)
                groups.forEach { (prize, values) ->
                    output.writeUTF(prize)
                    output.writeInt(values.size)
                    values.forEach(output::writeUTF)
                }
            }
        }
        val evidence = draw.evidenceRecordIdsBySource.toSortedMap()
        output.writeInt(evidence.size)
        evidence.forEach { (source, recordId) ->
            output.writeUTF(source)
            output.writeUTF(recordId)
        }
    }

    private fun readDraw(input: DataInputStream): DatasetSnapshotDraw {
        val productId = input.readUTF()
        val drawId = input.readUTF()
        val drawAt = Instant.ofEpochMilli(input.readLong())
        val drawSlot = input.readUTF()
        val identity = DrawIdentity(productId, drawId, drawAt, drawSlot)
        val payloadKind = input.readUnsignedByte()
        val payloadProductId = input.readUTF()
        val payload = when (payloadKind) {
            1 -> {
                val count = input.readInt()
                require(count in 1..10) { "Snapshot main-number count is invalid." }
                val main = List(count) { input.readUTF() }
                val special = if (input.readBoolean()) input.readUTF() else null
                LotteryResultPayload.NumberDraw(payloadProductId, main, special)
            }
            2 -> {
                val groupCount = input.readInt()
                require(groupCount in 1..500) { "Snapshot 3D prize-group count is invalid." }
                val groups = linkedMapOf<String, List<String>>()
                repeat(groupCount) {
                    val name = input.readUTF()
                    val valueCount = input.readInt()
                    require(valueCount in 1..2_000) { "Snapshot 3D prize-value count is invalid." }
                    require(groups.put(name, List(valueCount) { input.readUTF() }) == null) {
                        "Duplicate 3D prize group in snapshot."
                    }
                }
                LotteryResultPayload.ThreeDigitDraw(payloadProductId, groups)
            }
            else -> error("Unknown dataset snapshot payload kind.")
        }
        val evidenceCount = input.readInt()
        require(evidenceCount in 2..4) { "Snapshot evidence-source count must be between two and four." }
        val evidence = linkedMapOf<String, String>()
        repeat(evidenceCount) {
            val source = input.readUTF()
            val recordId = input.readUTF()
            require(evidence.put(source, recordId) == null) { "Duplicate evidence source in snapshot." }
        }
        return DatasetSnapshotDraw(identity, payload, evidence)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/**
 * Builds one product-specific immutable input snapshot from verified canonical
 * pool history. Every product contributes exactly 161 consecutive natural
 * provider Draw IDs, selected backwards from the upper ID boundary.
 * Dates and timestamps do not determine which draw rows enter the window.
 */
interface DatasetSnapshotCreator {
    fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult
}

class CreateDatasetSnapshotUseCase(
    private val historyReader: CanonicalDrawHistoryReader,
    private val evidenceStore: SourceEvidenceStore,
    private val snapshotStore: DatasetSnapshotStore,
    private val poolHistoryReader: ReadCanonicalPoolHistoryUseCase =
        ReadCanonicalPoolHistoryUseCase(historyReader),
    private val globalSupervisor: LOTOSIGlobalSupervisor = LOTOSIGlobalSupervisor()
) : DatasetSnapshotCreator {
    override fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult {
        val product = LotteryProduct.entries.singleOrNull { it.productId == request.productId }
            ?: return rejected("Snapshot product is unknown or not implemented.")
        val pool = LotteryDataPool.forProduct(product.productId)
            ?: return rejected("Snapshot product has no configured data pool.")
        val configuredSlots = product.drawSlots.map { it.slotId }
        val drawSlot = if (product.productId == "LOTTO_5_35") {
            if (request.drawSlot != null && request.drawSlot != DatasetSnapshotScope.ALL_SESSIONS) {
                return rejected("LOTTO_5_35 has one shared training stream; session-specific snapshots are not allowed.")
            }
            DatasetSnapshotScope.ALL_SESSIONS
        } else {
            request.drawSlot ?: configuredSlots.singleOrNull()
                ?: return rejected("This product has multiple draw slots; snapshot creation must specify one slot.")
        }
        if (!DatasetSnapshotScope.isUnifiedLotto(product.productId, drawSlot) &&
            drawSlot !in configuredSlots
        ) {
            return rejected("Requested dataset scope is not configured for this product.")
        }
        val historyQueryDrawSlot = if (
            DatasetSnapshotScope.isUnifiedLotto(product.productId, drawSlot)
        ) null else drawSlot

        // Read the complete canonical product stream. Do not filter by drawAt,
        // date or elapsed time: the provider-issued draw ID selects the window.
        // cutoffAt is retained solely to validate the time provenance of the
        // immutable raw evidence used to reproduce each source quorum.
        val queryResult = poolHistoryReader.execute(
            CanonicalPoolHistoryQuery(
                poolId = pool.poolId,
                drawSlot = historyQueryDrawSlot
            )
        )
        val poolRows = when (queryResult) {
            is CanonicalPoolHistoryQueryResult.Rejected -> return rejected(queryResult.reason)
            is CanonicalPoolHistoryQueryResult.Success -> queryResult.records
        }
        val productRows = poolRows.filter { it.identity.productId == product.productId }
        if (productRows.isEmpty()) {
            return rejected("No verified canonical history exists for this product at the requested cutoff.")
        }
        if (productRows.any { !DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }) {
            return rejected("Canonical history contains a non-natural provider draw ID.")
        }


        val throughDrawId = request.throughDrawId?.let { suppliedId ->
            val requestedId = DrawIdSequenceAuditor.parseDrawIdInput(suppliedId)
                ?: return rejected("Snapshot throughDrawId must be an official mã kỳ in #xxxxx form.")
            val requestedNumericId = requestedId.toBigInteger()
            val exists = productRows.any {
                DrawIdSequenceAuditor.compareNaturalDrawIds(it.identity.drawId, requestedId) == 0
            }
            if (!exists) {
                return rejected("Requested throughDrawId is not present in verified canonical history.")
            }
            requestedNumericId
        } ?: productRows.maxOfOrNull { it.identity.drawId.toBigInteger() }
            ?: return rejected("No natural draw IDs exist in canonical history.")
        val boundedProductRows = productRows.filter {
            it.identity.drawId.toBigInteger() <= throughDrawId
        }
        if (boundedProductRows.isEmpty()) {
            return rejected("No verified canonical draws exist at or below the requested draw-ID boundary.")
        }
        val candidateDraws = boundedProductRows.map { row ->
            DatasetSnapshotDraw(
                identity = row.identity,
                payload = row.payload,
                evidenceRecordIdsBySource = row.evidenceSha256BySource.toSortedMap()
            )
        }
        val inputWindow = TrainingHistoryWindowPolicy.selectInputWindow(
            productId = product.productId,
            draws = candidateDraws,
            asOf = request.cutoffAt
        )
        if (!inputWindow.ready) return rejected(inputWindow.reason)
        val selectedIdentities = inputWindow.selectedDraws.map { it.identity }
        // Canonical input-window IDs may be padded while immutable pre-contract
        // Canonical rows still contain provider formatting such as "1437".
        // Rebind by product-scoped official mã kỳ + independently validated
        // date/session metadata, never by raw string equality.
        val selectedRows = boundedProductRows.filter { row ->
            selectedIdentities.any { selected ->
                selected.identifiesSameScheduledDraw(row.identity)
            }
        }

        val expectedManagerId = globalSupervisor.managerIdFor(product.productId)
            ?: return rejected("Global supervisor has no manager for the requested snapshot product.")
        val expectedModelId = globalSupervisor.modelIdFor(product.productId)
            ?: return rejected("Global supervisor has no model route for the requested snapshot product.")

        for (row in selectedRows) {
            val route = globalSupervisor.route(row.identity)
                ?: return rejected(
                    "Global supervisor cannot route canonical draw " +
                        row.identity.productId + "/" + row.identity.drawId + "/" + row.identity.drawSlot + "."
                )
            if (route.supervisorId != LOTOSIGlobalSupervisor.SUPERVISOR_ID ||
                route.managerId != expectedManagerId ||
                route.modelId != expectedModelId ||
                route.productId != product.productId ||
                route.poolId != pool.poolId ||
                route.drawSlot != row.identity.drawSlot
            ) {
                return rejected(
                    "Global supervisor route differs from the canonical product, pool, model or draw-slot identity."
                )
            }
            val expectedResult = canonicalResult(row.payload)
            val observations = mutableListOf<SourceObservation>()
            for ((sourceId, recordId) in row.evidenceSha256BySource) {
                val source = PrimarySource.entries.singleOrNull {
                    it.name == sourceId && it in PrimarySource.ACTIVE_PRIMARY_SOURCES
                } ?: return rejected("Snapshot evidence references an inactive or unknown source.")
                val stored = evidenceStore.read(recordId)
                    ?: return rejected("Snapshot evidence is missing or failed immutable-store integrity verification.")
                val observation = stored.observation
                if (observation.source != source ||
                    !observation.identity.hasSameOfficialDrawId(row.identity) ||
                    observation.normalizedResult != expectedResult
                ) {
                    return rejected("Snapshot evidence metadata does not match its canonical draw.")
                }
                if (observation.retrievedAt.isBefore(row.identity.drawAt)) {
                    return rejected("Snapshot evidence chronology predates the draw.")
                }
                if (observation.retrievedAt.isAfter(request.cutoffAt)) {
                    return rejected("Snapshot evidence was retrieved after the requested cutoff.")
                }
                if (!observation.sha256.equals(sha256(stored.rawEvidence), ignoreCase = true)) {
                    return rejected("Snapshot raw evidence SHA-256 verification failed.")
                }
                observations += observation
            }
            if (!hasIndependentDrawMetadataQuorum(observations)) {
                return rejected("Snapshot evidence does not independently verify the draw date/session metadata.")
            }
            val verification = TwoOfThreeVerifier().verify(row.identity, observations)
            if (verification.status != VerificationStatus.TRUE ||
                verification.agreeingSources.map { it.name }.toSet() != row.evidenceSha256BySource.keys
            ) {
                return rejected("Snapshot evidence does not independently reproduce the exact-draw 2-of-4 quorum.")
            }
        }

        val draws = inputWindow.selectedDraws
        val snapshot = runCatching {
            DatasetSnapshotCodec.create(
                productId = product.productId,
                poolId = pool.poolId,
                drawSlot = drawSlot,
                cutoffAt = request.cutoffAt,
                draws = draws
            )
        }.getOrElse { error ->
            return rejected(error.message ?: "Dataset snapshot validation failed.")
        }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return rejected(historyWindow.reason)

        return when (val saved = snapshotStore.save(snapshot)) {
            DatasetSnapshotWriteResult.INSERTED,
            DatasetSnapshotWriteResult.ALREADY_IDENTICAL ->
                DatasetSnapshotCreateResult.CREATED(snapshot, saved)
            is DatasetSnapshotWriteResult.REJECTED -> rejected(saved.reason)
        }
    }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { (prize, values) -> "$prize:${values.joinToString(",")}" }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun rejected(reason: String) = DatasetSnapshotCreateResult.REJECTED(reason)
}


/**
 * Single metadata-quorum policy for every Canonical admission path.
 *
 * A source contributes one date/session vote only when all of its observations
 * for this exact product-scoped draw identity agree. VietVuDanh is result-only
 * for Lotto 5/35; for every other product it may contribute metadata normally.
 * This metadata gate is independent of the separate 2-of-4 result-agreement check.
 */
internal fun hasIndependentDrawMetadataQuorum(
    observations: Collection<SourceObservation>
): Boolean {
    val metadataBySource = observations
        .filter { it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES }
        .filterNot {
            it.source == PrimarySource.VIETVUDANH_GITHUB &&
                it.identity.productId == "LOTTO_5_35"
        }
        .groupBy { it.source }
        .mapNotNull { (source, rows) ->
            val keys = rows.map { observation ->
                Triple(
                    observation.identity.productId,
                    observation.identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate(),
                    observation.identity.drawSlot
                )
            }.distinct()
            keys.singleOrNull()?.let { key -> key to source }
        }
    return metadataBySource.groupBy({ it.first }, { it.second }).values.any { sources ->
        sources.distinct().size >= PrimarySource.MINIMUM_PRIMARY_QUORUM
    }
}
