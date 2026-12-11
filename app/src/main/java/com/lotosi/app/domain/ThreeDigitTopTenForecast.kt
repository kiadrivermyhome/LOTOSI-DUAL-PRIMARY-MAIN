package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ThreeDigitTopTenForecastScope(val actualSetKey: String) {
    V32_ALL_PRIZES("ALL_PRIZES_POOLED"),
    SPECIAL_ONLY("SPECIAL")
}

data class ThreeDigitRankedCode(
    val rank: Int,
    val code: String,
    val score: Double,
    val totalOccurrenceCount: Int,
    val recent30OccurrenceCount: Int?,
    val recent100OccurrenceCount: Int?,
    val recent300OccurrenceCount: Int?,
    val decayedWeight: Double?
)

data class ThreeDigitTopTenMethodReceipt(
    val methodId: String,
    val label: String,
    val completeRanking: List<ThreeDigitRankedCode>
) {
    val topTen: List<ThreeDigitRankedCode>
        get() = completeRanking.take(10)
}

data class ThreeDigitTopTenForecastContext(
    val runToken: String,
    val forecastCreatedAt: Instant,
    val targetDrawDate: LocalDate,
    val targetDrawId: String,
    val targetDrawAt: Instant,
    val modelVersion: String = "g3-shadow-model-v1",
    val scorePolicyVersion: String = "g3-top10-score-v1"
)

data class ThreeDigitTopTenSessionForecastContext(
    val runToken: String,
    val forecastCreatedAt: Instant,
    val targetSessionKey: ThreeDigitTargetSessionKey,
    val modelVersion: String = "g3-shadow-model-v1",
    val scorePolicyVersion: String = "g3-top10-score-v1"
)

data class ThreeDigitTopTenForecastReceiptRequest(
    val forecastRunId: String,
    val forecastCreatedAt: Instant,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawId: String?,
    val targetDrawAt: Instant?,
    val inputCutoffAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val scope: ThreeDigitTopTenForecastScope,
    /** V3.2 score blend gate; null for the independent SPECIAL-only contract. */
    val v32NonUniformAt05: Boolean?,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val trainingDrawCount: Int,
    val developmentTargetCount: Int,
    val developmentMethodHits: List<Int>,
    val adaptiveMethodWeights: List<Double>,
    val methods: List<ThreeDigitTopTenMethodReceipt>,
    val targetSessionKey: ThreeDigitTargetSessionKey? = null,
    val formatVersion: Int = 2
)

class ThreeDigitTopTenForecastReceipt internal constructor(
    val forecastRunId: String,
    val forecastCreatedAt: Instant,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawId: String?,
    val targetDrawAt: Instant?,
    val inputCutoffAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val scope: ThreeDigitTopTenForecastScope,
    val v32NonUniformAt05: Boolean?,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val trainingDrawCount: Int,
    val developmentTargetCount: Int,
    val developmentMethodHits: List<Int>,
    val adaptiveMethodWeights: List<Double>,
    methods: List<ThreeDigitTopTenMethodReceipt>,
    val receiptSha256: String,
    val targetSessionKey: ThreeDigitTargetSessionKey? = null,
    internal val formatVersion: Int = 2
) {
    val methods: List<ThreeDigitTopTenMethodReceipt> = methods.map { method ->
        method.copy(completeRanking = method.completeRanking.toList())
    }
}

sealed interface ThreeDigitTopTenForecastWriteResult {
    data object INSERTED : ThreeDigitTopTenForecastWriteResult
    data object ALREADY_IDENTICAL : ThreeDigitTopTenForecastWriteResult
    data class REJECTED(val reason: String) : ThreeDigitTopTenForecastWriteResult
}

sealed interface ThreeDigitTopTenForecastReadResult {
    data class Valid(val receipt: ThreeDigitTopTenForecastReceipt) : ThreeDigitTopTenForecastReadResult
    data class Invalid(val storageKey: String, val reason: String) : ThreeDigitTopTenForecastReadResult
}

interface ThreeDigitTopTenForecastStore {
    fun append(receipt: ThreeDigitTopTenForecastReceipt): ThreeDigitTopTenForecastWriteResult
    fun read(forecastRunId: String): ThreeDigitTopTenForecastReceipt?
    fun readAll(): List<ThreeDigitTopTenForecastReadResult>
}

/** Maps computed G3 SHADOW output to an immutable receipt without rescoring it. */
object ThreeDigitTopTenForecastFactory {
    fun fromSpecial(
        output: ThreeDigitProspectiveShadowOutput,
        context: ThreeDigitTopTenForecastContext
    ): ThreeDigitTopTenForecastReceipt {
        require(output.mode == "SHADOW") { "Only SHADOW G3 output can be frozen." }
        require(output.methods.all { it.candidates == it.completeRanking.take(10) }) {
            "SPECIAL Top-10 candidates differ from the frozen full ranking."
        }
        val methods = output.methods.map { method ->
            ThreeDigitTopTenMethodReceipt(
                methodId = method.methodId,
                label = method.legacyLabel,
                completeRanking = method.completeRanking.mapIndexed { index, candidate ->
                    ThreeDigitRankedCode(
                        index + 1, candidate.code, candidate.score,
                        candidate.totalOccurrenceCount, null,
                        candidate.recent100OccurrenceCount, null, null
                    )
                }
            )
        }
        return ThreeDigitTopTenForecastReceiptCodec.create(
            ThreeDigitTopTenForecastReceiptRequest(
                forecastRunId = forecastRunId(output.productId, ThreeDigitTopTenForecastScope.SPECIAL_ONLY, context.runToken),
                forecastCreatedAt = context.forecastCreatedAt,
                productId = output.productId,
                poolId = output.poolId,
                drawSlot = output.drawSlot,
                targetDrawDate = context.targetDrawDate,
                targetDrawId = context.targetDrawId,
                targetDrawAt = context.targetDrawAt,
                inputCutoffAt = output.inputCutoffAt,
                inputSnapshotId = output.inputSnapshotId,
                historyFingerprint = output.historyFingerprint,
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                v32NonUniformAt05 = null,
                predictorId = output.predictorId,
                predictorVersion = output.predictorVersion,
                modelVersion = context.modelVersion,
                scorePolicyVersion = context.scorePolicyVersion,
                trainingDrawCount = output.trainingDrawCount,
                developmentTargetCount = output.developmentTargetCount,
                developmentMethodHits = output.developmentMethodHits,
                adaptiveMethodWeights = output.adaptiveMethodWeights,
                methods = methods
            )
        )
    }

