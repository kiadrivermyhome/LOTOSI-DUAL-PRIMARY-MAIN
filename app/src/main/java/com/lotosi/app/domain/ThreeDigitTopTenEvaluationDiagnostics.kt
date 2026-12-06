package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.abs

data class ThreeDigitAblationMissedActualRank(val code: String, val ablatedRank: Int)

data class ThreeDigitTopTenAblationEvaluation(
    val variantId: String,
    val methodId: String,
    val componentId: String,
    val baselineHitCount: Int,
    val ablatedHitCount: Int,
    val hitDelta: Int,
    val ablatedTopTen: List<String>,
    val matchedCodes: List<String>,
    val falsePositiveCodes: List<String>,
    val missedActualRanks: List<ThreeDigitAblationMissedActualRank>
)

data class ThreeDigitTopTenEvaluationDiagnostics(
    val analysisVersion: String,
    val scoreRemovalPolicy: String,
    val scope: ThreeDigitTopTenForecastScope,
    val methodDetails: List<ThreeDigitTopTenMethodEvaluation>,
    val ablations: List<ThreeDigitTopTenAblationEvaluation>,
    val certificationStatus: String
)

/**
 * Leave-one-score-component-out diagnostics for an already frozen G3 receipt.
 * A component is set to zero for every code; remaining weights are not
 * renormalized. This creates descriptive per-target Challenger variants only.
 */
object ThreeDigitTopTenAblationCalculator {
    const val ANALYSIS_VERSION = "g3-component-ablation-v1"
    const val SCORE_REMOVAL_POLICY = "ZERO_COMPONENT_NO_RENORMALIZATION"
    const val CERTIFICATION_STATUS = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED"
    private const val CODE_COUNT = 1000
    private const val TOP_K = 10
    private const val TOLERANCE = 1e-12
    private val THREE_DIGIT = Regex("\\d{3}")

    fun calculate(
        forecast: ThreeDigitTopTenForecastReceipt,
        actualCodes: Set<String>,
        methodDetails: List<ThreeDigitTopTenMethodEvaluation>
    ): ThreeDigitTopTenEvaluationDiagnostics {
        ThreeDigitTopTenForecastReceiptCodec.validate(forecast)?.let { error(it) }
        require(actualCodes.isNotEmpty() && actualCodes.all { it.matches(THREE_DIGIT) }) {
            "Ablation requires a non-empty exact three-digit actual set."
        }
        val ablations = when (forecast.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> specialAblations(forecast, actualCodes)
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> v32Ablations(forecast, actualCodes)
        }
        return ThreeDigitTopTenEvaluationDiagnostics(
            analysisVersion = ANALYSIS_VERSION,
            scoreRemovalPolicy = SCORE_REMOVAL_POLICY,
            scope = forecast.scope,
            methodDetails = methodDetails.toList(),
            ablations = ablations,
            certificationStatus = CERTIFICATION_STATUS
        )
    }

