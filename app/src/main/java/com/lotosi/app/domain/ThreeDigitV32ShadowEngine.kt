package com.lotosi.app.domain

import kotlin.math.sqrt

/** One candidate row emitted by the legacy V3.2 empirical-Bayes ranker. */
data class ThreeDigitV32ShadowCandidate(
    val code: String,
    val score: Double,
    val totalCount: Int,
    val recent30Count: Int,
    val recent100Count: Int,
    val recent300Count: Int,
    val decayedWeight: Double
)

data class ThreeDigitV32ShadowOutput(
    val mode: String,
    val predictorId: String,
    val predictorVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val inputCutoffAt: java.time.Instant,
    val trainingDrawCount: Int,
    val backtestDrawCount: Int,
    val methodHits: List<Int>,
    val methodTested: List<Int>,
    val adaptiveMethodWeights: List<Double>,
    val expectedPerCode: Double,
    val chiSquare: Double,
    val chiSquareDegreesOfFreedom: Int,
    val chiSquareCriticalValue95: Double,
    val chiSquareApplicable: Boolean,
    val nonUniformAt05: Boolean,
    val candidates: List<ThreeDigitV32ShadowCandidate>,
    /** Complete frozen 000–999 order for later missed-actual attribution. */
    val completeRanking: List<ThreeDigitV32ShadowCandidate> = candidates
)

sealed interface ThreeDigitV32ShadowResult {
    data class READY(val output: ThreeDigitV32ShadowOutput) : ThreeDigitV32ShadowResult
    data class REJECTED(val reason: String) : ThreeDigitV32ShadowResult
}

/**
 * Source-matched typed port of the pure V3.2 3D ranking helper and its chronological
 * frequency-window preparation. The per-product snapshot is the hard data boundary.
 * Max 3D and Max 3D Pro are evaluated independently, never pooled together.
 *
 * Preserved equations: 50-draw minimum training prefix; 30/100/300-draw windows;
 * exp(-age/60) decay; (hits+1)/(tested+30) adaptive weights; empirical-Bayes
 * priorStrength=1; 30/20/20/10/20 blend; legacy adaptive blend and tie-breaks;
 * Wilson-Hilferty 95% chi-square approximation. Output is SHADOW only.
 *
 * Scored-forecast positional feedback and Monte Carlo control are separate legacy
 * subsystems. They are intentionally not fabricated from data that is absent from
 * DatasetSnapshot and remain separate G3 integration work.
 * Source: historical LOTOSI source archive SHA-256
 * ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4;
 * original pure helper file SHA-256
 * e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951.
 */
object ThreeDigitV32ShadowEngine {
    const val PREDICTOR_ID = "three.v32.all_prizes_pooled.shadow"
    const val PREDICTOR_VERSION = "3d-v3.2"
    const val MODE = "SHADOW"
    private const val CODE_COUNT = 1000
    private const val MIN_TRAINING_DRAWS = 50
    private const val MIN_HISTORY_DRAWS = MIN_TRAINING_DRAWS + 2
    private const val PRIOR_STRENGTH = 1.0

    data class UniformityResult(
        val expectedPerCode: Double,
        val chiSquare: Double,
        val degreesOfFreedom: Int,
        val criticalValue95: Double,
        val applicable: Boolean,
        val nonUniformAt05: Boolean
    )

    private data class DrawCodes(val codes: List<String>)

