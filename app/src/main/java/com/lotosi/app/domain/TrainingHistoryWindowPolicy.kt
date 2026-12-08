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
 * Dataset training scope follows the model stream, while history eligibility
 * is checked independently for every required draw slot. LOTTO_5_35 keeps one
 * ALL_SESSIONS snapshot/model stream, but DAY_13 and NIGHT_21 must each cover
 * the full 365-day minimum; pooled coverage cannot hide a missing session.
 */
object TrainingHistoryWindowPolicy {
    const val MINIMUM_HISTORY_DAYS = 365L
    private val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    @Suppress("UNUSED_PARAMETER")
    fun minimumHistoryDays(productId: String): Long = MINIMUM_HISTORY_DAYS

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val cutoffDate = snapshot.cutoffAt.atZone(LOTOSI_ZONE).toLocalDate()
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        val isLotto = snapshot.productId == "LOTTO_5_35"
        val unifiedLotto = DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        val requiredScopes = when {
            product == null -> emptyList()
            isLotto && unifiedLotto -> product.drawSlots.map { it.slotId }
            isLotto -> emptyList()
            else -> listOf(snapshot.drawSlot)
        }
        val minimumDays = minimumHistoryDays(snapshot.productId)

        // Lotto's single ALL_SESSIONS snapshot must still prove the full window
        // for each underlying session independently. Missing slots map to 0.
        val historyDaysBySlot = requiredScopes.associateWith { slotId ->
            val oldestForSlot = snapshot.draws
                .filter { it.identity.drawSlot == slotId }
                .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
            historySpanDays(cutoffDate, oldestForSlot)
        }

        val observedDays = historyDaysBySlot.values.minOrNull() ?: 0L
        val oldestDrawDate = snapshot.draws.minOfOrNull {
            it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val insufficientScopes = historyDaysBySlot.filterValues { it < minimumDays }
        val validScope = requiredScopes.isNotEmpty()
        val eligible = validScope && insufficientScopes.isEmpty()
        val reason = when {
            isLotto && !unifiedLotto ->
                "Lotto 5/35 must use one ALL_SESSIONS snapshot combining DAY_13 and NIGHT_21."
            eligible && isLotto ->
                "History window passed: DAY_13 and NIGHT_21 in the shared ALL_SESSIONS stream each span at least $minimumDays verified days ending $cutoffDate."
            eligible ->
                "History window passed: the required product stream spans at least $minimumDays verified days ending $cutoffDate."
            else -> {
                val detail = insufficientScopes.entries.joinToString(", ") { (scope, days) -> "$scope=$days days" }
                "History window is insufficient: every required scope needs $minimumDays verified canonical days; observed: $detail."
            }
        }
        return TrainingHistoryWindowDecision(
            eligible = eligible,
            minimumHistoryDays = minimumDays,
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
