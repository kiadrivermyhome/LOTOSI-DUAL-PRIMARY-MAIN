package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import java.util.Random

data class ThreeDigitMonteCarloRandomControlOutput(
    val mode: String,
    val predictorId: String,
    val predictorVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val inputCutoffAt: Instant,
    val trainingDrawCount: Int,
    val evaluationTargetCount: Int,
    val randomBaselineHitDraws: Int,
    val randomBaselineMatchedCodes: Int,
    val monteCarloTrialsPerDraw: Int,
    val monteCarloTrialsTotal: Long,
    val monteCarloRandomHitTrials: Long,
    val monteCarloRandomHitTrialRate: Double,
    val monteCarloRandomMeanHitsPerTrial: Double,
    val monteCarloDrawsWithAnyRandomHit: Int
)

sealed interface ThreeDigitMonteCarloRandomControlResult {
    data class READY(val output: ThreeDigitMonteCarloRandomControlOutput) :
        ThreeDigitMonteCarloRandomControlResult
    data class REJECTED(val reason: String) : ThreeDigitMonteCarloRandomControlResult
}

/**
 * Source-matched deterministic Monte Carlo random-control audit for the
 * historical 3D V3.2 online learner. This is validation only: it does not
 * train, select, persist or promote a predictor.
 *
 * Source behavior retained:
 * - one deterministic random Top-10 set per walk-forward target;
 * - 200 independent random unique Top-10 samples per target;
 * - each sample draws 10 unique integers uniformly from 0..999;
 * - all valid three-digit codes from all prize groups are pooled per draw;
 * - random seeds are keyed by target index and the legacy game display name;
 * - only targets after the 50-draw strict-prior training prefix are evaluated.
 *
 * Source: historical LOTOSI archive SHA-256
 * ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4;
 * LoteThreeDigitOnlineLearningEngine.kt SHA-256
 * 5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5.
 */
object ThreeDigitMonteCarloRandomControlShadowEngine {
    const val MODE = "SHADOW"
    const val PREDICTOR_ID = "three.v32.monte_carlo_random_control.shadow"
    const val PREDICTOR_VERSION = "random-control-v1"
    const val MONTE_CARLO_TRIALS_PER_DRAW = 200
    private const val CODE_COUNT = 1_000
    private const val TOP_COUNT = 10
    private const val MIN_TRAINING_DRAWS = 50
    private const val MIN_HISTORY_DRAWS = MIN_TRAINING_DRAWS + 2
    private val THREE_DIGIT_TOKEN = Regex("\\d{3}")

    fun evaluate(snapshot: DatasetSnapshot): ThreeDigitMonteCarloRandomControlResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: $it")
        }
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) {
            return rejected("The 3D Monte Carlo control only accepts Max 3D or Max 3D Pro.")
        }
        val expectedPool = LotteryDataPool.forProduct(product.productId)?.poolId
            ?: return rejected("The 3D product has no configured canonical pool.")
        if (snapshot.poolId != expectedPool) {
            return rejected("The 3D snapshot pool does not match its product.")
        }

        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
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
            codes.toHashSet()
        }
        if (draws.size < MIN_HISTORY_DRAWS) {
            return rejected(
                "Monte Carlo control requires at least $MIN_HISTORY_DRAWS chronological draws; received ${draws.size}."
            )
        }

        // Preserve the exact pre-alias display-name seed used by the historical
        // simulator. MAX_3D's catalog label now includes the 3D+ alias, but that
        // presentation change must never alter deterministic Monte Carlo results.
        val legacyGameName = when (product) {
            LotteryProduct.MAX_3D -> "Max 3D"
            LotteryProduct.MAX_3D_PRO -> "Max 3D Pro"
            else -> return rejected("The 3D Monte Carlo control has no legacy seed identity for this product.")
        }
        val gameHash = legacyGameName.hashCode().toLong()
        var randomBaselineHitDraws = 0
        var randomBaselineMatchedCodes = 0
        var monteCarloDrawsWithAnyRandomHit = 0
        var monteCarloRandomHitTrials = 0L
        var monteCarloTotalHits = 0L
        var monteCarloTrialsTotal = 0L

        for (targetIndex in MIN_TRAINING_DRAWS until draws.size) {
            val actual = draws[targetIndex]

            // Legacy one-shot random Top-10 baseline, using the original JVM seed
            // and Collections.shuffle implementation for deterministic parity.
            val randomSeed = (targetIndex.toLong() * 1_000_003L) xor gameHash
            val randomTop10 = (0 until CODE_COUNT).toMutableList().also {
                Collections.shuffle(it, Random(randomSeed))
            }.take(TOP_COUNT).map { it.toString().padStart(3, '0') }
            val randomMatched = randomTop10.filter { it in actual }
            if (randomMatched.isNotEmpty()) randomBaselineHitDraws++
            randomBaselineMatchedCodes += randomMatched.size

            // Independent Monte Carlo stream for this exact target. The sample is
            // a set, so every trial contains exactly ten unique codes.
            val monteCarloSeed =
                (targetIndex.toLong() * 9_176_321L) xor gameHash xor 20_261_029L
            val monteCarloRandom = Random(monteCarloSeed)
            var drawHasAnyHit = false
            repeat(MONTE_CARLO_TRIALS_PER_DRAW) {
                val sample = HashSet<Int>(16)
                while (sample.size < TOP_COUNT) {
                    sample += monteCarloRandom.nextInt(CODE_COUNT)
                }
                var hitsThisTrial = 0
                sample.forEach { number ->
                    if (number.toString().padStart(3, '0') in actual) hitsThisTrial++
                }
                if (hitsThisTrial > 0) {
                    drawHasAnyHit = true
                    monteCarloRandomHitTrials++
                }
                monteCarloTotalHits += hitsThisTrial.toLong()
                monteCarloTrialsTotal++
            }
            if (drawHasAnyHit) monteCarloDrawsWithAnyRandomHit++
        }

        val hitTrialRate = monteCarloRandomHitTrials.toDouble() /
            monteCarloTrialsTotal.coerceAtLeast(1L).toDouble()
        val meanHits = monteCarloTotalHits.toDouble() /
            monteCarloTrialsTotal.coerceAtLeast(1L).toDouble()
        return ThreeDigitMonteCarloRandomControlResult.READY(
            ThreeDigitMonteCarloRandomControlOutput(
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
                evaluationTargetCount = draws.size - MIN_TRAINING_DRAWS,
                randomBaselineHitDraws = randomBaselineHitDraws,
                randomBaselineMatchedCodes = randomBaselineMatchedCodes,
                monteCarloTrialsPerDraw = MONTE_CARLO_TRIALS_PER_DRAW,
                monteCarloTrialsTotal = monteCarloTrialsTotal,
                monteCarloRandomHitTrials = monteCarloRandomHitTrials,
                monteCarloRandomHitTrialRate = hitTrialRate,
                monteCarloRandomMeanHitsPerTrial = meanHits,
                monteCarloDrawsWithAnyRandomHit = monteCarloDrawsWithAnyRandomHit
            )
        )
    }

    private fun rejected(reason: String) = ThreeDigitMonteCarloRandomControlResult.REJECTED(reason)
}