    private fun specialAblations(
        forecast: ThreeDigitTopTenForecastReceipt,
        actualCodes: Set<String>
    ): List<ThreeDigitTopTenAblationEvaluation> {
        val output = mutableListOf<ThreeDigitTopTenAblationEvaluation>()
        val weights = forecast.adaptiveMethodWeights
        require(weights.size == 3 && weights.all { it.isFinite() && it >= 0.0 }) {
            "SPECIAL adaptive weights are invalid."
        }
        for (method in forecast.methods) {
            if (method.methodId != "BLEND_60_40" && method.methodId != "ADAPTIVE") continue
            val ranking = method.completeRanking
            require(ranking.size == CODE_COUNT) {
                "SPECIAL ablation requires the complete 000–999 ranking."
            }
            val recentDenominator = minOf(100, forecast.trainingDrawCount).toDouble()
            val rows = ranking.map { row ->
                val overall = row.totalOccurrenceCount.toDouble() / forecast.trainingDrawCount
                val recent = requireNotNull(row.recent100OccurrenceCount).toDouble() / recentDenominator
                val overallCoefficient: Double
                val recentCoefficient: Double
                when (method.methodId) {
                    "BLEND_60_40" -> {
                        overallCoefficient = 0.60
                        recentCoefficient = 0.40
                    }
                    "ADAPTIVE" -> {
                        overallCoefficient = weights[0] + 0.60 * weights[2]
                        recentCoefficient = weights[1] + 0.40 * weights[2]
                    }
                    else -> error("Unsupported SPECIAL ablation method.")
                }
                val overallContribution = overallCoefficient * overall
                val recentContribution = recentCoefficient * recent
                val reconstructed = overallContribution + recentContribution
                require(abs(reconstructed - row.score) <= TOLERANCE) {
                    "SPECIAL source-score replay mismatch for " + row.code + "/" + method.methodId
                }
                SpecialReplayRow(
                    row.code, row.totalOccurrenceCount, overallContribution,
                    recentContribution, row.score
                )
            }
            val canonical = rows.sortedWith(specialComparator { it.originalScore })
            require(canonical.map { it.code } == ranking.map { it.code }) {
                "SPECIAL source tie-break replay differs from the frozen full ranking."
            }
            val baselineHits = method.topTen.count { it.code in actualCodes }
            output += ablate(
                method.methodId, actualCodes, rows, "OVERALL_FREQUENCY",
                { it.originalScore - it.overallContribution },
                { left, right -> specialTieBreak(left.code, left.totalCount, right.code, right.totalCount) },
                baselineHits
            )
            output += ablate(
                method.methodId, actualCodes, rows, "RECENT_100_FREQUENCY",
                { it.originalScore - it.recentContribution },
                { left, right -> specialTieBreak(left.code, left.totalCount, right.code, right.totalCount) },
                baselineHits
            )
        }
        require(output.size == 4) {
            "SPECIAL component ablation requires BLEND_60_40 and ADAPTIVE methods."
        }
        return output
    }

    private fun specialComparator(score: (SpecialReplayRow) -> Double): Comparator<SpecialReplayRow> =
        compareByDescending<SpecialReplayRow> { score(it) }
            .thenByDescending { it.totalCount }
            .thenBy { it.code.toInt() }

    private fun specialTieBreak(
        leftCode: String,
        leftCount: Int,
        rightCode: String,
        rightCount: Int
    ): Int = compareValues(rightCount, leftCount)
        .takeIf { it != 0 } ?: compareValues(leftCode.toInt(), rightCode.toInt())

