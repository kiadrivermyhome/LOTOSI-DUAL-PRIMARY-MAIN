package com.lotosi.app.domain

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One user-requested G3 target. The session key deliberately records product,
 * local date and slot only; the actual draw identity/time is bound later from
 * canonical source evidence and is never guessed here.
 */
data class G3ManualForecastTarget(
    val sessionKey: ThreeDigitTargetSessionKey,
    val requestedAt: Instant,
    val publicationWindowStartAt: Instant,
    val publicationWindowEndAt: Instant
)

/** Resolves the first still-future G3 publication window from the product catalog. */
object G3ManualForecastTargetResolver {
    private val zone: ZoneId = ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)

    fun resolve(productId: String, requestedAt: Instant): G3ManualForecastTarget? {
        if (requestedAt.nano % 1_000_000 != 0) return null
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return null
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) return null
        val slot = product.drawSlots.singleOrNull() ?: return null
        val firstLocalDate = requestedAt.atZone(zone).toLocalDate()

        repeat(15) { offset ->
            val date = firstLocalDate.plusDays(offset.toLong())
            if (date.isBefore(product.firstDrawDate) ||
                !product.isScheduled(date.dayOfWeek, slot.slotId)
            ) return@repeat

            val key = runCatching {
                ThreeDigitTargetSessionKeyCodec.create(product.productId, date, slot.slotId)
            }.getOrNull() ?: return@repeat
            val window = ThreeDigitTargetSessionKeyCodec.window(key)
            if (window.windowStartAt.isAfter(requestedAt)) {
                return G3ManualForecastTarget(
                    sessionKey = key,
                    requestedAt = requestedAt,
                    publicationWindowStartAt = window.windowStartAt,
                    publicationWindowEndAt = window.windowEndAt
                )
            }
        }
        return null
    }
}

sealed interface G3ManualForecastRequestResult {
    data class FROZEN(
        val target: G3ManualForecastTarget,
        val bankId: String,
        val summary: G3SessionWorkflowSummary
    ) : G3ManualForecastRequestResult

    data class REJECTED(
        val reason: String,
        val target: G3ManualForecastTarget? = null,
        val bankId: String? = null
    ) : G3ManualForecastRequestResult
}

/**
 * One-click G3 SHADOW request:
 * 1) lock the next still-future catalog session at the user's request instant;
 * 2) declare an immutable Bank v2 containing exactly that one session;
 * 3) call the existing pre-draw batch freezer and require exactly one valid freeze.
 *
 * Predictor selection, candidate families, scoring and receipt schema remain
 * owned by the existing source-backed Bank/SHADOW workflow.
 */
