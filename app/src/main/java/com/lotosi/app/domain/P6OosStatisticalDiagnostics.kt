package com.lotosi.app.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

enum class P6OosStatisticalStatus {
    COMPUTED_DESCRIPTIVE_ONLY,
    INSUFFICIENT_SAMPLE
}

/**
 * Diagnostics for the per-draw difference between mean candidate hits and
 * the exact hypergeometric expected-hit baseline.
 *
 * All inferential fields are diagnostics only. They are not a promotion gate,
 * predictor-quality certificate, or evidence of causality.
 */
data class P6OosStatisticalDiagnostics(
    val sampleCount: Int,
    val meanBaselineDelta: Double?,
    val movingBlockBootstrapLower95: Double?,
    val movingBlockBootstrapUpper95: Double?,
    val bootstrapIterations: Int,
    val bootstrapBlockLength: Int?,
    val neweyWestLag: Int?,
    val dieboldMarianoHacStatistic: Double?,
    val dieboldMarianoTwoSidedPValue: Double?,
    val ljungBoxLagCount: Int?,
    val ljungBoxQ: Double?,
    val ljungBoxPValue: Double?,
    val runsCount: Int?,
    val runsZStatistic: Double?,
    val runsTwoSidedPValue: Double?,
    val status: P6OosStatisticalStatus
)

/**
 * Deterministic, draw-level OOS diagnostics.
 *
 * Input order must be chronological. Moving-block bootstrap resamples circular
 * blocks instead of individual tickets, preserving short-range draw dependence.
 * The HAC test uses a Newey-West Bartlett kernel. Ljung-Box and runs tests are
 * diagnostics for serial structure in the same per-draw baseline deltas.
 */
object P6OosStatisticalDiagnosticsCalculator {
    const val DEFAULT_BOOTSTRAP_ITERATIONS = 10_000
    const val MIN_INFERENTIAL_DRAWS = 10

    fun calculate(
        perDrawBaselineDeltas: List<Double>,
        deterministicSeed: Long,
        bootstrapIterations: Int = DEFAULT_BOOTSTRAP_ITERATIONS
    ): P6OosStatisticalDiagnostics {
        require(bootstrapIterations in 100..100_000) {
            "Bootstrap iterations must be between 100 and 100000."
        }
        require(perDrawBaselineDeltas.all { it.isFinite() }) {
            "OOS baseline deltas must all be finite."
        }
        val n = perDrawBaselineDeltas.size
        if (n == 0) {
            return insufficient(0, null, bootstrapIterations)
        }
        val mean = perDrawBaselineDeltas.average()
        if (n < MIN_INFERENTIAL_DRAWS) {
            return insufficient(n, mean, bootstrapIterations)
        }

        val blockLength = min(n, max(1, ceil(sqrt(n.toDouble())).toInt()))
        val interval = movingBlockBootstrapMeanInterval(
            values = perDrawBaselineDeltas,
            blockLength = blockLength,
            iterations = bootstrapIterations,
            seed = deterministicSeed
        )
        val hacLag = min(n - 1, max(1, floor(4.0 * (n / 100.0).pow(2.0 / 9.0)).toInt()))
        val hac = neweyWestMeanTest(perDrawBaselineDeltas, hacLag)
        val ljungBoxLagCount = min(10, max(1, n / 5))
        val ljungBox = ljungBox(perDrawBaselineDeltas, ljungBoxLagCount)
        val runs = runsTest(perDrawBaselineDeltas)

        return P6OosStatisticalDiagnostics(
            sampleCount = n,
            meanBaselineDelta = mean,
            movingBlockBootstrapLower95 = interval.first,
            movingBlockBootstrapUpper95 = interval.second,
            bootstrapIterations = bootstrapIterations,
            bootstrapBlockLength = blockLength,
            neweyWestLag = hacLag,
            dieboldMarianoHacStatistic = hac.first,
            dieboldMarianoTwoSidedPValue = hac.second,
            ljungBoxLagCount = ljungBoxLagCount,
            ljungBoxQ = ljungBox.first,
            ljungBoxPValue = ljungBox.second,
            runsCount = runs.first,
            runsZStatistic = runs.second,
            runsTwoSidedPValue = runs.third,
            status = P6OosStatisticalStatus.COMPUTED_DESCRIPTIVE_ONLY
        )
    }

