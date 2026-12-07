package com.lotosi.app.domain

import kotlin.random.Random

enum class SixNumberHeatBand {
    HOT,
    NEUTRAL,
    COLD
}

data class SixNumberHeatProfile(
    val number: Int,
    val modelScore: Double,
    val heatScore: Double,
    val heatBand: SixNumberHeatBand,
    val historicalFrequency: Double,
    val recent20Frequency: Double,
    val gapDraws: Int
)

data class SixNumberWeightedTicket(
    /** The six selected values are always sorted ascending for display. */
    val numbers: List<Int>,
    val profiles: List<SixNumberHeatProfile>,
    val totalModelScore: Double,
    val hotCount: Int,
    val neutralCount: Int,
    val coldCount: Int
)

data class SixNumberWeightedTicketSelection(
    val mode: String,
    val strategyId: String,
    val strategyVersion: String,
    val productId: String,
    val poolId: String,
    val drawSlot: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val randomSeed: Long,
    val candidateProfiles: List<SixNumberHeatProfile>,
    val tickets: List<SixNumberWeightedTicket>
)

data class SixNumberWeightedTicketRequest(
    val ticketCount: Int,
    /** Persist this seed with the result to reproduce the exact ticket set. */
    val randomSeed: Long
)

sealed interface SixNumberWeightedTicketResult {
    data class READY(val selection: SixNumberWeightedTicketSelection) : SixNumberWeightedTicketResult
    data class REJECTED(val reason: String) : SixNumberWeightedTicketResult
}

/**
 * Separate SHADOW ticket selector for Mega 6/45 and Power 6/55.
 *
 * It does not modify the source-matched online-logistic scorer or its weights.
 * Historical frequency, recent-20 frequency and recency determine relative
 * HOT / NEUTRAL / COLD profiles. Each ticket samples at least one candidate
 * from every band that exists in the current history. Remaining places are
 * sampled from all remaining candidates. Every draw is weighted by the
 * unchanged scorer's per-number probability and sampled without replacement.
 *
 * A seed makes the randomized result exactly reproducible. This selector is
 * deliberately not wired to production ForecastReceipt or AI Training.
 */
object SixNumberHotColdWeightedTicketSelector {
    const val MODE = "SHADOW"
    const val STRATEGY_ID = "six.hot_cold_weighted_ticket"
    const val STRATEGY_VERSION = "hot-cold-weighted-no-replacement-v1"

    private const val TICKET_SIZE = 6
    private const val MAX_TICKET_COUNT = 100
    private const val HISTORY_LIMIT = 500
    private const val MIN_WEIGHT = 1e-9
    private const val MAX_ATTEMPTS_PER_TICKET = 100

    private data class Candidate(
        val profile: SixNumberHeatProfile
    )

