package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId

/** One code in a legacy prospective special-prize ranking. */
data class ThreeDigitProspectiveShadowCandidate(
    val code: String,
    val score: Double,
    val totalOccurrenceCount: Int,
    val recent100OccurrenceCount: Int
)

/** One of the four independent ranking methods from the historic prospective scorer. */
data class ThreeDigitProspectiveShadowMethod(
    val methodId: String,
    val legacyLabel: String,
    val candidates: List<ThreeDigitProspectiveShadowCandidate>,
    /** Complete frozen 000–999 order for later missed-actual attribution. */
    val completeRanking: List<ThreeDigitProspectiveShadowCandidate> = candidates
)

data class ThreeDigitProspectiveShadowOutput(
    val mode: String,
    val predictorId: String,
    val predictorVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val inputCutoffAt: Instant,
    val sourceLatestDrawId: String,
    val sourceLatestDrawAt: Instant,
    val trainingDrawCount: Int,
    val developmentTargetCount: Int,
    val developmentMethodHits: List<Int>,
    val adaptiveMethodWeights: List<Double>,
    val methods: List<ThreeDigitProspectiveShadowMethod>
)

sealed interface ThreeDigitProspectiveShadowResult {
    data class READY(val output: ThreeDigitProspectiveShadowOutput) : ThreeDigitProspectiveShadowResult
    data class REJECTED(val reason: String) : ThreeDigitProspectiveShadowResult
}

/**
 * Source-matched, calculation-only port of the historic Max 3D / Max 3D Pro
 * prospective SPECIAL-prize ranker. It reads only canonical SPECIAL prize
 * tokens from one validated product snapshot and emits four SHADOW Top-10 lists.
 *
 * Preserved behavior:
 * - minimum history 100 draws;
 * - overall, trailing-100 and 60/40 ranking methods;
 * - chronological 70/30 development split, clamped to [100, N-1];
 * - a development hit means at least one Top-10 code appears in that target's
 *   SPECIAL prize group;
 * - raw adaptive weight = 0.5 + 10 * hits / max(1, developmentTargetCount);
 * - normalized weights and adaptive weighted ranking;
 * - ties: score DESC, all-history count DESC, numeric code ASC.
 *
 * This is not a ticket generator, does not assemble four prize groups, persists
 * no weights, and is not connected to ForecastReceipt or production forecasting.
 * Source: historical LOTOSI archive SHA-256
 * ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4;
 * LoteThreeDigitProspectiveForecastUseCase.kt SHA-256
 * ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26.
 */
object ThreeDigitProspectiveSpecialShadowEngine {
    const val MODE = "SHADOW"
    const val PREDICTOR_ID = "three.special.prospective.shadow"
    const val PREDICTOR_VERSION = "special-prospective-v1"

    private const val CODE_COUNT = 1000
    private const val MIN_HISTORY_DRAWS = 100
    private const val RECENT_WINDOW = 100
    private val THREE_DIGIT_TOKEN = Regex("\\d{3}")

