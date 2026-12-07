package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class RequestG3SessionForecastUseCaseTest {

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

    private class EmptyForecastStore : ThreeDigitTopTenForecastStore {
        override fun append(receipt: ThreeDigitTopTenForecastReceipt) =
            ThreeDigitTopTenForecastWriteResult.REJECTED("not used by this test")
        override fun read(forecastRunId: String): ThreeDigitTopTenForecastReceipt? = null
        override fun readAll(): List<ThreeDigitTopTenForecastReadResult> = emptyList()
    }

    private class InvalidForecastStore : ThreeDigitTopTenForecastStore {
        override fun append(receipt: ThreeDigitTopTenForecastReceipt) =
            ThreeDigitTopTenForecastWriteResult.REJECTED("not used by this test")
        override fun read(forecastRunId: String): ThreeDigitTopTenForecastReceipt? = null
        override fun readAll(): List<ThreeDigitTopTenForecastReadResult> =
            listOf(ThreeDigitTopTenForecastReadResult.Invalid("broken-receipt", "digest mismatch"))
    }

    private class RecordingFreezer(
        private val result: (String) -> G3SessionWorkflowResult
    ) : G3SessionCandidateBankFreezer {
        var requestedBankId: String? = null
        override fun execute(bankId: String): G3SessionWorkflowResult {
            requestedBankId = bankId
            return result(bankId)
        }
    }

    private val sourceSha = "a".repeat(40)

    private fun realDeclarer(now: Instant, store: InMemoryBankStore) =
        CreateG3SessionCandidateBankUseCase(
            CreateThreeDigitCandidateBankUseCase(
                store,
                Clock.fixed(now, ZoneId.of("UTC"))
            ),
            Clock.fixed(now, ZoneId.of("UTC")),
            sourceSha
        )

    @Test
    fun manualRequestDeclaresOneExactSessionBankAndFreezesThatBankOnly() {
        val requestedAt = Instant.parse("2026-12-07T00:30:00Z") // Monday 07:30 local
        val store = InMemoryBankStore()
        val freezer = RecordingFreezer { bankId ->
            G3SessionWorkflowResult.COMPLETED(
                G3SessionWorkflowSummary(
                    bankId = bankId,
                    targetSessionCount = 1,
                    completedCount = 1,
                    details = listOf("one immutable Forecast Receipt frozen")
                )
            )
        }
        val useCase = RequestG3SessionForecastUseCase(
            realDeclarer(requestedAt, store),
            freezer,
            store,
            EmptyForecastStore(),
            Clock.fixed(requestedAt, ZoneId.of("UTC"))
        )

        val result = useCase.execute(
            LotteryProduct.MAX_3D.productId,
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY
        )

        assertTrue(result is G3ManualForecastRequestResult.FROZEN)
        val frozen = result as G3ManualForecastRequestResult.FROZEN
        assertEquals("MAX_3D", frozen.target.sessionKey.productId)
        assertEquals("EVENING", frozen.target.sessionKey.drawSlot)
        assertEquals(1, store.listBankIds().size)
        val bank = requireNotNull(store.read(frozen.bankId))
        assertEquals(2, bank.formatVersion)
        assertEquals(1, bank.expectedTargetSessions.size)
        assertEquals(frozen.target.sessionKey, bank.expectedTargetSessions.single())
        assertEquals(requestedAt, bank.declaredAt)
        assertEquals(requestedAt.plusMillis(1), bank.trainingFreezeAt)
        assertEquals(frozen.bankId, freezer.requestedBankId)
        assertEquals(1, frozen.summary.completedCount)
        assertTrue(frozen.target.publicationWindowStartAt.isAfter(requestedAt))
        assertFalse(frozen.target.publicationWindowEndAt.isBefore(frozen.target.publicationWindowStartAt))
    }

    @Test
    fun requestInsideCurrentG3PublicationWindowSkipsItAndLocksNextScheduledSession() {
        val requestedAt = Instant.parse("2026-12-07T11:05:00Z") // Monday 18:05 local
        val target = requireNotNull(
            G3ManualForecastTargetResolver.resolve(LotteryProduct.MAX_3D.productId, requestedAt)
        )

        assertEquals("2026-12-09", target.sessionKey.targetLocalDate.toString())
        assertEquals("EVENING", target.sessionKey.drawSlot)
        assertTrue(target.publicationWindowStartAt.isAfter(requestedAt))
    }

    @Test
    fun max3dProUsesItsOwnTuesdayThursdaySaturdaySchedule() {
        val requestedAt = Instant.parse("2026-12-08T00:30:00Z") // Tuesday 07:30 local
        val target = requireNotNull(
            G3ManualForecastTargetResolver.resolve(LotteryProduct.MAX_3D_PRO.productId, requestedAt)
        )

        assertEquals(LotteryProduct.MAX_3D_PRO.productId, target.sessionKey.productId)
        assertEquals("2026-12-08", target.sessionKey.targetLocalDate.toString())
        assertEquals("EVENING", target.sessionKey.drawSlot)
    }

    @Test
    fun unsupportedProductIsRejectedWithoutCreatingABank() {
        val now = Instant.parse("2026-12-07T00:30:00Z")
        var createCalls = 0
        val declarer = G3SessionCandidateBankDeclarer {
            createCalls++
            ThreeDigitCandidateBankCreateResult.REJECTED("must not be called")
        }
        val freezer = RecordingFreezer { G3SessionWorkflowResult.REJECTED("must not be called") }
        val useCase = RequestG3SessionForecastUseCase(
            declarer,
            freezer,
            InMemoryBankStore(),
            EmptyForecastStore(),
            Clock.fixed(now, ZoneId.of("UTC"))
        )

        val result = useCase.execute(
            LotteryProduct.MEGA_6_45.productId,
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY
        )

        assertTrue(result is G3ManualForecastRequestResult.REJECTED)
        assertEquals(0, createCalls)
        assertEquals(null, freezer.requestedBankId)
    }

    @Test
    fun incompleteFreezeIsNotReportedAsSuccessfulManualForecast() {
        val requestedAt = Instant.parse("2026-12-07T00:30:00Z")
        val store = InMemoryBankStore()
        val freezer = RecordingFreezer { bankId ->
            G3SessionWorkflowResult.COMPLETED(
                G3SessionWorkflowSummary(
                    bankId = bankId,
                    targetSessionCount = 1,
                    completedCount = 0,
                    pendingCount = 1
                )
            )
        }
        val useCase = RequestG3SessionForecastUseCase(
            realDeclarer(requestedAt, store),
            freezer,
            store,
            EmptyForecastStore(),
            Clock.fixed(requestedAt, ZoneId.of("UTC"))
        )

        val result = useCase.execute(
            LotteryProduct.MAX_3D_PRO.productId,
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES
        )

        assertTrue(result is G3ManualForecastRequestResult.REJECTED)
        val rejected = result as G3ManualForecastRequestResult.REJECTED
        assertTrue(rejected.bankId != null)
        assertTrue(rejected.reason.contains("đúng một Forecast Receipt hợp lệ"))
    }


    @Test
    fun existingSameScopeSessionBankBlocksDuplicateManualRequest() {
        val requestedAt = Instant.parse("2026-12-07T00:30:00Z")
        val store = InMemoryBankStore()
        val existing = realDeclarer(requestedAt, store).execute(
            G3SessionBankDeclarationRequest(
                productId = LotteryProduct.MAX_3D.productId,
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                startDate = java.time.LocalDate.of(2026, 12, 7),
                endDate = java.time.LocalDate.of(2026, 12, 7),
                requestedAt = requestedAt
            )
        ) as ThreeDigitCandidateBankCreateResult.CREATED
        var createCalls = 0
        val declarer = G3SessionCandidateBankDeclarer {
            createCalls++
            ThreeDigitCandidateBankCreateResult.CREATED(
                existing.bank,
                ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
            )
        }
        val freezer = RecordingFreezer { G3SessionWorkflowResult.REJECTED("must not freeze") }
        val useCase = RequestG3SessionForecastUseCase(
            declarer,
            freezer,
            store,
            EmptyForecastStore(),
            Clock.fixed(requestedAt, ZoneId.of("UTC"))
        )

        val result = useCase.execute(
            LotteryProduct.MAX_3D.productId,
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY
        )

        assertTrue(result is G3ManualForecastRequestResult.REJECTED)
        assertEquals(existing.bank.bankId, (result as G3ManualForecastRequestResult.REJECTED).bankId)
        assertEquals(0, createCalls)
        assertEquals(null, freezer.requestedBankId)
        assertEquals(1, store.listBankIds().size)
    }


    @Test
    fun corruptForecastJournalBlocksNewBankAndFreeze() {
        val requestedAt = Instant.parse("2026-12-07T00:30:00Z")
        val store = InMemoryBankStore()
        var createCalls = 0
        val declarer = G3SessionCandidateBankDeclarer {
            createCalls++
            ThreeDigitCandidateBankCreateResult.REJECTED("must not be called")
        }
        val freezer = RecordingFreezer { G3SessionWorkflowResult.REJECTED("must not be called") }
        val useCase = RequestG3SessionForecastUseCase(
            declarer,
            freezer,
            store,
            InvalidForecastStore(),
            Clock.fixed(requestedAt, ZoneId.of("UTC"))
        )

        val result = useCase.execute(
            LotteryProduct.MAX_3D_PRO.productId,
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY
        )

        assertTrue(result is G3ManualForecastRequestResult.REJECTED)
        assertTrue((result as G3ManualForecastRequestResult.REJECTED).reason.contains("Forecast journal"))
        assertEquals(0, createCalls)
        assertEquals(0, store.listBankIds().size)
        assertEquals(null, freezer.requestedBankId)
    }

    @Test
    fun lateWindowTargetIsNeverSilentlyMovedIntoTheCurrentSession() {
        val requestedAt = Instant.parse("2026-12-07T12:00:00Z") // Monday 19:00 local
        val target = requireNotNull(
            G3ManualForecastTargetResolver.resolve(LotteryProduct.MAX_3D.productId, requestedAt)
        )

        assertEquals("2026-12-09", target.sessionKey.targetLocalDate.toString())
        assertTrue(target.publicationWindowStartAt.isAfter(requestedAt))
    }
}