    fun fromV32(
        output: ThreeDigitV32ShadowOutput,
        context: ThreeDigitTopTenForecastContext
    ): ThreeDigitTopTenForecastReceipt {
        require(output.mode == "SHADOW") { "Only SHADOW G3 output can be frozen." }
        require(output.candidates == output.completeRanking.take(10)) {
            "V3.2 Top-10 candidates differ from the frozen full ranking."
        }
        val method = ThreeDigitTopTenMethodReceipt(
            methodId = "ADAPTIVE_FINAL",
            label = "V3.2 — all-prize pooled adaptive Top-10",
            completeRanking = output.completeRanking.mapIndexed { index, candidate ->
                ThreeDigitRankedCode(
                    index + 1, candidate.code, candidate.score,
                    candidate.totalCount, candidate.recent30Count,
                    candidate.recent100Count, candidate.recent300Count,
                    candidate.decayedWeight
                )
            }
        )
        return ThreeDigitTopTenForecastReceiptCodec.create(
            ThreeDigitTopTenForecastReceiptRequest(
                forecastRunId = forecastRunId(output.productId, ThreeDigitTopTenForecastScope.V32_ALL_PRIZES, context.runToken),
                forecastCreatedAt = context.forecastCreatedAt,
                productId = output.productId,
                poolId = output.poolId,
                drawSlot = output.drawSlot,
                targetDrawDate = context.targetDrawDate,
                targetDrawId = context.targetDrawId,
                targetDrawAt = context.targetDrawAt,
                inputCutoffAt = output.inputCutoffAt,
                inputSnapshotId = output.inputSnapshotId,
                historyFingerprint = output.historyFingerprint,
                scope = ThreeDigitTopTenForecastScope.V32_ALL_PRIZES,
                v32NonUniformAt05 = output.nonUniformAt05,
                predictorId = output.predictorId,
                predictorVersion = output.predictorVersion,
                modelVersion = context.modelVersion,
                scorePolicyVersion = context.scorePolicyVersion,
                trainingDrawCount = output.trainingDrawCount,
                developmentTargetCount = output.backtestDrawCount,
                developmentMethodHits = output.methodHits,
                adaptiveMethodWeights = output.adaptiveMethodWeights,
                methods = listOf(method)
            )
        )
    }

    fun fromSpecialSession(
        output: ThreeDigitProspectiveShadowOutput,
        context: ThreeDigitTopTenSessionForecastContext
    ): ThreeDigitTopTenForecastReceipt {
        require(output.mode == "SHADOW") { "Only SHADOW G3 output can be frozen." }
        require(output.methods.all { it.candidates == it.completeRanking.take(10) }) {
            "SPECIAL Top-10 candidates differ from the frozen full ranking."
        }
        val key = context.targetSessionKey
        require(key.productId == output.productId && key.drawSlot == output.drawSlot) {
            "G3 SPECIAL forecast product/slot differs from its target session."
        }
        val methods = output.methods.map { method ->
            ThreeDigitTopTenMethodReceipt(
                methodId = method.methodId,
                label = method.legacyLabel,
                completeRanking = method.completeRanking.mapIndexed { index, candidate ->
                    ThreeDigitRankedCode(
                        index + 1, candidate.code, candidate.score,
                        candidate.totalOccurrenceCount, null,
                        candidate.recent100OccurrenceCount, null, null
                    )
                }
            )
        }
        return ThreeDigitTopTenForecastReceiptCodec.create(
            ThreeDigitTopTenForecastReceiptRequest(
                forecastRunId = forecastRunId(output.productId, ThreeDigitTopTenForecastScope.SPECIAL_ONLY, context.runToken),
                forecastCreatedAt = context.forecastCreatedAt,
                productId = output.productId,
                poolId = output.poolId,
                drawSlot = output.drawSlot,
                targetDrawDate = key.targetLocalDate,
                targetDrawId = null,
                targetDrawAt = null,
                inputCutoffAt = output.inputCutoffAt,
                inputSnapshotId = output.inputSnapshotId,
                historyFingerprint = output.historyFingerprint,
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                v32NonUniformAt05 = null,
                predictorId = output.predictorId,
                predictorVersion = output.predictorVersion,
                modelVersion = context.modelVersion,
                scorePolicyVersion = context.scorePolicyVersion,
                trainingDrawCount = output.trainingDrawCount,
                developmentTargetCount = output.developmentTargetCount,
                developmentMethodHits = output.developmentMethodHits,
                adaptiveMethodWeights = output.adaptiveMethodWeights,
                methods = methods,
                targetSessionKey = key,
                formatVersion = 3
            )
        )
    }

    fun fromV32Session(
        output: ThreeDigitV32ShadowOutput,
        context: ThreeDigitTopTenSessionForecastContext
    ): ThreeDigitTopTenForecastReceipt {
        require(output.mode == "SHADOW") { "Only SHADOW G3 output can be frozen." }
        require(output.candidates == output.completeRanking.take(10)) {
            "V3.2 Top-10 candidates differ from the frozen full ranking."
        }
        val key = context.targetSessionKey
        require(key.productId == output.productId && key.drawSlot == output.drawSlot) {
            "G3 V3.2 forecast product/slot differs from its target session."
        }
        val method = ThreeDigitTopTenMethodReceipt(
            methodId = "ADAPTIVE_FINAL",
            label = "V3.2 — all-prize pooled adaptive Top-10",
            completeRanking = output.completeRanking.mapIndexed { index, candidate ->
                ThreeDigitRankedCode(
                    index + 1, candidate.code, candidate.score,
                    candidate.totalCount, candidate.recent30Count,
                    candidate.recent100Count, candidate.recent300Count,
                    candidate.decayedWeight
                )
            }
        )
        return ThreeDigitTopTenForecastReceiptCodec.create(
            ThreeDigitTopTenForecastReceiptRequest(
                forecastRunId = forecastRunId(output.productId, ThreeDigitTopTenForecastScope.V32_ALL_PRIZES, context.runToken),
                forecastCreatedAt = context.forecastCreatedAt,
                productId = output.productId,
                poolId = output.poolId,
                drawSlot = output.drawSlot,
                targetDrawDate = key.targetLocalDate,
                targetDrawId = null,
                targetDrawAt = null,
                inputCutoffAt = output.inputCutoffAt,
                inputSnapshotId = output.inputSnapshotId,
                historyFingerprint = output.historyFingerprint,
                scope = ThreeDigitTopTenForecastScope.V32_ALL_PRIZES,
                v32NonUniformAt05 = output.nonUniformAt05,
                predictorId = output.predictorId,
                predictorVersion = output.predictorVersion,
                modelVersion = context.modelVersion,
                scorePolicyVersion = context.scorePolicyVersion,
                trainingDrawCount = output.trainingDrawCount,
                developmentTargetCount = output.backtestDrawCount,
                developmentMethodHits = output.methodHits,
                adaptiveMethodWeights = output.adaptiveMethodWeights,
                methods = listOf(method),
                targetSessionKey = key,
                formatVersion = 3
            )
        )
    }

    private fun forecastRunId(
        productId: String,
        scope: ThreeDigitTopTenForecastScope,
        runToken: String
    ): String {
        require(runToken.matches(RUN_TOKEN)) { "G3 forecast run token is malformed." }
        return "g3." + productId + "." + scope.name + "." + runToken
    }

    private val RUN_TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
}

