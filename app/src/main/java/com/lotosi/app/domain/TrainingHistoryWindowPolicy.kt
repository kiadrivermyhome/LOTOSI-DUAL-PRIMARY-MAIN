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
    val reason: String
)

/**
 * Mandatory minimum history window before a feature dataset can be persisted
 * or a neural trainer can be invoked. For shared Lotto training, each daily
 * session must independently span the full minimum period.
 */
object TrainingHistoryWindowPolicy {
    const val MINIMUM_HISTORY_DAYS = 365L
    private val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val cutoffDate = snapshot.cutoffAt.atZone(LOTOSI_ZONE).toLocalDate()
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        val requiredSlots = when {
            product == null -> emptyList()
            DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot) ->
                product.drawSlots.map { it.slotId }
            else -> listOf(snapshot.drawSlot)
        }
        val historyDaysBySlot = requiredSlots.associateWith { slotId ->
            val oldestForSlot = snapshot.draws
                .filter { it.identity.drawSlot == slotId }
                .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
            historySpanDays(cutoffDate, oldestForSlot)
        }
        val observedDays = historyDaysBySlot.values.minOrNull() ?: 0L
        val oldestDrawDate = snapshot.draws.minOfOrNull {
            it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val insufficientSlots = historyDaysBySlot.filterValues { it < MINIMUM_HISTORY_DAYS }
        val eligible = requiredSlots.isNotEmpty() && insufficientSlots.isEmpty()
        val reason = if (eligible) {
            "Training history window passed: every required slot spans at least $MINIMUM_HISTORY_DAYS days ending $cutoffDate."
        } else {
            val detail = insufficientSlots.entries.joinToString(", ") { (slot, days) -> "$slot=$days days" }
            "Training blocked: each required draw slot must contain at least $MINIMUM_HISTORY_DAYS verified canonical days ending $cutoffDate; insufficient slots: $detail."
        }
        return TrainingHistoryWindowDecision(
            eligible = eligible,
            minimumHistoryDays = MINIMUM_HISTORY_DAYS,
            observedHistoryDays = observedDays,
            oldestDrawDate = oldestDrawDate,
            cutoffDate = cutoffDate,
            historyDaysBySlot = historyDaysBySlot,
            reason = reason
        )
    }

    fun historySpanDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L)
    }
}
