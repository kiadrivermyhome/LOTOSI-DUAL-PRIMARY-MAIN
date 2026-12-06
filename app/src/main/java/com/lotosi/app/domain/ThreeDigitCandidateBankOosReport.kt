package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant

sealed interface ThreeDigitCandidateBankOosReportWriteResult {
    data object INSERTED : ThreeDigitCandidateBankOosReportWriteResult
    data object ALREADY_IDENTICAL : ThreeDigitCandidateBankOosReportWriteResult
    data class REJECTED(val reason: String) : ThreeDigitCandidateBankOosReportWriteResult
}

sealed interface ThreeDigitCandidateBankOosReportReadResult {
    data class Valid(val report: ThreeDigitCandidateBankOosReport) :
        ThreeDigitCandidateBankOosReportReadResult
    data class Invalid(val storageKey: String, val reason: String) :
        ThreeDigitCandidateBankOosReportReadResult
}

/**
 * The report references frozen forecast/evaluation receipts instead of copying
 * their code-level hit/miss labels into a second journal. Per-target numeric
 * score deltas are retained solely to reproduce the predeclared OOS statistics.
 */
interface ThreeDigitCandidateBankOosReportStore {
    fun append(report: ThreeDigitCandidateBankOosReport): ThreeDigitCandidateBankOosReportWriteResult
    fun read(reportId: String): ThreeDigitCandidateBankOosReport?
    fun readAll(): List<ThreeDigitCandidateBankOosReportReadResult>
}

object ThreeDigitCandidateBankOosReportCodec {
    private const val MAGIC = 0x4C54334F // LT3O
    private const val FORMAT_VERSION = 1
    private const val SESSION_FORMAT_VERSION = 2
    const val MAX_REPORT_BYTES = 8 * 1024 * 1024
    private const val CERTIFICATION = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED"
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val THREE_DIGIT_REPORT_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    fun withIdentity(draft: ThreeDigitCandidateBankOosReport): ThreeDigitCandidateBankOosReport {
        require(draft.reportId.isEmpty())
        val id = sha256(encodeContent(draft))
        return draft.copy(reportId = id)
    }

