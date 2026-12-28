package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawIdSequenceAuditorTest {
    @Test
    fun detectsNaturalNumberGapsWithoutUsingDates() {
        val audit = DrawIdSequenceAuditor.audit(
            "MEGA_6_45",
            listOf("01594", "01596", "01597")
        )
        assertFalse(audit.isContiguous)
        assertEquals(1L, audit.missingDrawIdCount)
        assertEquals(listOf("01595"), audit.missingDrawIdPreview)
    }

    @Test
    fun acceptsIrregularCalendarIntervalsWhenIDsAreConsecutive() {
        val audit = DrawIdSequenceAuditor.audit(
            "POWER_6_55",
            listOf("01430", "01431", "01432")
        )
        assertTrue(audit.isContiguous)
        assertEquals("01430", audit.firstDrawId)
        assertEquals("01432", audit.lastDrawId)
        assertEquals(0L, audit.missingDrawIdCount)
    }

    @Test
    fun preservesZeroPaddingAndComparesCodesNumerically() {
        val audit = DrawIdSequenceAuditor.audit(
            "MAX_3D",
            listOf("00123", "00124", "00125")
        )
        assertTrue(audit.isContiguous)
        assertEquals("00123", audit.firstDrawId)
        assertEquals("00125", audit.lastDrawId)
    }

    @Test
    fun treatsSameNumericCodeWithDifferentPaddingAsDuplicate() {
        val audit = DrawIdSequenceAuditor.audit(
            "MEGA_6_45",
            listOf("01001", "1001")
        )
        assertFalse(audit.isContiguous)
        assertEquals(listOf("01001"), audit.duplicateDrawIds)
    }

    @Test
    fun officialDrawIdIsTheFiveDigitMãKỳAndHashIsDisplayOnly() {
        assertEquals("01437", DrawIdSequenceAuditor.canonicalDrawId("1437"))
        assertEquals("01437", DrawIdSequenceAuditor.canonicalDrawId("01437"))
        assertEquals("#01437", DrawIdSequenceAuditor.displayDrawId("1437"))
        assertEquals("POWER_6_55#01437", DrawIdSequenceAuditor.officialDrawKey("POWER_6_55", "1437"))
        assertEquals(null, DrawIdSequenceAuditor.officialDrawKey("", "1437"))
        assertEquals(null, DrawIdSequenceAuditor.canonicalDrawId("#01437"))
    }

    @Test
    fun drawIdentityExposesOfficialMãKỳAndDisplayLabelSeparatelyFromScheduleMetadata() {
        val draw = DrawIdentity(
            productId = "POWER_6_55",
            drawId = "1437",
            drawAt = java.time.Instant.parse("2026-12-25T11:00:00Z"),
            drawSlot = "EVENING"
        )
        assertEquals("01437", draw.officialDrawCode)
        assertEquals("#01437", draw.officialDrawIdLabel)

        val sameOfficialCodeDifferentPadding = draw.copy(drawId = "01437")
        assertTrue(draw.identifiesSameScheduledDraw(sameOfficialCodeDifferentPadding))

        val sameOfficialCodeDifferentDate = draw.copy(
            drawId = "01437",
            drawAt = java.time.Instant.parse("2026-12-27T11:00:00Z")
        )
        assertTrue(draw.hasSameOfficialDrawId(sameOfficialCodeDifferentDate))
        assertFalse(draw.hasSameScheduleMetadata(sameOfficialCodeDifferentDate))
        assertFalse(draw.identifiesSameScheduledDraw(sameOfficialCodeDifferentDate))
    }

    @Test
    fun acceptsDisplayHashButStoresOnlyCanonicalOfficialMãKỳDigits() {
        assertEquals("01437", DrawIdSequenceAuditor.parseDrawIdInput("#01437"))
        assertEquals("01437", DrawIdSequenceAuditor.parseDrawIdInput("1437"))
        assertEquals("01437", DrawIdSequenceAuditor.parseDrawIdInput("  #1437  "))
        assertEquals("#01437", DrawIdSequenceAuditor.displayDrawId("#1437"))
        assertEquals("POWER_6_55#01437", DrawIdSequenceAuditor.officialDrawKey("POWER_6_55", "#1437"))
        assertEquals(null, DrawIdSequenceAuditor.parseDrawIdInput("##01437"))
        assertEquals(null, DrawIdSequenceAuditor.parseDrawIdInput("#0"))
    }

    @Test
    fun drawIdentityCanonicalizedKeepsScheduleMetadataAndUsesProductScopedOfficialKey() {
        val original = DrawIdentity(
            productId = "LOTTO_5_35",
            drawId = "1437",
            drawAt = java.time.Instant.parse("2026-12-25T06:00:00Z"),
            drawSlot = "DAY_13"
        )
        val canonical = original.canonicalized()

        assertEquals("01437", canonical.drawId)
        assertEquals("LOTTO_5_35#01437", canonical.officialDrawKey)
        assertEquals(original.drawAt, canonical.drawAt)
        assertEquals(original.drawSlot, canonical.drawSlot)
        assertEquals("#01437", canonical.officialDrawIdLabel)
    }

    @Test
    fun canonicalMãKỳDoesNotTreatProviderPaddingAsDifferentDrawIds() {
        val audit = DrawIdSequenceAuditor.audit(
            "POWER_6_55",
            listOf("01436", "1437", "01438")
        )
        assertTrue(audit.isContiguous)
        assertEquals("01436", audit.firstDrawId)
        assertEquals("01438", audit.lastDrawId)
        assertEquals(0L, audit.missingDrawIdCount)
        assertTrue(audit.duplicateDrawIds.isEmpty())
    }

    @Test
    fun sequenceAuditNormalizesDisplayPrefixAndProviderPaddingBeforeCountingDraws() {
        val contiguous = DrawIdSequenceAuditor.audit(
            "MEGA_6_45",
            listOf("#01437", "1438", "01439")
        )
        assertTrue(contiguous.isContiguous)
        assertEquals("01437", contiguous.firstDrawId)
        assertEquals("01439", contiguous.lastDrawId)
        assertTrue(contiguous.invalidDrawIds.isEmpty())

        val duplicate = DrawIdSequenceAuditor.audit(
            "MEGA_6_45",
            listOf("#01437", "1437")
        )
        assertFalse(duplicate.isContiguous)
        assertEquals(listOf("01437"), duplicate.duplicateDrawIds)
    }

    @Test
    fun rejectsZeroAndNonnumericCodesButTrimsBoundaryWhitespace() {
        val audit = DrawIdSequenceAuditor.audit(
            "MAX_3D_PRO",
            listOf("00000", "00811", "08A12", " 00813 ")
        )
        assertFalse(audit.isContiguous)
        assertEquals(listOf("00000", "08A12"), audit.invalidDrawIds)
        assertEquals(listOf("00812"), audit.missingDrawIdPreview)
        assertEquals("00811", audit.firstDrawId)
        assertEquals("00813", audit.lastDrawId)
    }

    @Test
    fun inputOrderAndCalendarChronologyDoNotChangeNaturalIDSequenceResult() {
        val audit = DrawIdSequenceAuditor.audit(
            "LOTTO_5_35",
            listOf("01043", "01041", "01042")
        )
        assertTrue(audit.isContiguous)
        assertEquals("01041", audit.firstDrawId)
        assertEquals("01043", audit.lastDrawId)
        assertEquals(0L, audit.missingDrawIdCount)
        assertTrue(audit.outOfOrderTransitions.isEmpty())
    }

    @Test
    fun lottoCodesRemainOneProductSequenceAcrossDayAndNightSessions() {
        val audit = DrawIdSequenceAuditor.audit(
            "LOTTO_5_35",
            listOf("01041", "01042", "01043", "01044")
        )
        assertTrue(audit.isContiguous)
        assertEquals(4, audit.validDrawIdCount)
    }
}
