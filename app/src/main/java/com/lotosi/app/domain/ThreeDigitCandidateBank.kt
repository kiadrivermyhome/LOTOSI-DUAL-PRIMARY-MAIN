package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant

data class ThreeDigitCandidateBankCandidate(
    val candidateId: String,
    val methodId: String
)

/**
 * Immutable, predeclared family of same-scope G3 candidates.
 * This is a method manifest, not a forecast, result journal, learner or Champion.
 */
class ThreeDigitCandidateBank internal constructor(
    val bankId: String,
    val bankVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val scope: ThreeDigitTopTenForecastScope,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val sourceCommitSha: String,
    val declaredAt: Instant,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    expectedTargetDrawAts: List<Instant>,
    candidates: List<ThreeDigitCandidateBankCandidate>,
    expectedTargetSessions: List<ThreeDigitTargetSessionKey> = emptyList(),
    internal val formatVersion: Int = 1
) {
    val expectedTargetDrawAts: List<Instant> = expectedTargetDrawAts.toList()
    val expectedTargetSessions: List<ThreeDigitTargetSessionKey> = expectedTargetSessions.toList()
    val candidates: List<ThreeDigitCandidateBankCandidate> = candidates.toList()
}

data class ThreeDigitCandidateBankRequest(
    val bankVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val scope: ThreeDigitTopTenForecastScope,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val sourceCommitSha: String,
    val declaredAt: Instant,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val expectedTargetDrawAts: List<Instant>,
    val methodIds: List<String>,
    val expectedTargetSessions: List<ThreeDigitTargetSessionKey> = emptyList()
)

sealed interface ThreeDigitCandidateBankWriteResult {
    data object INSERTED : ThreeDigitCandidateBankWriteResult
    data object ALREADY_IDENTICAL : ThreeDigitCandidateBankWriteResult
    data class REJECTED(val reason: String) : ThreeDigitCandidateBankWriteResult
}

interface ThreeDigitCandidateBankStore {
    fun append(bank: ThreeDigitCandidateBank): ThreeDigitCandidateBankWriteResult
    fun read(bankId: String): ThreeDigitCandidateBank?
    fun listBankIds(): List<String>
}

sealed interface ThreeDigitCandidateBankCreateResult {
    data class CREATED(
        val bank: ThreeDigitCandidateBank,
        val persistence: ThreeDigitCandidateBankWriteResult
    ) : ThreeDigitCandidateBankCreateResult

    data class REJECTED(val reason: String) : ThreeDigitCandidateBankCreateResult
}

