package com.lotosi.app.domain

import kotlin.random.Random

enum class LottoFiveThirtyFiveHeatBand {
    HOT,
    NEUTRAL,
    COLD
}

data class LottoFiveThirtyFiveHeatProfile(
    val number: Int,
    val modelScore: Double,
    val heatScore: Double,
    val heatBand: LottoFiveThirtyFiveHeatBand,
    val historicalFrequency: Double,
    val recent20Frequency: Double,
    val gapDraws: Int
)

data class LottoFiveThirtyFiveBonusProfile(
    val number: Int,
    val modelScore: Double,
    val historicalFrequency: Double,
    val recent20Frequency: Double,
    val gapDraws: Int
)

data class LottoFiveThirtyFiveShadowTicket(
    val mainNumbers: List<Int>,
    val mainProfiles: List<LottoFiveThirtyFiveHeatProfile>,
    val bonusNumber: Int,
    val bonusScore: Double,
    val mainModelScore: Double,
    val hotCount: Int,
    val neutralCount: Int,
    val coldCount: Int
)

data class LottoFiveThirtyFiveShadowTicketSelection(
    val mode: String,
    val strategyId: String,
    val strategyVersion: String,
    val productId: String,
    val poolId: String,
    val trainingInputScope: String,
    val targetDrawSlot: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val randomSeed: Long,
    val mainCandidateProfiles: List<LottoFiveThirtyFiveHeatProfile>,
    val bonusCandidateProfiles: List<LottoFiveThirtyFiveBonusProfile>,
    val tickets: List<LottoFiveThirtyFiveShadowTicket>
)

data class LottoFiveThirtyFiveShadowTicketRequest(
    val targetDrawSlot: String,
    val ticketCount: Int,
    val randomSeed: Long
)

sealed interface LottoFiveThirtyFiveShadowTicketResult {
    data class READY(
        val selection: LottoFiveThirtyFiveShadowTicketSelection
    ) : LottoFiveThirtyFiveShadowTicketResult

    data class REJECTED(val reason: String) : LottoFiveThirtyFiveShadowTicketResult
}

/**
 * Independent MAIN and BONUS sampler using the same weighted-ticket policy
 * as the six-number SHADOW selector. MAIN uses five weighted draws without
 * replacement; Bonus is sampled independently from its own 1..12 scores.
 */
object LottoFiveThirtyFiveWeightedTicketSelector {
    const val MODE = "SHADOW"
    const val STRATEGY_ID = "lotto.main-five-plus-independent-bonus"
    const val STRATEGY_VERSION = "lotto-five-hot-cold-main-independent-bonus-v1"

    private const val MAIN_COUNT = 5
    private const val MAIN_MAX = 35
    private const val BONUS_MAX = 12
    private const val MAX_TICKET_COUNT = 100
    private const val HISTORY_LIMIT = 500
    private const val MIN_WEIGHT = 1e-9
    private const val MAX_ATTEMPTS_PER_TICKET = 100

    private data class MainCandidate(val profile: LottoFiveThirtyFiveHeatProfile)
    private data class BonusCandidate(val profile: LottoFiveThirtyFiveBonusProfile)

