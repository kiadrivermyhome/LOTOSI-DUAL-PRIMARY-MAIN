package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CanonicalDrawHistoryIntegrityValidatorTest {
    private val identity = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "mega-2026-12-04",
        drawAt = Instant.parse("2026-12-04T11:00:00Z"),
        drawSlot = "EVENING"
    )
    private val payload = LotteryResultPayload.NumberDraw(
        productId = "MEGA_6_45",
        mainNumbers = listOf("1", "2", "3", "4", "5", "6")
    )
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun validate(
        rowIdentity: DrawIdentity = identity,
        poolId: String = LotteryDataPool.MEGA_POOL.poolId,
        rowPayload: LotteryResultPayload = payload,
        status: String = VerificationStatus.TRUE.name,
        hashes: Map<String, String> = evidence
    ) = CanonicalDrawHistoryIntegrityValidator.validate(
        rowIdentity, poolId, rowPayload, status, hashes
    )

    @Test fun validCanonicalHistoryRowPasses() {
        assertEquals(CanonicalDrawHistoryIntegrity.Valid, validate())
    }

    @Test fun nonTrueVerificationStatusIsRejected() {
        assertTrue(validate(status = VerificationStatus.PENDING.name) is CanonicalDrawHistoryIntegrity.Invalid)
    }

    @Test fun poolRoutingMismatchIsRejected() {
        assertTrue(validate(poolId = LotteryDataPool.POWER_POOL.poolId) is CanonicalDrawHistoryIntegrity.Invalid)
    }

    @Test fun payloadProductMismatchIsRejected() {
        assertTrue(
            validate(rowPayload = payload.copy(productId = "POWER_6_55")) is
                CanonicalDrawHistoryIntegrity.Invalid
        )
    }

    @Test fun invalidProductPayloadSchemaIsRejected() {
        val malformed = payload.copy(mainNumbers = listOf("1", "2", "3", "4", "5"))
        assertTrue(validate(rowPayload = malformed) is CanonicalDrawHistoryIntegrity.Invalid)
    }

    @Test fun fewerThanTwoEvidenceReferencesAreRejected() {
        assertTrue(
            validate(hashes = evidence - PrimarySource.MINH_CHINH.name) is
                CanonicalDrawHistoryIntegrity.Invalid
        )
    }

    @Test fun inactiveOrUnknownEvidenceSourceIsRejected() {
        val contaminated = evidence + ("XOSO_XYZ" to "c".repeat(64))
        assertTrue(validate(hashes = contaminated) is CanonicalDrawHistoryIntegrity.Invalid)
    }

    @Test fun malformedEvidenceHashIsRejected() {
        val malformed = evidence + (PrimarySource.MINH_NGOC_NET_VN.name to "not-a-sha")
        assertTrue(validate(hashes = malformed) is CanonicalDrawHistoryIntegrity.Invalid)
    }

    @Test fun unsupportedProductCannotPassPoolValidation() {
        val unknownIdentity = identity.copy(productId = "3D_PLUS")
        val unknownPayload = LotteryResultPayload.ThreeDigitDraw(
            productId = "3D_PLUS",
            prizeGroups = mapOf("FIRST" to listOf("007"))
        )
        assertTrue(
            validate(
                rowIdentity = unknownIdentity,
                rowPayload = unknownPayload,
                poolId = LotteryDataPool.THREED_SHARED_POOL.poolId
            ) is CanonicalDrawHistoryIntegrity.Invalid
        )
    }
}
