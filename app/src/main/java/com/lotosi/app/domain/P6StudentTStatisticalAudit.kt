package com.lotosi.app.domain

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Numerically stable online moments for a finite sample.
 *
 * Welford's recurrence avoids the catastrophic cancellation of
 * E[x^2] - E[x]^2. The inferential sample variance uses Bessel's correction
 * (n - 1); the population variance is exposed separately and never substituted.
 */
class P6OnlineSampleMoments {
    var sampleCount: Int = 0
        private set

    var mean: Double = 0.0
        private set

    private var sumSquaredDeviations = 0.0

    val sampleVariance: Double?
        get() = if (sampleCount < 2) null
        else (sumSquaredDeviations / (sampleCount - 1)).coerceAtLeast(0.0)

    val populationVariance: Double?
        get() = if (sampleCount == 0) null
        else (sumSquaredDeviations / sampleCount).coerceAtLeast(0.0)

    fun add(value: Double) {
        require(value.isFinite()) { "Statistical sample values must be finite." }
        sampleCount++
        val delta = value - mean
        mean += delta / sampleCount
        val deltaAfterUpdate = value - mean
        sumSquaredDeviations += delta * deltaAfterUpdate
        require(sumSquaredDeviations.isFinite()) {
            "Online sample variance overflowed; statistical result is unavailable."
        }
    }
}

data class P6StudentTMeanInterval(
    val sampleCount: Int,
    val degreesOfFreedom: Int,
    val confidenceLevel: Double,
    val mean: Double,
    val sampleVariance: Double,
    val standardError: Double,
    val criticalValue: Double,
    val lowerBound: Double,
    val upperBound: Double
)

/**
 * Student-t confidence interval for a sample mean.
 *
 * This is an additional descriptive/inferential summary for paired
 * Champion–Challenger draw-level differentials. It does not replace the
 * existing Newey–West/HAC test or Moving Block Bootstrap, and it is not a
 * promotion criterion. Its independence assumption is a limitation; serial
 * dependence must still be assessed with the existing HAC/Ljung–Box tests.
 */
object P6StudentTStatisticalAudit {
    fun meanInterval(
        values: List<Double>,
        confidenceLevel: Double = 0.95
    ): P6StudentTMeanInterval? {
        require(confidenceLevel.isFinite() && confidenceLevel > 0.0 && confidenceLevel < 1.0) {
            "Confidence level must be finite and strictly between zero and one."
        }
        require(values.all { it.isFinite() }) {
            "Student-t sample values must all be finite."
        }
        val moments = P6OnlineSampleMoments()
        values.forEach(moments::add)
        if (moments.sampleCount < 2) return null

        val variance = requireNotNull(moments.sampleVariance)
        val mean = moments.mean
        val degreesOfFreedom = moments.sampleCount - 1
        val standardError = sqrt(variance / moments.sampleCount)
        val critical = twoSidedCriticalValue(degreesOfFreedom, confidenceLevel)
        val margin = critical * standardError
        require(mean.isFinite() && variance.isFinite() &&
            standardError.isFinite() && critical.isFinite() && margin.isFinite()
        ) { "Student-t interval calculation produced a non-finite value." }

        return P6StudentTMeanInterval(
            sampleCount = moments.sampleCount,
            degreesOfFreedom = degreesOfFreedom,
            confidenceLevel = confidenceLevel,
            mean = mean,
            sampleVariance = variance,
            standardError = standardError,
            criticalValue = critical,
            lowerBound = mean - margin,
            upperBound = mean + margin
        )
    }

    fun twoSidedCriticalValue(
        degreesOfFreedom: Int,
        confidenceLevel: Double = 0.95
    ): Double {
        require(degreesOfFreedom > 0) { "Student-t degrees of freedom must be positive." }
        require(confidenceLevel.isFinite() && confidenceLevel > 0.0 && confidenceLevel < 1.0) {
            "Confidence level must be finite and strictly between zero and one."
        }
        val twoSidedTail = 1.0 - confidenceLevel
        var lower = 0.0
        var upper = 1.0
        while (twoSidedTailProbability(upper, degreesOfFreedom) > twoSidedTail) {
            upper *= 2.0
            require(upper.isFinite() && upper < 1e12) {
                "Student-t critical value failed to converge."
            }
        }
        repeat(160) {
            val midpoint = lower + (upper - lower) / 2.0
            if (twoSidedTailProbability(midpoint, degreesOfFreedom) > twoSidedTail) {
                lower = midpoint
            } else {
                upper = midpoint
            }
        }
        return lower + (upper - lower) / 2.0
    }

    private fun twoSidedTailProbability(t: Double, degreesOfFreedom: Int): Double {
        if (t == 0.0) return 1.0
        val df = degreesOfFreedom.toDouble()
        val x = df / (df + t * t)
        return regularizedIncompleteBeta(x, df / 2.0, 0.5)
    }

    private fun regularizedIncompleteBeta(x: Double, a: Double, b: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        val logBetaTerm = logGamma(a + b) - logGamma(a) - logGamma(b) +
            a * ln(x) + b * ln(1.0 - x)
        val betaTerm = exp(logBetaTerm)
        val value = if (x < (a + 1.0) / (a + b + 2.0)) {
            betaTerm * betaContinuedFraction(x, a, b) / a
        } else {
            1.0 - betaTerm * betaContinuedFraction(1.0 - x, b, a) / b
        }
        return value.coerceIn(0.0, 1.0)
    }

    /** Modified Lentz continued fraction for the incomplete beta function. */
    private fun betaContinuedFraction(x: Double, a: Double, b: Double): Double {
        val tiny = 1e-300
        val qab = a + b
        val qap = a + 1.0
        val qam = a - 1.0
        var c = 1.0
        var d = 1.0 - qab * x / qap
        if (abs(d) < tiny) d = tiny
        d = 1.0 / d
        var h = d

        for (m in 1..10_000) {
            val mDouble = m.toDouble()
            val m2 = 2.0 * mDouble
            var aa = mDouble * (b - mDouble) * x /
                ((qam + m2) * (a + m2))
            d = 1.0 + aa * d
            if (abs(d) < tiny) d = tiny
            c = 1.0 + aa / c
            if (abs(c) < tiny) c = tiny
            d = 1.0 / d
            h *= d * c

            aa = -(a + mDouble) * (qab + mDouble) * x /
                ((a + m2) * (qap + m2))
            d = 1.0 + aa * d
            if (abs(d) < tiny) d = tiny
            c = 1.0 + aa / c
            if (abs(c) < tiny) c = tiny
            d = 1.0 / d
            val delta = d * c
            h *= delta
            if (abs(delta - 1.0) < 3e-14) return h
        }
        error("Incomplete beta continued fraction did not converge.")
    }

    /** Lanczos log-gamma approximation for the positive arguments used here. */
    private fun logGamma(value: Double): Double {
        require(value > 0.0 && value.isFinite())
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
        val z = value - 1.0
        var x = 0.99999999999980993
        coefficients.forEachIndexed { index, coefficient ->
            x += coefficient / (z + index + 1.0)
        }
        val t = z + coefficients.size - 0.5
        return 0.9189385332046727 + (z + 0.5) * ln(t) - t + ln(x)
    }
}
