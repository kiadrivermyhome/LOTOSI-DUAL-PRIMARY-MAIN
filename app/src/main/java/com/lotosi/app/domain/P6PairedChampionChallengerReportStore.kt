package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

sealed interface P6PairedReportWriteResult {
    data object INSERTED : P6PairedReportWriteResult
    data object ALREADY_IDENTICAL : P6PairedReportWriteResult
    data class REJECTED(val reason: String) : P6PairedReportWriteResult
}

sealed interface P6PairedReportReadResult {
    data class Valid(val report: P6PairedChampionChallengerReport) : P6PairedReportReadResult
    data class Invalid(val storageKey: String, val reason: String) : P6PairedReportReadResult
}

/**
 * Aggregate comparison journal. It references the already-persisted target
 * Evaluation receipts by their validated content-derived identities only
 * through their exact draw/snapshot lineage; it does not duplicate per-ticket
 * evaluation rows or write Champion/Registry state.
 */
interface P6PairedChampionChallengerReportStore {
    fun append(report: P6PairedChampionChallengerReport): P6PairedReportWriteResult
    fun read(reportId: String): P6PairedChampionChallengerReport?
    fun readAll(): List<P6PairedReportReadResult>
}

object P6PairedChampionChallengerReportCodec {
    private const val MAGIC = 0x4C503643 // LP6C
    private const val FORMAT_VERSION = 2
    private const val LEGACY_FORMAT_VERSION = 1
    const val MAX_REPORT_BYTES = 16 * 1024 * 1024
    private const val CERTIFICATION = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED"
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    fun withIdentity(draft: P6PairedChampionChallengerReport): P6PairedChampionChallengerReport {
        require(draft.reportId.isEmpty()) { "Paired report identity must be empty before hashing." }
        val digest = sha256(encodeContent(draft))
        return draft.copy(reportId = digest)
    }

