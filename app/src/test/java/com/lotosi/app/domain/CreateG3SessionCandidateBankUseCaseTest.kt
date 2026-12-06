package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CreateG3SessionCandidateBankUseCaseTest {
    private class InMemoryBankStore : ThreeDigitCandidateBankStore {
        private val records = linkedMapOf<String, ThreeDigitCandidateBank>()
        override fun append(bank: ThreeDigitCandidateBank): ThreeDigitCandidateBankWriteResult {
            val existing = records[bank.bankId]
            if (existing != null) {
                return if (ThreeDigitCandidateBankCodec.encode(existing).contentEquals(
                        ThreeDigitCandidateBankCodec.encode(bank)
                    )
                ) ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
                else ThreeDigitCandidateBankWriteResult.REJECTED("immutable conflict")
            }
            records[bank.bankId] = bank
            return ThreeDigitCandidateBankWriteResult.INSERTED
        }
        override fun read(bankId: String): ThreeDigitCandidateBank? = records[bankId]
        override fun listBankIds(): List<String> = records.keys.toList()
    }

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val sourceSha = "a".repeat(40)

    private fun useCase(now: Instant) =
        CreateG3SessionCandidateBankUseCase(
            CreateThreeDigitCandidateBankUseCase(InMemoryBankStore(), Clock.fixed(now, ZoneId.of("UTC"))),
            Clock.fixed(now, ZoneId.of("UTC")),
            sourceSha
        )

    @Test
    fun declaresMax3dProSessionsFromCanonicalScheduleAndSourceMethodFamily() {
        val now = Instant.parse("2026-12-07T00:30:00Z")
        val result = useCase(now).execute(
            G3SessionBankDeclarationRequest(
                productId = LotteryProduct.MAX_3D_PRO.productId,
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                startDate = LocalDate.of(2026, 12, 8),
                endDate = LocalDate.of(2026, 12, 12)
            )
        ) as ThreeDigitCandidateBankCreateResult.CREATED

        assertEquals(2, result.bank.formatVersion)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)),
            result.bank.expectedTargetSessions.map { it.targetLocalDate }
        )
        assertEquals(
            listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE"),
            result.bank.candidates.map { it.methodId }
        )
        assertTrue(result.bank.declaredAt.isBefore(result.bank.trainingFreezeAt))
        assertTrue(result.bank.trainingFreezeAt.isBefore(
            ThreeDigitTargetSessionKeyCodec.window(result.bank.expectedTargetSessions.first()).windowStartAt
        ))
        assertEquals(
            result.bank.expectedTargetSessions.first().targetLocalDate.atStartOfDay(zone).toInstant(),
            result.bank.oosStartAt
        )
    }

    @Test
    fun v32UsesOnlyItsSourceDefinedAdaptiveFinalMethod() {
        val now = Instant.parse("2026-12-07T00:30:00Z")
        val result = useCase(now).execute(
            G3SessionBankDeclarationRequest(
                productId = LotteryProduct.MAX_3D.productId,
                scope = ThreeDigitTopTenForecastScope.V32_ALL_PRIZES,
                startDate = LocalDate.of(2026, 12, 9),
                endDate = LocalDate.of(2026, 12, 11)
            )
        ) as ThreeDigitCandidateBankCreateResult.CREATED
        assertEquals(listOf("ADAPTIVE_FINAL"), result.bank.candidates.map { it.methodId })
    }

    @Test
    fun rejectsNon3dProductAndRangeWithoutScheduledSession() {
        val now = Instant.parse("2026-12-07T00:30:00Z")
        val useCase = useCase(now)
        val unsupported = useCase.execute(
            G3SessionBankDeclarationRequest(
                LotteryProduct.MEGA_6_45.productId,
                ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 12)
            )
        )
        assertTrue(unsupported is ThreeDigitCandidateBankCreateResult.REJECTED)

        val noSession = useCase.execute(
            G3SessionBankDeclarationRequest(
                LotteryProduct.MAX_3D_PRO.productId,
                ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 7)
            )
        )
        assertTrue(noSession is ThreeDigitCandidateBankCreateResult.REJECTED)
    }

    @Test
    fun refusesRetroactiveBankDeclarationAfterFirstSessionWindowOpened() {
        val now = Instant.parse("2026-12-08T12:00:00Z") // 19:00 local, after the 18:00 window opens
        val result = useCase(now).execute(
            G3SessionBankDeclarationRequest(
                LotteryProduct.MAX_3D_PRO.productId,
                ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 12)
            )
        )
        assertTrue(result is ThreeDigitCandidateBankCreateResult.REJECTED)
    }

    @Test
    fun sourceMethodFamilyListsAreImmutableCanonicalExpectations() {
        assertEquals(
            listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE"),
            ThreeDigitCandidateBankCodec.supportedMethodIds(ThreeDigitTopTenForecastScope.SPECIAL_ONLY)
        )
        assertEquals(
            listOf("ADAPTIVE_FINAL"),
            ThreeDigitCandidateBankCodec.supportedMethodIds(ThreeDigitTopTenForecastScope.V32_ALL_PRIZES)
        )
        assertFalse(
            ThreeDigitCandidateBankCodec.supportedMethodIds(ThreeDigitTopTenForecastScope.SPECIAL_ONLY)
                .contains("RANDOM")
        )
    }
}