object ThreeDigitTopTenForecastReceiptCodec {
    private const val MAGIC = 0x4C543354
    private const val FORMAT_VERSION = 2
    private const val SESSION_FORMAT_VERSION = 3
    const val MAX_RECEIPT_BYTES = 32 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val RUN_ID = Regex("g3\\.[A-Z0-9_]+\\.(V32_ALL_PRIZES|SPECIAL_ONLY)\\.[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
    private val SPECIAL_METHODS = listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE")

    fun create(request: ThreeDigitTopTenForecastReceiptRequest): ThreeDigitTopTenForecastReceipt {
        validateRequest(request)?.let { error(it) }
        val draft = request.toReceipt("")
        val digest = sha256(encodeContent(draft))
        return request.toReceipt(digest)
    }

    fun validate(receipt: ThreeDigitTopTenForecastReceipt): String? {
        validateRequest(receipt.toRequest())?.let { return it }
        if (!receipt.receiptSha256.matches(SHA256)) return "G3 receipt digest is malformed."
        if (sha256(encodeContent(receipt)) != receipt.receiptSha256) {
            return "G3 receipt digest does not match its frozen content."
        }
        return null
    }

    fun encode(receipt: ThreeDigitTopTenForecastReceipt): ByteArray {
        validate(receipt)?.let { error(it) }
        val bytes = encodeContent(receipt)
        require(bytes.size <= MAX_RECEIPT_BYTES) { "G3 receipt exceeds the storage limit." }
        return bytes
    }

    fun decode(bytes: ByteArray): ThreeDigitTopTenForecastReceipt {
        require(bytes.isNotEmpty() && bytes.size <= MAX_RECEIPT_BYTES) { "G3 receipt file size is invalid." }
        val request = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "G3 receipt magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion == FORMAT_VERSION || formatVersion == SESSION_FORMAT_VERSION) {
                "G3 receipt version is unsupported."
            }
            val runId = input.readUTF()
            val createdAt = readInstant(input)
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val slot = input.readUTF()
            val targetDate = LocalDate.ofEpochDay(input.readLong())
            val targetId: String?
            val targetAt: Instant?
            val targetSessionKey: ThreeDigitTargetSessionKey?
            if (formatVersion == FORMAT_VERSION) {
                targetId = input.readUTF()
                targetAt = readInstant(input)
                targetSessionKey = null
            } else {
                val sessionProductId = input.readUTF()
                val sessionDate = LocalDate.parse(input.readUTF())
                val sessionSlot = input.readUTF()
                val sessionDigest = input.readUTF()
                val key = ThreeDigitTargetSessionKeyCodec.create(
                    sessionProductId, sessionDate, sessionSlot
                )
                require(key.sessionKeySha256 == sessionDigest) {
                    "G3 receipt target-session digest is invalid."
                }
                require(sessionDate == targetDate) {
                    "G3 receipt target-session date differs from its target date."
                }
                targetId = null
                targetAt = null
                targetSessionKey = key
            }
            val cutoff = readInstant(input)
            val snapshotId = input.readUTF()
            val fingerprint = input.readUTF()
            val scope = ThreeDigitTopTenForecastScope.valueOf(input.readUTF())
            val v32NonUniformAt05 = if (input.readBoolean()) input.readBoolean() else null
            val predictorId = input.readUTF()
            val predictorVersion = input.readUTF()
            val modelVersion = input.readUTF()
            val scorePolicyVersion = input.readUTF()
            val trainingCount = input.readInt()
            val developmentCount = input.readInt()
            val hitCount = input.readInt()
            require(hitCount in 0..4)
            val hits = List(hitCount) { input.readInt() }
            val weightCount = input.readInt()
            require(weightCount in 1..4)
            val weights = List(weightCount) { input.readDouble() }
            val methodCount = input.readInt()
            require(methodCount in 1..4)
            val methods = List(methodCount) {
                val methodId = input.readUTF()
                val label = input.readUTF()
                val rankingCount = input.readInt()
                require(rankingCount == CODE_COUNT)
                val ranking = List(rankingCount) {
                    ThreeDigitRankedCode(
                        input.readInt(), input.readUTF(), input.readDouble(),
                        input.readInt(), readOptionalInt(input), readOptionalInt(input),
                        readOptionalInt(input), readOptionalDouble(input)
                    )
                }
                ThreeDigitTopTenMethodReceipt(methodId, label, ranking)
            }
            require(input.read() == -1) { "Trailing bytes in G3 receipt." }
            ThreeDigitTopTenForecastReceiptRequest(
                runId, createdAt, productId, poolId, slot, targetDate, targetId,
                targetAt, cutoff, snapshotId, fingerprint, scope, v32NonUniformAt05, predictorId,
                predictorVersion, modelVersion, scorePolicyVersion, trainingCount,
                developmentCount, hits, weights, methods, targetSessionKey, formatVersion
            )
        }
        val receipt = create(request)
        require(encode(receipt).contentEquals(bytes)) { "G3 receipt encoding is not canonical." }
        return receipt
    }

    private fun validateRequest(request: ThreeDigitTopTenForecastReceiptRequest): String? {
        if (!request.forecastRunId.matches(RUN_ID)) return "G3 run ID must encode product and scope."
        val expectedRunPrefix = "g3." + request.productId + "." + request.scope.name + "."
        if (!request.forecastRunId.startsWith(expectedRunPrefix)) {
            return "G3 run ID product/scope prefix differs from receipt identity."
        }
        if (!request.inputSnapshotId.matches(SHA256) || !request.historyFingerprint.matches(SHA256)) {
            return "G3 snapshot or history fingerprint is malformed."
        }
        when (request.formatVersion) {
            FORMAT_VERSION -> {
                if (request.targetDrawId.isNullOrBlank() || request.targetDrawId.length > 128 ||
                    request.targetDrawAt == null || request.targetSessionKey != null
                ) return "Legacy G3 Forecast v2 requires exact target draw ID/time and no session key."
            }
            SESSION_FORMAT_VERSION -> {
                if (request.targetDrawId != null || request.targetDrawAt != null ||
                    request.targetSessionKey == null
                ) return "G3 Forecast v3 must contain a target session key and no guessed actual draw ID/time."
                ThreeDigitTargetSessionKeyCodec.validate(request.targetSessionKey)?.let {
                    return "G3 target session is invalid: " + it
                }
                if (request.targetSessionKey.productId != request.productId ||
                    request.targetSessionKey.targetLocalDate != request.targetDrawDate ||
                    request.targetSessionKey.drawSlot != request.drawSlot
                ) return "G3 target session differs from the forecast product/date/slot."
            }
            else -> return "G3 receipt format version is unsupported."
        }
        if (!request.predictorId.matches(VERSION) || !request.predictorVersion.matches(VERSION) ||
            !request.modelVersion.matches(VERSION) || !request.scorePolicyVersion.matches(VERSION)
        ) return "G3 predictor/model/score-policy identity is malformed."
        if (request.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY &&
            request.v32NonUniformAt05 != null
        ) return "SPECIAL-only receipt cannot contain the V3.2 score blend flag."
        if (request.scope == ThreeDigitTopTenForecastScope.V32_ALL_PRIZES &&
            request.v32NonUniformAt05 == null
        ) return "V3.2 receipt must freeze its non-uniform score blend flag."
        if (request.productId != LotteryProduct.MAX_3D.productId &&
            request.productId != LotteryProduct.MAX_3D_PRO.productId
        ) return "G3 Top-10 accepts Max 3D or Max 3D Pro only."
        val expectedPredictor = when (request.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID to
                    ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                ThreeDigitV32ShadowEngine.PREDICTOR_ID to
                    ThreeDigitV32ShadowEngine.PREDICTOR_VERSION
        }
        if (request.predictorId != expectedPredictor.first ||
            request.predictorVersion != expectedPredictor.second
        ) return "G3 predictor identity does not match its typed forecast scope."
        val product = LotteryProduct.entries.single { it.productId == request.productId }
        val expectedPool = LotteryDataPool.forProduct(request.productId)?.poolId
            ?: return "G3 product has no configured data pool."
        if (request.poolId != expectedPool) return "G3 product/pool identity mismatch."
        if (request.drawSlot !in product.drawSlots.map { it.slotId }) return "G3 target slot is not configured."
        if (request.targetDrawDate.isBefore(product.firstDrawDate) ||
            !product.isScheduled(request.targetDrawDate.dayOfWeek, request.drawSlot)
        ) return "G3 target date is not scheduled."
        val slot = product.drawSlots.single { it.slotId == request.drawSlot }
        if (request.formatVersion == FORMAT_VERSION) {
            val scheduledAt = request.targetDrawDate.atTime(slot.windowStart).atZone(ZONE).toInstant()
            if (request.targetDrawAt != scheduledAt) return "G3 target instant differs from configured schedule."
            if (!request.forecastCreatedAt.isBefore(requireNotNull(request.targetDrawAt))) {
                return "G3 forecast v2 violates pre-draw chronology."
            }
        } else {
            val key = requireNotNull(request.targetSessionKey)
            ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(key, request.forecastCreatedAt)?.let {
                return "G3 forecast v3 violates pre-draw chronology: " + it
            }
        }
        if (request.inputCutoffAt.isAfter(request.forecastCreatedAt)) {
            return "G3 input cutoff is after forecast creation."
        }
        if (request.trainingDrawCount < 1 || request.developmentTargetCount < 0) return "G3 training/development counts are invalid."
        if (request.adaptiveMethodWeights.size != 3 ||
            request.adaptiveMethodWeights.any { !it.isFinite() || it < 0.0 } ||
            kotlin.math.abs(request.adaptiveMethodWeights.sum() - 1.0) > 1e-9
        ) return "G3 adaptive weights must be three finite normalized values."
        if (request.developmentMethodHits.size != 3 ||
            request.developmentMethodHits.any { it < 0 || it > request.developmentTargetCount }
        ) return "G3 development hit counts are invalid."

        val expectedMethods = if (request.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY) {
            SPECIAL_METHODS
        } else {
            listOf("ADAPTIVE_FINAL")
        }
        if (request.methods.map { it.methodId } != expectedMethods) return "G3 method set does not match the scope."
        if (request.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY && request.trainingDrawCount < 100) {
            return "SPECIAL Top-10 requires 100 training draws."
        }
        if (request.scope == ThreeDigitTopTenForecastScope.V32_ALL_PRIZES && request.trainingDrawCount < 52) {
            return "V3.2 Top-10 requires its 52-draw minimum."
        }

        for (method in request.methods) {
            if (method.label.isBlank() || method.label.length > 128 ||
                method.completeRanking.size != CODE_COUNT
            ) return "G3 method label or complete ranking is invalid."
            if (method.completeRanking.map { it.rank } != (1..CODE_COUNT).toList()) {
                return "G3 ranks must be contiguous from 1 to 1000."
            }
            if (method.completeRanking.map { it.code }.toSet() != ALL_CODES) {
                return "G3 ranking must contain every zero-padded code exactly once."
            }
            if (method.completeRanking.any {
                    !it.score.isFinite() || it.score < 0.0 || it.totalOccurrenceCount < 0 ||
                        listOfNotNull(it.recent30OccurrenceCount, it.recent100OccurrenceCount,
                            it.recent300OccurrenceCount).any { count -> count < 0 } ||
                        (it.decayedWeight?.let { weight -> !weight.isFinite() || weight < 0.0 } == true)
                }
            ) return "G3 ranking contains an invalid score or feature value."
            if (!isCorrectOrder(method.completeRanking, request.scope)) {
                return "G3 full ranking violates its score/tie-break order."
            }
        }
        if (request.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY &&
            request.methods.any { method ->
                method.completeRanking.any { it.recent100OccurrenceCount == null } ||
                    method.completeRanking.any { it.recent30OccurrenceCount != null ||
                        it.recent300OccurrenceCount != null || it.decayedWeight != null }
            }
        ) return "SPECIAL ranking contains fields outside its score contract."
        if (request.scope == ThreeDigitTopTenForecastScope.V32_ALL_PRIZES &&
            request.methods.single().completeRanking.any {
                it.recent30OccurrenceCount == null || it.recent100OccurrenceCount == null ||
                    it.recent300OccurrenceCount == null || it.decayedWeight == null
            }
        ) return "V3.2 ranking is missing frozen score components."
        return null
    }

    private fun isCorrectOrder(
        ranking: List<ThreeDigitRankedCode>,
        scope: ThreeDigitTopTenForecastScope
    ): Boolean {
        for (index in 1 until ranking.size) {
            val previous = ranking[index - 1]
            val current = ranking[index]
            if (previous.score < current.score) return false
            if (previous.score == current.score) {
                if (scope == ThreeDigitTopTenForecastScope.V32_ALL_PRIZES) {
                    val previousRecent = requireNotNull(previous.recent30OccurrenceCount)
                    val currentRecent = requireNotNull(current.recent30OccurrenceCount)
                    if (previousRecent < currentRecent) return false
                    if (previousRecent == currentRecent && previous.totalOccurrenceCount < current.totalOccurrenceCount) return false
                    if (previousRecent == currentRecent && previous.totalOccurrenceCount == current.totalOccurrenceCount &&
                        previous.code.toInt() > current.code.toInt()
                    ) return false
                } else {
                    if (previous.totalOccurrenceCount < current.totalOccurrenceCount) return false
                    if (previous.totalOccurrenceCount == current.totalOccurrenceCount &&
                        previous.code.toInt() > current.code.toInt()
                    ) return false
                }
            }
        }
        return true
    }

    private fun encodeContent(receipt: ThreeDigitTopTenForecastReceipt): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(receipt.formatVersion)
                out.writeUTF(receipt.forecastRunId)
                writeInstant(out, receipt.forecastCreatedAt)
                out.writeUTF(receipt.productId)
                out.writeUTF(receipt.poolId)
                out.writeUTF(receipt.drawSlot)
                out.writeLong(receipt.targetDrawDate.toEpochDay())
                if (receipt.formatVersion == FORMAT_VERSION) {
                    out.writeUTF(requireNotNull(receipt.targetDrawId))
                    writeInstant(out, requireNotNull(receipt.targetDrawAt))
                } else {
                    val key = requireNotNull(receipt.targetSessionKey)
                    out.writeUTF(key.productId)
                    out.writeUTF(key.targetLocalDate.toString())
                    out.writeUTF(key.drawSlot)
                    out.writeUTF(key.sessionKeySha256)
                }
                writeInstant(out, receipt.inputCutoffAt)
                out.writeUTF(receipt.inputSnapshotId)
                out.writeUTF(receipt.historyFingerprint)
                out.writeUTF(receipt.scope.name)
                out.writeBoolean(receipt.v32NonUniformAt05 != null)
                receipt.v32NonUniformAt05?.let(out::writeBoolean)
                out.writeUTF(receipt.predictorId)
                out.writeUTF(receipt.predictorVersion)
                out.writeUTF(receipt.modelVersion)
                out.writeUTF(receipt.scorePolicyVersion)
                out.writeInt(receipt.trainingDrawCount)
                out.writeInt(receipt.developmentTargetCount)
                out.writeInt(receipt.developmentMethodHits.size)
                receipt.developmentMethodHits.forEach(out::writeInt)
                out.writeInt(receipt.adaptiveMethodWeights.size)
                receipt.adaptiveMethodWeights.forEach(out::writeDouble)
                out.writeInt(receipt.methods.size)
                receipt.methods.forEach { method ->
                    out.writeUTF(method.methodId)
                    out.writeUTF(method.label)
                    out.writeInt(method.completeRanking.size)
                    method.completeRanking.forEach { candidate ->
                        out.writeInt(candidate.rank)
                        out.writeUTF(candidate.code)
                        out.writeDouble(candidate.score)
                        out.writeInt(candidate.totalOccurrenceCount)
                        writeOptionalInt(out, candidate.recent30OccurrenceCount)
                        writeOptionalInt(out, candidate.recent100OccurrenceCount)
                        writeOptionalInt(out, candidate.recent300OccurrenceCount)
                        writeOptionalDouble(out, candidate.decayedWeight)
                    }
                }
            }
        }.toByteArray()

    private fun ThreeDigitTopTenForecastReceipt.toRequest() =
        ThreeDigitTopTenForecastReceiptRequest(
            forecastRunId, forecastCreatedAt, productId, poolId, drawSlot,
            targetDrawDate, targetDrawId, targetDrawAt, inputCutoffAt,
            inputSnapshotId, historyFingerprint, scope, v32NonUniformAt05, predictorId,
            predictorVersion, modelVersion, scorePolicyVersion,
            trainingDrawCount, developmentTargetCount, developmentMethodHits,
            adaptiveMethodWeights, methods, targetSessionKey, formatVersion
        )

    private fun ThreeDigitTopTenForecastReceiptRequest.toReceipt(digest: String) =
        ThreeDigitTopTenForecastReceipt(
            forecastRunId, forecastCreatedAt, productId, poolId, drawSlot,
            targetDrawDate, targetDrawId, targetDrawAt, inputCutoffAt,
            inputSnapshotId, historyFingerprint, scope, v32NonUniformAt05, predictorId,
            predictorVersion, modelVersion, scorePolicyVersion,
            trainingDrawCount, developmentTargetCount, developmentMethodHits,
            adaptiveMethodWeights, methods, digest, targetSessionKey, formatVersion
        )

    private fun writeInstant(out: DataOutputStream, value: Instant) {
        out.writeLong(value.epochSecond)
        out.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream) =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun writeOptionalInt(out: DataOutputStream, value: Int?) {
        out.writeBoolean(value != null)
        if (value != null) out.writeInt(value)
    }

    private fun readOptionalInt(input: DataInputStream): Int? =
        if (input.readBoolean()) input.readInt() else null

    private fun writeOptionalDouble(out: DataOutputStream, value: Double?) {
        out.writeBoolean(value != null)
        if (value != null) out.writeDouble(value)
    }

    private fun readOptionalDouble(input: DataInputStream): Double? =
        if (input.readBoolean()) input.readDouble() else null

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private const val CODE_COUNT = 1000
    private val ALL_CODES = (0 until CODE_COUNT).map { it.toString().padStart(3, '0') }.toSet()
}