    private fun v32Ablations(
        forecast: ThreeDigitTopTenForecastReceipt,
        actualCodes: Set<String>
    ): List<ThreeDigitTopTenAblationEvaluation> {
        require(forecast.methods.size == 1) {
            "V3.2 pooled ablation requires exactly one adaptive method."
        }
        val method = forecast.methods.single()
        require(method.methodId == "ADAPTIVE_FINAL") { "V3.2 ablation method identity is invalid." }
        val ranking = method.completeRanking
        require(ranking.size == CODE_COUNT) {
            "V3.2 ablation requires the complete 000–999 ranking."
        }
        val weights = forecast.adaptiveMethodWeights
        require(weights.size == 3 && weights.all { it.isFinite() && it >= 0.0 }) {
            "V3.2 adaptive weights are invalid."
        }
        val nonUniform = requireNotNull(forecast.v32NonUniformAt05) {
            "V3.2 non-uniform score gate is missing from the frozen receipt."
        }

        val overallDenominator = ranking.sumOf { it.totalOccurrenceCount }.toDouble() + CODE_COUNT
        val recent30Denominator = ranking.sumOf { requireNotNull(it.recent30OccurrenceCount) }.toDouble() + CODE_COUNT
        val recent100Denominator = ranking.sumOf { requireNotNull(it.recent100OccurrenceCount) }.toDouble() + CODE_COUNT
        val recent300Denominator = ranking.sumOf { requireNotNull(it.recent300OccurrenceCount) }.toDouble() + CODE_COUNT
        val decayedDenominator = ranking.sumOf { requireNotNull(it.decayedWeight) } + CODE_COUNT

        val rows = ranking.map { row ->
            val overall = (row.totalOccurrenceCount + 1.0) / overallDenominator
            val recent30 = (requireNotNull(row.recent30OccurrenceCount) + 1.0) / recent30Denominator
            val recent100 = (requireNotNull(row.recent100OccurrenceCount) + 1.0) / recent100Denominator
            val recent300 = (requireNotNull(row.recent300OccurrenceCount) + 1.0) / recent300Denominator
            val decay = (requireNotNull(row.decayedWeight) + 1.0) / decayedDenominator
            val overallCoefficient = if (nonUniform) {
                0.50 * 0.30 + 0.50 * (weights[0] + 0.60 * weights[2])
            } else 0.30
            val recent30Coefficient = if (nonUniform) 0.50 * 0.20 else 0.20
            val recent100Coefficient = if (nonUniform) {
                0.50 * 0.20 + 0.50 * (weights[1] + 0.40 * weights[2])
            } else 0.20
            val recent300Coefficient = if (nonUniform) 0.50 * 0.10 else 0.10
            val decayCoefficient = if (nonUniform) 0.50 * 0.20 else 0.20
            val overallPart = overallCoefficient * overall
            val recent30Part = recent30Coefficient * recent30
            val recent100Part = recent100Coefficient * recent100
            val recent300Part = recent300Coefficient * recent300
            val decayPart = decayCoefficient * decay
            val reconstructed = overallPart + recent30Part + recent100Part + recent300Part + decayPart
            require(abs(reconstructed - row.score) <= TOLERANCE) {
                "V3.2 source-score replay mismatch for " + row.code
            }
            V32ReplayRow(
                row.code,
                row.totalOccurrenceCount,
                requireNotNull(row.recent30OccurrenceCount),
                overallPart,
                recent30Part,
                recent100Part,
                recent300Part,
                decayPart,
                row.score
            )
        }
        val canonical = rows.sortedWith(v32Comparator { it.originalScore })
        require(canonical.map { it.code } == ranking.map { it.code }) {
            "V3.2 source tie-break replay differs from the frozen full ranking."
        }
        val baselineHits = method.topTen.count { it.code in actualCodes }
        return listOf(
            "OVERALL_FREQUENCY",
            "RECENT_30_FREQUENCY",
            "RECENT_100_FREQUENCY",
            "RECENT_300_FREQUENCY",
            "EXPONENTIAL_DECAY"
        ).map { componentId ->
            ablate(
                method.methodId,
                actualCodes,
                rows,
                componentId,
                { it.originalScore - it.component(componentId) },
                { left, right -> v32TieBreak(left, right) },
                baselineHits
            )
        }
    }

    private fun V32ReplayRow.component(componentId: String): Double = when (componentId) {
        "OVERALL_FREQUENCY" -> overallContribution
        "RECENT_30_FREQUENCY" -> recent30Contribution
        "RECENT_100_FREQUENCY" -> recent100Contribution
        "RECENT_300_FREQUENCY" -> recent300Contribution
        "EXPONENTIAL_DECAY" -> decayContribution
        else -> error("Unknown V3.2 ablation component.")
    }

    private fun v32Comparator(score: (V32ReplayRow) -> Double): Comparator<V32ReplayRow> =
        compareByDescending<V32ReplayRow> { score(it) }
            .thenByDescending { it.recent30Count }
            .thenByDescending { it.totalCount }
            .thenBy { it.code.toInt() }