    fun validate(report: P6PairedChampionChallengerReport): String? {
        if (report.formatVersion !in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
            return "P6 paired report format version is unsupported."
        }
        if (!report.reportId.matches(SHA256)) return "P6 paired report identity is malformed."
        val product = LotteryProduct.entries.singleOrNull { it.productId == report.productId }
            ?: return "P6 paired report product is unknown."
        if (product.mainNumberCount == null || product.mainNumberMax == null) {
            return "P6 paired report accepts numeric products only."
        }
        if (product.drawSlots.none { it.slotId == report.drawSlot }) {
            return "P6 paired report draw slot is not configured."
        }
        if (!TRACK_ID.matches(report.championTrackId) ||
            !TOKEN.matches(report.championPredictorId) ||
            !TOKEN.matches(report.championPredictorVersion) ||
            !TOKEN.matches(report.championModelVersion) ||
            !TOKEN.matches(report.scorePolicyVersion) ||
            !TOKEN.matches(report.evaluationVersion)
        ) return "P6 paired report Champion or policy identity is malformed."
        if (!report.trainingFreezeAt.isBefore(report.oosStartAt) ||
            report.oosStartAt.isAfter(report.oosEndAt)
        ) return "P6 paired report chronology is invalid."
        if (report.formatVersion == FORMAT_VERSION) {
            val evaluatedAt = report.evaluatedAt
                ?: return "P6 paired report is missing its evaluation timestamp."
            if (evaluatedAt.isBefore(report.oosEndAt) || report.deterministicSeed == null) {
                return "P6 paired report replay metadata is incomplete or chronologically invalid."
            }
        } else if (report.evaluatedAt != null || report.deterministicSeed != null) {
            return "Legacy P6 paired report cannot contain v2 replay metadata."
        }
        if (report.certificationStatus != CERTIFICATION) {
            return "P6 paired report cannot claim certification or promotion."
        }
        if (report.challengerCount !in 1..100 ||
            report.results.size != report.challengerCount ||
            report.results.map { it.challengerTrackId }.distinct().size != report.results.size ||
            report.championTrackId in report.results.map { it.challengerTrackId }
        ) return "P6 paired report Challenger family is incomplete or duplicated."
        if (report.familyWiseTestCount !in 0..report.challengerCount) {
            return "P6 paired report family-wise test count is invalid."
        }

        val slot = product.drawSlots.single { it.slotId == report.drawSlot }
        var referenceTargets: List<Pair<String, Instant>>? = null
        var referenceSharedLineage: List<List<String>>? = null
        var referenceBudget: Int? = null
        var computedFamilyTests = 0

        for (result in report.results) {
            if (!TRACK_ID.matches(result.challengerTrackId) ||
                !TOKEN.matches(result.challengerPredictorId) ||
                !TOKEN.matches(result.challengerPredictorVersion) ||
                !TOKEN.matches(result.challengerModelVersion)
            ) return "P6 paired report Challenger identity is malformed."
            if (result.drawCount !in 1..10_000 ||
                result.perDrawScores.size != result.drawCount ||
                result.ticketBudgetPerDraw !in 1..100
            ) return "P6 paired report target count or ticket budget is invalid."
            if (referenceBudget != null && referenceBudget != result.ticketBudgetPerDraw) {
                return "P6 paired report mixes ticket budgets across its Challenger family."
            }
            referenceBudget = result.ticketBudgetPerDraw

            val targets = result.perDrawScores.map { it.targetDrawId to it.targetDrawAt }
            if (targets.distinct().size != result.drawCount ||
                targets.map { it.second } != targets.map { it.second }.sorted()
            ) return "P6 paired report targets are duplicated or not chronological."
            if (referenceTargets != null && referenceTargets != targets) {
                return "P6 paired report Challengers do not share the exact same target set."
            }
            referenceTargets = targets

            var championTotal = 0.0
            var challengerTotal = 0.0
            var differentialTotal = 0.0
            result.perDrawScores.forEach { draw ->
                if (draw.targetDrawId.isBlank() || draw.targetDrawId.length > 128 ||
                    !draw.inputSnapshotId.matches(SHA256) ||
                    !draw.historyFingerprint.matches(SHA256) ||
                    !draw.championAverageHitsPerTicket.isFinite() ||
                    !draw.challengerAverageHitsPerTicket.isFinite() ||
                    !draw.challengerMinusChampionHitsPerTicket.isFinite() ||
                    draw.championAverageHitsPerTicket !in 0.0..product.mainNumberCount.toDouble() ||
                    draw.challengerAverageHitsPerTicket !in 0.0..product.mainNumberCount.toDouble() ||
                    abs(draw.challengerMinusChampionHitsPerTicket -
                        (draw.challengerAverageHitsPerTicket - draw.championAverageHitsPerTicket)) > 1e-12
                ) return "P6 paired report contains an invalid draw-level score or lineage digest."
                if (draw.targetDrawAt.isBefore(report.oosStartAt) ||
                    draw.targetDrawAt.isAfter(report.oosEndAt) ||
                    !report.trainingFreezeAt.isBefore(draw.targetDrawAt)
                ) return "P6 paired report target is outside the frozen OOS chronology."
                if (report.formatVersion == FORMAT_VERSION) {
                    if (!draw.championForecastRunId.orEmpty().matches(FORECAST_RUN_ID) ||
                        draw.championForecastReceiptSha256?.matches(SHA256) != true ||
                        draw.championEvaluationId?.matches(SHA256) != true ||
                        !draw.challengerForecastRunId.orEmpty().matches(FORECAST_RUN_ID) ||
                        draw.challengerForecastReceiptSha256?.matches(SHA256) != true ||
                        draw.challengerEvaluationId?.matches(SHA256) != true ||
                        draw.actualEvidenceSha256BySource.size !in 2..3 ||
                        draw.actualEvidenceSha256BySource.keys.any { !SOURCE_ID.matches(it) } ||
                        draw.actualEvidenceSha256BySource.values.any { !it.matches(SHA256) }
                    ) return "P6 paired report is missing exact Forecast/Evaluation/evidence lineage."
                    if (draw.championForecastRunId == draw.challengerForecastRunId ||
                        draw.championForecastReceiptSha256 == draw.challengerForecastReceiptSha256 ||
                        draw.championEvaluationId == draw.challengerEvaluationId
                    ) return "P6 paired report Champion and Challenger receipt references are not distinct."
                } else if (
                    draw.championForecastRunId != null ||
                    draw.championForecastReceiptSha256 != null ||
                    draw.championEvaluationId != null ||
                    draw.challengerForecastRunId != null ||
                    draw.challengerForecastReceiptSha256 != null ||
                    draw.challengerEvaluationId != null ||
                    draw.actualEvidenceSha256BySource.isNotEmpty()
                ) return "Legacy P6 paired report cannot contain v2 receipt lineage.";
                val local = draw.targetDrawAt.atZone(ZONE)
                if (!product.isScheduled(local.dayOfWeek, report.drawSlot) ||
                    local.toLocalTime().isBefore(slot.windowStart) ||
                    local.toLocalTime().isAfter(slot.windowEnd)
                ) return "P6 paired report actual target timestamp is outside its configured publication window."
                championTotal += draw.championAverageHitsPerTicket
                challengerTotal += draw.challengerAverageHitsPerTicket
                differentialTotal += draw.challengerMinusChampionHitsPerTicket
            }

            if (report.formatVersion == FORMAT_VERSION) {
                val draws = result.perDrawScores
                val championRunIds = draws.map { it.championForecastRunId }
                val championForecastDigests = draws.map { it.championForecastReceiptSha256 }
                val championEvaluationIds = draws.map { it.championEvaluationId }
                val challengerRunIds = draws.map { it.challengerForecastRunId }
                val challengerForecastDigests = draws.map { it.challengerForecastReceiptSha256 }
                val challengerEvaluationIds = draws.map { it.challengerEvaluationId }
                if (championRunIds.distinct().size != draws.size ||
                    championForecastDigests.distinct().size != draws.size ||
                    championEvaluationIds.distinct().size != draws.size ||
                    challengerRunIds.distinct().size != draws.size ||
                    challengerForecastDigests.distinct().size != draws.size ||
                    challengerEvaluationIds.distinct().size != draws.size
                ) return "P6 paired report reuses a Forecast/Evaluation reference across target draws."

                val sharedLineage = draws.map { draw ->
                    buildList {
                        add(draw.inputSnapshotId)
                        add(draw.historyFingerprint)
                        add(requireNotNull(draw.championForecastRunId))
                        add(requireNotNull(draw.championForecastReceiptSha256))
                        add(requireNotNull(draw.championEvaluationId))
                        draw.actualEvidenceSha256BySource.toSortedMap().forEach { (source, digest) ->
                            add(source)
                            add(digest)
                        }
                    }
                }
                if (referenceSharedLineage != null && referenceSharedLineage != sharedLineage) {
                    return "P6 paired Challengers do not share the exact Champion receipts, snapshot, fingerprint and actual evidence for every target."
                }
                referenceSharedLineage = sharedLineage
            }

            val n = result.drawCount.toDouble()
            if (!result.championAverageHitsPerTicket.isFinite() ||
                !result.challengerAverageHitsPerTicket.isFinite() ||
                !result.meanHitsDeltaPerTicket.isFinite() ||
                abs(result.championAverageHitsPerTicket - championTotal / n) > 1e-12 ||
                abs(result.challengerAverageHitsPerTicket - challengerTotal / n) > 1e-12 ||
                abs(result.meanHitsDeltaPerTicket - differentialTotal / n) > 1e-12
            ) return "P6 paired report aggregates do not reproduce from draw-level scores."

            val diagnostics = result.diagnostics
            val minimumBootstrapIterations = if (report.formatVersion == FORMAT_VERSION) 10_000 else 100
            if (diagnostics.sampleCount != result.drawCount ||
                diagnostics.bootstrapIterations !in minimumBootstrapIterations..100_000 ||
                diagnostics.meanBaselineDelta?.let {
                    !it.isFinite() || abs(it - result.meanHitsDeltaPerTicket) > 1e-12
                } == true ||
                diagnostics.status == P6OosStatisticalStatus.INSUFFICIENT_SAMPLE &&
                    result.drawCount >= P6OosStatisticalDiagnosticsCalculator.MIN_INFERENTIAL_DRAWS
            ) return "P6 paired report diagnostic sample or bootstrap metadata is inconsistent."
            val optional = listOf(
                diagnostics.meanBaselineDelta,
                diagnostics.movingBlockBootstrapLower95,
                diagnostics.movingBlockBootstrapUpper95,
                diagnostics.dieboldMarianoHacStatistic,
                diagnostics.dieboldMarianoTwoSidedPValue,
                diagnostics.ljungBoxQ,
                diagnostics.ljungBoxPValue,
                diagnostics.runsZStatistic,
                diagnostics.runsTwoSidedPValue
            ).filterNotNull()
            if (optional.any { !it.isFinite() } ||
                diagnostics.dieboldMarianoTwoSidedPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.ljungBoxPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.runsTwoSidedPValue?.let { it !in 0.0..1.0 } == true ||
                diagnostics.movingBlockBootstrapLower95 != null &&
                    diagnostics.movingBlockBootstrapUpper95 != null &&
                    diagnostics.movingBlockBootstrapLower95 > diagnostics.movingBlockBootstrapUpper95
            ) return "P6 paired report contains invalid statistical diagnostics."

            val student = result.studentTAudit
            if (student != null) {
                if (result.drawCount < 2 ||
                    student.sampleCount != result.drawCount ||
                    student.degreesOfFreedom != result.drawCount - 1 ||
                    student.confidenceLevel != 0.95 ||
                    !student.mean.isFinite() ||
                    abs(student.mean - result.meanHitsDeltaPerTicket) > 1e-12 ||
                    !student.sampleVariance.isFinite() || student.sampleVariance < 0.0 ||
                    !student.standardError.isFinite() || student.standardError < 0.0 ||
                    !student.criticalValue.isFinite() || student.criticalValue <= 0.0 ||
                    !student.lowerBound.isFinite() || !student.upperBound.isFinite() ||
                    student.lowerBound > student.mean || student.upperBound < student.mean ||
                    abs(student.standardError * student.standardError -
                        student.sampleVariance / student.sampleCount) > 1e-10
                ) return "P6 paired report Student-t interval is invalid."
            }
            result.holmAdjustedPValue?.let {
                if (!it.isFinite() || it !in 0.0..1.0) return "P6 paired report Holm p-value is invalid."
                computedFamilyTests++
            }
        }
        if (computedFamilyTests != report.familyWiseTestCount) {
            return "P6 paired report family-wise test count does not match adjusted Challenger p-values."
        }
        if (sha256(encodeContent(report.copy(reportId = ""))) != report.reportId) {
            return "P6 paired report digest does not match its immutable content."
        }
        return null
    }