object ThreeDigitCandidateBankCodec {
    private const val MAGIC = 0x4C543342 // LT3B
    private const val LEGACY_FORMAT_VERSION = 1
    private const val SESSION_FORMAT_VERSION = 2
    const val MAX_BANK_BYTES = 256 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val COMMIT_SHA = Regex("[a-f0-9]{40}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val SLOT = Regex("[A-Z][A-Z0-9_]{0,31}")

    fun create(request: ThreeDigitCandidateBankRequest): ThreeDigitCandidateBank {
        val formatVersion = if (request.expectedTargetSessions.isEmpty()) {
            LEGACY_FORMAT_VERSION
        } else {
            SESSION_FORMAT_VERSION
        }
        validateRequest(request, formatVersion)?.let { error(it) }
        val candidates = request.methodIds.map { methodId ->
            ThreeDigitCandidateBankCandidate(
                candidateId = candidateId(request, methodId),
                methodId = methodId
            )
        }
        val draft = ThreeDigitCandidateBank(
            bankId = "",
            bankVersion = request.bankVersion,
            productId = request.productId,
            poolId = request.poolId,
            drawSlot = request.drawSlot,
            scope = request.scope,
            predictorId = request.predictorId,
            predictorVersion = request.predictorVersion,
            modelVersion = request.modelVersion,
            scorePolicyVersion = request.scorePolicyVersion,
            sourceCommitSha = request.sourceCommitSha,
            declaredAt = request.declaredAt,
            trainingFreezeAt = request.trainingFreezeAt,
            oosStartAt = request.oosStartAt,
            oosEndAt = request.oosEndAt,
            expectedTargetDrawAts = request.expectedTargetDrawAts,
            candidates = candidates,
            expectedTargetSessions = request.expectedTargetSessions,
            formatVersion = formatVersion
        )
        val id = sha256(encodeContent(draft))
        return copyWithId(draft, id)
    }

    fun validate(bank: ThreeDigitCandidateBank): String? {
        if (!bank.bankId.matches(SHA256)) return "Candidate bank identity is malformed."
        val request = bank.toRequest()
        validateRequest(request, bank.formatVersion)?.let { return it }
        if (bank.candidates.map { it.methodId } != request.methodIds) {
            return "Candidate bank method order differs from its predeclared method family."
        }
        if (bank.candidates.map { it.candidateId }.distinct().size != bank.candidates.size ||
            bank.candidates.any { !it.candidateId.matches(SHA256) }
        ) return "Candidate bank contains duplicate or malformed candidate identities."
        for (candidate in bank.candidates) {
            if (candidate.candidateId != candidateId(request, candidate.methodId)) {
                return "Candidate identity does not match its product/scope/method definition."
            }
        }
        if (sha256(encodeContent(copyWithId(bank, ""))) != bank.bankId) {
            return "Candidate bank digest does not match its immutable manifest."
        }
        return null
    }

    fun encode(bank: ThreeDigitCandidateBank): ByteArray {
        validate(bank)?.let { error(it) }
        val bytes = encodeContent(bank)
        require(bytes.size <= MAX_BANK_BYTES) { "Candidate bank exceeds the storage limit." }
        return bytes
    }

    fun decode(bytes: ByteArray): ThreeDigitCandidateBank {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BANK_BYTES) {
            "Candidate bank file size is invalid."
        }
        val bank = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Candidate bank magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion == LEGACY_FORMAT_VERSION ||
                formatVersion == SESSION_FORMAT_VERSION
            ) { "Candidate bank format is unsupported." }
            val bankId = input.readUTF()
            val bankVersion = input.readUTF()
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val scope = ThreeDigitTopTenForecastScope.valueOf(input.readUTF())
            val predictorId = input.readUTF()
            val predictorVersion = input.readUTF()
            val modelVersion = input.readUTF()
            val scorePolicyVersion = input.readUTF()
            val sourceCommitSha = input.readUTF()
            val declaredAt = readInstant(input)
            val trainingFreezeAt = readInstant(input)
            val oosStartAt = readInstant(input)
            val oosEndAt = readInstant(input)
            val targetCount = input.readInt()
            require(targetCount in 1..10_000) { "Predeclared OOS target count is invalid." }
            val expectedTargetDrawAts: List<Instant>
            val expectedTargetSessions: List<ThreeDigitTargetSessionKey>
            if (formatVersion == LEGACY_FORMAT_VERSION) {
                expectedTargetDrawAts = List(targetCount) { readInstant(input) }
                expectedTargetSessions = emptyList()
            } else {
                expectedTargetDrawAts = emptyList()
                expectedTargetSessions = List(targetCount) {
                    val sessionProductId = input.readUTF()
                    val targetDate = java.time.LocalDate.parse(input.readUTF())
                    val sessionSlot = input.readUTF()
                    val sessionDigest = input.readUTF()
                    ThreeDigitTargetSessionKeyCodec.create(
                        sessionProductId, targetDate, sessionSlot
                    ).also { created ->
                        require(created.sessionKeySha256 == sessionDigest) {
                            "Candidate bank target-session digest is invalid."
                        }
                    }
                }
            }
            val count = input.readInt()
            require(count in 1..4) { "Candidate bank family size is invalid." }
            val candidates = List(count) {
                ThreeDigitCandidateBankCandidate(input.readUTF(), input.readUTF())
            }
            require(input.read() == -1) { "Trailing bytes in candidate bank." }
            ThreeDigitCandidateBank(
                bankId, bankVersion, productId, poolId, drawSlot, scope,
                predictorId, predictorVersion, modelVersion, scorePolicyVersion,
                sourceCommitSha, declaredAt, trainingFreezeAt, oosStartAt, oosEndAt,
                expectedTargetDrawAts, candidates, expectedTargetSessions, formatVersion
            )
        }
        validate(bank)?.let { error(it) }
        require(encodeContent(bank).contentEquals(bytes)) {
            "Candidate bank encoding is not canonical."
        }
        return bank
    }

    private fun validateRequest(
        request: ThreeDigitCandidateBankRequest,
        formatVersion: Int
    ): String? {
        if (!request.bankVersion.matches(VERSION)) return "Candidate bank version is malformed."
        val product = LotteryProduct.entries.singleOrNull { it.productId == request.productId }
            ?: return "Candidate bank product is unknown."
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) {
            return "This candidate bank contract accepts only Max 3D or Max 3D Pro."
        }
        val expectedPool = LotteryDataPool.forProduct(request.productId)
            ?: return "Candidate bank product has no canonical pool."
        if (request.poolId != expectedPool.poolId) return "Candidate bank pool does not match its product."
        if (product.drawSlots.none { it.slotId == request.drawSlot }) {
            return "Candidate bank draw slot is not configured for its product."
        }
        if (!SLOT.matches(request.drawSlot)) return "Candidate bank draw slot is malformed."
        val expectedPredictor = when (request.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID to
                    ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                ThreeDigitV32ShadowEngine.PREDICTOR_ID to ThreeDigitV32ShadowEngine.PREDICTOR_VERSION
        }
        if (request.predictorId != expectedPredictor.first ||
            request.predictorVersion != expectedPredictor.second
        ) return "Candidate bank predictor identity does not match its source-backed scope."
        if (!request.modelVersion.matches(VERSION) ||
            !request.scorePolicyVersion.matches(VERSION)
        ) return "Candidate bank model or score-policy version is malformed."
        if (!request.sourceCommitSha.matches(COMMIT_SHA)) {
            return "Candidate bank source commit SHA is malformed."
        }
        val instants = listOf(
            request.declaredAt, request.trainingFreezeAt, request.oosStartAt, request.oosEndAt
        ) + request.expectedTargetDrawAts
        if (instants.any { it.nano % 1_000_000 != 0 }) {
            return "Candidate bank timestamps must use exact millisecond precision."
        }
        if (!request.declaredAt.isBefore(request.trainingFreezeAt) ||
            request.oosStartAt.isAfter(request.oosEndAt)
        ) return "Candidate bank declaration, training-freeze and OOS chronology is invalid."

        when (formatVersion) {
            LEGACY_FORMAT_VERSION -> {
                if (request.expectedTargetSessions.isNotEmpty()) {
                    return "Legacy Candidate Bank v1 cannot contain target-session keys."
                }
                if (!request.trainingFreezeAt.isBefore(request.oosStartAt)) {
                    return "Legacy Candidate Bank training freeze must precede its exact OOS target timestamps."
                }
                val expectedTargets = request.expectedTargetDrawAts
                if (expectedTargets.isEmpty() || expectedTargets.size > 10_000 ||
                    expectedTargets != expectedTargets.distinct().sorted() ||
                    expectedTargets.first() != request.oosStartAt ||
                    expectedTargets.last() != request.oosEndAt
                ) return "Legacy Candidate Bank must predeclare a unique chronological exact-instant target set."
                val slot = product.drawSlots.single { it.slotId == request.drawSlot }
                for (targetAt in expectedTargets) {
                    val local = targetAt.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                    if (!product.isScheduled(local.dayOfWeek, request.drawSlot) ||
                        local.toLocalTime() != slot.windowStart
                    ) return "Legacy Candidate Bank v1 targets must match its exact historical slot-start representation."
                }
            }
            SESSION_FORMAT_VERSION -> {
                if (request.expectedTargetDrawAts.isNotEmpty()) {
                    return "Candidate Bank v2 cannot mix legacy target instants with session keys."
                }
                val sessions = request.expectedTargetSessions
                if (sessions.isEmpty() || sessions.size > 10_000 ||
                    sessions != sessions.distinct().sortedBy { it.targetLocalDate }
                ) return "Candidate Bank v2 must predeclare unique chronological target sessions."
                if (sessions.any {
                        ThreeDigitTargetSessionKeyCodec.validate(it) != null ||
                            it.productId != request.productId ||
                            it.drawSlot != request.drawSlot
                    }
                ) return "Candidate Bank v2 contains an invalid, cross-product or cross-slot session key."
                val first = sessions.first()
                val last = sessions.last()
                val expectedStart = first.targetLocalDate.atStartOfDay(
                    java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
                ).toInstant()
                val expectedEnd = last.targetLocalDate.plusDays(1).atStartOfDay(
                    java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
                ).toInstant().minusMillis(1)
                if (request.oosStartAt != expectedStart || request.oosEndAt != expectedEnd) {
                    return "Candidate Bank v2 OOS range must derive from target session dates, not guessed draw timestamps."
                }
                val firstWindow = ThreeDigitTargetSessionKeyCodec.window(first)
                if (!request.trainingFreezeAt.isBefore(firstWindow.windowStartAt)) {
                    return "Candidate Bank v2 training freeze must precede the first target publication window."
                }
                if (request.oosStartAt.nano % 1_000_000 != 0 ||
                    request.oosEndAt.nano % 1_000_000 != 0
                ) return "Candidate Bank v2 date-range boundaries must use millisecond precision."
            }
            else -> return "Candidate bank format version is unsupported."
        }
        val expectedMethods = when (request.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE")
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                listOf("ADAPTIVE_FINAL")
        }
        if (request.methodIds != expectedMethods) {
            return "Candidate bank must include the complete source-defined method family in canonical order."
        }
        return null
    }

    private fun candidateId(request: ThreeDigitCandidateBankRequest, methodId: String): String =
        sha256(ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeUTF(request.productId)
                output.writeUTF(request.poolId)
                output.writeUTF(request.drawSlot)
                output.writeUTF(request.scope.name)
                output.writeUTF(request.predictorId)
                output.writeUTF(request.predictorVersion)
                output.writeUTF(request.modelVersion)
                output.writeUTF(request.scorePolicyVersion)
                output.writeUTF(request.sourceCommitSha)
                output.writeUTF(methodId)
            }
        }.toByteArray())

    private fun encodeContent(bank: ThreeDigitCandidateBank): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(bank.formatVersion)
                output.writeUTF(bank.bankId)
                output.writeUTF(bank.bankVersion)
                output.writeUTF(bank.productId)
                output.writeUTF(bank.poolId)
                output.writeUTF(bank.drawSlot)
                output.writeUTF(bank.scope.name)
                output.writeUTF(bank.predictorId)
                output.writeUTF(bank.predictorVersion)
                output.writeUTF(bank.modelVersion)
                output.writeUTF(bank.scorePolicyVersion)
                output.writeUTF(bank.sourceCommitSha)
                writeInstant(output, bank.declaredAt)
                writeInstant(output, bank.trainingFreezeAt)
                writeInstant(output, bank.oosStartAt)
                writeInstant(output, bank.oosEndAt)
                if (bank.formatVersion == LEGACY_FORMAT_VERSION) {
                    output.writeInt(bank.expectedTargetDrawAts.size)
                    bank.expectedTargetDrawAts.forEach { writeInstant(output, it) }
                } else {
                    output.writeInt(bank.expectedTargetSessions.size)
                    bank.expectedTargetSessions.forEach { session ->
                        output.writeUTF(session.productId)
                        output.writeUTF(session.targetLocalDate.toString())
                        output.writeUTF(session.drawSlot)
                        output.writeUTF(session.sessionKeySha256)
                    }
                }
                output.writeInt(bank.candidates.size)
                bank.candidates.forEach {
                    output.writeUTF(it.candidateId)
                    output.writeUTF(it.methodId)
                }
            }
        }.toByteArray()

    private fun copyWithId(
        bank: ThreeDigitCandidateBank,
        id: String
    ) = ThreeDigitCandidateBank(
        id, bank.bankVersion, bank.productId, bank.poolId, bank.drawSlot, bank.scope,
        bank.predictorId, bank.predictorVersion, bank.modelVersion, bank.scorePolicyVersion,
        bank.sourceCommitSha, bank.declaredAt, bank.trainingFreezeAt, bank.oosStartAt, bank.oosEndAt,
        bank.expectedTargetDrawAts, bank.candidates,
        bank.expectedTargetSessions, bank.formatVersion
    )

    private fun ThreeDigitCandidateBank.toRequest() = ThreeDigitCandidateBankRequest(
        bankVersion, productId, poolId, drawSlot, scope, predictorId, predictorVersion,
        modelVersion, scorePolicyVersion, sourceCommitSha, declaredAt, trainingFreezeAt,
        oosStartAt, oosEndAt, expectedTargetDrawAts, candidates.map { it.methodId },
        expectedTargetSessions
    )

    private fun writeInstant(output: DataOutputStream, value: Instant) {
        output.writeLong(value.epochSecond)
        output.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream) =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