    /** Holm step-down adjustment for a predeclared family of valid p-values. */
    fun holmBonferroniAdjustedPValues(
        pValuesByTest: Map<String, Double>
    ): Map<String, Double> {
        require(pValuesByTest.keys.all { it.isNotBlank() }) {
            "Multiple-testing labels must be non-empty."
        }
        require(pValuesByTest.values.all { it.isFinite() && it in 0.0..1.0 }) {
            "Multiple-testing p-values must be finite and within [0, 1]."
        }
        if (pValuesByTest.isEmpty()) return emptyMap()
        val ordered = pValuesByTest.entries.sortedWith(
            compareBy<Map.Entry<String, Double>> { it.value }.thenBy { it.key }
        )
        val adjusted = linkedMapOf<String, Double>()
        var runningMaximum = 0.0
        val familySize = ordered.size
        ordered.forEachIndexed { index, entry ->
            val multiplier = familySize - index
            val candidate = (multiplier * entry.value).coerceAtMost(1.0)
            runningMaximum = max(runningMaximum, candidate)
            adjusted[entry.key] = runningMaximum
        }
        return pValuesByTest.keys.associateWith { adjusted.getValue(it) }
    }

    private fun insufficient(
        n: Int,
        mean: Double?,
        iterations: Int
    ) = P6OosStatisticalDiagnostics(
        sampleCount = n,
        meanBaselineDelta = mean,
        movingBlockBootstrapLower95 = null,
        movingBlockBootstrapUpper95 = null,
        bootstrapIterations = iterations,
        bootstrapBlockLength = null,
        neweyWestLag = null,
        dieboldMarianoHacStatistic = null,
        dieboldMarianoTwoSidedPValue = null,
        ljungBoxLagCount = null,
        ljungBoxQ = null,
        ljungBoxPValue = null,
        runsCount = null,
        runsZStatistic = null,
        runsTwoSidedPValue = null,
        status = P6OosStatisticalStatus.INSUFFICIENT_SAMPLE
    )

    private fun movingBlockBootstrapMeanInterval(
        values: List<Double>,
        blockLength: Int,
        iterations: Int,
        seed: Long
    ): Pair<Double, Double> {
        val n = values.size
        val random = Random(seed)
        val means = DoubleArray(iterations)
        repeat(iterations) { iteration ->
            var total = 0.0
            var sampled = 0
            while (sampled < n) {
                val start = random.nextInt(n)
                val take = min(blockLength, n - sampled)
                repeat(take) { offset ->
                    total += values[(start + offset) % n]
                }
                sampled += take
            }
            means[iteration] = total / n
        }
        means.sort()
        return percentile(means, 0.025) to percentile(means, 0.975)
    }

