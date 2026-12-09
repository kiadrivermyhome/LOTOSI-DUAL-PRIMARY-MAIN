package com.lotosi.app.domain

import kotlin.math.exp

data class LottoFiveThirtyFiveNumberScore(
    val number: Int,
    val score: Double
)

data class LottoFiveThirtyFiveOnlineLogisticShadowOutput(
    val mode: String,
    val predictorId: String,
    val predictorVersion: String,
    val productId: String,
    val poolId: String,
    val trainingInputScope: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val inputCutoffAt: java.time.Instant,
    val trainingDrawCount: Int,
    val mainLearnedWeights: List<Double>,
    val bonusLearnedWeights: List<Double>,
    val mainScoresByNumber: List<LottoFiveThirtyFiveNumberScore>,
    val bonusScoresByNumber: List<LottoFiveThirtyFiveNumberScore>
) {
    fun rankedMainNumbers(): List<LottoFiveThirtyFiveNumberScore> =
        mainScoresByNumber.sortedWith(
            compareByDescending<LottoFiveThirtyFiveNumberScore> { it.score }.thenBy { it.number }
        )

    fun rankedBonusNumbers(): List<LottoFiveThirtyFiveNumberScore> =
        bonusScoresByNumber.sortedWith(
            compareByDescending<LottoFiveThirtyFiveNumberScore> { it.score }.thenBy { it.number }
        )
}

sealed interface LottoFiveThirtyFiveOnlineLogisticShadowResult {
    data class READY(
        val output: LottoFiveThirtyFiveOnlineLogisticShadowOutput
    ) : LottoFiveThirtyFiveOnlineLogisticShadowResult

    data class REJECTED(val reason: String) : LottoFiveThirtyFiveOnlineLogisticShadowResult
}

/**
 * LOTTO 5/35 SHADOW adapter of the existing per-number online-logistic method.
 *
 * The online update equations, initial weights, learning rate, L2 term, 500-draw
 * replay cap, feature definitions, sigmoid clamp and deterministic tie-break
 * match SixNumberOnlineLogisticShadowEngine. The only product-specific changes
 * are the 5/35 MAIN population and a second, independent 1/12 BONUS channel.
 * MAIN and BONUS keep separate weight vectors and are never blended.
 *
 * Input is the single validated ALL_SESSIONS snapshot. DAY_13/NIGHT_21 remain
 * draw identities in that chronology; the target slot is bound downstream.
 * This is SHADOW-only and does not persist weights or invoke Neural Training.
 */
object LottoFiveThirtyFiveOnlineLogisticShadowEngine {
    const val PREDICTOR_ID = "lotto.shadow.online_logistic"
    const val PREDICTOR_VERSION = "online-logistic-five-plus-bonus-v1"
    const val MODE = "SHADOW"

    private const val HISTORY_LIMIT = 500
    private const val LEARNING_RATE = 0.035
    private const val L2 = 0.0005
    private const val MAIN_MAX = 35
    private const val BONUS_MAX = 12

    private data class ChannelResult(
        val weights: List<Double>,
        val scores: List<LottoFiveThirtyFiveNumberScore>
    )