sealed interface ThreeDigitTopTenFreezeResult {
    data class FROZEN(
        val receipt: ThreeDigitTopTenForecastReceipt,
        val persistence: ThreeDigitTopTenForecastWriteResult
    ) : ThreeDigitTopTenFreezeResult
    data class REJECTED(val reason: String) : ThreeDigitTopTenFreezeResult
}

class FreezeThreeDigitTopTenForecastUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val forecastStore: ThreeDigitTopTenForecastStore
) {
    fun freezeSpecial(
        output: ThreeDigitProspectiveShadowOutput,
        context: ThreeDigitTopTenForecastContext
    ): ThreeDigitTopTenFreezeResult {
        if (output.mode != "SHADOW") return rejected("Only G3 SHADOW output may be frozen.")
        val snapshot = verifiedSnapshot(output.inputSnapshotId, output.productId, output.poolId,
            output.drawSlot, output.inputCutoffAt, output.historyFingerprint)
            ?: return rejected("The exact G3 SPECIAL input snapshot is missing or invalid.")
        val latest = snapshot.draws.last().identity
        if (latest.drawId != output.sourceLatestDrawId) {
            return rejected("G3 SPECIAL output latest Draw ID differs from its input snapshot.")
        }
        val receipt = runCatching { ThreeDigitTopTenForecastFactory.fromSpecial(output, context) }
            .getOrElse { return rejected(it.message ?: "G3 SPECIAL receipt creation failed.") }
        return persist(receipt)
    }

    fun freezeV32(
        output: ThreeDigitV32ShadowOutput,
        context: ThreeDigitTopTenForecastContext
    ): ThreeDigitTopTenFreezeResult {
        if (output.mode != "SHADOW") return rejected("Only G3 SHADOW output may be frozen.")
        val snapshot = verifiedSnapshot(output.inputSnapshotId, output.productId, output.poolId,
            output.drawSlot, output.inputCutoffAt, output.historyFingerprint)
            ?: return rejected("The exact G3 V3.2 input snapshot is missing or invalid.")
        val latest = snapshot.draws.lastOrNull()?.identity
            ?: return rejected("G3 V3.2 input snapshot has no source draws.")
        if (latest.drawId != output.sourceLatestDrawId) {
            return rejected("G3 V3.2 output latest Draw ID differs from its input snapshot.")
        }
        val receipt = runCatching { ThreeDigitTopTenForecastFactory.fromV32(output, context) }
            .getOrElse { return rejected(it.message ?: "G3 V3.2 receipt creation failed.") }
        return persist(receipt)
    }

    fun freezeSpecialSession(
        output: ThreeDigitProspectiveShadowOutput,
        context: ThreeDigitTopTenSessionForecastContext
    ): ThreeDigitTopTenFreezeResult {
        if (output.mode != "SHADOW") return rejected("Only G3 SHADOW output may be frozen.")
        val key = context.targetSessionKey
        if (key.productId != output.productId || key.drawSlot != output.drawSlot) {
            return rejected("G3 SPECIAL output product/slot differs from its target session.")
        }
        ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(key, context.forecastCreatedAt)?.let {
            return rejected(it)
        }
        val snapshot = verifiedSnapshot(output.inputSnapshotId, output.productId, output.poolId,
            output.drawSlot, output.inputCutoffAt, output.historyFingerprint)
            ?: return rejected("The exact G3 SPECIAL input snapshot is missing or invalid.")
        val window = ThreeDigitTargetSessionKeyCodec.window(key)
        val latest = snapshot.draws.lastOrNull()?.identity
            ?: return rejected("G3 SPECIAL input snapshot has no source draws.")
        if (latest.drawId != output.sourceLatestDrawId) {
            return rejected("G3 SPECIAL output latest Draw ID differs from its input snapshot.")
        }
        if (!snapshot.cutoffAt.isBefore(window.windowStartAt)) {
            return rejected("G3 SPECIAL forecast snapshot was not frozen before the target session window.")
        }
        val receipt = runCatching { ThreeDigitTopTenForecastFactory.fromSpecialSession(output, context) }
            .getOrElse { return rejected(it.message ?: "G3 SPECIAL Forecast v3 creation failed.") }
        return persist(receipt)
    }

    fun freezeV32Session(
        output: ThreeDigitV32ShadowOutput,
        context: ThreeDigitTopTenSessionForecastContext
    ): ThreeDigitTopTenFreezeResult {
        if (output.mode != "SHADOW") return rejected("Only G3 SHADOW output may be frozen.")
        val key = context.targetSessionKey
        if (key.productId != output.productId || key.drawSlot != output.drawSlot) {
            return rejected("G3 V3.2 output product/slot differs from its target session.")
        }
        ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(key, context.forecastCreatedAt)?.let {
            return rejected(it)
        }
        val snapshot = verifiedSnapshot(output.inputSnapshotId, output.productId, output.poolId,
            output.drawSlot, output.inputCutoffAt, output.historyFingerprint)
            ?: return rejected("The exact G3 V3.2 input snapshot is missing or invalid.")
        val window = ThreeDigitTargetSessionKeyCodec.window(key)
        val latest = snapshot.draws.lastOrNull()?.identity
            ?: return rejected("G3 V3.2 input snapshot has no source draws.")
        if (latest.drawId != output.sourceLatestDrawId) {
            return rejected("G3 V3.2 output latest Draw ID differs from its input snapshot.")
        }
        if (!snapshot.cutoffAt.isBefore(window.windowStartAt)) {
            return rejected("G3 V3.2 forecast snapshot was not frozen before the target session window.")
        }
        val receipt = runCatching { ThreeDigitTopTenForecastFactory.fromV32Session(output, context) }
            .getOrElse { return rejected(it.message ?: "G3 V3.2 Forecast v3 creation failed.") }
        return persist(receipt)
    }

    private fun verifiedSnapshot(
        snapshotId: String, productId: String, poolId: String, drawSlot: String,
        cutoffAt: Instant, fingerprint: String
    ): DatasetSnapshot? {
        val snapshot = snapshotStore.read(snapshotId) ?: return null
        if (DatasetSnapshotCodec.validate(snapshot) != null ||
            snapshot.snapshotId != snapshotId || snapshot.productId != productId ||
            snapshot.poolId != poolId || snapshot.drawSlot != drawSlot ||
            snapshot.cutoffAt != cutoffAt || snapshot.historyFingerprint != fingerprint
        ) return null
        if (!DrawIdSequenceAuditor.audit(productId, snapshot.draws.map { it.identity.drawId }).isContiguous) {
            return null
        }
        return snapshot
    }

    private fun persist(receipt: ThreeDigitTopTenForecastReceipt): ThreeDigitTopTenFreezeResult =
        when (val saved = forecastStore.append(receipt)) {
            ThreeDigitTopTenForecastWriteResult.INSERTED,
            ThreeDigitTopTenForecastWriteResult.ALREADY_IDENTICAL ->
                ThreeDigitTopTenFreezeResult.FROZEN(receipt, saved)
            is ThreeDigitTopTenForecastWriteResult.REJECTED -> rejected(saved.reason)
        }

    private fun rejected(reason: String) = ThreeDigitTopTenFreezeResult.REJECTED(reason)
}