    private fun v32TieBreak(left: V32ReplayRow, right: V32ReplayRow): Int =
        compareValues(right.recent30Count, left.recent30Count)
            .takeIf { it != 0 }
            ?: compareValues(right.totalCount, left.totalCount).takeIf { it != 0 }
            ?: compareValues(left.code.toInt(), right.code.toInt())

    private data class SpecialReplayRow(
        val code: String,
        val totalCount: Int,
        val overallContribution: Double,
        val recentContribution: Double,
        val originalScore: Double
    )

    private data class V32ReplayRow(
        val code: String,
        val totalCount: Int,
        val recent30Count: Int,
        val overallContribution: Double,
        val recent30Contribution: Double,
        val recent100Contribution: Double,
        val recent300Contribution: Double,
        val decayContribution: Double,
        val originalScore: Double
    )

    private fun <T> ablate(
        methodId: String,
        actualCodes: Set<String>,
        rows: List<T>,
        componentId: String,
        score: (T) -> Double,
        tieBreak: (T, T) -> Int,
        baselineHitCount: Int
    ): ThreeDigitTopTenAblationEvaluation {
        val ranked = rows.sortedWith { left, right ->
            val byScore = compareValues(score(right), score(left))
            if (byScore != 0) byScore else tieBreak(left, right)
        }
        val topTen = ranked.take(TOP_K).map {
            when (it) {
                is SpecialReplayRow -> it.code
                is V32ReplayRow -> it.code
                else -> error("Unsupported G3 ablation row.")
            }
        }
        require(topTen.size == TOP_K && topTen.distinct().size == TOP_K)
        val matched = topTen.filter { it in actualCodes }
        val falsePositive = topTen.filter { it !in actualCodes }
        val rankByCode = ranked.mapIndexed { index, row ->
            val code = when (row) {
                is SpecialReplayRow -> row.code
                is V32ReplayRow -> row.code
                else -> error("Unsupported G3 ablation row.")
            }
            code to index + 1
        }.toMap()
        val missed = actualCodes.filter { it !in topTen }.sorted().map { actual ->
            ThreeDigitAblationMissedActualRank(
                actual,
                rankByCode[actual] ?: error("Ablation ranking cannot resolve an actual code.")
            )
        }
        return ThreeDigitTopTenAblationEvaluation(
            variantId = methodId + "." + componentId,
            methodId = methodId,
            componentId = componentId,
            baselineHitCount = baselineHitCount,
            ablatedHitCount = matched.size,
            hitDelta = matched.size - baselineHitCount,
            ablatedTopTen = topTen,
            matchedCodes = matched,
            falsePositiveCodes = falsePositive,
            missedActualRanks = missed
        )
    }
}

/** Versioned nested payload stored inside the single authoritative Evaluation Receipt. */
object ThreeDigitTopTenEvaluationDiagnosticsCodec {
    private const val MAGIC = 0x4C543344 // LT3D
    private const val VERSION = 1
    const val MAX_DIAGNOSTICS_BYTES = 4 * 1024 * 1024
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val THREE_DIGIT = Regex("\\d{3}")