class CreateThreeDigitCandidateBankUseCase(
    private val store: ThreeDigitCandidateBankStore,
    private val clock: Clock
) {
    fun execute(request: ThreeDigitCandidateBankRequest): ThreeDigitCandidateBankCreateResult {
        if (request.declaredAt.isAfter(clock.instant())) {
            return ThreeDigitCandidateBankCreateResult.REJECTED(
                "Candidate bank declaration time cannot be in the future."
            )
        }
        val bank = runCatching { ThreeDigitCandidateBankCodec.create(request) }.getOrElse {
            return ThreeDigitCandidateBankCreateResult.REJECTED(
                it.message ?: "Candidate bank declaration failed."
            )
        }
        val persisted = when (val result = store.append(bank)) {
            ThreeDigitCandidateBankWriteResult.INSERTED,
            ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL -> result
            is ThreeDigitCandidateBankWriteResult.REJECTED ->
                return ThreeDigitCandidateBankCreateResult.REJECTED(result.reason)
        }
        val readBack = store.read(bank.bankId)
            ?: return ThreeDigitCandidateBankCreateResult.REJECTED(
                "Candidate bank failed immutable storage read-back."
            )
        if (ThreeDigitCandidateBankCodec.encode(readBack).contentEquals(
                ThreeDigitCandidateBankCodec.encode(bank)
            ).not()
        ) return ThreeDigitCandidateBankCreateResult.REJECTED(
            "Candidate bank read-back differs from its predeclared content."
        )
        return ThreeDigitCandidateBankCreateResult.CREATED(bank, persisted)
    }
}