    fun validate(report: ThreeDigitCandidateBankOosReport): String? {
        if (report.formatVersion != FORMAT_VERSION && report.formatVersion != SESSION_FORMAT_VERSION) {
            return "Candidate OOS report format version is unsupported."
        }
        if (!report.reportId.matches(SHA256) || !report.bankId.matches(SHA256)) {
            return "Candidate OOS report identity is malformed."
        }
        if (report.productId != LotteryProduct.MAX_3D.productId &&
            report.productId != LotteryProduct.MAX_3D_PRO.productId
        ) return "Candidate OOS report product is unsupported."
        val pool = LotteryDataPool.forProduct(report.productId)
            ?: return "Candidate OOS report product has no configured pool."
        if (report.poolId != pool.poolId) return "Candidate OOS report pool does not match its product."
        val product = LotteryProduct.entries.single { it.productId == report.productId }
        if (product.drawSlots.none { it.slotId == report.drawSlot }) {
            return "Candidate OOS report draw slot is invalid."
        }
        if (!report.evaluationVersion.matches(THREE_DIGIT_REPORT_VERSION)) {
            return "Candidate OOS report evaluation version is malformed."
        }
        if (report.oosStartAt.isAfter(report.oosEndAt)) {
            return "Candidate OOS report chronology is invalid."
        }
        val slot = product.drawSlots.single { it.slotId == report.drawSlot }
        if (report.formatVersion == FORMAT_VERSION) {
            if (!report.trainingFreezeAt.isBefore(report.oosStartAt)) {
                return "Legacy Candidate OOS report freeze must precede its exact OOS range."
            }
        } else {
            val keys = report.targets.mapNotNull { it.targetSessionKey }
            if (keys.size != report.targetDrawCount ||
                keys.map { it.targetLocalDate }.distinct().size != report.targetDrawCount ||
                keys != keys.sortedBy { it.targetLocalDate } ||
                keys.any {
                    ThreeDigitTargetSessionKeyCodec.validate(it) != null ||
                        it.productId != report.productId || it.drawSlot != report.drawSlot
                }
            ) return "Session Candidate OOS report has missing, duplicate or mismatched target-session keys."
            val firstWindow = ThreeDigitTargetSessionKeyCodec.window(keys.first())
            val expectedStart = keys.first().targetLocalDate.atStartOfDay(
                java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
            ).toInstant()
            val expectedEnd = keys.last().targetLocalDate.plusDays(1).atStartOfDay(
                java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
            ).toInstant().minusMillis(1)
            if (report.oosStartAt != expectedStart || report.oosEndAt != expectedEnd ||
                !report.trainingFreezeAt.isBefore(firstWindow.windowStartAt)
            ) return "Session Candidate OOS report date range/freeze does not match its predeclared sessions."
        }
        if (report.certificationStatus != CERTIFICATION) {
            return "Candidate OOS report cannot claim certification or promotion."
        }
        if (report.candidateCount !in 2..4 || report.results.size != report.candidateCount ||
            report.results.map { it.candidateId }.distinct().size != report.results.size ||
            report.results.map { it.methodId }.distinct().size != report.results.size
        ) return "Candidate OOS report candidate family is incomplete or duplicated."
        if (report.familyWiseTestCount !in 0..report.candidateCount) {
            return "Candidate OOS family-wise test count is invalid."
        }
        if (report.targetDrawCount !in 1..10_000 || report.targets.size != report.targetDrawCount) {
            return "Candidate OOS report target references are incomplete."
        }
        val orderedTargets = if (report.formatVersion == FORMAT_VERSION) {
            report.targets.sortedBy { it.targetDrawAt }
        } else {
            report.targets.sortedBy { requireNotNull(it.targetSessionKey).targetLocalDate }
        }
        if (orderedTargets != report.targets ||
            (report.formatVersion == FORMAT_VERSION &&
                (report.targets.first().targetDrawAt != report.oosStartAt ||
                    report.targets.last().targetDrawAt != report.oosEndAt))
        ) return "Candidate OOS report target references are not chronological or do not span the OOS window."
        if (report.targets.map { it.targetDrawAt }.distinct().size != report.targetDrawCount ||
            report.targets.map { it.targetDrawId }.distinct().size != report.targetDrawCount ||
            report.targets.map { it.forecastRunId }.distinct().size != report.targetDrawCount ||
            report.targets.map { it.evaluationId }.distinct().size != report.targetDrawCount
        ) return "Candidate OOS report contains duplicate target, forecast or evaluation references."
        val targetIds = report.targets.map { it.targetDrawId }.toSet()
        report.targets.forEach { target ->
            if (target.targetDrawId.isBlank() || target.targetDrawId.length > 128 ||
                !target.forecastRunId.matches(TOKEN) ||
                !target.forecastReceiptSha256.matches(SHA256) ||
                !target.evaluationId.matches(SHA256) ||
                !target.inputSnapshotId.matches(SHA256) ||
                !target.historyFingerprint.matches(SHA256) ||
                target.actualEvidenceSha256BySource.size !in 2..3 ||
                target.actualEvidenceSha256BySource.values.any { !it.matches(SHA256) } ||
                target.targetDrawAt.nano % 1_000_000 != 0
            ) return "Candidate OOS report contains an invalid immutable receipt reference."
            if (report.formatVersion == FORMAT_VERSION) {
                if (target.targetSessionKey != null) {
                    return "Legacy Candidate OOS report cannot contain target-session keys."
                }
                val localTarget = target.targetDrawAt.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                if (!product.isScheduled(localTarget.dayOfWeek, report.drawSlot) ||
                    localTarget.toLocalTime() != slot.windowStart
                ) return "Candidate OOS report target does not match the configured product/slot schedule."
            } else {
                val key = target.targetSessionKey
                    ?: return "Session Candidate OOS report target is missing its session key."
                if (key.productId != report.productId || key.drawSlot != report.drawSlot ||
                    key.targetLocalDate != target.targetDrawAt.atZone(
                        java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
                    ).toLocalDate() ||
                    ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, target.targetDrawAt) != null
                ) return "Candidate OOS actual identity is outside its exact predeclared publication session."
            }
        }
        if (targetIds.isEmpty()) return "Candidate OOS report has no target identities."