    fun encode(report: P6PairedChampionChallengerReport): ByteArray {
        validate(report)?.let { error(it) }
        val bytes = encodeContent(report)
        require(bytes.size <= MAX_REPORT_BYTES) { "P6 paired report exceeds the storage limit." }
        return bytes
    }

    fun decode(bytes: ByteArray): P6PairedChampionChallengerReport {
        require(bytes.isNotEmpty() && bytes.size <= MAX_REPORT_BYTES) {
            "P6 paired report size is invalid."
        }
        val report = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "P6 paired report magic is invalid." }
            val formatVersion = input.readInt()
            require(formatVersion in LEGACY_FORMAT_VERSION..FORMAT_VERSION) {
                "P6 paired report format is unsupported."
            }
            val reportId = input.readUTF()
            val productId = input.readUTF()
            val drawSlot = input.readUTF()
            val championTrackId = input.readUTF()
            val championPredictorId = input.readUTF()
            val championPredictorVersion = input.readUTF()
            val championModelVersion = input.readUTF()
            val scorePolicyVersion = input.readUTF()
            val trainingFreezeAt = readInstant(input)
            val oosStartAt = readInstant(input)
            val oosEndAt = readInstant(input)
            val evaluationVersion = input.readUTF()
            val challengerCount = input.readInt()
            val familyWiseTestCount = input.readInt()
            val resultCount = input.readInt()
            require(resultCount in 1..100) { "P6 Challenger result count is invalid." }
            val results = List(resultCount) {
                val trackId = input.readUTF()
                val predictorId = input.readUTF()
                val predictorVersion = input.readUTF()
                val modelVersion = input.readUTF()
                val drawCount = input.readInt()
                val ticketBudget = input.readInt()
                val championAverage = input.readDouble()
                val challengerAverage = input.readDouble()
                val meanDelta = input.readDouble()
                require(drawCount in 1..10_000) { "P6 paired target count is invalid." }
                val perDraw = List(drawCount) {
                    P6PairedDrawScore(
                        targetDrawId = input.readUTF(),
                        targetDrawAt = readInstant(input),
                        inputSnapshotId = input.readUTF(),
                        historyFingerprint = input.readUTF(),
                        championAverageHitsPerTicket = input.readDouble(),
                        challengerAverageHitsPerTicket = input.readDouble(),
                        challengerMinusChampionHitsPerTicket = input.readDouble()
                    )
                }
                val diagnostics = readDiagnostics(input)
                val holm = readOptionalDouble(input)
                val student = if (input.readBoolean()) readStudentT(input) else null
                P6PairedChallengerResult(
                    challengerTrackId = trackId,
                    challengerPredictorId = predictorId,
                    challengerPredictorVersion = predictorVersion,
                    challengerModelVersion = modelVersion,
                    drawCount = drawCount,
                    ticketBudgetPerDraw = ticketBudget,
                    championAverageHitsPerTicket = championAverage,
                    challengerAverageHitsPerTicket = challengerAverage,
                    meanHitsDeltaPerTicket = meanDelta,
                    perDrawScores = perDraw,
                    diagnostics = diagnostics,
                    holmAdjustedPValue = holm,
                    studentTAudit = student
                )
            }
            val certificationStatus = input.readUTF()
            val extension = if (formatVersion == FORMAT_VERSION) {
                val evaluatedAt = readInstant(input)
                val deterministicSeed = input.readLong()
                val resultCount = input.readInt()
                require(resultCount == results.size) {
                    "P6 paired report extension result count differs from base payload."
                }
                val linkedResults = results.map { result ->
                    val scoreCount = input.readInt()
                    require(scoreCount == result.perDrawScores.size) {
                        "P6 paired report extension target count differs from base payload."
                    }
                    val linkedScores = result.perDrawScores.map { draw ->
                        val championRun = readOptionalString(input)
                        val championForecastSha = readOptionalString(input)
                        val championEvaluationId = readOptionalString(input)
                        val challengerRun = readOptionalString(input)
                        val challengerForecastSha = readOptionalString(input)
                        val challengerEvaluationId = readOptionalString(input)
                        val evidenceCount = input.readInt()
                        require(evidenceCount in 2..3) {
                            "P6 paired report evidence-source count is invalid."
                        }
                        val evidence = linkedMapOf<String, String>()
                        repeat(evidenceCount) {
                            val source = input.readUTF()
                            val digest = input.readUTF()
                            require(evidence.put(source, digest) == null) {
                                "P6 paired report contains a duplicate evidence source."
                            }
                        }
                        draw.copy(
                            championForecastRunId = championRun,
                            championForecastReceiptSha256 = championForecastSha,
                            championEvaluationId = championEvaluationId,
                            challengerForecastRunId = challengerRun,
                            challengerForecastReceiptSha256 = challengerForecastSha,
                            challengerEvaluationId = challengerEvaluationId,
                            actualEvidenceSha256BySource = evidence.toSortedMap()
                        )
                    }
                    result.copy(perDrawScores = linkedScores)
                }
                Triple(linkedResults, evaluatedAt, deterministicSeed)
            } else {
                Triple(results, null, null)
            }
            require(input.read() == -1) { "Trailing bytes in P6 paired report." }
            P6PairedChampionChallengerReport(
                reportId = reportId,
                productId = productId,
                drawSlot = drawSlot,
                championTrackId = championTrackId,
                championPredictorId = championPredictorId,
                championPredictorVersion = championPredictorVersion,
                championModelVersion = championModelVersion,
                scorePolicyVersion = scorePolicyVersion,
                trainingFreezeAt = trainingFreezeAt,
                oosStartAt = oosStartAt,
                oosEndAt = oosEndAt,
                evaluationVersion = evaluationVersion,
                challengerCount = challengerCount,
                familyWiseTestCount = familyWiseTestCount,
                results = extension.first,
                certificationStatus = certificationStatus,
                evaluatedAt = extension.second,
                deterministicSeed = extension.third,
                formatVersion = formatVersion
            )
        }
        validate(report)?.let { error(it) }
        require(encodeContent(report).contentEquals(bytes)) {
            "P6 paired report encoding is not canonical."
        }
        return report
    }

    private fun encodeContent(report: P6PairedChampionChallengerReport): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(report.formatVersion)
                output.writeUTF(report.reportId)
                output.writeUTF(report.productId)
                output.writeUTF(report.drawSlot)
                output.writeUTF(report.championTrackId)
                output.writeUTF(report.championPredictorId)
                output.writeUTF(report.championPredictorVersion)
                output.writeUTF(report.championModelVersion)
                output.writeUTF(report.scorePolicyVersion)
                writeInstant(output, report.trainingFreezeAt)
                writeInstant(output, report.oosStartAt)
                writeInstant(output, report.oosEndAt)
                output.writeUTF(report.evaluationVersion)
                output.writeInt(report.challengerCount)
                output.writeInt(report.familyWiseTestCount)
                output.writeInt(report.results.size)
                report.results.forEach { result ->
                    output.writeUTF(result.challengerTrackId)
                    output.writeUTF(result.challengerPredictorId)
                    output.writeUTF(result.challengerPredictorVersion)
                    output.writeUTF(result.challengerModelVersion)
                    output.writeInt(result.drawCount)
                    output.writeInt(result.ticketBudgetPerDraw)
                    output.writeDouble(result.championAverageHitsPerTicket)
                    output.writeDouble(result.challengerAverageHitsPerTicket)
                    output.writeDouble(result.meanHitsDeltaPerTicket)
                    result.perDrawScores.forEach { draw ->
                        output.writeUTF(draw.targetDrawId)
                        writeInstant(output, draw.targetDrawAt)
                        output.writeUTF(draw.inputSnapshotId)
                        output.writeUTF(draw.historyFingerprint)
                        output.writeDouble(draw.championAverageHitsPerTicket)
                        output.writeDouble(draw.challengerAverageHitsPerTicket)
                        output.writeDouble(draw.challengerMinusChampionHitsPerTicket)
                    }
                    writeDiagnostics(output, result.diagnostics)
                    writeOptionalDouble(output, result.holmAdjustedPValue)
                    output.writeBoolean(result.studentTAudit != null)
                    result.studentTAudit?.let { writeStudentT(output, it) }
                }
                output.writeUTF(report.certificationStatus)
                if (report.formatVersion == FORMAT_VERSION) {
                    writeInstant(output, requireNotNull(report.evaluatedAt))
                    output.writeLong(requireNotNull(report.deterministicSeed))
                    output.writeInt(report.results.size)
                    report.results.forEach { result ->
                        output.writeInt(result.perDrawScores.size)
                        result.perDrawScores.forEach { draw ->
                            writeOptionalString(output, draw.championForecastRunId)
                            writeOptionalString(output, draw.championForecastReceiptSha256)
                            writeOptionalString(output, draw.championEvaluationId)
                            writeOptionalString(output, draw.challengerForecastRunId)
                            writeOptionalString(output, draw.challengerForecastReceiptSha256)
                            writeOptionalString(output, draw.challengerEvaluationId)
                            val evidence = draw.actualEvidenceSha256BySource.toSortedMap()
                            output.writeInt(evidence.size)
                            evidence.forEach { (source, digest) ->
                                output.writeUTF(source)
                                output.writeUTF(digest)
                            }
                        }
                    }
                }
            }
        }.toByteArray()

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
        sampleCount = input.readInt(),
        meanBaselineDelta = readOptionalDouble(input),
        movingBlockBootstrapLower95 = readOptionalDouble(input),
        movingBlockBootstrapUpper95 = readOptionalDouble(input),
        bootstrapIterations = input.readInt(),
        bootstrapBlockLength = readOptionalInt(input),
        neweyWestLag = readOptionalInt(input),
        dieboldMarianoHacStatistic = readOptionalDouble(input),
        dieboldMarianoTwoSidedPValue = readOptionalDouble(input),
        ljungBoxLagCount = readOptionalInt(input),
        ljungBoxQ = readOptionalDouble(input),
        ljungBoxPValue = readOptionalDouble(input),
        runsCount = readOptionalInt(input),
        runsZStatistic = readOptionalDouble(input),
        runsTwoSidedPValue = readOptionalDouble(input),
        status = P6OosStatisticalStatus.valueOf(input.readUTF())
    )

    private fun writeStudentT(output: DataOutputStream, value: P6StudentTMeanInterval) {
        output.writeInt(value.sampleCount)
        output.writeInt(value.degreesOfFreedom)
        output.writeDouble(value.confidenceLevel)
        output.writeDouble(value.mean)
        output.writeDouble(value.sampleVariance)
        output.writeDouble(value.standardError)
        output.writeDouble(value.criticalValue)
        output.writeDouble(value.lowerBound)
        output.writeDouble(value.upperBound)
    }

    private fun readStudentT(input: DataInputStream) = P6StudentTMeanInterval(
        sampleCount = input.readInt(),
        degreesOfFreedom = input.readInt(),
        confidenceLevel = input.readDouble(),
        mean = input.readDouble(),
        sampleVariance = input.readDouble(),
        standardError = input.readDouble(),
        criticalValue = input.readDouble(),
        lowerBound = input.readDouble(),
        upperBound = input.readDouble()
    )

    private fun writeInstant(output: DataOutputStream, value: Instant) {
        output.writeLong(value.epochSecond)
        output.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream) =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun writeOptionalDouble(output: DataOutputStream, value: Double?) {
        output.writeBoolean(value != null)
        value?.let(output::writeDouble)
    }

    private fun readOptionalDouble(input: DataInputStream): Double? =
        if (input.readBoolean()) input.readDouble() else null

    private fun writeOptionalString(output: DataOutputStream, value: String?) {
        output.writeBoolean(value != null)
        value?.let(output::writeUTF)
    }

    private fun readOptionalString(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null

    private fun writeOptionalInt(output: DataOutputStream, value: Int?) {
        output.writeBoolean(value != null)
        value?.let(output::writeInt)
    }

    private fun readOptionalInt(input: DataInputStream): Int? =
        if (input.readBoolean()) input.readInt() else null

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private val TRACK_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val FORECAST_RUN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    private val SOURCE_ID = Regex("[A-Z][A-Z0-9_]{0,63}")
}