data class ThreeDigitCandidateBankOosRequest(
    val bank: ThreeDigitCandidateBank,
    val forecasts: List<ThreeDigitTopTenForecastReceipt>,
    val evaluations: List<ForecastEvaluationReceipt>,
    val evaluatedAt: Instant,
    val evaluationVersion: String,
    val bootstrapIterations: Int = P6OosStatisticalDiagnosticsCalculator.DEFAULT_BOOTSTRAP_ITERATIONS,
    val deterministicSeed: Long
)

data class ThreeDigitCandidateBankDrawScore(
    val targetDrawId: String,
    val targetDrawAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val actualCodeCount: Int,
    val candidateHits: Int,
    val baselineExpectedHits: Double,
    val candidateMinusBaselineHits: Double
)

data class ThreeDigitCandidateBankCandidateResult(
    val candidateId: String,
    val methodId: String,
    val targetDrawCount: Int,
    val averageHitsPerTopTen: Double,
    val averageBaselineExpectedHits: Double,
    val meanBaselineDelta: Double,
    val perDrawScores: List<ThreeDigitCandidateBankDrawScore>,
    val diagnostics: P6OosStatisticalDiagnostics,
    val holmAdjustedPValue: Double?
)

data class ThreeDigitCandidateBankOosTargetReference(
    val targetDrawId: String,
    val targetDrawAt: Instant,
    val forecastRunId: String,
    val forecastReceiptSha256: String,
    val evaluationId: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val actualEvidenceSha256BySource: Map<String, String>,
    val targetSessionKey: ThreeDigitTargetSessionKey? = null
)