    fun validate(
        diagnostics: ThreeDigitTopTenEvaluationDiagnostics,
        actualPayload: LotteryResultPayload,
        tickets: List<ForecastTicketEvaluation>
    ): String? {
        if (!diagnostics.analysisVersion.matches(TOKEN) ||
            diagnostics.analysisVersion != ThreeDigitTopTenAblationCalculator.ANALYSIS_VERSION
        ) return "G3 diagnostics analysis version is invalid."
        if (diagnostics.scoreRemovalPolicy != ThreeDigitTopTenAblationCalculator.SCORE_REMOVAL_POLICY ||
            diagnostics.certificationStatus != ThreeDigitTopTenAblationCalculator.CERTIFICATION_STATUS
        ) return "G3 ablation policy or certification status is invalid."
        val payload = actualPayload as? LotteryResultPayload.ThreeDigitDraw
            ?: return "G3 diagnostics cannot be attached to a numeric evaluation."
        val actualCodes = when (diagnostics.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> payload.prizeGroups["SPECIAL"].orEmpty()
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> payload.prizeGroups.values.flatten()
        }.filter { it.matches(THREE_DIGIT) }.distinct().toSet()
        if (actualCodes.isEmpty()) return "G3 diagnostics has no actual codes in its declared scope."
        val groupKey = diagnostics.scope.actualSetKey
        if (diagnostics.methodDetails.isEmpty() || diagnostics.methodDetails.size != tickets.size ||
            diagnostics.methodDetails.size > 4
        ) return "G3 method diagnostics do not match evaluation ticket count."
        val methods = diagnostics.methodDetails.associateBy { it.methodId }
        if (methods.size != diagnostics.methodDetails.size) return "G3 diagnostics has duplicate method IDs."
        diagnostics.methodDetails.forEachIndexed { index, method ->
            val topTen = method.topTen
            if (topTen.size != 10 || topTen.distinct().size != 10 || topTen.any { !it.matches(THREE_DIGIT) }) {
                return "G3 diagnostic method has an invalid Top-10."
            }
            val expectedMatched = topTen.filter { it in actualCodes }
            val expectedFalsePositive = topTen.filter { it !in actualCodes }
            val expectedMissed = actualCodes.filter { it !in topTen }.toSet()
            if (method.matchedCodes != expectedMatched || method.falsePositiveCodes != expectedFalsePositive ||
                method.missedActuals.map { it.code }.toSet() != expectedMissed ||
                method.missedActuals.size != expectedMissed.size
            ) return "G3 method hit/miss explanation does not reproduce from the canonical actual result."
            val expectedUnion = (topTen + actualCodes).toSet()
            if (method.codeExplanations.map { it.code }.toSet() != expectedUnion ||
                method.codeExplanations.size != expectedUnion.size
            ) return "G3 per-code explanation does not cover the prediction/actual union."
            for (explanation in method.codeExplanations) {
                if (!explanation.code.matches(THREE_DIGIT) || explanation.preDrawRank !in 1..1000 ||
                    !explanation.preDrawScore.isFinite() ||
                    !explanation.components.reconstructedScore.isFinite() ||
                    abs(explanation.preDrawScore - explanation.components.reconstructedScore) > 1e-12
                ) return "G3 per-code frozen score explanation is invalid."
                val expectedOutcome = when {
                    explanation.code in topTen && explanation.code in actualCodes -> ThreeDigitCodeOutcome.TRUE_POSITIVE
                    explanation.code in topTen -> ThreeDigitCodeOutcome.FALSE_POSITIVE
                    else -> ThreeDigitCodeOutcome.MISSED_ACTUAL
                }
                if (explanation.outcome != expectedOutcome) return "G3 per-code outcome classification is invalid."
                val componentValues = listOf(
                    explanation.components.overall,
                    explanation.components.recent30,
                    explanation.components.recent100,
                    explanation.components.recent300,
                    explanation.components.decayed
                ).filterNotNull()
                if (componentValues.any { !it.isFinite() } || explanation.totalOccurrenceCount < 0 ||
                    listOf(
                        explanation.recent30OccurrenceCount,
                        explanation.recent100OccurrenceCount,
                        explanation.recent300OccurrenceCount
                    ).filterNotNull().any { it < 0 }
                ) return "G3 per-code feature contribution is invalid."
            }
            val ticket = tickets[index]
            if (ticket.matchedThreeDigitByPrizeGroup[groupKey] != expectedMatched ||
                ticket.falsePositiveThreeDigitByPrizeGroup[groupKey] != expectedFalsePositive ||
                ticket.missedThreeDigitByPrizeGroup[groupKey]?.toSet() != expectedMissed
            ) return "G3 diagnostics differ from the shared evaluation ticket outcome."
        }
        val allowedComponents = when (diagnostics.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                setOf("OVERALL_FREQUENCY", "RECENT_100_FREQUENCY")
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                setOf(
                    "OVERALL_FREQUENCY", "RECENT_30_FREQUENCY", "RECENT_100_FREQUENCY",
                    "RECENT_300_FREQUENCY", "EXPONENTIAL_DECAY"
                )
        }
        val allowedMethods = when (diagnostics.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> setOf("BLEND_60_40", "ADAPTIVE")
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> setOf("ADAPTIVE_FINAL")
        }
        val expectedAblations = if (diagnostics.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY) 4 else 5
        if (diagnostics.ablations.size != expectedAblations) return "G3 ablation matrix is incomplete."
        if (diagnostics.ablations.map { it.variantId }.distinct().size != diagnostics.ablations.size) {
            return "G3 ablation matrix contains duplicate variants."
        }
        for (ablation in diagnostics.ablations) {
            if (ablation.methodId !in allowedMethods || ablation.componentId !in allowedComponents ||
                ablation.variantId != ablation.methodId + "." + ablation.componentId
            ) return "G3 ablation variant identity is invalid."
            val baselineMethod = methods[ablation.methodId]
                ?: return "G3 ablation references an unknown baseline method."
            if (ablation.baselineHitCount != baselineMethod.matchedCodes.size ||
                ablation.ablatedHitCount != ablation.matchedCodes.size ||
                ablation.hitDelta != ablation.ablatedHitCount - ablation.baselineHitCount
            ) return "G3 ablation hit delta is invalid."
            if (ablation.ablatedTopTen.size != 10 ||
                ablation.ablatedTopTen.distinct().size != 10 ||
                ablation.ablatedTopTen.any { !it.matches(THREE_DIGIT) }
            ) return "G3 ablation Top-10 is invalid."
            val matched = ablation.ablatedTopTen.filter { it in actualCodes }
            val falsePositive = ablation.ablatedTopTen.filter { it !in actualCodes }
            val missedCodes = actualCodes.filter { it !in ablation.ablatedTopTen }.toSet()
            if (ablation.matchedCodes != matched || ablation.falsePositiveCodes != falsePositive ||
                ablation.missedActualRanks.map { it.code }.toSet() != missedCodes ||
                ablation.missedActualRanks.size != missedCodes.size ||
                ablation.missedActualRanks.any {
                    !it.code.matches(THREE_DIGIT) || it.ablatedRank !in 1..1000
                }
            ) return "G3 ablation outcome does not reproduce from the exact actual set."
        }
        return null
    }