sealed interface P6PairedChampionChallengerPersistenceResult {
    data class COMPLETED(
        val report: P6PairedChampionChallengerReport,
        val persistence: P6PairedReportWriteResult
    ) : P6PairedChampionChallengerPersistenceResult

    data class REJECTED(val reason: String) : P6PairedChampionChallengerPersistenceResult
}

/** Validates the paired tracks first, then appends one immutable aggregate report. */
class CompareAndPersistP6PairedChampionChallengerUseCase(
    private val comparison: P6PairedChampionChallengerComparisonUseCase,
    private val reportStore: P6PairedChampionChallengerReportStore
) {
    fun execute(request: P6PairedOosComparisonRequest): P6PairedChampionChallengerPersistenceResult {
        val comparisonResult = comparison.execute(request)
        if (comparisonResult !is P6PairedChampionChallengerResult.COMPLETED) {
            return P6PairedChampionChallengerPersistenceResult.REJECTED(
                (comparisonResult as P6PairedChampionChallengerResult.REJECTED).reason
            )
        }
        val report = runCatching {
            P6PairedChampionChallengerReportCodec.withIdentity(comparisonResult.report)
        }.getOrElse {
            return P6PairedChampionChallengerPersistenceResult.REJECTED(
                it.message ?: "P6 paired report identity generation failed."
            )
        }
        return when (val saved = reportStore.append(report)) {
            P6PairedReportWriteResult.INSERTED,
            P6PairedReportWriteResult.ALREADY_IDENTICAL -> {
                val persisted = reportStore.read(report.reportId)
                    ?: return P6PairedChampionChallengerPersistenceResult.REJECTED(
                        "P6 paired report failed immutable read-back."
                    )
                if (!P6PairedChampionChallengerReportCodec.encode(persisted).contentEquals(
                        P6PairedChampionChallengerReportCodec.encode(report)
                    )
                ) {
                    P6PairedChampionChallengerPersistenceResult.REJECTED(
                        "P6 paired report read-back differs from the requested content."
                    )
                } else {
                    P6PairedChampionChallengerPersistenceResult.COMPLETED(persisted, saved)
                }
            }
            is P6PairedReportWriteResult.REJECTED ->
                P6PairedChampionChallengerPersistenceResult.REJECTED(saved.reason)
        }
    }
}