        for (result in report.results) {
            if (!result.candidateId.matches(SHA256) || !result.methodId.matches(TOKEN) ||
                result.targetDrawCount != report.targetDrawCount ||
                result.perDrawScores.size != report.targetDrawCount ||
                !result.averageHitsPerTopTen.isFinite() ||
                result.averageHitsPerTopTen !in 0.0..10.0 ||
                !result.averageBaselineExpectedHits.isFinite() ||
                result.averageBaselineExpectedHits !in 0.0..10.0 ||
                !result.meanBaselineDelta.isFinite()
            ) return "Candidate OOS result identity or aggregate metrics are invalid."
            var hitsSum = 0.0
            var baselineSum = 0.0
            var deltaSum = 0.0
            result.perDrawScores.forEachIndexed { index, draw ->
                val target = report.targets[index]
                if (draw.targetDrawId != target.targetDrawId ||
                    draw.targetDrawAt != target.targetDrawAt ||
                    draw.inputSnapshotId != target.inputSnapshotId ||
                    draw.historyFingerprint != target.historyFingerprint ||
                    draw.actualCodeCount !in 1..100
                ) return "Candidate OOS per-target score does not match its immutable target reference."
                val exactBaselineExpectedHits = HypergeometricBaselineCalculator.calculate(
                    populationSize = 1000,
                    predictedNumberCount = 10,
                    actualNumberCount = draw.actualCodeCount
                ).expectedHits
                if (draw.candidateHits !in 0..10 ||
                    draw.candidateHits > draw.actualCodeCount ||
                    !draw.baselineExpectedHits.isFinite() ||
                    kotlin.math.abs(draw.baselineExpectedHits - exactBaselineExpectedHits) > 1e-12 ||
                    !draw.candidateMinusBaselineHits.isFinite() ||
                    kotlin.math.abs(
                        draw.candidateMinusBaselineHits -
                            (draw.candidateHits - draw.baselineExpectedHits)
                    ) > 1e-12
                ) return "Candidate OOS hits or hypergeometric baseline do not reproduce from the exact scoped actual set."
                hitsSum += draw.candidateHits
                baselineSum += draw.baselineExpectedHits
                deltaSum += draw.candidateMinusBaselineHits
            }
            val n = report.targetDrawCount.toDouble()
            if (kotlin.math.abs(result.averageHitsPerTopTen - hitsSum / n) > 1e-12 ||
                kotlin.math.abs(result.averageBaselineExpectedHits - baselineSum / n) > 1e-12 ||
                kotlin.math.abs(result.meanBaselineDelta - deltaSum / n) > 1e-12 ||
                result.diagnostics.sampleCount != report.targetDrawCount ||
                result.diagnostics.meanBaselineDelta?.let {
                    kotlin.math.abs(it - result.meanBaselineDelta) > 1e-12
                } == true
            ) return "Candidate OOS aggregate metrics do not reproduce from its per-target scores."
            if (result.holmAdjustedPValue?.let { !it.isFinite() || it !in 0.0..1.0 } == true) {
                return "Candidate OOS Holm-adjusted p-value is invalid."
            }
            val diagnostics = result.diagnostics
            if (diagnostics.bootstrapIterations !in 10_000..100_000 ||
                diagnostics.status == P6OosStatisticalStatus.INSUFFICIENT_SAMPLE &&
                report.targetDrawCount >= P6OosStatisticalDiagnosticsCalculator.MIN_INFERENTIAL_DRAWS
            ) return "Candidate OOS bootstrap configuration/status is invalid."
            val optionalValues = listOf(
                diagnostics.movingBlockBootstrapLower95,
                diagnostics.movingBlockBootstrapUpper95,
                diagnostics.dieboldMarianoHacStatistic,
                diagnostics.dieboldMarianoTwoSidedPValue,
                diagnostics.ljungBoxQ,
                diagnostics.ljungBoxPValue,
                diagnostics.runsZStatistic,
                diagnostics.runsTwoSidedPValue
            ).filterNotNull()
            if (optionalValues.any { !it.isFinite() } ||
                diagnostics.dieboldMarianoTwoSidedPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.ljungBoxPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.runsTwoSidedPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.movingBlockBootstrapLower95 != null &&
                diagnostics.movingBlockBootstrapUpper95 != null &&
                diagnostics.movingBlockBootstrapLower95 > diagnostics.movingBlockBootstrapUpper95
            ) return "Candidate OOS statistical diagnostics are invalid."
            if (report.targetDrawCount < P6OosStatisticalDiagnosticsCalculator.MIN_INFERENTIAL_DRAWS &&
                diagnostics.status != P6OosStatisticalStatus.INSUFFICIENT_SAMPLE
            ) return "Candidate OOS report cannot infer statistical significance from an insufficient sample."
        }
        val validPValues = report.results.mapNotNull { result ->
            result.diagnostics.dieboldMarianoTwoSidedPValue?.let { result.candidateId to it }
        }.toMap()
        if (report.familyWiseTestCount != validPValues.size) {
            return "Candidate OOS family-wise test count differs from its valid inferential p-value family."
        }
        val expectedHolm = P6OosStatisticalDiagnosticsCalculator.holmBonferroniAdjustedPValues(
            validPValues
        )
        report.results.forEach { result ->
            val expectedAdjusted = expectedHolm[result.candidateId]
            if (expectedAdjusted == null && result.holmAdjustedPValue != null ||
                expectedAdjusted != null && (
                    result.holmAdjustedPValue == null ||
                        kotlin.math.abs(result.holmAdjustedPValue - expectedAdjusted) > 1e-12
                    )
            ) return "Candidate OOS Holm adjustment does not reproduce from the predeclared test family."
            if (result.diagnostics.status == P6OosStatisticalStatus.INSUFFICIENT_SAMPLE) {
                val diagnostics = result.diagnostics
                if (diagnostics.movingBlockBootstrapLower95 != null ||
                    diagnostics.movingBlockBootstrapUpper95 != null ||
                    diagnostics.neweyWestLag != null ||
                    diagnostics.dieboldMarianoHacStatistic != null ||
                    diagnostics.dieboldMarianoTwoSidedPValue != null ||
                    diagnostics.ljungBoxLagCount != null ||
                    diagnostics.ljungBoxQ != null ||
                    diagnostics.ljungBoxPValue != null ||
                    diagnostics.runsCount != null ||
                    diagnostics.runsZStatistic != null ||
                    diagnostics.runsTwoSidedPValue != null ||
                    result.holmAdjustedPValue != null
                ) return "Candidate OOS insufficient samples cannot carry inferential statistics or adjusted p-values."
            }
        }
        if (sha256(encodeContent(report.copy(reportId = ""))) != report.reportId) {
            return "Candidate OOS report digest does not match its immutable content."
        }
        return null
    }

    fun encode(report: ThreeDigitCandidateBankOosReport): ByteArray {
        validate(report)?.let { error(it) }
        val bytes = encodeContent(report)
        require(bytes.size <= MAX_REPORT_BYTES) { "Candidate OOS report exceeds the storage limit." }
        return bytes
    }

    fun decode(bytes: ByteArray): ThreeDigitCandidateBankOosReport {
        require(bytes.isNotEmpty() && bytes.size <= MAX_REPORT_BYTES) {
            "Candidate OOS report file size is invalid."
        }
        val report = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Candidate OOS report magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion == FORMAT_VERSION || formatVersion == SESSION_FORMAT_VERSION) {
                "Candidate OOS report format is unsupported."
            }
            val reportId = input.readUTF()
            val bankId = input.readUTF()
            val productId = input.readUTF()
            val poolId = input.readUTF()
            val drawSlot = input.readUTF()
            val scope = ThreeDigitTopTenForecastScope.valueOf(input.readUTF())
            val trainingFreezeAt = readInstant(input)
            val oosStartAt = readInstant(input)
            val oosEndAt = readInstant(input)
            val evaluationVersion = input.readUTF()
            val candidateCount = input.readInt()
            val familyWiseTestCount = input.readInt()
            val targetDrawCount = input.readInt()
            require(targetDrawCount in 1..10_000)
            val targets = List(targetDrawCount) { readTarget(input, formatVersion) }
            require(candidateCount in 2..4)
            val results = List(candidateCount) { readResult(input, targetDrawCount) }
            val certification = input.readUTF()
            require(input.read() == -1) { "Trailing bytes in Candidate OOS report." }
            ThreeDigitCandidateBankOosReport(
                reportId, bankId, productId, poolId, drawSlot, scope,
                trainingFreezeAt, oosStartAt, oosEndAt, evaluationVersion,
                candidateCount, familyWiseTestCount, targetDrawCount, targets, results, certification,
                formatVersion
            )
        }
        validate(report)?.let { error(it) }
        require(encodeContent(report).contentEquals(bytes)) {
            "Candidate OOS report encoding is not canonical."
        }
        return report
    }

    private fun encodeContent(report: ThreeDigitCandidateBankOosReport): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(report.formatVersion)
                output.writeUTF(report.reportId)
                output.writeUTF(report.bankId)
                output.writeUTF(report.productId)
                output.writeUTF(report.poolId)
                output.writeUTF(report.drawSlot)
                output.writeUTF(report.scope.name)
                writeInstant(output, report.trainingFreezeAt)
                writeInstant(output, report.oosStartAt)
                writeInstant(output, report.oosEndAt)
                output.writeUTF(report.evaluationVersion)
                output.writeInt(report.candidateCount)
                output.writeInt(report.familyWiseTestCount)
                output.writeInt(report.targetDrawCount)
                report.targets.forEach { writeTarget(output, it, report.formatVersion) }
                report.results.forEach { writeResult(output, it) }
                output.writeUTF(report.certificationStatus)
            }
        }.toByteArray()

    private fun writeTarget(
        output: DataOutputStream,
        target: ThreeDigitCandidateBankOosTargetReference,
        formatVersion: Int
    ) {
        if (formatVersion == SESSION_FORMAT_VERSION) {
            val key = requireNotNull(target.targetSessionKey)
            output.writeUTF(key.productId)
            output.writeUTF(key.targetLocalDate.toString())
            output.writeUTF(key.drawSlot)
            output.writeUTF(key.sessionKeySha256)
        }
        output.writeUTF(target.targetDrawId)
        writeInstant(output, target.targetDrawAt)
        output.writeUTF(target.forecastRunId)
        output.writeUTF(target.forecastReceiptSha256)
        output.writeUTF(target.evaluationId)
        output.writeUTF(target.inputSnapshotId)
        output.writeUTF(target.historyFingerprint)
        val evidence = target.actualEvidenceSha256BySource.toSortedMap()
        output.writeInt(evidence.size)
        evidence.forEach { (source, digest) ->
            output.writeUTF(source)
            output.writeUTF(digest)
        }
    }

    private fun readTarget(
        input: DataInputStream,
        formatVersion: Int
    ): ThreeDigitCandidateBankOosTargetReference {
        val targetSessionKey = if (formatVersion == SESSION_FORMAT_VERSION) {
            val productId = input.readUTF()
            val date = java.time.LocalDate.parse(input.readUTF())
            val slot = input.readUTF()
            val digest = input.readUTF()
            ThreeDigitTargetSessionKeyCodec.create(productId, date, slot).also {
                require(it.sessionKeySha256 == digest) {
                    "Candidate OOS report target-session digest is invalid."
                }
            }
        } else {
            null
        }
        val drawId = input.readUTF()
        val drawAt = readInstant(input)
        val runId = input.readUTF()
        val forecastSha = input.readUTF()
        val evaluationId = input.readUTF()
        val snapshotId = input.readUTF()
        val fingerprint = input.readUTF()
        val evidenceCount = input.readInt()
        require(evidenceCount in 2..3)
        val evidence = linkedMapOf<String, String>()
        repeat(evidenceCount) {
            val source = input.readUTF()
            require(evidence.put(source, input.readUTF()) == null)
        }
        return ThreeDigitCandidateBankOosTargetReference(
            drawId, drawAt, runId, forecastSha, evaluationId, snapshotId, fingerprint, evidence,
            targetSessionKey
        )
    }

    private fun writeResult(output: DataOutputStream, result: ThreeDigitCandidateBankCandidateResult) {
        output.writeUTF(result.candidateId)
        output.writeUTF(result.methodId)
        output.writeInt(result.targetDrawCount)
        output.writeDouble(result.averageHitsPerTopTen)
        output.writeDouble(result.averageBaselineExpectedHits)
        output.writeDouble(result.meanBaselineDelta)
        output.writeInt(result.perDrawScores.size)
        result.perDrawScores.forEach { draw ->
            output.writeUTF(draw.targetDrawId)
            writeInstant(output, draw.targetDrawAt)
            output.writeUTF(draw.inputSnapshotId)
            output.writeUTF(draw.historyFingerprint)
            output.writeInt(draw.actualCodeCount)
            output.writeInt(draw.candidateHits)
            output.writeDouble(draw.baselineExpectedHits)
            output.writeDouble(draw.candidateMinusBaselineHits)
        }
        writeDiagnostics(output, result.diagnostics)
        writeOptionalDouble(output, result.holmAdjustedPValue)
    }

    private fun readResult(
        input: DataInputStream,
        targetCount: Int
    ): ThreeDigitCandidateBankCandidateResult {
        val candidateId = input.readUTF()
        val methodId = input.readUTF()
        val drawCount = input.readInt()
        require(drawCount == targetCount)
        val averageHits = input.readDouble()
        val averageBaseline = input.readDouble()
        val meanDelta = input.readDouble()
        val scoreCount = input.readInt()
        require(scoreCount == targetCount)
        val scores = List(scoreCount) {
            ThreeDigitCandidateBankDrawScore(
                input.readUTF(),
                readInstant(input),
                input.readUTF(),
                input.readUTF(),
                input.readInt(),
                input.readInt(),
                input.readDouble(),
                input.readDouble()
            )
        }
        val diagnostics = readDiagnostics(input)
        val holm = readOptionalDouble(input)
        return ThreeDigitCandidateBankCandidateResult(
            candidateId, methodId, drawCount, averageHits, averageBaseline, meanDelta,
            scores, diagnostics, holm
        )
    }

    private fun writeDiagnostics(output: DataOutputStream, value: P6OosStatisticalDiagnostics) {
        output.writeInt(value.sampleCount)
        writeOptionalDouble(output, value.meanBaselineDelta)
        writeOptionalDouble(output, value.movingBlockBootstrapLower95)
        writeOptionalDouble(output, value.movingBlockBootstrapUpper95)
        output.writeInt(value.bootstrapIterations)
        writeOptionalInt(output, value.bootstrapBlockLength)
        writeOptionalInt(output, value.neweyWestLag)
        writeOptionalDouble(output, value.dieboldMarianoHacStatistic)
        writeOptionalDouble(output, value.dieboldMarianoTwoSidedPValue)
        writeOptionalInt(output, value.ljungBoxLagCount)
        writeOptionalDouble(output, value.ljungBoxQ)
        writeOptionalDouble(output, value.ljungBoxPValue)
        writeOptionalInt(output, value.runsCount)
        writeOptionalDouble(output, value.runsZStatistic)
        writeOptionalDouble(output, value.runsTwoSidedPValue)
        output.writeUTF(value.status.name)
    }

    private fun readDiagnostics(input: DataInputStream) = P6OosStatisticalDiagnostics(
        input.readInt(),
        readOptionalDouble(input),
        readOptionalDouble(input),
        readOptionalDouble(input),
        input.readInt(),
        readOptionalInt(input),
        readOptionalInt(input),
        readOptionalDouble(input),
        readOptionalDouble(input),
        readOptionalInt(input),
        readOptionalDouble(input),
        readOptionalDouble(input),
        readOptionalInt(input),
        readOptionalDouble(input),
        readOptionalDouble(input),
        P6OosStatisticalStatus.valueOf(input.readUTF())
    )

    private fun writeInstant(output: DataOutputStream, value: Instant) {
        output.writeLong(value.epochSecond)
        output.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream) =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun writeOptionalInt(output: DataOutputStream, value: Int?) {
        output.writeBoolean(value != null)
        value?.let(output::writeInt)
    }

    private fun readOptionalInt(input: DataInputStream): Int? =
        if (input.readBoolean()) input.readInt() else null

    private fun writeOptionalDouble(output: DataOutputStream, value: Double?) {
        output.writeBoolean(value != null)
        value?.let(output::writeDouble)
    }

    private fun readOptionalDouble(input: DataInputStream): Double? =
        if (input.readBoolean()) input.readDouble() else null

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** Append-only content-addressed storage; corrupt entries block further writes. */
sealed interface ThreeDigitCandidateBankOosPersistResult {
    data class COMPLETED(
        val report: ThreeDigitCandidateBankOosReport,
        val persistence: ThreeDigitCandidateBankOosReportWriteResult
    ) : ThreeDigitCandidateBankOosPersistResult
    data class REJECTED(val reason: String) : ThreeDigitCandidateBankOosPersistResult
}