    fun evaluate(snapshot: DatasetSnapshot): ThreeDigitProspectiveShadowResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: $it")
        }
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) {
            return rejected("The prospective special-prize engine only accepts Max 3D or Max 3D Pro.")
        }
        val expectedPool = LotteryDataPool.forProduct(snapshot.productId)?.poolId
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

        val specialCodes = snapshot.draws.map { row ->
            val payload = row.payload as? LotteryResultPayload.ThreeDigitDraw
                ?: return rejected("The 3D snapshot contains a number-draw payload.")
            payload.prizeGroups["SPECIAL"].orEmpty()
                .filter { it.matches(THREE_DIGIT_TOKEN) }
                .distinct()
        }
        val drawCount = specialCodes.size
        if (drawCount < MIN_HISTORY_DRAWS) {
            return rejected(
                "Prospective special-prize ranking requires at least $MIN_HISTORY_DRAWS draws; received $drawCount."
            )
        }

        val counts = IntArray(CODE_COUNT)
        val recentCounts = IntArray(CODE_COUNT)
        specialCodes.forEachIndexed { index, codes ->
            codes.forEach { code ->
                val number = code.toInt()
                counts[number]++
                if (index >= drawCount - RECENT_WINDOW) recentCounts[number]++
            }
        }

        val overall = rankMethod(
            methodId = "ALL_HISTORY",
            legacyLabel = "Tần suất toàn bộ",
            score = { code -> counts[code].toDouble() / drawCount },
            counts = counts,
            recentCounts = recentCounts
        )
        val recent = rankMethod(
            methodId = "RECENT_100",
            legacyLabel = "Tần suất 100 kỳ",
            score = { code -> recentCounts[code].toDouble() / minOf(RECENT_WINDOW, drawCount) },
            counts = counts,
            recentCounts = recentCounts
        )
        val blend = rankMethod(
            methodId = "BLEND_60_40",
            legacyLabel = "Kết hợp 60/40",
            score = { code ->
                0.60 * counts[code].toDouble() / drawCount +
                    0.40 * recentCounts[code].toDouble() / minOf(RECENT_WINDOW, drawCount)
            },
            counts = counts,
            recentCounts = recentCounts
        )

        // Freeze method weights from the chronological development segment only.
        val split = (drawCount * 7 / 10).coerceAtLeast(MIN_HISTORY_DRAWS)
            .coerceAtMost(drawCount - 1)
        val devHits = IntArray(3)
        var developmentTargets = 0
        for (target in MIN_HISTORY_DRAWS until split) {
            val prefixSize = target
            val prefixCounts = IntArray(CODE_COUNT)
            val prefixRecentCounts = IntArray(CODE_COUNT)
            for (index in 0 until prefixSize) {
                specialCodes[index].forEach { code ->
                    val number = code.toInt()
                    prefixCounts[number]++
                    if (index >= prefixSize - RECENT_WINDOW) prefixRecentCounts[number]++
                }
            }

            val prefixOverall = topTen(
                score = { code -> prefixCounts[code].toDouble() / prefixSize },
                counts = prefixCounts,
                recentCounts = prefixRecentCounts
            )
            val prefixRecent = topTen(
                score = { code ->
                    prefixRecentCounts[code].toDouble() / minOf(RECENT_WINDOW, prefixSize)
                },
                counts = prefixCounts,
                recentCounts = prefixRecentCounts
            )
            val prefixBlend = topTen(
                score = { code ->
                    0.60 * prefixCounts[code].toDouble() / prefixSize +
                        0.40 * prefixRecentCounts[code].toDouble() / minOf(RECENT_WINDOW, prefixSize)
                },
                counts = prefixCounts,
                recentCounts = prefixRecentCounts
            )
            val actual = specialCodes[target].map { it.toInt() }.toHashSet()
            if (prefixOverall.any { it in actual }) devHits[0]++
            if (prefixRecent.any { it in actual }) devHits[1]++
            if (prefixBlend.any { it in actual }) devHits[2]++
            developmentTargets++
        }

        val rawWeights = DoubleArray(3) { method ->
            0.5 + 10.0 * devHits[method].toDouble() / maxOf(1, developmentTargets)
        }
        val weightTotal = rawWeights.sum().coerceAtLeast(1e-9)
        val weights = DoubleArray(3) { rawWeights[it] / weightTotal }

        val adaptive = rankMethod(
            methodId = "ADAPTIVE",
            legacyLabel = "AI học thích nghi",
            score = { code ->
                weights[0] * counts[code].toDouble() / drawCount +
                    weights[1] * recentCounts[code].toDouble() / minOf(RECENT_WINDOW, drawCount) +
                    weights[2] * (
                        0.60 * counts[code].toDouble() / drawCount +
                            0.40 * recentCounts[code].toDouble() / minOf(RECENT_WINDOW, drawCount)
                        )
            },
            counts = counts,
            recentCounts = recentCounts
        )

        val latest = snapshot.draws.last().identity
        return ThreeDigitProspectiveShadowResult.READY(
            ThreeDigitProspectiveShadowOutput(
                mode = MODE,
                predictorId = PREDICTOR_ID,
                predictorVersion = PREDICTOR_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                drawSlot = snapshot.drawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                inputCutoffAt = snapshot.cutoffAt,
                sourceLatestDrawId = latest.drawId,
                sourceLatestDrawAt = latest.drawAt,
                trainingDrawCount = drawCount,
                developmentTargetCount = developmentTargets,
                developmentMethodHits = devHits.toList(),
                adaptiveMethodWeights = weights.toList(),
                methods = listOf(overall, recent, blend, adaptive)
            )
        )
    }

    private fun rankMethod(
        methodId: String,
        legacyLabel: String,
        score: (Int) -> Double,
        counts: IntArray,
        recentCounts: IntArray
    ): ThreeDigitProspectiveShadowMethod {
        val completeRanking = rankAll(score, counts, recentCounts).map { code ->
            ThreeDigitProspectiveShadowCandidate(
                code = code.toString().padStart(3, '0'),
                score = score(code),
                totalOccurrenceCount = counts[code],
                recent100OccurrenceCount = recentCounts[code]
            )
        }
        return ThreeDigitProspectiveShadowMethod(
            methodId = methodId,
            legacyLabel = legacyLabel,
            candidates = completeRanking.take(10),
            completeRanking = completeRanking
        )
    }

    private fun topTen(
        score: (Int) -> Double,
        counts: IntArray,
        recentCounts: IntArray
    ): List<Int> = rankAll(score, counts, recentCounts).take(10)

    private fun rankAll(
        score: (Int) -> Double,
        counts: IntArray,
        recentCounts: IntArray
    ): List<Int> {
        require(counts.size == CODE_COUNT && recentCounts.size == CODE_COUNT)
        return (0 until CODE_COUNT)
            .sortedWith(
                compareByDescending<Int> { score(it) }
                    .thenByDescending { counts[it] }
                    .thenBy { it }
            )
    }

    private fun rejected(reason: String) = ThreeDigitProspectiveShadowResult.REJECTED(reason)
}