    fun evaluate(snapshot: DatasetSnapshot): ThreeDigitV32ShadowResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: $it")
        }
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) {
            return rejected("The 3D V3.2 SHADOW engine only accepts Max 3D or Max 3D Pro.")
        }
        val expectedPool = LotteryDataPool.forProduct(snapshot.productId)?.poolId
            ?: return rejected("The 3D product has no configured canonical pool.")
        if (snapshot.poolId != expectedPool) return rejected("The 3D snapshot pool does not match its product.")
        val zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh")
        if (snapshot.draws.any { draw ->
                val localDate = draw.identity.drawAt.atZone(zone).toLocalDate()
                !product.isScheduled(localDate.dayOfWeek, snapshot.drawSlot)
            }
        ) return rejected("The 3D snapshot contains a draw outside the product schedule.")

        val draws = snapshot.draws.map { row ->
            val payload = row.payload as? LotteryResultPayload.ThreeDigitDraw
                ?: return rejected("The 3D snapshot contains a number-draw payload.")
            val codes = payload.prizeGroups.values.flatten()
                .filter { it.matches(THREE_DIGIT_TOKEN) }
                .distinct()
            if (codes.isEmpty()) return rejected("A 3D draw contains no valid three-digit codes.")
            DrawCodes(codes)
        }
        if (draws.size < MIN_HISTORY_DRAWS) {
            return rejected("V3.2 requires at least " + MIN_HISTORY_DRAWS +
                " chronological draws; received " + draws.size + ".")
        }

        val hits = IntArray(3)
        val tested = IntArray(3)
        for (targetIndex in MIN_TRAINING_DRAWS until draws.size) {
            val training = draws.subList(0, targetIndex)
            val counts = IntArray(CODE_COUNT)
            val recentCounts = IntArray(CODE_COUNT)
            val recentStart = maxOf(0, training.size - 100)
            training.forEachIndexed { index, draw ->
                draw.codes.forEach { code ->
                    val number = code.toInt()
                    counts[number]++
                    if (index >= recentStart) recentCounts[number]++
                }
            }
            val totalWindow = training.size.toDouble()
            val recentWindow = maxOf(1, training.size - recentStart).toDouble()
            val methodPredictions = listOf(
                rankTop10({ counts[it] / totalWindow }, counts),
                rankTop10({ recentCounts[it] / recentWindow }, counts),
                rankTop10({
                    0.60 * counts[it] / totalWindow + 0.40 * recentCounts[it] / recentWindow
                }, counts)
            )
            val actual = draws[targetIndex].codes.toHashSet()
            methodPredictions.forEachIndexed { methodIndex, predicted ->
                tested[methodIndex]++
                if (predicted.any { it in actual }) hits[methodIndex]++
            }
        }

        val methodWeights = normalizeMethodWeights(hits, tested)
        val counts = IntArray(CODE_COUNT)
        val recent30Counts = IntArray(CODE_COUNT)
        val recent100Counts = IntArray(CODE_COUNT)
        val recent300Counts = IntArray(CODE_COUNT)
        val recentStart30 = maxOf(0, draws.size - 30)
        val recentStart100 = maxOf(0, draws.size - 100)
        val recentStart300 = maxOf(0, draws.size - 300)
        val decayScores = DoubleArray(CODE_COUNT)
        draws.forEachIndexed { index, draw ->
            val age = (draws.lastIndex - index).toDouble()
            val decayWeight = kotlin.math.exp(-age / 60.0)
            draw.codes.forEach { code ->
                val number = code.toInt()
                counts[number]++
                decayScores[number] += decayWeight
                if (index >= recentStart30) recent30Counts[number]++
                if (index >= recentStart100) recent100Counts[number]++
                if (index >= recentStart300) recent300Counts[number]++
            }
        }
        val uniformity = evaluateUniformity(counts)
        val completeRanking = rankFinalCandidates(
            counts = counts,
            recent30Counts = recent30Counts,
            recent100Counts = recent100Counts,
            recent300Counts = recent300Counts,
            decayScores = decayScores,
            methodWeights = methodWeights,
            nonUniformAt05 = uniformity.nonUniformAt05,
            limit = CODE_COUNT
        )
        val candidates = completeRanking.take(10)
        return ThreeDigitV32ShadowResult.READY(
            ThreeDigitV32ShadowOutput(
                mode = MODE,
                predictorId = PREDICTOR_ID,
                predictorVersion = PREDICTOR_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                drawSlot = snapshot.drawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                inputCutoffAt = snapshot.cutoffAt,
                trainingDrawCount = draws.size,
                backtestDrawCount = tested.first(),
                methodHits = hits.toList(),
                methodTested = tested.toList(),
                adaptiveMethodWeights = methodWeights.toList(),
                expectedPerCode = uniformity.expectedPerCode,
                chiSquare = uniformity.chiSquare,
                chiSquareDegreesOfFreedom = uniformity.degreesOfFreedom,
                chiSquareCriticalValue95 = uniformity.criticalValue95,
                chiSquareApplicable = uniformity.applicable,
                nonUniformAt05 = uniformity.nonUniformAt05,
                candidates = candidates,
                completeRanking = completeRanking
            )
        )
    }

    fun rankTop10(score: (Int) -> Double, occurrenceCounts: IntArray): List<String> {
        require(occurrenceCounts.size == CODE_COUNT) { "3D occurrence array must contain 1000 codes" }
        return (0 until CODE_COUNT)
            .sortedWith(compareByDescending<Int> { score(it) }
                .thenByDescending { occurrenceCounts[it] }
                .thenBy { it })
            .take(10)
            .map { it.toString().padStart(3, '0') }
    }

    fun normalizeMethodWeights(hits: IntArray, tested: IntArray): DoubleArray {
        require(hits.size == 3 && tested.size == 3) { "Expected three backtest methods" }
        require((0..2).all { hits[it] in 0..tested[it] && tested[it] >= 0 }) {
            "Method hit counts must be between zero and tested counts."
        }
        val raw = DoubleArray(3) { (hits[it] + 1.0) / (tested[it] + 30.0) }
        val total = raw.sum().coerceAtLeast(1e-9)
        return DoubleArray(3) { raw[it] / total }
    }

    fun evaluateUniformity(counts: IntArray): UniformityResult {
        require(counts.size == CODE_COUNT) { "3D count array must contain 1000 codes" }
        require(counts.all { it >= 0 }) { "3D counts cannot be negative" }
        val observations = counts.sum().toDouble()
        val expected = observations / CODE_COUNT
        val statistic = if (expected > 0.0) counts.sumOf { observed ->
            val delta = observed - expected
            delta * delta / expected
        } else 0.0
        val degreesOfFreedom = CODE_COUNT - 1
        val z95 = 1.6448536269514722
        val critical = degreesOfFreedom * Math.pow(
            1.0 - 2.0 / (9.0 * degreesOfFreedom) +
                z95 * sqrt(2.0 / (9.0 * degreesOfFreedom)),
            3.0
        )
        val applicable = expected >= 5.0
        return UniformityResult(
            expectedPerCode = expected,
            chiSquare = statistic,
            degreesOfFreedom = degreesOfFreedom,
            criticalValue95 = critical,
            applicable = applicable,
            nonUniformAt05 = applicable && statistic > critical
        )
    }

    fun rankFinalCandidates(
        counts: IntArray,
        recent30Counts: IntArray,
        recent100Counts: IntArray,
        recent300Counts: IntArray,
        decayScores: DoubleArray,
        methodWeights: DoubleArray,
        nonUniformAt05: Boolean,
        limit: Int = 10
    ): List<ThreeDigitV32ShadowCandidate> {
        require(counts.size == CODE_COUNT && recent30Counts.size == CODE_COUNT &&
            recent100Counts.size == CODE_COUNT && recent300Counts.size == CODE_COUNT &&
            decayScores.size == CODE_COUNT) { "Expected 1000-code 3D distributions" }
        require(methodWeights.size == 3) { "Expected three adaptive method weights" }
        require(methodWeights.all { it.isFinite() && it >= 0.0 }) { "Method weights must be finite and non-negative" }
        require(limit in 1..CODE_COUNT) { "Candidate limit must be between 1 and 1000" }
        require(counts.all { it >= 0 } && recent30Counts.all { it >= 0 } &&
            recent100Counts.all { it >= 0 } && recent300Counts.all { it >= 0 } &&
            decayScores.all { it.isFinite() && it >= 0.0 }) {
            "3D frequency distributions must be non-negative and finite."
        }

        val allDenominator = counts.sum().toDouble() + CODE_COUNT * PRIOR_STRENGTH
        val recent30Denominator = recent30Counts.sum().toDouble() + CODE_COUNT * PRIOR_STRENGTH
        val recent100Denominator = recent100Counts.sum().toDouble() + CODE_COUNT * PRIOR_STRENGTH
        val recent300Denominator = recent300Counts.sum().toDouble() + CODE_COUNT * PRIOR_STRENGTH
        val decayDenominator = decayScores.sum() + CODE_COUNT * PRIOR_STRENGTH

        return (0 until CODE_COUNT).map { number ->
            val overall = (counts[number] + PRIOR_STRENGTH) / allDenominator
            val recent30 = (recent30Counts[number] + PRIOR_STRENGTH) / recent30Denominator
            val recent100 = (recent100Counts[number] + PRIOR_STRENGTH) / recent100Denominator
            val recent300 = (recent300Counts[number] + PRIOR_STRENGTH) / recent300Denominator
            val decay = (decayScores[number] + PRIOR_STRENGTH) / decayDenominator
            val blended = 0.30 * overall + 0.20 * recent30 + 0.20 * recent100 +
                0.10 * recent300 + 0.20 * decay
            val adaptive = methodWeights[0] * overall + methodWeights[1] * recent100 +
                methodWeights[2] * (0.60 * overall + 0.40 * recent100)
            val score = if (nonUniformAt05) 0.50 * blended + 0.50 * adaptive else blended
            ThreeDigitV32ShadowCandidate(
                code = number.toString().padStart(3, '0'),
                score = score,
                totalCount = counts[number],
                recent30Count = recent30Counts[number],
                recent100Count = recent100Counts[number],
                recent300Count = recent300Counts[number],
                decayedWeight = decayScores[number]
            )
        }.sortedWith(compareByDescending<ThreeDigitV32ShadowCandidate> { it.score }
            .thenByDescending { it.recent30Count }
            .thenByDescending { it.totalCount }
            .thenBy { it.code })
            .take(limit)
    }

    private fun rejected(reason: String) = ThreeDigitV32ShadowResult.REJECTED(reason)

    private val THREE_DIGIT_TOKEN = Regex("\\d{3}")
}