class RequestG3SessionForecastUseCase(
    private val declareBank: G3SessionCandidateBankDeclarer,
    private val freezeBank: G3SessionCandidateBankFreezer,
    private val bankStore: ThreeDigitCandidateBankStore,
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val clock: Clock
) {
    fun execute(
        productId: String,
        scope: ThreeDigitTopTenForecastScope
    ): G3ManualForecastRequestResult {
        val requestedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val target = G3ManualForecastTargetResolver.resolve(productId, requestedAt)
            ?: return rejected(
                "Không thể khóa phiên G3 kế tiếp còn ở tương lai theo đúng lịch sản phẩm."
            )

        // An exact product/scope/session may belong to only one immutable Bank.
        // Reuse is deliberately not implicit: an existing multi-session Bank
        // must be frozen through its own explicit batch action.
        for (existingBankId in bankStore.listBankIds().sorted()) {
            val existing = bankStore.read(existingBankId)
                ?: return rejected("Candidate Bank journal có mục bị thiếu; fail-closed trước khi yêu cầu G3.")
            val validation = ThreeDigitCandidateBankCodec.validate(existing)
            if (validation != null) {
                return rejected("Candidate Bank journal có mục không hợp lệ; fail-closed: $validation")
            }
            val alreadyContainsTarget = when (existing.formatVersion) {
                2 -> target.sessionKey in existing.expectedTargetSessions
                1 -> existing.expectedTargetDrawAts.any { targetAt ->
                    targetAt.atZone(ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID))
                        .toLocalDate() == target.sessionKey.targetLocalDate
                }
                else -> false
            }
            if (existing.productId == productId &&
                existing.scope == scope &&
                existing.drawSlot == target.sessionKey.drawSlot &&
                alreadyContainsTarget
            ) {
                return rejected(
                    "Phiên này đã được khai báo trong Bank v${existing.formatVersion} ${existing.bankId.take(12)}…; không tạo Bank/Forecast trùng. Dùng thao tác đóng băng Bank hiện có.",
                    target,
                    existing.bankId
                )
            }
        }

        val forecastEntries = forecastStore.readAll()
        val invalidForecast = forecastEntries.filterIsInstance<ThreeDigitTopTenForecastReadResult.Invalid>()
            .firstOrNull()
        if (invalidForecast != null) {
            return rejected(
                "G3 Forecast journal có receipt lỗi (${invalidForecast.storageKey}); fail-closed, không tạo Bank mới.",
                target
            )
        }
        val existingForecast = forecastEntries
            .filterIsInstance<ThreeDigitTopTenForecastReadResult.Valid>()
            .map { it.receipt }
            .firstOrNull {
                it.formatVersion == 3 &&
                    it.productId == productId &&
                    it.scope == scope &&
                    it.targetSessionKey == target.sessionKey
            }
        if (existingForecast != null) {
            return rejected(
                "Phiên mục tiêu đã có Forecast Receipt G3 bất biến; không tạo receipt trùng.",
                target
            )
        }

        val created = declareBank.execute(
            G3SessionBankDeclarationRequest(
                productId = productId,
                scope = scope,
                startDate = target.sessionKey.targetLocalDate,
                endDate = target.sessionKey.targetLocalDate,
                requestedAt = requestedAt
            )
        )
        val bank = when (created) {
            is ThreeDigitCandidateBankCreateResult.CREATED -> created.bank
            is ThreeDigitCandidateBankCreateResult.REJECTED ->
                return rejected("Không khai báo được G3 Candidate Bank: ${created.reason}", target)
        }

        if (ThreeDigitCandidateBankCodec.validate(bank) != null ||
            bank.formatVersion != 2 ||
            bank.productId != productId ||
            bank.scope != scope ||
            bank.drawSlot != target.sessionKey.drawSlot ||
            bank.declaredAt != requestedAt ||
            bank.expectedTargetSessions != listOf(target.sessionKey)
        ) {
            return rejected(
                "Bank V2 sau khi ghi không khớp chính xác product/scope/request time/session đã khóa.",
                target,
                bank.bankId
            )
        }

        return when (val frozen = freezeBank.execute(bank.bankId)) {
            is G3SessionWorkflowResult.REJECTED ->
                rejected(
                    "Bank ${bank.bankId.take(12)}… đã khai báo nhưng Forecast chưa được đóng băng: ${frozen.reason}",
                    target,
                    bank.bankId
                )
            is G3SessionWorkflowResult.COMPLETED -> {
                val summary = frozen.summary
                if (summary.bankId != bank.bankId ||
                    summary.targetSessionCount != 1 ||
                    summary.completedCount != 1 ||
                    summary.pendingCount != 0 ||
                    summary.rejectedCount != 0
                ) {
                    rejected(
                        "G3 yêu cầu đúng một Forecast Receipt hợp lệ; kết quả batch không đạt điều kiện hoàn tất. ${summary.toDisplayText()}",
                        target,
                        bank.bankId
                    )
                } else {
                    G3ManualForecastRequestResult.FROZEN(target, bank.bankId, summary)
                }
            }
        }
    }

    private fun rejected(
        reason: String,
        target: G3ManualForecastTarget? = null,
        bankId: String? = null
    ) = G3ManualForecastRequestResult.REJECTED(reason, target, bankId)
}