    fun encode(
        diagnostics: ThreeDigitTopTenEvaluationDiagnostics,
        actualPayload: LotteryResultPayload,
        tickets: List<ForecastTicketEvaluation>
    ): ByteArray {
        validate(diagnostics, actualPayload, tickets)?.let { error(it) }
        val bytes = encodeContent(diagnostics)
        require(bytes.size <= MAX_DIAGNOSTICS_BYTES) { "G3 diagnostics exceed the storage limit." }
        return bytes
    }

    fun decode(
        bytes: ByteArray,
        actualPayload: LotteryResultPayload,
        tickets: List<ForecastTicketEvaluation>
    ): ThreeDigitTopTenEvaluationDiagnostics {
        require(bytes.isNotEmpty() && bytes.size <= MAX_DIAGNOSTICS_BYTES) {
            "G3 diagnostics payload size is invalid."
        }
        val diagnostics = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC && input.readInt() == VERSION) {
                "G3 diagnostics header is invalid."
            }
            val analysisVersion = input.readUTF()
            val removalPolicy = input.readUTF()
            val scope = ThreeDigitTopTenForecastScope.valueOf(input.readUTF())
            val certificationStatus = input.readUTF()
            val methodCount = input.readInt()
            require(methodCount in 1..4)
            val methods = List(methodCount) { readMethod(input) }
            val ablationCount = input.readInt()
            require(ablationCount in 1..5)
            val ablations = List(ablationCount) { readAblation(input) }
            require(input.read() == -1) { "Trailing bytes in G3 diagnostics payload." }
            ThreeDigitTopTenEvaluationDiagnostics(
                analysisVersion, removalPolicy, scope, methods, ablations, certificationStatus
            )
        }
        validate(diagnostics, actualPayload, tickets)?.let { error(it) }
        require(encodeContent(diagnostics).contentEquals(bytes)) {
            "G3 diagnostics encoding is not canonical."
        }
        return diagnostics
    }

    private fun encodeContent(diagnostics: ThreeDigitTopTenEvaluationDiagnostics): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeUTF(diagnostics.analysisVersion)
                output.writeUTF(diagnostics.scoreRemovalPolicy)
                output.writeUTF(diagnostics.scope.name)
                output.writeUTF(diagnostics.certificationStatus)
                output.writeInt(diagnostics.methodDetails.size)
                diagnostics.methodDetails.forEach { writeMethod(output, it) }
                output.writeInt(diagnostics.ablations.size)
                diagnostics.ablations.forEach { writeAblation(output, it) }
            }
        }.toByteArray()

    private fun writeMethod(output: DataOutputStream, method: ThreeDigitTopTenMethodEvaluation) {
        output.writeUTF(method.methodId)
        writeStrings(output, method.topTen)
        writeStrings(output, method.matchedCodes)
        writeStrings(output, method.falsePositiveCodes)
        output.writeInt(method.missedActuals.size)
        method.missedActuals.forEach {
            output.writeUTF(it.code)
            output.writeInt(it.preDrawRank)
            output.writeDouble(it.preDrawScore)
            output.writeInt(it.totalOccurrenceCount)
            writeOptionalInt(output, it.recent100OccurrenceCount)
            writeOptionalInt(output, it.recent30OccurrenceCount)
            writeOptionalInt(output, it.recent300OccurrenceCount)
            writeOptionalDouble(output, it.decayedWeight)
        }
        output.writeInt(method.codeExplanations.size)
        method.codeExplanations.forEach { item ->
            output.writeUTF(item.code)
            output.writeUTF(item.outcome.name)
            output.writeInt(item.preDrawRank)
            output.writeDouble(item.preDrawScore)
            output.writeInt(item.totalOccurrenceCount)
            writeOptionalInt(output, item.recent30OccurrenceCount)
            writeOptionalInt(output, item.recent100OccurrenceCount)
            writeOptionalInt(output, item.recent300OccurrenceCount)
            writeOptionalDouble(output, item.decayedWeight)
            writeOptionalDouble(output, item.overallRate)
            writeOptionalDouble(output, item.recent30Rate)
            writeOptionalDouble(output, item.recent100Rate)
            writeOptionalDouble(output, item.recent300Rate)
            writeOptionalDouble(output, item.decayedRate)
            writeOptionalDouble(output, item.components.overall)
            writeOptionalDouble(output, item.components.recent30)
            writeOptionalDouble(output, item.components.recent100)
            writeOptionalDouble(output, item.components.recent300)
            writeOptionalDouble(output, item.components.decayed)
            output.writeDouble(item.components.reconstructedScore)
        }
        output.writeInt(method.matchedDigitsByPosition.size)
        method.matchedDigitsByPosition.forEach { writeStrings(output, it) }
    }

    private fun readMethod(input: DataInputStream): ThreeDigitTopTenMethodEvaluation {
        val methodId = input.readUTF()
        val topTen = readStrings(input, 10)
        val matched = readStrings(input, 10)
        val falsePositive = readStrings(input, 10)
        val missedCount = input.readInt()
        require(missedCount in 0..40)
        val missed = List(missedCount) {
            ThreeDigitMissedActualAttribution(
                input.readUTF(), input.readInt(), input.readDouble(), input.readInt(),
                readOptionalInt(input), readOptionalInt(input), readOptionalInt(input),
                readOptionalDouble(input)
            )
        }
        val explanationCount = input.readInt()
        require(explanationCount in 1..50)
        val explanations = List(explanationCount) {
            val code = input.readUTF()
            val outcome = ThreeDigitCodeOutcome.valueOf(input.readUTF())
            val rank = input.readInt()
            val score = input.readDouble()
            val total = input.readInt()
            val recent30 = readOptionalInt(input)
            val recent100 = readOptionalInt(input)
            val recent300 = readOptionalInt(input)
            val decayedWeight = readOptionalDouble(input)
            val overallRate = readOptionalDouble(input)
            val recent30Rate = readOptionalDouble(input)
            val recent100Rate = readOptionalDouble(input)
            val recent300Rate = readOptionalDouble(input)
            val decayedRate = readOptionalDouble(input)
            val overall = readOptionalDouble(input)
            val componentRecent30 = readOptionalDouble(input)
            val componentRecent100 = readOptionalDouble(input)
            val componentRecent300 = readOptionalDouble(input)
            val componentDecayed = readOptionalDouble(input)
            val reconstructed = input.readDouble()
            ThreeDigitCodeExplanation(
                code, outcome, rank, score, total, recent30, recent100, recent300,
                decayedWeight, overallRate, recent30Rate, recent100Rate, recent300Rate,
                decayedRate, ThreeDigitScoreComponentAttribution(
                    overall, componentRecent30, componentRecent100, componentRecent300,
                    componentDecayed, reconstructed
                )
            )
        }
        val digitPositions = input.readInt()
        require(digitPositions in 0..3)
        val digits = List(digitPositions) { readStrings(input, 10) }
        return ThreeDigitTopTenMethodEvaluation(
            methodId, topTen, matched, falsePositive, missed, explanations, digits
        )
    }

    private fun writeAblation(output: DataOutputStream, ablation: ThreeDigitTopTenAblationEvaluation) {
        output.writeUTF(ablation.variantId)
        output.writeUTF(ablation.methodId)
        output.writeUTF(ablation.componentId)
        output.writeInt(ablation.baselineHitCount)
        output.writeInt(ablation.ablatedHitCount)
        output.writeInt(ablation.hitDelta)
        writeStrings(output, ablation.ablatedTopTen)
        writeStrings(output, ablation.matchedCodes)
        writeStrings(output, ablation.falsePositiveCodes)
        output.writeInt(ablation.missedActualRanks.size)
        ablation.missedActualRanks.forEach {
            output.writeUTF(it.code)
            output.writeInt(it.ablatedRank)
        }
    }

    private fun readAblation(input: DataInputStream): ThreeDigitTopTenAblationEvaluation {
        val variant = input.readUTF()
        val method = input.readUTF()
        val component = input.readUTF()
        val baselineHits = input.readInt()
        val ablatedHits = input.readInt()
        val delta = input.readInt()
        val topTen = readStrings(input, 10)
        val matched = readStrings(input, 10)
        val falsePositive = readStrings(input, 10)
        val missedCount = input.readInt()
        require(missedCount in 0..40)
        val missed = List(missedCount) {
            ThreeDigitAblationMissedActualRank(input.readUTF(), input.readInt())
        }
        return ThreeDigitTopTenAblationEvaluation(
            variant, method, component, baselineHits, ablatedHits, delta,
            topTen, matched, falsePositive, missed
        )
    }

    private fun writeStrings(output: DataOutputStream, values: List<String>) {
        output.writeInt(values.size)
        values.forEach(output::writeUTF)
    }

    private fun readStrings(input: DataInputStream, maximum: Int): List<String> {
        val count = input.readInt()
        require(count in 0..maximum)
        return List(count) { input.readUTF() }
    }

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
}