    fun select(
        snapshot: DatasetSnapshot,
        scored: SixNumberOnlineLogisticShadowOutput,
        request: SixNumberWeightedTicketRequest
    ): SixNumberWeightedTicketResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return rejected("Invalid input snapshot: " + it)
        }

        if (request.ticketCount !in 1..MAX_TICKET_COUNT) {
            return rejected("Ticket count must be between 1 and " + MAX_TICKET_COUNT + ".")
        }

        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected("Unknown LOTOSI product.")
        if (product != LotteryProduct.MEGA_6_45 && product != LotteryProduct.POWER_6_55) {
            return rejected("Weighted six-number tickets only support Mega 6/45 and Power 6/55.")
        }
        val maxNumber = product.mainNumberMax
            ?: return rejected("The selected product has no main-number upper bound.")
        if (product.mainNumberCount != TICKET_SIZE) {
            return rejected("The selected product does not have a six-number main draw.")
        }

        if (scored.mode != SixNumberOnlineLogisticShadowEngine.MODE ||
            scored.productId != snapshot.productId ||
            scored.poolId != snapshot.poolId ||
            scored.drawSlot != snapshot.drawSlot ||
            scored.inputSnapshotId != snapshot.snapshotId ||
            scored.historyFingerprint != snapshot.historyFingerprint ||
            scored.inputCutoffAt != snapshot.cutoffAt
        ) {
            return rejected("Scorer output does not match the exact input snapshot identity.")
        }

        val expectedTrainingCount = minOf(snapshot.draws.size, HISTORY_LIMIT)
        if (scored.trainingDrawCount != expectedTrainingCount) {
            return rejected("Scorer training draw count does not match the capped snapshot history.")
        }

        val scoreByNumber = scored.scoresByNumber.associateBy { it.number }
        if (scoreByNumber.size != maxNumber ||
            scoreByNumber.keys != (1..maxNumber).toSet() ||
            scored.scoresByNumber.any { !it.score.isFinite() || it.score !in 0.0..1.0 }
        ) {
            return rejected("Scorer output must contain one finite probability score for every valid main number.")
        }

        val rows = snapshot.draws.takeLast(HISTORY_LIMIT).map { draw ->
            val payload = draw.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("Snapshot contains a non-number payload.")
            if (LotteryResultPayloadValidator.validate(payload) != PayloadValidation.Valid ||
                payload.productId != snapshot.productId
            ) {
                return rejected("Snapshot contains an invalid main-number history row.")
            }
            payload.mainNumbers.mapTo(linkedSetOf()) { it.toInt() }
        }
        if (rows.isEmpty()) return rejected("Snapshot has no history rows for heat classification.")

        val historySize = rows.size
        val recentRows = rows.takeLast(minOf(20, historySize))
        val historicalRates = (1..maxNumber).associateWith { number ->
            rows.count { number in it }.toDouble() / historySize
        }
        val recentRates = (1..maxNumber).associateWith { number ->
            recentRows.count { number in it }.toDouble() / recentRows.size
        }
        val gaps = (1..maxNumber).associateWith { number ->
            val lastIndex = rows.indexOfLast { number in it }
            if (lastIndex < 0) historySize + 1 else historySize - lastIndex
        }

        val historicalPercentiles = percentileRanks(historicalRates)
        val recentPercentiles = percentileRanks(recentRates)
        val gapPercentiles = percentileRanks(gaps.mapValues { it.value.toDouble() })

        val profiles = (1..maxNumber).map { number ->
            val recencyPercentile = 1.0 - (gapPercentiles[number] ?: 0.5)
            val heatScore =
                0.35 * (historicalPercentiles[number] ?: 0.5) +
                0.45 * (recentPercentiles[number] ?: 0.5) +
                0.20 * recencyPercentile
            val band = when {
                heatScore > (2.0 / 3.0) -> SixNumberHeatBand.HOT
                heatScore < (1.0 / 3.0) -> SixNumberHeatBand.COLD
                else -> SixNumberHeatBand.NEUTRAL
            }
            SixNumberHeatProfile(
                number = number,
                modelScore = scoreByNumber.getValue(number).score,
                heatScore = heatScore,
                heatBand = band,
                historicalFrequency = historicalRates.getValue(number),
                recent20Frequency = recentRates.getValue(number),
                gapDraws = gaps.getValue(number)
            )
        }

        val candidates = profiles.map(::Candidate)
        val availableBands = SixNumberHeatBand.entries.filter { band ->
            candidates.any { it.profile.heatBand == band }
        }
        if (availableBands.isEmpty()) return rejected("No heat-band candidates are available.")

        val random = Random(request.randomSeed)
        val tickets = mutableListOf<SixNumberWeightedTicket>()
        val seenCombinations = mutableSetOf<String>()
        var attempts = 0
        val maximumAttempts = request.ticketCount * MAX_ATTEMPTS_PER_TICKET

        while (tickets.size < request.ticketCount && attempts < maximumAttempts) {
            attempts++
            val remaining = candidates.toMutableList()
            val selected = mutableListOf<SixNumberHeatProfile>()

            // Seed each ticket with one weighted draw from every available heat band.
            // This is intentionally not a fixed 2-2-2 allocation.
            availableBands.forEach { band ->
                val bandPool = remaining.filter { it.profile.heatBand == band }.toMutableList()
                val picked = weightedPick(bandPool, random)
                    ?: return rejected("Unable to sample a candidate from heat band " + band.name + ".")
                selected += picked.profile
                remaining.removeAll { it.profile.number == picked.profile.number }
            }

            while (selected.size < TICKET_SIZE) {
                val picked = weightedPick(remaining, random)
                    ?: return rejected("Not enough unique candidates to complete a six-number ticket.")
                selected += picked.profile
                remaining.removeAll { it.profile.number == picked.profile.number }
            }

            val sortedProfiles = selected.sortedBy { it.number }
            val combinationKey = sortedProfiles.joinToString("-") { it.number.toString() }
            if (seenCombinations.add(combinationKey)) {
                tickets += SixNumberWeightedTicket(
                    numbers = sortedProfiles.map { it.number },
                    profiles = sortedProfiles,
                    totalModelScore = sortedProfiles.sumOf { it.modelScore },
                    hotCount = sortedProfiles.count { it.heatBand == SixNumberHeatBand.HOT },
                    neutralCount = sortedProfiles.count { it.heatBand == SixNumberHeatBand.NEUTRAL },
                    coldCount = sortedProfiles.count { it.heatBand == SixNumberHeatBand.COLD }
                )
            }
        }

        if (tickets.size != request.ticketCount) {
            return rejected("Could not generate the requested number of distinct ticket combinations.")
        }

        return SixNumberWeightedTicketResult.READY(
            SixNumberWeightedTicketSelection(
                mode = MODE,
                strategyId = STRATEGY_ID,
                strategyVersion = STRATEGY_VERSION,
                productId = snapshot.productId,
                poolId = snapshot.poolId,
                drawSlot = snapshot.drawSlot,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                randomSeed = request.randomSeed,
                candidateProfiles = profiles,
                tickets = tickets.toList()
            )
        )
    }

    private fun weightedPick(
        pool: MutableList<Candidate>,
        random: Random
    ): Candidate? {
        if (pool.isEmpty()) return null
        val weights = pool.map { maxOf(it.profile.modelScore, MIN_WEIGHT) }
        val totalWeight = weights.sum()
        if (!totalWeight.isFinite() || totalWeight <= 0.0) return null

        var cursor = random.nextDouble() * totalWeight
        for (index in pool.indices) {
            cursor -= weights[index]
            if (cursor < 0.0 || index == pool.lastIndex) {
                return pool[index]
            }
        }
        return null
    }

    /**
     * Mid-rank percentile keeps equal historical values equal. If all candidates
     * have the same value they all receive 0.5 rather than an artificial rank.
     */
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

    private fun rejected(reason: String) = SixNumberWeightedTicketResult.REJECTED(reason)
}