data class ThreeDigitCandidateBankOosReport(
    val reportId: String,
    val bankId: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val scope: ThreeDigitTopTenForecastScope,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluationVersion: String,
    val candidateCount: Int,
    val familyWiseTestCount: Int,
    val targetDrawCount: Int,
    val targets: List<ThreeDigitCandidateBankOosTargetReference>,
    val results: List<ThreeDigitCandidateBankCandidateResult>,
    val certificationStatus: String,
    val formatVersion: Int = 1
)

sealed interface ThreeDigitCandidateBankOosResult {
    data class COMPLETED(val report: ThreeDigitCandidateBankOosReport) : ThreeDigitCandidateBankOosResult
    data class REJECTED(val reason: String) : ThreeDigitCandidateBankOosResult
}

/**
 * Same-target G3 candidate comparison against the exact uniform 000–999
 * hypergeometric null. Candidate methods share one immutable Top-10 forecast
 * receipt per target, so no cross-method target, snapshot or evidence mismatch
 * can be hidden. This is descriptive SHADOW analysis only.
 */
class ThreeDigitCandidateBankOosComparisonUseCase {
    fun execute(request: ThreeDigitCandidateBankOosRequest): ThreeDigitCandidateBankOosResult {
        ThreeDigitCandidateBankCodec.validate(request.bank)?.let { return rejected(it) }
        if (request.bank.expectedTargetSessions.isNotEmpty()) {
            return rejected("Session-mode Candidate Bank v2 requires the session-bound G3 OOS workflow.")
        }
        if (request.bank.candidates.size < 2) {
            return rejected("A candidate family needs at least two source-backed alternatives; no method will be invented.")
        }
        if (request.forecasts.isEmpty() || request.forecasts.size != request.evaluations.size) {
            return rejected("Candidate OOS requires matching non-empty forecast and evaluation receipt sets.")
        }
        if (!request.evaluationVersion.matches(VERSION) ||
            request.bootstrapIterations !in 10_000..100_000
        ) return rejected("Candidate OOS evaluation version is invalid or bootstrap iterations are below 10000.")
        val sessionMode = request.bank.expectedTargetSessions.isNotEmpty()
        val firstSessionWindow = request.bank.expectedTargetSessions.firstOrNull()
            ?.let(ThreeDigitTargetSessionKeyCodec::window)
        if (request.bank.declaredAt.isAfter(request.bank.trainingFreezeAt) ||
            (sessionMode && (
                firstSessionWindow == null ||
                    !request.bank.trainingFreezeAt.isBefore(firstSessionWindow.windowStartAt)
            )) ||
            (!sessionMode && !request.bank.trainingFreezeAt.isBefore(request.bank.oosStartAt)) ||
            request.evaluatedAt.isBefore(request.bank.oosEndAt)
        ) return rejected("Candidate OOS chronology does not match its predeclared bank.")

        if (request.forecasts.any {
                if (sessionMode) it.formatVersion != 3 || it.targetSessionKey == null
                else it.formatVersion != 2 || it.targetSessionKey != null
            }
        ) return rejected("Candidate Bank and Forecast receipt format versions cannot be mixed.")
        request.forecasts.forEach { forecast ->
            ThreeDigitTopTenForecastReceiptCodec.validate(forecast)?.let {
                return rejected("Frozen candidate forecast failed integrity validation: " + it)
            }
        }
        request.evaluations.forEach { evaluation ->
            ForecastEvaluationCodec.validate(evaluation)?.let {
                return rejected("Candidate evaluation failed integrity validation: " + it)
            }
        }
        if (request.forecasts.map { it.forecastRunId }.distinct().size != request.forecasts.size ||
            request.evaluations.map { it.forecastRunId }.distinct().size != request.evaluations.size
        ) return rejected("Candidate OOS contains duplicate forecast-run identities.")

        val evaluationsByRun = request.evaluations.associateBy { it.forecastRunId }
        val orderedForecasts: List<ThreeDigitTopTenForecastReceipt> = if (sessionMode) {
            val expectedSessions = request.bank.expectedTargetSessions
            val expectedSet = expectedSessions.toSet()
            val bySession = request.forecasts.groupBy { it.targetSessionKey }
            if (bySession.keys.any { it?.let { key -> key in expectedSet } != true }) {
                return rejected("Forecast v3 contains an unplanned target session identity.")
            }
            val missingSessions = expectedSessions.filter { bySession[it].isNullOrEmpty() }
            if (missingSessions.isNotEmpty()) {
                return rejected("Candidate OOS is missing Forecast v3 for predeclared sessions: " +
                    missingSessions.joinToString { it.targetLocalDate.toString() + "/" + it.drawSlot })
            }
            val ambiguous = expectedSessions.firstOrNull { (bySession[it]?.size ?: 0) != 1 }
            if (ambiguous != null) {
                return rejected("A predeclared G3 target session has multiple Forecast v3 receipts.")
            }
            expectedSessions.map { bySession.getValue(it).single() }
        } else {
            request.forecasts.sortedWith(
                compareBy<ThreeDigitTopTenForecastReceipt> { requireNotNull(it.targetDrawAt) }
                    .thenBy { requireNotNull(it.targetDrawId) }
            )
        }
        val invalidForecastIdentity = if (sessionMode) {
            orderedForecasts.indices.any { index ->
                val forecast = orderedForecasts[index]
                val session = request.bank.expectedTargetSessions[index]
                forecast.targetSessionKey != session ||
                    forecast.targetDrawId != null || forecast.targetDrawAt != null ||
                    forecast.productId != request.bank.productId ||
                    forecast.poolId != request.bank.poolId ||
                    forecast.drawSlot != request.bank.drawSlot ||
                    forecast.scope != request.bank.scope ||
                    forecast.predictorId != request.bank.predictorId ||
                    forecast.predictorVersion != request.bank.predictorVersion ||
                    forecast.modelVersion != request.bank.modelVersion ||
                    forecast.scorePolicyVersion != request.bank.scorePolicyVersion ||
                    !forecast.inputCutoffAt.isBefore(forecast.forecastCreatedAt) ||
                    ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(
                        session, forecast.forecastCreatedAt
                    ) != null ||
                    forecast.methods.map { it.methodId } != request.bank.candidates.map { c -> c.methodId }
            }
        } else {
            orderedForecasts.map { requireNotNull(it.targetDrawId) }.distinct().size != orderedForecasts.size ||
                orderedForecasts.map { requireNotNull(it.targetDrawAt) } != request.bank.expectedTargetDrawAts ||
                orderedForecasts.any {
                    it.productId != request.bank.productId ||
                        it.poolId != request.bank.poolId ||
                        it.drawSlot != request.bank.drawSlot ||
                        it.scope != request.bank.scope ||
                        it.predictorId != request.bank.predictorId ||
                        it.predictorVersion != request.bank.predictorVersion ||
                        it.modelVersion != request.bank.modelVersion ||
                        it.scorePolicyVersion != request.bank.scorePolicyVersion ||
                        !it.inputCutoffAt.isBefore(requireNotNull(it.targetDrawAt)) ||
                        requireNotNull(it.targetDrawAt).isBefore(request.bank.oosStartAt) ||
                        requireNotNull(it.targetDrawAt).isAfter(request.bank.oosEndAt) ||
                        it.methods.map { method -> method.methodId } != request.bank.candidates.map { c -> c.methodId }
                }
        }
        if (invalidForecastIdentity) {
            return rejected("Candidate OOS receipts differ from the predeclared product/scope/method family or target sessions.")
        }
        if (orderedForecasts.map { it.forecastRunId }.distinct().size != orderedForecasts.size) {
            return rejected("Multiple predeclared targets resolve to the same forecast run ID.")
        }

        val scoredByCandidate = request.bank.candidates.associate { it.candidateId to mutableListOf<ThreeDigitCandidateBankDrawScore>() }
        for (forecast in orderedForecasts) {
            val evaluation = evaluationsByRun[forecast.forecastRunId]
                ?: return rejected("A frozen forecast has no exact linked evaluation receipt.")
            val actual = evaluation.actualPayload as? LotteryResultPayload.ThreeDigitDraw
                ?: return rejected("Candidate OOS actual is not a three-digit prize payload.")
            val targetLinkMismatch = if (sessionMode) {
                val key = requireNotNull(forecast.targetSessionKey)
                evaluation.actualIdentity.productId != key.productId ||
                    evaluation.actualIdentity.drawSlot != key.drawSlot ||
                    evaluation.actualIdentity.drawAt.atZone(
                        java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
                    ).toLocalDate() != key.targetLocalDate ||
                    ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(
                        key, evaluation.actualIdentity.drawAt
                    ) != null
            } else {
                evaluation.actualIdentity.drawId != requireNotNull(forecast.targetDrawId) ||
                    evaluation.actualIdentity.drawAt != requireNotNull(forecast.targetDrawAt)
            }
            if (evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
                evaluation.actualIdentity.productId != forecast.productId ||
                evaluation.actualIdentity.drawSlot != forecast.drawSlot ||
                targetLinkMismatch ||
                evaluation.evaluationVersion != request.evaluationVersion ||
                evaluation.evaluatedAt.isBefore(evaluation.actualIdentity.drawAt) ||
                evaluation.evaluatedAt.isAfter(request.evaluatedAt) ||
                actual.productId != forecast.productId
            ) return rejected("Evaluation does not belong to its exact frozen G3 target/session.")
            val actualIntegrity = CanonicalDrawHistoryIntegrityValidator.validate(
                identity = evaluation.actualIdentity,
                poolId = request.bank.poolId,
                payload = actual,
                verificationStatus = VerificationStatus.TRUE.name,
                evidenceSha256BySource = evaluation.actualEvidenceSha256BySource
            )
            if (actualIntegrity != CanonicalDrawHistoryIntegrity.Valid) {
                return rejected("G3 actual failed canonical TRUE/source-evidence integrity validation.")
            }
            if (LotteryResultPayloadValidator.validate(actual) !is PayloadValidation.Valid) {
                return rejected("G3 actual payload failed product/schema validation.")
            }
            val actualCodes = when (request.bank.scope) {
                ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> actual.prizeGroups["SPECIAL"].orEmpty()
                ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> actual.prizeGroups.values.flatten()
            }.filter { it.matches(THREE_DIGIT) }.distinct()
            if (actualCodes.isEmpty()) return rejected("G3 target has no valid actual code in the candidate scope.")

            val diagnostics = evaluation.threeDigitTopTenDiagnostics
                ?: return rejected("Shared Evaluation receipt lacks the typed G3 method diagnostics.")
            if (diagnostics.scope != request.bank.scope ||
                diagnostics.methodDetails.map { it.methodId } != request.bank.candidates.map { it.methodId }
            ) return rejected("G3 Evaluation method/scope set differs from the predeclared candidate bank.")
            val baseline = HypergeometricBaselineCalculator.calculate(
                populationSize = CODE_COUNT,
                predictedNumberCount = TOP_K,
                actualNumberCount = actualCodes.size
            )
            for (candidate in request.bank.candidates) {
                val forecastMethod = forecast.methods.singleOrNull { it.methodId == candidate.methodId }
                    ?: return rejected("Frozen forecast is missing a predeclared candidate method.")
                val evaluationMethod = diagnostics.methodDetails.singleOrNull {
                    it.methodId == candidate.methodId
                } ?: return rejected("Evaluation diagnostics are missing a predeclared candidate method.")
                val topTen = forecastMethod.topTen.map { it.code }
                if (topTen.size != TOP_K || topTen.distinct().size != TOP_K ||
                    evaluationMethod.topTen != topTen
                ) return rejected("Candidate Top-10 differs between frozen forecast and shared Evaluation receipt.")
                val matched = topTen.filter { it in actualCodes }
                if (evaluationMethod.matchedCodes != matched) {
                    return rejected("Candidate hit count does not reproduce from the exact scoped actual set.")
                }
                scoredByCandidate.getValue(candidate.candidateId) += ThreeDigitCandidateBankDrawScore(
                    targetDrawId = evaluation.actualIdentity.drawId,
                    targetDrawAt = evaluation.actualIdentity.drawAt,
                    inputSnapshotId = forecast.inputSnapshotId,
                    historyFingerprint = forecast.historyFingerprint,
                    actualCodeCount = actualCodes.size,
                    candidateHits = matched.size,
                    baselineExpectedHits = baseline.expectedHits,
                    candidateMinusBaselineHits = matched.size - baseline.expectedHits
                )
            }
        }
        if (evaluationsByRun.size != orderedForecasts.size) {
            return rejected("Candidate OOS contains an orphan evaluation receipt.")
        }

        val rawResults = request.bank.candidates.map { candidate ->
            val draws = scoredByCandidate.getValue(candidate.candidateId)
            val deltas = draws.map { it.candidateMinusBaselineHits }
            val diagnostics = P6OosStatisticalDiagnosticsCalculator.calculate(
                deltas,
                request.deterministicSeed xor candidate.candidateId.hashCode().toLong(),
                request.bootstrapIterations
            )
            ThreeDigitCandidateBankCandidateResult(
                candidateId = candidate.candidateId,
                methodId = candidate.methodId,
                targetDrawCount = draws.size,
                averageHitsPerTopTen = draws.map { it.candidateHits.toDouble() }.average(),
                averageBaselineExpectedHits = draws.map { it.baselineExpectedHits }.average(),
                meanBaselineDelta = deltas.average(),
                perDrawScores = draws,
                diagnostics = diagnostics,
                holmAdjustedPValue = null
            )
        }
        val pValues = rawResults.mapNotNull { result ->
            result.diagnostics.dieboldMarianoTwoSidedPValue?.let { result.candidateId to it }
        }.toMap()
        val adjusted = P6OosStatisticalDiagnosticsCalculator.holmBonferroniAdjustedPValues(pValues)
        val results = rawResults.map { it.copy(holmAdjustedPValue = adjusted[it.candidateId]) }
        val targetReferences = orderedForecasts.map { forecast ->
            val evaluation = requireNotNull(evaluationsByRun[forecast.forecastRunId])
            ThreeDigitCandidateBankOosTargetReference(
                targetDrawId = evaluation.actualIdentity.drawId,
                targetDrawAt = evaluation.actualIdentity.drawAt,
                forecastRunId = forecast.forecastRunId,
                forecastReceiptSha256 = forecast.receiptSha256,
                evaluationId = evaluation.evaluationId,
                inputSnapshotId = forecast.inputSnapshotId,
                historyFingerprint = forecast.historyFingerprint,
                actualEvidenceSha256BySource = evaluation.actualEvidenceSha256BySource.toSortedMap(),
                targetSessionKey = forecast.targetSessionKey
            )
        }
        val report = ThreeDigitCandidateBankOosReport(
                reportId = "",

                bankId = request.bank.bankId,
                productId = request.bank.productId,
                poolId = request.bank.poolId,
                drawSlot = request.bank.drawSlot,
                scope = request.bank.scope,
                trainingFreezeAt = request.bank.trainingFreezeAt,
                oosStartAt = request.bank.oosStartAt,
                oosEndAt = request.bank.oosEndAt,
                evaluationVersion = request.evaluationVersion,
                candidateCount = results.size,
                familyWiseTestCount = adjusted.size,
                targetDrawCount = orderedForecasts.size,
                targets = targetReferences,
                results = results,
                certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                formatVersion = if (sessionMode) 2 else 1
            )
        return ThreeDigitCandidateBankOosResult.COMPLETED(
            ThreeDigitCandidateBankOosReportCodec.withIdentity(report)
        )
    }

    private fun rejected(reason: String) = ThreeDigitCandidateBankOosResult.REJECTED(reason)

    private companion object {
        const val CODE_COUNT = 1000
        const val TOP_K = 10
        val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val THREE_DIGIT = Regex("\\d{3}")
    }
}