class CompareAndPersistThreeDigitCandidateBankOosUseCase(
    private val store: ThreeDigitCandidateBankOosReportStore,
    private val comparison: ThreeDigitCandidateBankOosComparisonUseCase =
        ThreeDigitCandidateBankOosComparisonUseCase()
) {
    fun execute(request: ThreeDigitCandidateBankOosRequest): ThreeDigitCandidateBankOosPersistResult {
        val comparisonResult = comparison.execute(request)
        if (comparisonResult is ThreeDigitCandidateBankOosResult.REJECTED) {
            return ThreeDigitCandidateBankOosPersistResult.REJECTED(comparisonResult.reason)
        }
        val report = (comparisonResult as ThreeDigitCandidateBankOosResult.COMPLETED).report
        val bytes = runCatching { ThreeDigitCandidateBankOosReportCodec.encode(report) }.getOrElse {
            return ThreeDigitCandidateBankOosPersistResult.REJECTED(
                it.message ?: "Candidate OOS report failed immutable validation."
            )
        }
        val persisted = when (val result = store.append(report)) {
            ThreeDigitCandidateBankOosReportWriteResult.INSERTED,
            ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL -> result
            is ThreeDigitCandidateBankOosReportWriteResult.REJECTED ->
                return ThreeDigitCandidateBankOosPersistResult.REJECTED(result.reason)
        }
        val readBack = store.read(report.reportId)
            ?: return ThreeDigitCandidateBankOosPersistResult.REJECTED(
                "Persisted Candidate OOS report failed read-back verification."
            )
        if (!ThreeDigitCandidateBankOosReportCodec.encode(readBack).contentEquals(bytes)) {
            return ThreeDigitCandidateBankOosPersistResult.REJECTED(
                "Persisted Candidate OOS report differs from its immutable source content."
            )
        }
        return ThreeDigitCandidateBankOosPersistResult.COMPLETED(report, persisted)
    }
}
