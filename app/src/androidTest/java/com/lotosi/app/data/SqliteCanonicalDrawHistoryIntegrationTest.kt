package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.domain.AbcOverlapGroup
import com.lotosi.app.domain.CanonicalPoolHistoryQuery
import com.lotosi.app.domain.CanonicalPoolHistoryQueryResult
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase
import com.lotosi.app.domain.VerificationDecision
import com.lotosi.app.domain.VerificationStatus
import com.lotosi.app.domain.VerifiedPoolRecord
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the Android SQLite implementation against a real isolated database.
 * These fixtures validate repository mechanics only; no live source or training
 * executor is invoked.
 */
@RunWith(AndroidJUnit4::class)
class SqliteCanonicalDrawHistoryIntegrationTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var repository: SqliteCanonicalDrawHistoryRepository

    private val agreeingSources = setOf(
        PrimarySource.XSKT_COM_VN,
        PrimarySource.MINH_CHINH
    )

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)
    }

    @After
    fun tearDown() {
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun saveReadAndIdempotentReplayPreserveCanonicalIdentityAndEvidence() {
        val identity = identity("MEGA_6_45", "mega-round-001", "EVENING", "2026-12-02T11:00:00Z")
        val payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("4", "15", "29", "36", "39", "40")
        )
        val record = verifiedRecord(identity, payload)

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))
        assertEquals(CanonicalDrawWriteResult.ALREADY_IDENTICAL, repository.save(record))

        val rows = repository.readHistory(productId = "MEGA_6_45")
        assertEquals(1, rows.size)
        assertEquals(identity, rows.single().identity)
        assertEquals(payload, rows.single().payload)
        assertEquals("TRUE", rows.single().verificationStatus)
        assertEquals(
            mapOf(
                PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
                PrimarySource.MINH_CHINH.name to "b".repeat(64)
            ),
            rows.single().evidenceSha256BySource
        )
    }

    @Test
    fun conflictingReplayIsRejectedWithoutOverwritingOriginalRow() {
        val identity = identity("MEGA_6_45", "mega-round-002", "EVENING", "2026-12-03T11:00:00Z")
        val original = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("1", "2", "3", "4", "5", "6")
        )
        val changed = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("7", "8", "9", "10", "11", "12")
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(verifiedRecord(identity, original)))
        assertEquals(CanonicalDrawWriteResult.CONFLICT_REJECTED, repository.save(verifiedRecord(identity, changed)))
        assertEquals(original, repository.readHistory(productId = "MEGA_6_45").single().payload)
    }

    @Test
    fun lottoDayAndNightSlotsRemainSeparateInCanonicalAndPoolReads() {
        val day = verifiedRecord(
            identity("LOTTO_5_35", "lotto-day-001", "DAY_13", "2026-12-01T06:00:00Z"),
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "8", "15", "22", "29"), "4")
        )
        val night = verifiedRecord(
            identity("LOTTO_5_35", "lotto-night-001", "NIGHT_21", "2026-12-01T14:00:00Z"),
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("2", "9", "16", "23", "30"), "5")
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(day))
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(night))
        assertEquals(1, repository.readHistory("LOTTO_5_35", drawSlot = "DAY_13").size)
        assertEquals(1, repository.readHistory("LOTTO_5_35", drawSlot = "NIGHT_21").size)

        val dayPoolRows = repository.readPoolHistory(LotteryDataPool.LOTTO_POOL.poolId, drawSlot = "DAY_13")
        val nightPoolRows = repository.readPoolHistory(LotteryDataPool.LOTTO_POOL.poolId, drawSlot = "NIGHT_21")
        assertEquals(listOf("lotto-day-001"), dayPoolRows.map { it.identity.drawId })
        assertEquals(listOf("lotto-night-001"), nightPoolRows.map { it.identity.drawId })
    }

    @Test
    fun sqlitePoolReadAndAbcQueriesUseSameCanonicalRows() {
        val reference = listOf("1", "2", "3", "4", "5", "6")
        val rows = listOf(
            numberRecord("power-three", listOf("1", "2", "3", "40", "41", "42")),
            numberRecord("power-four", listOf("1", "2", "3", "4", "40", "41")),
            numberRecord("power-five", listOf("1", "2", "3", "4", "5", "40")),
            numberRecord("power-six", reference),
            numberRecord("power-bonus-only", listOf("7", "8", "9", "10", "11", "12"), special = "1")
        )
        rows.forEach { assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(it)) }

        val reader = ReadCanonicalPoolHistoryUseCase(repository)
        fun ids(group: AbcOverlapGroup) =
            (reader.execute(
                CanonicalPoolHistoryQuery(
                    poolId = LotteryDataPool.POWER_POOL.poolId,
                    referenceMainNumbers = reference,
                    abcGroup = group
                )
            ) as CanonicalPoolHistoryQueryResult.Success)
                .records.map { it.identity.drawId }.toSet()

        assertEquals(setOf("power-three", "power-four", "power-five", "power-six"), ids(AbcOverlapGroup.A))
        assertEquals(setOf("power-four", "power-five", "power-six"), ids(AbcOverlapGroup.B))
        assertEquals(setOf("power-five", "power-six"), ids(AbcOverlapGroup.C))
        assertEquals(5, repository.readPoolHistory(LotteryDataPool.POWER_POOL.poolId).size)
        assertTrue(repository.readPoolHistory(LotteryDataPool.MEGA_POOL.poolId).isEmpty())
    }

    @Test
    fun threeDigitReadPreservesLeadingZeroTokens() {
        val identity = identity("MAX_3D", "max3d-round-001", "EVENING", "2026-12-01T11:00:00Z")
        val payload = LotteryResultPayload.ThreeDigitDraw(
            "MAX_3D",
            mapOf(
                "FIRST" to listOf("007", "090"),
                "SPECIAL" to listOf("003", "006")
            )
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(verifiedRecord(identity, payload)))
        assertEquals(payload, repository.readHistory(productId = "MAX_3D").single().payload)
        assertEquals(
            listOf("007", "090"),
            (repository.readPoolHistory(LotteryDataPool.THREED_SHARED_POOL.poolId).single()
                .payload as LotteryResultPayload.ThreeDigitDraw).prizeGroups["FIRST"]
        )
    }

    @Test
    fun poolQueriesRejectUnknownPoolAndNeverReturnOtherProductRows() {
        val power = numberRecord("power-isolated", listOf("1", "2", "3", "4", "5", "6"))
        val mega = verifiedRecord(
            identity("MEGA_6_45", "mega-isolated", "EVENING", "2026-12-04T11:00:00Z"),
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("7", "8", "9", "10", "11", "12"))
        )
        repository.save(power)
        repository.save(mega)

        assertTrue(repository.readPoolHistory(LotteryDataPool.POWER_POOL.poolId)
            .all { it.identity.productId == "POWER_6_55" })
        assertTrue(repository.readPoolHistory(LotteryDataPool.MEGA_POOL.poolId)
            .all { it.identity.productId == "MEGA_6_45" })
        assertTrue(runCatching { repository.readPoolHistory("UNKNOWN_POOL") }.isFailure)
    }

    private fun numberRecord(
        drawId: String,
        mainNumbers: List<String>,
        special: String = "30"
    ) = verifiedRecord(
        identity("POWER_6_55", drawId, "EVENING", "2026-12-01T11:00:00Z"),
        LotteryResultPayload.NumberDraw("POWER_6_55", mainNumbers, special)
    )

    private fun identity(
        productId: String,
        drawId: String,
        slot: String,
        drawAt: String
    ) = DrawIdentity(productId, drawId, Instant.parse(drawAt), slot)

    private fun verifiedRecord(
        identity: DrawIdentity,
        payload: LotteryResultPayload
    ): VerifiedPoolRecord {
        val evidenceIds = mapOf(
            PrimarySource.XSKT_COM_VN to "a".repeat(64),
            PrimarySource.MINH_CHINH to "b".repeat(64)
        )
        val verification = VerificationDecision(
            status = VerificationStatus.TRUE,
            trainingEligible = false,
            agreeingSources = agreeingSources,
            dissentingSources = emptySet(),
            unusableSources = emptySet(),
            reason = "SQLite repository integration fixture"
        )
        return VerifiedPoolRecord.createAfterAdmission(
            identity = identity,
            payload = payload,
            verification = verification,
            evidenceRecordIds = evidenceIds,
            acceptedSources = agreeingSources
        )
    }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
    }
}
