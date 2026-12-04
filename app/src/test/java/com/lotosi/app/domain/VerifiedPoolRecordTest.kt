package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VerifiedPoolRecordTest {
    private val identity = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "mega-2026-12-04",
        drawAt = Instant.parse("2026-12-04T11:00:00Z"),
        drawSlot = "EVENING"
    )
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )
    private val agreeing = setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
    private val evidenceIds = agreeing.associateWith { source ->
        if (source == PrimarySource.XSKT_COM_VN) "a".repeat(64) else "b".repeat(64)
    }

    private fun verification(
        status: VerificationStatus = VerificationStatus.TRUE,
        sources: Set<PrimarySource> = agreeing
    ) = VerificationDecision(
        status = status,
        trainingEligible = false,
        agreeingSources = sources,
        dissentingSources = emptySet(),
        unusableSources = emptySet(),
        reason = "test"
    )

    @Test fun validVerifiedDrawRoutesToItsProductPool() {
        val record = VerifiedPoolRecord.createAfterAdmission(
            identity, payload, verification(), evidenceIds, agreeing
        )
        assertEquals(LotteryDataPool.MEGA_POOL, record.pool)
        assertEquals(identity, record.identity)
    }

    @Test fun pendingOrConflictDrawCannotEnterPool() {
        assertTrue(runCatching {
            VerifiedPoolRecord.createAfterAdmission(
                identity, payload, verification(VerificationStatus.PENDING, emptySet()), emptyMap(), emptySet()
            )
        }.isFailure)
    }

    @Test fun evidenceReferencesMustMatchQuorumExactly() {
        assertTrue(runCatching {
            VerifiedPoolRecord.createAfterAdmission(
                identity, payload, verification(), evidenceIds - PrimarySource.MINH_CHINH, agreeing
            )
        }.isFailure)
    }

    @Test fun productMismatchCannotCrossContaminatePools() {
        val wrongPayload = payload.copy(productId = "POWER_6_55")
        assertTrue(runCatching {
            VerifiedPoolRecord.createAfterAdmission(identity, wrongPayload, verification(), evidenceIds, agreeing)
        }.isFailure)
    }

    @Test fun unsupportedProductDoesNotEnterSharedThreeDigitPoolPrematurely() {
        val threeDIdentity = identity.copy(productId = "3D_PLUS")
        val threeDPayload = LotteryResultPayload.ThreeDigitDraw(
            "3D_PLUS", mapOf("FIRST" to listOf("007"))
        )
        assertTrue(runCatching {
            VerifiedPoolRecord.createAfterAdmission(
                threeDIdentity, threeDPayload, verification(), evidenceIds, agreeing
            )
        }.isFailure)
    }
}
