package com.lotosi.app.domain

/** One-number score from the source-matched online-logistic candidate. */
data class SixNumberShadowNumberScore(
    val number: Int,
    val score: Double
)

data class SixNumberOnlineLogisticShadowOutput(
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
    val learnedWeights: List<Double>,
    /** Numeric order, matching the legacy scorer's raw score output. */
    val scoresByNumber: List<SixNumberShadowNumberScore>
) {
    fun rankedNumbers(): List<SixNumberShadowNumberScore> =
        scoresByNumber.sortedWith(
            compareByDescending<SixNumberShadowNumberScore> { it.score }.thenBy { it.number }
        )
}

sealed interface SixNumberOnlineLogisticShadowResult {
    data class READY(val output: SixNumberOnlineLogisticShadowOutput) : SixNumberOnlineLogisticShadowResult
    data class REJECTED(val reason: String) : SixNumberOnlineLogisticShadowResult
}

/**
 * Source-matched, storage-free port of legacy online-logistic-v1 for LOTOSI SHADOW only.
 *
 * The legacy equations, initial weights, learning rate, L2 term, 500-draw replay cap,
 * feature definitions, sigmoid clamp and deterministic tie-break are unchanged.
 * Only the input boundary changes: a validated, immutable LOTOSI DatasetSnapshot
 * replaces untyped JSON history. No weights or forecasts are persisted and this
 * object is not wired to the production forecast path.
 * Source: historical LOTOSI source archive SHA-256
 * ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4;
 * original scorer file SHA-256
 * 260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223.
 */
object SixNumberOnlineLogisticShadowEngine {
    const val PREDICTOR_ID = "six.shadow.online_logistic"
    const val PREDICTOR_VERSION = "online-logistic-v1"
    const val MODE = "SHADOW"

    private const val HISTORY_LIMIT = 500
    private const val LEARNING_RATE = 0.035
    private const val L2 = 0.0005

    fun evaluate(snapshot: DatasetSnapshot): SixNumberOnlineLogisticShadowResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return SixNumberOnlineLogisticShadowResult.REJECTED("Invalid input snapshot: $it")
        }
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MEGA_6_45 && product != LotteryProduct.POWER_6_55) {
            return rejected("The six-number SHADOW scorer only accepts Mega 6/45 or Power 6/55.")
        }
        if (product.mainNumberCount != 6 || product.mainNumberMax == null) {
            return rejected("The selected product does not have the six-main-number schema.")
        }

        val maxNumber = product.mainNumberMax
        val zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh")
        if (snapshot.draws.any { draw ->
                val localDate = draw.identity.drawAt.atZone(zone).toLocalDate()
                !product.isScheduled(localDate.dayOfWeek, snapshot.drawSlot)
            }
        ) return rejected("The six-number snapshot contains a draw outside the product schedule.")
        val rows = snapshot.draws.takeLast(HISTORY_LIMIT).map { draw ->
            val payload = draw.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("The six-number snapshot contains a non-number payload.")
            if (payload.mainNumbers.size != 6 || payload.mainNumbers.any { token ->
                    token.toIntOrNull()?.let { it in 1..maxNumber } != true
                }
            ) {
                return rejected("The six-number snapshot contains an invalid main-number row.")
            }
            payload.mainNumbers.mapTo(linkedSetOf()) { it.toInt() }
        }
        if (rows.isEmpty()) return rejected("The six-number snapshot has no valid draws.")

        val weights = doubleArrayOf(-1.4, 0.25, 0.15, 0.10) // bias, frequency, recent, gap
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
            return 1.0 / (1.0 + kotlin.math.exp(-bounded))
        }

        for (actual in rows) {
            if (history.isNotEmpty()) {
                for (number in 1..maxNumber) {
                    val x = features(number, history)
                    var z = 0.0
                    for (j in weights.indices) z += weights[j] * x[j]
                    val error = (if (number in actual) 1.0 else 0.0) - sigmoid(z)
                    for (j in weights.indices) {
                        weights[j] += LEARNING_RATE * (error * x[j] - L2 * weights[j])
                    }
                }
            }
            history.add(actual)
        }

        val scores = (1..maxNumber).map { number ->
            val x = features(number, history)
            var z = 0.0
            for (j in weights.indices) z += weights[j] * x[j]
            SixNumberShadowNumberScore(number, sigmoid(z))
        }
        return SixNumberOnlineLogisticShadowResult.READY(
            SixNumberOnlineLogisticShadowOutput(
                mode = MODE,
                predictorId = PREDICTOR_ID,
                predictorVersion = PREDICTOR_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                drawSlot = snapshot.drawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                inputCutoffAt = snapshot.cutoffAt,
                trainingDrawCount = rows.size,
                learnedWeights = weights.toList(),
                scoresByNumber = scores
            )
        )
    }

    private fun rejected(reason: String) = SixNumberOnlineLogisticShadowResult.REJECTED(reason)
}