    private fun percentile(sorted: DoubleArray, probability: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val position = (sorted.size - 1) * probability
        val lower = floor(position).toInt()
        val upper = min(sorted.lastIndex, lower + 1)
        val weight = position - lower
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    /**
     * Mean differential test with Newey-West HAC variance and a two-sided
     * standard-normal reference. Interpreted as a DM-style score-vs-null test,
     * not as a paired test between two different predictors.
     */
    private fun neweyWestMeanTest(
        values: List<Double>,
        lagCount: Int
    ): Pair<Double?, Double?> {
        val n = values.size
        val mean = values.average()
        val centered = values.map { it - mean }
        fun autocovariance(lag: Int): Double =
            (lag until n).sumOf { centered[it] * centered[it - lag] } / n.toDouble()

        var longRunVariance = autocovariance(0)
        for (lag in 1..lagCount) {
            val bartlettWeight = 1.0 - lag.toDouble() / (lagCount + 1.0)
            longRunVariance += 2.0 * bartlettWeight * autocovariance(lag)
        }
        if (!longRunVariance.isFinite() || longRunVariance <= 0.0) return null to null
        val standardError = sqrt(longRunVariance / n)
        if (!standardError.isFinite() || standardError <= 0.0) return null to null
        val statistic = mean / standardError
        return statistic to erfc(abs(statistic) / sqrt(2.0)).coerceIn(0.0, 1.0)
    }

    private fun ljungBox(
        values: List<Double>,
        lagCount: Int
    ): Pair<Double?, Double?> {
        val n = values.size
        val mean = values.average()
        val centered = values.map { it - mean }
        val denominator = centered.sumOf { it * it }
        if (denominator <= 0.0) return null to null
        var sum = 0.0
        for (lag in 1..lagCount) {
            var covariance = 0.0
            for (index in lag until n) {
                covariance += centered[index] * centered[index - lag]
            }
            val rho = covariance / denominator
            sum += rho * rho / (n - lag).toDouble()
        }
        val q = n.toDouble() * (n + 2.0) * sum
        return q to regularizedGammaQ(lagCount / 2.0, q / 2.0)
    }

    private fun runsTest(values: List<Double>): Triple<Int?, Double?, Double?> {
        val signs = values.map { it.compareTo(0.0) }.filter { it != 0 }
        val positive = signs.count { it > 0 }
        val negative = signs.size - positive
        if (positive < 5 || negative < 5) return Triple(null, null, null)
        val runs = 1 + signs.zipWithNext().count { (a, b) -> a != b }
        val n = (positive + negative).toDouble()
        val expected = 1.0 + (2.0 * positive * negative) / n
        val variance = (
            2.0 * positive * negative *
                (2.0 * positive * negative - n)
            ) / (n * n * (n - 1.0))
        if (!variance.isFinite() || variance <= 0.0) return Triple(runs, null, null)
        val continuityCorrected = max(0.0, abs(runs - expected) - 0.5)
        val z = continuityCorrected / sqrt(variance)
        return Triple(runs, z, erfc(abs(z) / sqrt(2.0)).coerceIn(0.0, 1.0))
    }

    private fun regularizedGammaQ(a: Double, x: Double): Double {
        if (x <= 0.0) return 1.0
        if (!x.isFinite() || !a.isFinite() || a <= 0.0) return Double.NaN
        val logScale = -x + a * ln(x) - logGamma(a)
        if (x < a + 1.0) {
            var ap = a
            var term = 1.0 / a
            var sum = term
            repeat(10_000) {
                ap += 1.0
                term *= x / ap
                sum += term
                if (abs(term) <= abs(sum) * 1e-14) return (1.0 - sum * exp(logScale)).coerceIn(0.0, 1.0)
            }
            return (1.0 - sum * exp(logScale)).coerceIn(0.0, 1.0)
        }

        val tiny = 1e-300
        var b = x + 1.0 - a
        var c = 1.0 / tiny
        var d = 1.0 / b
        var h = d
        for (index in 1..10_000) {
            val an = -index.toDouble() * (index.toDouble() - a)
            b += 2.0
            d = an * d + b
            if (abs(d) < tiny) d = tiny
            c = b + an / c
            if (abs(c) < tiny) c = tiny
            d = 1.0 / d
            val delta = d * c
            h *= delta
            if (abs(delta - 1.0) < 1e-14) break
        }
        return (exp(logScale) * h).coerceIn(0.0, 1.0)
    }

    /** Lanczos log-gamma approximation; arguments here are positive half-integers. */
    private fun logGamma(value: Double): Double {
        val coefficients = doubleArrayOf(
            676.5203681218851,
            -1259.1392167224028,
            771.32342877765313,
            -176.61502916214059,
            12.507343278686905,
            -0.13857109526572012,
            9.9843695780195716e-6,
            1.5056327351493116e-7
        )
        var z = value - 1.0
        var x = 0.99999999999980993
        coefficients.forEachIndexed { index, coefficient ->
            x += coefficient / (z + index + 1.0)
        }
        val t = z + coefficients.size - 0.5
        return 0.9189385332046727 + (z + 0.5) * ln(t) - t + ln(x)
    }

    /** Stable approximation to complementary error function for normal tails. */
    private fun erfc(value: Double): Double {
        val x = abs(value)
        val t = 1.0 / (1.0 + 0.5 * x)
        return (t * exp(
            -x * x - 1.26551223 +
                t * (1.00002368 +
                    t * (0.37409196 +
                        t * (0.09678418 +
                            t * (-0.18628806 +
                                t * (0.27886807 +
                                    t * (-1.13520398 +
                                        t * (1.48851587 +
                                            t * (-0.82215223 +
                                                t * 0.17087277
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
        )).coerceIn(0.0, 2.0)
    }
}