    fun select(
        snapshot: DatasetSnapshot,
        scored: LottoFiveThirtyFiveOnlineLogisticShadowOutput,
        request: LottoFiveThirtyFiveShadowTicketRequest
    ): LottoFiveThirtyFiveShadowTicketResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: $it")
        }
        if (request.ticketCount !in 1..MAX_TICKET_COUNT) {
            return rejected("LOTTO 5/35 ticket count must be between 1 and $MAX_TICKET_COUNT.")
        }
        if (request.targetDrawSlot !in LotteryProduct.LOTTO_5_35.drawSlots.map { it.slotId }) {
            return rejected("Requested LOTTO 5/35 target slot is not configured.")
        }
        if (snapshot.productId != LotteryProduct.LOTTO_5_35.productId ||
            snapshot.poolId != LotteryDataPool.LOTTO_POOL.poolId ||
            !DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        ) return rejected("LOTTO 5/35 ticket selection requires its canonical ALL_SESSIONS snapshot.")

        if (scored.mode != LottoFiveThirtyFiveOnlineLogisticShadowEngine.MODE ||
            scored.predictorId != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID ||
            scored.predictorVersion != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION ||
            scored.productId != snapshot.productId ||
            scored.poolId != snapshot.poolId ||
            scored.trainingInputScope != snapshot.drawSlot ||
            scored.inputSnapshotId != snapshot.snapshotId ||
            scored.historyFingerprint != snapshot.historyFingerprint ||
            scored.inputCutoffAt != snapshot.cutoffAt
        ) return rejected("LOTTO 5/35 scorer output does not match the exact input snapshot identity.")

        val expectedTrainingCount = minOf(snapshot.draws.size, HISTORY_LIMIT)
        if (scored.trainingDrawCount != expectedTrainingCount) {
            return rejected("LOTTO 5/35 scorer draw count differs from the capped snapshot history.")
        }
        val mainScoreByNumber = scored.mainScoresByNumber.associateBy { it.number }
        val bonusScoreByNumber = scored.bonusScoresByNumber.associateBy { it.number }
        if (scored.mainScoresByNumber.size != MAIN_MAX ||
            mainScoreByNumber.size != MAIN_MAX ||
            mainScoreByNumber.keys != (1..MAIN_MAX).toSet() ||
            scored.mainScoresByNumber.any { !it.score.isFinite() || it.score !in 0.0..1.0 }
        ) return rejected("MAIN scorer output must contain one finite score for each number 1..35.")
        if (scored.bonusScoresByNumber.size != BONUS_MAX ||
            bonusScoreByNumber.size != BONUS_MAX ||
            bonusScoreByNumber.keys != (1..BONUS_MAX).toSet() ||
            scored.bonusScoresByNumber.any { !it.score.isFinite() || it.score !in 0.0..1.0 }
        ) return rejected("BONUS scorer output must contain one finite score for each number 1..12.")

        val rows = snapshot.draws.takeLast(HISTORY_LIMIT).map { draw ->
            val payload = draw.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("Snapshot contains a non-number LOTTO 5/35 payload.")
            if (LotteryResultPayloadValidator.validate(payload) != PayloadValidation.Valid ||
                payload.productId != snapshot.productId
            ) return rejected("Snapshot contains an invalid LOTTO 5/35 MAIN/BONUS row.")
            payload.mainNumbers.map { it.toInt() }.toSet() to
                requireNotNull(payload.specialNumber).toInt()
        }
        if (rows.isEmpty()) return rejected("Snapshot has no LOTTO 5/35 history rows.")

        val historySize = rows.size
        val recentRows = rows.takeLast(minOf(20, historySize))
        val historicalRates = (1..MAIN_MAX).associateWith { number ->
            rows.count { number in it.first }.toDouble() / historySize
        }
        val recentRates = (1..MAIN_MAX).associateWith { number ->
            recentRows.count { number in it.first }.toDouble() / recentRows.size
        }
        val gaps = (1..MAIN_MAX).associateWith { number ->
            val lastIndex = rows.indexOfLast { number in it.first }
            if (lastIndex < 0) historySize + 1 else historySize - lastIndex
        }
        val historicalPercentiles = percentileRanks(historicalRates)
        val recentPercentiles = percentileRanks(recentRates)
        val gapPercentiles = percentileRanks(gaps.mapValues { it.value.toDouble() })

        val mainProfiles = (1..MAIN_MAX).map { number ->
            val recencyPercentile = 1.0 - (gapPercentiles[number] ?: 0.5)
            val heatScore =
                0.35 * (historicalPercentiles[number] ?: 0.5) +
                0.45 * (recentPercentiles[number] ?: 0.5) +
                0.20 * recencyPercentile
            val band = when {
                heatScore > (2.0 / 3.0) -> LottoFiveThirtyFiveHeatBand.HOT
                heatScore < (1.0 / 3.0) -> LottoFiveThirtyFiveHeatBand.COLD
                else -> LottoFiveThirtyFiveHeatBand.NEUTRAL
            }
            LottoFiveThirtyFiveHeatProfile(
                number = number,
                modelScore = mainScoreByNumber.getValue(number).score,
                heatScore = heatScore,
                heatBand = band,
                historicalFrequency = historicalRates.getValue(number),
                recent20Frequency = recentRates.getValue(number),
                gapDraws = gaps.getValue(number)
            )
        }

        val bonusHistorical = (1..BONUS_MAX).associateWith { number ->
            rows.count { it.second == number }.toDouble() / historySize
        }
        val bonusRecent = (1..BONUS_MAX).associateWith { number ->
            recentRows.count { it.second == number }.toDouble() / recentRows.size
        }
        val bonusGaps = (1..BONUS_MAX).associateWith { number ->
            val lastIndex = rows.indexOfLast { it.second == number }
            if (lastIndex < 0) historySize + 1 else historySize - lastIndex
        }
        val bonusProfiles = (1..BONUS_MAX).map { number ->
            LottoFiveThirtyFiveBonusProfile(
                number = number,
                modelScore = bonusScoreByNumber.getValue(number).score,
                historicalFrequency = bonusHistorical.getValue(number),
                recent20Frequency = bonusRecent.getValue(number),
                gapDraws = bonusGaps.getValue(number)
            )
        }

        val candidates = mainProfiles.map(::MainCandidate)
        val bonusCandidates = bonusProfiles.map(::BonusCandidate)
        val availableBands = LottoFiveThirtyFiveHeatBand.entries.filter { band ->
            candidates.any { it.profile.heatBand == band }
        }
        if (availableBands.isEmpty()) return rejected("No MAIN heat-band candidates are available.")

        val random = Random(request.randomSeed)
        val tickets = mutableListOf<LottoFiveThirtyFiveShadowTicket>()
        val seenMainCombinations = mutableSetOf<String>()
        var attempts = 0
        val maximumAttempts = request.ticketCount * MAX_ATTEMPTS_PER_TICKET

        while (tickets.size < request.ticketCount && attempts < maximumAttempts) {
            attempts++
            val remaining = candidates.toMutableList()
            val selected = mutableListOf<LottoFiveThirtyFiveHeatProfile>()

            availableBands.forEach { band ->
                val bandPool = remaining.filter { it.profile.heatBand == band }.toMutableList()
                val picked = weightedPick(bandPool, random)
                    ?: return rejected("Unable to sample a MAIN candidate from heat band " + band.name + ".")
                selected += picked.profile
                remaining.removeAll { it.profile.number == picked.profile.number }
            }
            while (selected.size < MAIN_COUNT) {
                val picked = weightedPick(remaining, random)
                    ?: return rejected("Not enough unique MAIN candidates to complete a five-number ticket.")
                selected += picked.profile
                remaining.removeAll { it.profile.number == picked.profile.number }
            }

            val sortedProfiles = selected.sortedBy { it.number }
            val mainKey = sortedProfiles.joinToString("-") { it.number.toString() }
            if (!seenMainCombinations.add(mainKey)) continue

            val bonus = weightedPickBonus(bonusCandidates.toMutableList(), random)
                ?: return rejected("Unable to sample an independent BONUS candidate.")
            tickets += LottoFiveThirtyFiveShadowTicket(
                mainNumbers = sortedProfiles.map { it.number },
                mainProfiles = sortedProfiles,
                bonusNumber = bonus.profile.number,
                bonusScore = bonus.profile.modelScore,
                mainModelScore = sortedProfiles.sumOf { it.modelScore },
                hotCount = sortedProfiles.count { it.heatBand == LottoFiveThirtyFiveHeatBand.HOT },
                neutralCount = sortedProfiles.count { it.heatBand == LottoFiveThirtyFiveHeatBand.NEUTRAL },
                coldCount = sortedProfiles.count { it.heatBand == LottoFiveThirtyFiveHeatBand.COLD }
            )
        }

        if (tickets.size != request.ticketCount) {
            return rejected("Could not generate the requested number of distinct five-number MAIN tickets.")
        }

        return LottoFiveThirtyFiveShadowTicketResult.READY(
            LottoFiveThirtyFiveShadowTicketSelection(
                mode = MODE,
                strategyId = STRATEGY_ID,
                strategyVersion = STRATEGY_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                trainingInputScope = snapshot.drawSlot,
                targetDrawSlot = request.targetDrawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                randomSeed = request.randomSeed,
                mainCandidateProfiles = mainProfiles.toList(),
                bonusCandidateProfiles = bonusProfiles.toList(),
                tickets = tickets.toList()
            )
        )
    }

    private fun weightedPick(
        pool: MutableList<MainCandidate>,
        random: Random
    ): MainCandidate? {
        if (pool.isEmpty()) return null
        val weights = pool.map { maxOf(it.profile.modelScore, MIN_WEIGHT) }
        val totalWeight = weights.sum()
        if (!totalWeight.isFinite() || totalWeight <= 0.0) return null
        var cursor = random.nextDouble() * totalWeight
        for (index in pool.indices) {
            cursor -= weights[index]
            if (cursor < 0.0 || index == pool.lastIndex) return pool[index]
        }
        return null
    }

    private fun weightedPickBonus(
        pool: MutableList<BonusCandidate>,
        random: Random
    ): BonusCandidate? {
        if (pool.isEmpty()) return null
        val weights = pool.map { maxOf(it.profile.modelScore, MIN_WEIGHT) }
        val totalWeight = weights.sum()
        if (!totalWeight.isFinite() || totalWeight <= 0.0) return null
        var cursor = random.nextDouble() * totalWeight
        for (index in pool.indices) {
            cursor -= weights[index]
            if (cursor < 0.0 || index == pool.lastIndex) return pool[index]
        }
        return null
    }

    /** Mid-rank percentile preserves ties; an all-equal channel maps to 0.5. */
    private fun percentileRanks(values: Map<Int, Double>): Map<Int, Double> {
        val sorted = values.values.sorted()
        if (sorted.size <= 1 || sorted.first() == sorted.last()) {
            return values.keys.associateWith { 0.5 }
        }
        val denominator = (sorted.size - 1).toDouble()
        return values.mapValues { (_, value) ->
            val lowerCount = sorted.count { it < value }
            val equalCount = sorted.count { it == value }
            (lowerCount + (equalCount - 1) / 2.0) / denominator
        }
    }

    private fun rejected(reason: String) =
        LottoFiveThirtyFiveShadowTicketResult.REJECTED(reason)
}