    fun evaluate(
        snapshot: DatasetSnapshot
    ): LottoFiveThirtyFiveOnlineLogisticShadowResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: $it")
        }
        if (snapshot.productId != LotteryProduct.LOTTO_5_35.productId) {
            return rejected("LOTTO 5/35 scorer accepts only the LOTTO_5_35 product.")
        }
        if (snapshot.poolId != LotteryDataPool.LOTTO_POOL.poolId) {
            return rejected("LOTTO 5/35 scorer requires the canonical LOTTO_POOL.")
        }
        if (!DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)) {
            return rejected("LOTTO 5/35 scorer requires one ALL_SESSIONS input snapshot.")
        }
        if (snapshot.cutoffAt.nano % 1_000_000 != 0) {
            return rejected("LOTTO 5/35 snapshot cutoff must use exact millisecond precision.")
        }

        val rows = snapshot.draws.takeLast(HISTORY_LIMIT).map { draw ->
            if (!DatasetSnapshotScope.acceptsDrawSlot(
                    snapshot.productId, snapshot.drawSlot, draw.identity.drawSlot
                )
            ) return rejected("Snapshot contains a draw outside DAY_13/NIGHT_21.")
            val payload = draw.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("LOTTO 5/35 snapshot contains a non-number payload.")
            if (payload.productId != snapshot.productId ||
                LotteryResultPayloadValidator.validate(payload) != PayloadValidation.Valid
            ) return rejected("LOTTO 5/35 snapshot contains an invalid 5+Bonus result.")
            val main = payload.mainNumbers.mapTo(linkedSetOf()) { it.toInt() }
            val bonus = payload.specialNumber?.toIntOrNull()
                ?: return rejected("LOTTO 5/35 snapshot row is missing its Bonus value.")
            if (main.size != 5 || main.any { it !in 1..MAIN_MAX } || bonus !in 1..BONUS_MAX) {
                return rejected("LOTTO 5/35 history row violates the 5/35 + Bonus 1/12 contract.")
            }
            main to bonus
        }
        if (rows.isEmpty()) return rejected("LOTTO 5/35 snapshot has no verified history rows.")

        val mainModel = trainChannel(rows.map { it.first }, MAIN_MAX)
        val bonusModel = trainChannel(rows.map { setOf(it.second) }, BONUS_MAX)

        return LottoFiveThirtyFiveOnlineLogisticShadowResult.READY(
            LottoFiveThirtyFiveOnlineLogisticShadowOutput(
                mode = MODE,
                predictorId = PREDICTOR_ID,
                predictorVersion = PREDICTOR_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                trainingInputScope = snapshot.drawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                inputCutoffAt = snapshot.cutoffAt,
                trainingDrawCount = rows.size,
                mainLearnedWeights = mainModel.weights,
                bonusLearnedWeights = bonusModel.weights,
                mainScoresByNumber = mainModel.scores,
                bonusScoresByNumber = bonusModel.scores
            )
        )
    }

    private fun trainChannel(
        rows: List<Set<Int>>,
        maximum: Int
    ): ChannelResult {
        // Intentionally identical to the source-matched six-number scorer.
        val weights = doubleArrayOf(-1.4, 0.25, 0.15, 0.10)
        val history = mutableListOf<Set<Int>>()

        fun features(number: Int, past: List<Set<Int>>): DoubleArray {
            if (past.isEmpty()) return doubleArrayOf(1.0, 0.0, 0.0, 1.0)
            val frequency = past.count { number in it }.toDouble() / past.size
            val recentRows = past.takeLast(20)
            val recent = recentRows.count { number in it }.toDouble() / minOf(20, past.size)
            val lastIndex = past.indexOfLast { number in it }
            val gap = if (lastIndex < 0) 1.0
            else (past.size - lastIndex).toDouble() / (past.size + 1.0)
            return doubleArrayOf(1.0, frequency, recent, gap)
        }

        fun sigmoid(value: Double): Double {
            val bounded = value.coerceIn(-20.0, 20.0)
            return 1.0 / (1.0 + exp(-bounded))
        }

        for (actual in rows) {
            if (history.isNotEmpty()) {
                for (number in 1..maximum) {
                    val x = features(number, history)
                    var z = 0.0
                    for (index in weights.indices) z += weights[index] * x[index]
                    val error = (if (number in actual) 1.0 else 0.0) - sigmoid(z)
                    for (index in weights.indices) {
                        weights[index] += LEARNING_RATE * (error * x[index] - L2 * weights[index])
                    }
                }
            }
            history.add(actual)
        }

        val scores = (1..maximum).map { number ->
            val x = features(number, history)
            var z = 0.0
            for (index in weights.indices) z += weights[index] * x[index]
            LottoFiveThirtyFiveNumberScore(number, sigmoid(z))
        }
        return ChannelResult(weights.toList(), scores)
    }

    private fun rejected(reason: String) =
        LottoFiveThirtyFiveOnlineLogisticShadowResult.REJECTED(reason)
}
