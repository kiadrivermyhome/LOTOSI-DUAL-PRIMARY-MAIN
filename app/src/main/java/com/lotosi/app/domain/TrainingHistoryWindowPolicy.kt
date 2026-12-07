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
    val reason: String
)

/**
 * Mandatory minimum history window before a feature dataset can be persisted
 * or a neural trainer can be invoked. This measures elapsed calendar days
 * in the LOTOSI business timezone; it does not claim that history has no gaps.
 */
object TrainingHistoryWindowPolicy {
    const val MINIMUM_HISTORY_DAYS = 365L
    private val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val cutoffDate = snapshot.cutoffAt.atZone(LOTOSI_ZONE).toLocalDate()
        val oldestDrawDate = snapshot.draws.minOfOrNull {
            it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val observedDays = historySpanDays(cutoffDate, oldestDrawDate)
        val eligible = oldestDrawDate != null && observedDays >= MINIMUM_HISTORY_DAYS
        val reason = if (eligible) {
            "Training history window passed: $observedDays verified canonical days ending $cutoffDate."
        } else {
            "Training blocked: verified canonical history spans $observedDays days; at least $MINIMUM_HISTORY_DAYS days ending $cutoffDate are required."
        }
        return TrainingHistoryWindowDecision(
            eligible = eligible,
            minimumHistoryDays = MINIMUM_HISTORY_DAYS,
            observedHistoryDays = observedDays,
            oldestDrawDate = oldestDrawDate,
            cutoffDate = cutoffDate,
            reason = reason
        )
    }

    fun historySpanDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L)
    }
}