data class ThreeDigitMissedActualAttribution(
    val code: String,
    val preDrawRank: Int,
    val preDrawScore: Double,
    val totalOccurrenceCount: Int,
    val recent100OccurrenceCount: Int?,
    val recent30OccurrenceCount: Int?,
    val recent300OccurrenceCount: Int?,
    val decayedWeight: Double?
)

enum class ThreeDigitCodeOutcome {
    TRUE_POSITIVE,
    FALSE_POSITIVE,
    MISSED_ACTUAL
}

/** Additive contributions to the exact frozen pre-draw score. */
data class ThreeDigitScoreComponentAttribution(
    val overall: Double?,
    val recent30: Double?,
    val recent100: Double?,
    val recent300: Double?,
    val decayed: Double?,
    val reconstructedScore: Double
)

data class ThreeDigitCodeExplanation(
    val code: String,
    val outcome: ThreeDigitCodeOutcome,
    val preDrawRank: Int,
    val preDrawScore: Double,
    val totalOccurrenceCount: Int,
    val recent30OccurrenceCount: Int?,
    val recent100OccurrenceCount: Int?,
    val recent300OccurrenceCount: Int?,
    val decayedWeight: Double?,
    val overallRate: Double?,
    val recent30Rate: Double?,
    val recent100Rate: Double?,
    val recent300Rate: Double?,
    val decayedRate: Double?,
    val components: ThreeDigitScoreComponentAttribution
)

