package com.lotosi.app.domain

/**
 * Provider-independent result key used for source quorum and duplicate detection.
 *
 * Number-draw identity consists only of the main draw numbers:
 * Mega/Power = six, Lotto = five. Optional Lotto bonus and legacy Power
 * Jackpot-2 metadata are deliberately excluded from the key.
 *
 * 3D identity contains all twenty prize values. Sorting is deterministic and
 * does not call distinct(), so repeated three-digit results remain present.
 */
object LotteryResultPayloadCanonicalizer {
    fun normalizedResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw ->
            payload.mainNumbers.sortedBy { it.toInt() }.joinToString(",")
        is LotteryResultPayload.ThreeDigitDraw ->
            payload.prizeGroups.toSortedMap().entries.joinToString("|") { (prize, values) ->
                "${prize}:${values.sorted().joinToString(",")}"
            }
    }
}
