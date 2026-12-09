package com.lotosi.app.domain

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class TrainingHistoryWindowDecision(
    val eligible: Boolean,
    val minimumHistoryDays: Long,
    val observedHistoryDays: Long,
    val oldestDrawDate: LocalDate?,
    val cutoffDate: LocalDate,
    val historyDaysBySlot: Map<String, Long>,
    /** Verified draw volume per actual Lotto session; model scope remains ALL_SESSIONS. */
    val drawCountBySessionSlot: Map<String, Int>,
    /** Calendar coverage for each actual Lotto session, distinct from aggregate model scope. */
    val historyDaysBySessionSlot: Map<String, Long>,
    val missingSessionSlots: List<String>,
    val reason: String
)

/**
 * Dataset history scope follows the product model stream.
 * Lotto 5/35 uses one ALL_SESSIONS stream: DAY_13 and NIGHT_21 remain distinct
 * canonical draw identities, but each of the latest 365 calendar days must
 * contain exactly one verified DAY_13 draw and exactly one verified NIGHT_21 draw.
 */
object TrainingHistoryWindowPolicy {
    const val MINIMUM_HISTORY_DAYS = 365L
    const val MINIMUM_LOTTO_HISTORY_DAYS = 365L
    private val LOTTO_REQUIRED_SLOTS = setOf("DAY_13", "NIGHT_21")
    private val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    fun minimumHistoryDays(productId: String): Long =
        if (productId == "LOTTO_5_35") MINIMUM_LOTTO_HISTORY_DAYS
        else MINIMUM_HISTORY_DAYS

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val cutoffDate = snapshot.cutoffAt.atZone(LOTOSI_ZONE).toLocalDate()
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        val isLotto = snapshot.productId == "LOTTO_5_35"
        val unifiedLotto = DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        val requiredScope = when {
            product == null -> emptyList()
            isLotto && unifiedLotto -> listOf(DatasetSnapshotScope.ALL_SESSIONS)
            isLotto -> emptyList()
            else -> listOf(snapshot.drawSlot)
        }
        val minimumDays = minimumHistoryDays(snapshot.productId)

        val drawCountBySessionSlot = if (isLotto && unifiedLotto) {
            product!!.drawSlots.associate { slot ->
                slot.slotId to snapshot.draws.count { it.identity.drawSlot == slot.slotId }
            }
        } else {
            emptyMap()
        }
        val historyDaysBySessionSlot = if (isLotto && unifiedLotto) {
            product!!.drawSlots.associate { slot ->
                val oldestForSlot = snapshot.draws
                    .filter { it.identity.drawSlot == slot.slotId }
                    .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                slot.slotId to calendarCoverageDays(cutoffDate, oldestForSlot)
            }
        } else {
            emptyMap()
        }
        val missingSessionSlots = drawCountBySessionSlot
            .filterValues { it == 0 }
            .keys
            .sorted()

        val historyDaysBySlot = if (isLotto && unifiedLotto) {
            val oldestAcrossSessions = snapshot.draws.minOfOrNull {
                it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
            }
            mapOf(DatasetSnapshotScope.ALL_SESSIONS to calendarCoverageDays(cutoffDate, oldestAcrossSessions))
        } else if (!isLotto) {
            requiredScope.associateWith { slotId ->
                val oldestForSlot = snapshot.draws
                    .filter { it.identity.drawSlot == slotId }
                    .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                historySpanDays(cutoffDate, oldestForSlot)
            }
        } else {
            emptyMap()
        }

        val observedDays = historyDaysBySlot.values.minOrNull() ?: 0L
        val lottoDailyCoverageError = if (isLotto && unifiedLotto) {
            validateLottoDailyCoverage(snapshot.draws, cutoffDate)
        } else null
        val oldestDrawDate = snapshot.draws.minOfOrNull {
            it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val insufficientScopes = historyDaysBySlot.filterValues { it < minimumDays }
        val validScope = requiredScope.isNotEmpty()
        // Lotto admission is based on one combined history window. Each actual
        // session must be represented, but neither session owns a separate
        // minimum-duration window or an independent training stream.
        val eligible = validScope && insufficientScopes.isEmpty() && lottoDailyCoverageError == null && missingSessionSlots.isEmpty()
        val reason = when {
            isLotto && !unifiedLotto ->
                "Lotto 5/35 must use one ALL_SESSIONS snapshot combining DAY_13 and NIGHT_21."
            isLotto && missingSessionSlots.isNotEmpty() ->
                "Lotto history is missing required draw sessions: ${missingSessionSlots.joinToString(", ")}."
            lottoDailyCoverageError != null -> lottoDailyCoverageError
            eligible ->
                "History window passed: the " +
                    (if (isLotto) "combined ALL_SESSIONS stream" else "required product stream") +
                    " spans at least $minimumDays days ending $cutoffDate."
            else -> {
                val detail = insufficientScopes.entries.joinToString(", ") { (scope, days) -> "$scope=$days days" }
                "History window is insufficient: $minimumDays verified canonical days are required; observed: $detail."
            }
        }
        return TrainingHistoryWindowDecision(
            eligible = eligible,
            minimumHistoryDays = minimumDays,
            observedHistoryDays = observedDays,
            oldestDrawDate = oldestDrawDate,
            cutoffDate = cutoffDate,
            historyDaysBySlot = historyDaysBySlot,
            drawCountBySessionSlot = drawCountBySessionSlot,
            historyDaysBySessionSlot = historyDaysBySessionSlot,
            missingSessionSlots = missingSessionSlots,
            reason = reason
        )
    }

    private fun validateLottoDailyCoverage(
        draws: List<DatasetSnapshotDraw>,
        cutoffDate: LocalDate
    ): String? {
        val firstRequiredDate = cutoffDate.minusDays(MINIMUM_LOTTO_HISTORY_DAYS - 1L)
        val slotsByDate = draws
            .map { it.identity }
            .filter {
                val date = it.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                !date.isBefore(firstRequiredDate) && !date.isAfter(cutoffDate)
            }
            .groupBy { it.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
            .mapValues { (_, identities) -> identities.groupingBy { it.drawSlot }.eachCount() }

        for (offset in 0 until MINIMUM_LOTTO_HISTORY_DAYS.toInt()) {
            val date = firstRequiredDate.plusDays(offset.toLong())
            val counts = slotsByDate[date].orEmpty()
            val invalidSlots = LOTTO_REQUIRED_SLOTS.filter { counts[it] != 1 }
            if (invalidSlots.isNotEmpty()) {
                val missingOrRepeated = invalidSlots.joinToString(", ") { slot ->
                    "$slot=${counts[slot] ?: 0}"
                }
                return "Lotto 5/35 requires exactly one DAY_13 and one NIGHT_21 draw on every date in the 365-day window; $date has $missingOrRepeated."
            }
        }
        return null
    }

    fun historySpanDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L)
    }

    /** Inclusive count of calendar dates represented by the oldest draw through cutoff. */
    private fun calendarCoverageDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L) + 1L
    }
}