data class ThreeDigitTopTenMethodEvaluation(
    val methodId: String,
    val topTen: List<String>,
    val matchedCodes: List<String>,
    val falsePositiveCodes: List<String>,
    val missedActuals: List<ThreeDigitMissedActualAttribution>,
    val codeExplanations: List<ThreeDigitCodeExplanation>,
    val matchedDigitsByPosition: List<List<String>>
)

sealed interface ThreeDigitTopTenEvaluationResult {
    data class SCORED(
        val receipt: ForecastEvaluationReceipt,
        val methodDetails: List<ThreeDigitTopTenMethodEvaluation>,
        val persistence: ForecastEvaluationWriteResult
    ) : ThreeDigitTopTenEvaluationResult
    data class REJECTED(val reason: String) : ThreeDigitTopTenEvaluationResult
}

private const val G3_SCORE_REPLAY_TOLERANCE = 1e-12

class EvaluateThreeDigitTopTenForecastUseCase(
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val canonicalHistoryReader: CanonicalDrawHistoryReader
) {
    fun execute(
        forecastRunId: String,
        actual: CanonicalDrawHistoryRecord,
        evaluationVersion: String,
        evaluatedAt: Instant
    ): ThreeDigitTopTenEvaluationResult {
        val forecast = forecastStore.read(forecastRunId)
            ?: return rejected("The immutable G3 pre-draw receipt is missing or invalid.")
        ThreeDigitTopTenForecastReceiptCodec.validate(forecast)?.let { return rejected(it) }
        val canonicalActual = canonicalHistoryReader.readPoolHistory(
            poolId = forecast.poolId,
            fromEpochMs = null,
            toEpochMs = null,
            drawSlot = forecast.drawSlot
        ).singleOrNull {
            it.identity.productId == actual.identity.productId &&
                it.identity.drawSlot == actual.identity.drawSlot &&
                DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) &&
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    it.identity.drawId,
                    actual.identity.drawId
                ) == 0
        }
        if (canonicalActual == null || canonicalActual != actual) {
            return rejected("The supplied actual result is not the exact row read from canonical history.")
        }
        if (!evaluationVersion.matches(EVALUATION_VERSION)) return rejected("G3 evaluation version is malformed.")
        if (evaluatedAt.isBefore(actual.identity.drawAt)) return rejected("G3 evaluation cannot precede the target draw.")
        val targetIdentityMismatch = when (forecast.formatVersion) {
            2 -> !DrawIdSequenceAuditor.isNaturalDrawId(actual.identity.drawId) ||
                !DrawIdSequenceAuditor.isNaturalDrawId(forecast.targetDrawId.orEmpty()) ||
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    actual.identity.drawId,
                    forecast.targetDrawId.orEmpty()
                ) != 0
            3 -> {
                val key = forecast.targetSessionKey
                key == null ||
                    key.productId != actual.identity.productId ||
                    key.drawSlot != actual.identity.drawSlot ||
                    key.targetLocalDate != forecast.targetDrawDate ||
                    ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, actual.identity.drawAt) != null
            }
            else -> true
        }
        if (actual.identity.productId != forecast.productId || actual.poolId != forecast.poolId ||
            actual.identity.drawSlot != forecast.drawSlot ||
            (forecast.formatVersion == 3 &&
                actual.identity.drawAt.atZone(ZONE).toLocalDate() != forecast.targetDrawDate) ||
            targetIdentityMismatch
        ) return rejected("Canonical actual result does not match the frozen G3 target/session identity.")
        if (actual.verificationStatus != VerificationStatus.TRUE.name) return rejected("G3 evaluation requires a canonical TRUE result.")
        if (CanonicalDrawHistoryIntegrityValidator.validate(
                actual.identity, actual.poolId, actual.payload, actual.verificationStatus,
                actual.evidenceSha256BySource
            ) != CanonicalDrawHistoryIntegrity.Valid
        ) return rejected("Canonical G3 result failed identity, pool or evidence integrity validation.")

        val payload = actual.payload as? LotteryResultPayload.ThreeDigitDraw
            ?: return rejected("G3 evaluation requires a three-digit actual payload.")
        if (LotteryResultPayloadValidator.validate(payload) != PayloadValidation.Valid) {
            return rejected("Canonical G3 payload failed product schema validation.")
        }
        val actualCodes = when (forecast.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> payload.prizeGroups["SPECIAL"].orEmpty()
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> payload.prizeGroups.values.flatten()
        }.filter { it.matches(THREE_DIGIT) }.distinct()
        if (actualCodes.isEmpty()) return rejected("The exact actual result has no codes in the declared scope.")
        val actualSet = actualCodes.toSet()
        val details = mutableListOf<ThreeDigitTopTenMethodEvaluation>()
        val ticketEvaluations = forecast.methods.mapIndexed { index, method ->
            val topTen = method.topTen.map { it.code }
            if (topTen.size != 10 || topTen.toSet().size != 10) {
                return rejected("A frozen G3 method does not contain ten unique candidates.")
            }
            val predictedSet = topTen.toSet()
            val rankingByCode = method.completeRanking.associateBy { it.code }
            val matched = topTen.filter { it in actualSet }
            val falsePositives = topTen.filter { it !in actualSet }
            val missed = actualCodes.filter { it !in predictedSet }.map { code ->
                val ranked = rankingByCode[code]
                    ?: return rejected("Frozen ranking cannot resolve missed actual code $code.")
                ThreeDigitMissedActualAttribution(
                    code, ranked.rank, ranked.score, ranked.totalOccurrenceCount,
                    ranked.recent100OccurrenceCount, ranked.recent30OccurrenceCount,
                    ranked.recent300OccurrenceCount, ranked.decayedWeight
                )
            }
            val explanations = runCatching {
                (predictedSet + actualSet).sorted().map { code ->
                    val ranked = rankingByCode[code]
                        ?: error("Frozen ranking cannot explain code $code.")
                    val outcome = when {
                        code in predictedSet && code in actualSet -> ThreeDigitCodeOutcome.TRUE_POSITIVE
                        code in predictedSet -> ThreeDigitCodeOutcome.FALSE_POSITIVE
                        else -> ThreeDigitCodeOutcome.MISSED_ACTUAL
                    }
                    explainCode(forecast, method, ranked, outcome)
                }
            }.getOrElse {
                return rejected(it.message ?: "G3 pre-draw factor explanation failed.")
            }
            // The four SPECIAL ranking methods produce four score diagnostics, but
            // only ADAPTIVE contributes one positional-feedback event per target.
            val matchedDigits = if (
                method.methodId == "ADAPTIVE" || method.methodId == "ADAPTIVE_FINAL"
            ) {
                (0..2).map { position ->
                    topTen.map { it[position].toString() }.distinct()
                        .filter { digit -> actualCodes.any { it[position].toString() == digit } }
                        .sorted()
                }
            } else {
                emptyList()
            }
            details += ThreeDigitTopTenMethodEvaluation(
                method.methodId, topTen, matched, falsePositives, missed,
                explanations, matchedDigits
            )
            ForecastTicketEvaluation(
                rank = index + 1,
                mainHitCount = null,
                mainHitRate = null,
                exactMainMatch = null,
                matchedMainNumbers = emptyList(),
                falsePositiveMainNumbers = emptyList(),
                missedMainNumbers = emptyList(),
                specialMatched = null,
                matchedThreeDigitByPrizeGroup = mapOf(forecast.scope.actualSetKey to matched),
                falsePositiveThreeDigitByPrizeGroup = mapOf(forecast.scope.actualSetKey to falsePositives),
                missedThreeDigitByPrizeGroup = mapOf(forecast.scope.actualSetKey to missed.map { it.code })
            )
        }

        val diagnostics = runCatching {
            ThreeDigitTopTenAblationCalculator.calculate(
                forecast = forecast,
                actualCodes = actualSet,
                methodDetails = details
            )
        }.getOrElse {
            return rejected(it.message ?: "G3 feature ablation diagnostics failed.")
        }
        val evaluationReceipt = runCatching {
            ForecastEvaluationCodec.withIdentity(
                ForecastEvaluationReceipt(
                    evaluationId = "",
                    forecastRunId = forecast.forecastRunId,
                    forecastReceiptSha256 = forecast.receiptSha256,
                    actualIdentity = actual.identity,
                    actualPayload = payload.copy(
                        prizeGroups = payload.prizeGroups.toSortedMap().mapValues { (_, values) -> values.toList() }
                    ),
                    actualEvidenceSha256BySource = actual.evidenceSha256BySource.toSortedMap(),
                    evaluationVersion = "g3-top10-" + forecast.scope.name.lowercase() + "-" + evaluationVersion,
                    evaluatedAt = evaluatedAt,
                    tickets = ticketEvaluations,
                    baseline = null,
                    threeDigitTopTenDiagnostics = diagnostics
                )
            )
        }.getOrElse { return rejected(it.message ?: "G3 Evaluation receipt creation failed.") }

        return when (val saved = evaluationStore.append(evaluationReceipt)) {
            ForecastEvaluationWriteResult.INSERTED,
            ForecastEvaluationWriteResult.ALREADY_IDENTICAL -> {
                val persisted = evaluationStore.read(evaluationReceipt.evaluationId)
                    ?: return rejected("Shared Evaluation store failed G3 read-back verification.")
                if (persisted.evaluationId != evaluationReceipt.evaluationId) {
                    rejected("Shared Evaluation read-back returned a different G3 receipt.")
                } else {
                    ThreeDigitTopTenEvaluationResult.SCORED(persisted, details, saved)
                }
            }
            is ForecastEvaluationWriteResult.REJECTED -> rejected(saved.reason)
        }
    }


    private fun explainCode(
        forecast: ThreeDigitTopTenForecastReceipt,
        method: ThreeDigitTopTenMethodReceipt,
        ranked: ThreeDigitRankedCode,
        outcome: ThreeDigitCodeOutcome
    ): ThreeDigitCodeExplanation = when (forecast.scope) {
        ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> explainSpecialCode(forecast, method, ranked, outcome)
        ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> explainV32Code(forecast, method, ranked, outcome)
    }

    private fun explainSpecialCode(
        forecast: ThreeDigitTopTenForecastReceipt,
        method: ThreeDigitTopTenMethodReceipt,
        ranked: ThreeDigitRankedCode,
        outcome: ThreeDigitCodeOutcome
    ): ThreeDigitCodeExplanation {
        val overallRate = ranked.totalOccurrenceCount.toDouble() / forecast.trainingDrawCount
        val recentDenominator = minOf(100, forecast.trainingDrawCount)
        val recent100 = requireNotNull(ranked.recent100OccurrenceCount)
        val recent100Rate = recent100.toDouble() / recentDenominator
        val weights = forecast.adaptiveMethodWeights
        val overallContribution: Double
        val recent100Contribution: Double
        when (method.methodId) {
            "ALL_HISTORY" -> {
                overallContribution = overallRate
                recent100Contribution = 0.0
            }
            "RECENT_100" -> {
                overallContribution = 0.0
                recent100Contribution = recent100Rate
            }
            "BLEND_60_40" -> {
                overallContribution = 0.60 * overallRate
                recent100Contribution = 0.40 * recent100Rate
            }
            "ADAPTIVE" -> {
                overallContribution = weights[0] * overallRate + weights[2] * 0.60 * overallRate
                recent100Contribution = weights[1] * recent100Rate + weights[2] * 0.40 * recent100Rate
            }
            else -> error("Unsupported SPECIAL score method: " + method.methodId)
        }
        val reconstructed = overallContribution + recent100Contribution
        require(kotlin.math.abs(reconstructed - ranked.score) <= G3_SCORE_REPLAY_TOLERANCE) {
            "SPECIAL score replay mismatch for " + ranked.code +
                ": frozen=" + ranked.score + ", reconstructed=" + reconstructed
        }
        return ThreeDigitCodeExplanation(
            code = ranked.code,
            outcome = outcome,
            preDrawRank = ranked.rank,
            preDrawScore = ranked.score,
            totalOccurrenceCount = ranked.totalOccurrenceCount,
            recent30OccurrenceCount = null,
            recent100OccurrenceCount = recent100,
            recent300OccurrenceCount = null,
            decayedWeight = null,
            overallRate = overallRate,
            recent30Rate = null,
            recent100Rate = recent100Rate,
            recent300Rate = null,
            decayedRate = null,
            components = ThreeDigitScoreComponentAttribution(
                overallContribution, null, recent100Contribution, null, null, reconstructed
            )
        )
    }

    private fun explainV32Code(
        forecast: ThreeDigitTopTenForecastReceipt,
        method: ThreeDigitTopTenMethodReceipt,
        ranked: ThreeDigitRankedCode,
        outcome: ThreeDigitCodeOutcome
    ): ThreeDigitCodeExplanation {
        require(method.methodId == "ADAPTIVE_FINAL") {
            "V3.2 explanation received an unexpected method: " + method.methodId
        }
        val ranking = method.completeRanking
        val priorMass = 1000.0
        val overallDenominator = ranking.sumOf { it.totalOccurrenceCount }.toDouble() + priorMass
        val recent30Denominator = ranking.sumOf { requireNotNull(it.recent30OccurrenceCount) }.toDouble() + priorMass
        val recent100Denominator = ranking.sumOf { requireNotNull(it.recent100OccurrenceCount) }.toDouble() + priorMass
        val recent300Denominator = ranking.sumOf { requireNotNull(it.recent300OccurrenceCount) }.toDouble() + priorMass
        val decayedDenominator = ranking.sumOf { requireNotNull(it.decayedWeight) } + priorMass
        val overall = (ranked.totalOccurrenceCount + 1.0) / overallDenominator
        val recent30Count = requireNotNull(ranked.recent30OccurrenceCount)
        val recent100Count = requireNotNull(ranked.recent100OccurrenceCount)
        val recent300Count = requireNotNull(ranked.recent300OccurrenceCount)
        val decayedWeight = requireNotNull(ranked.decayedWeight)
        val recent30 = (recent30Count + 1.0) / recent30Denominator
        val recent100 = (recent100Count + 1.0) / recent100Denominator
        val recent300 = (recent300Count + 1.0) / recent300Denominator
        val decayed = (decayedWeight + 1.0) / decayedDenominator
        val weights = forecast.adaptiveMethodWeights
        val blendedOverall = 0.30 * overall
        val blendedRecent30 = 0.20 * recent30
        val blendedRecent100 = 0.20 * recent100
        val blendedRecent300 = 0.10 * recent300
        val blendedDecay = 0.20 * decayed
        val overallContribution: Double
        val recent30Contribution: Double
        val recent100Contribution: Double
        val recent300Contribution: Double
        val decayedContribution: Double
        if (requireNotNull(forecast.v32NonUniformAt05)) {
            overallContribution = 0.50 * blendedOverall +
                0.50 * (weights[0] * overall + weights[2] * 0.60 * overall)
            recent30Contribution = 0.50 * blendedRecent30
            recent100Contribution = 0.50 * blendedRecent100 +
                0.50 * (weights[1] * recent100 + weights[2] * 0.40 * recent100)
            recent300Contribution = 0.50 * blendedRecent300
            decayedContribution = 0.50 * blendedDecay
        } else {
            overallContribution = blendedOverall
            recent30Contribution = blendedRecent30
            recent100Contribution = blendedRecent100
            recent300Contribution = blendedRecent300
            decayedContribution = blendedDecay
        }
        val reconstructed = overallContribution + recent30Contribution +
            recent100Contribution + recent300Contribution + decayedContribution
        require(kotlin.math.abs(reconstructed - ranked.score) <= G3_SCORE_REPLAY_TOLERANCE) {
            "V3.2 score replay mismatch for " + ranked.code +
                ": frozen=" + ranked.score + ", reconstructed=" + reconstructed
        }
        return ThreeDigitCodeExplanation(
            code = ranked.code,
            outcome = outcome,
            preDrawRank = ranked.rank,
            preDrawScore = ranked.score,
            totalOccurrenceCount = ranked.totalOccurrenceCount,
            recent30OccurrenceCount = recent30Count,
            recent100OccurrenceCount = recent100Count,
            recent300OccurrenceCount = recent300Count,
            decayedWeight = decayedWeight,
            overallRate = overall,
            recent30Rate = recent30,
            recent100Rate = recent100,
            recent300Rate = recent300,
            decayedRate = decayed,
            components = ThreeDigitScoreComponentAttribution(
                overallContribution, recent30Contribution, recent100Contribution,
                recent300Contribution, decayedContribution, reconstructed
            )
        )
    }

    private fun rejected(reason: String) = ThreeDigitTopTenEvaluationResult.REJECTED(reason)
    private companion object {
        val ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
        val EVALUATION_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")
        val THREE_DIGIT = Regex("\\d{3}")
    }
}
