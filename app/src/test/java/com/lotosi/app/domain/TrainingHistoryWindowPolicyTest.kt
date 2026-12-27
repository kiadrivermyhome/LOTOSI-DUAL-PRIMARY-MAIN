package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TrainingHistoryWindowPolicyTest {
    private val evidence = mapOf(
        "XSKT_COM_VN" to "a".repeat(64),
        "MINH_CHINH" to "b".repeat(64)
    )

    private fun payload(productId: String): LotteryResultPayload = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"))
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"), "30")
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "12")
        "MAX_3D", "MAX_3D_PRO" -> LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "001"),
                "FIRST" to listOf("002", "003", "004", "005"),
                "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
            )
        )
        else -> error("Unknown test product: " + productId)
    }

    private fun draw(productId: String, drawId: String, index: Int): DatasetSnapshotDraw {
        val slot = if (productId == "LOTTO_5_35") {
            if (index % 2 == 0) "DAY_13" else "NIGHT_21"
        } else "EVENING"
        val dayOffset = (index * 13 % 90).toLong()
        val at = Instant.parse("2026-12-11T10:00:00Z").minusSeconds(dayOffset * 86_400L)
        return DatasetSnapshotDraw(
            identity = DrawIdentity(productId, drawId, at, slot),
            payload = payload(productId),
            evidenceRecordIdsBySource = evidence
        )
    }

    private fun snapshot(productId: String, draws: List<DatasetSnapshotDraw>): DatasetSnapshot {
        val scope = if (productId == "LOTTO_5_35") DatasetSnapshotScope.ALL_SESSIONS else "EVENING"
        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            drawSlot = scope,
            cutoffAt = Instant.parse("2026-12-11T23:59:00Z"),
            draws = draws.sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
            }
        )
    }

    private fun sequentialDraws(productId: String, count: Int, firstId: Int = 10_000): List<DatasetSnapshotDraw> =
        (0 until count).map { index ->
            draw(productId, (firstId + index).toString().padStart(5, '0'), index)
        }

    @Test
    fun inputWindowReturnsCanonicalMãKỳEvenWhenRawRowsHaveNoZeroPadding() {
        val rawRows = (1..170).mapIndexed { index, id ->
            val inputId = if (id == 10) "#00010" else id.toString()
            draw("MEGA_6_45", inputId, index)
        }
        val selected = TrainingHistoryWindowPolicy.selectInputWindow(
            "MEGA_6_45",
            rawRows,
            Instant.parse("2026-12-11T23:59:00Z")
        )

        assertTrue(selected.reason, selected.ready)
        assertEquals(161, selected.selectedDraws.size)
        assertEquals("00010", selected.selectedDraws.first().identity.drawId)
        assertEquals("00170", selected.selectedDraws.last().identity.drawId)
        assertTrue(selected.selectedDraws.all {
            it.identity.drawId == it.identity.officialDrawCode
        })
    }

    @Test
    fun allFiveProductsSelectExactlyTheLatest161NaturalDrawIDs() {
        LotteryProduct.entries.forEach { product ->
            val selected = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                sequentialDraws(product.productId, 190),
                Instant.parse("2026-12-11T23:59:00Z")
            )
            assertTrue(product.productId + ": " + selected.reason, selected.ready)
            assertEquals(161, selected.requiredDrawCount)
            assertEquals(161, selected.inputWindowDrawCount)
            assertEquals(190, selected.availableNaturalDrawCount)
            assertEquals(161, selected.selectedDraws.size)
            assertEquals("10029", selected.selectedDraws.first().identity.drawId)
            assertEquals("10189", selected.selectedDraws.last().identity.drawId)
            assertTrue(selected.sequence?.isContiguous == true)
            if (product == LotteryProduct.LOTTO_5_35) {
                assertEquals(setOf("DAY_13", "NIGHT_21"),
                    selected.selectedDraws.map { it.identity.drawSlot }.toSet())
            } else {
                assertEquals(setOf("EVENING"),
                    selected.selectedDraws.map { it.identity.drawSlot }.toSet())
            }
        }
    }

    @Test
    fun currentDrawAnchorsProduceTheExpectedInclusive161DrawRanges() {
        val anchors = listOf(
            LotteryProduct.LOTTO_5_35 to 1_061,
            LotteryProduct.MAX_3D to 1_169,
            LotteryProduct.MAX_3D_PRO to 816,
            LotteryProduct.MEGA_6_45 to 1_600,
            LotteryProduct.POWER_6_55 to 1_435
        )
        anchors.forEach { (product, latestId) ->
            val firstId = latestId - 160
            val selected = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                sequentialDraws(product.productId, 161, firstId = firstId),
                Instant.parse("2026-12-11T14:04:00Z")
            )
            assertTrue(product.productId + ": " + selected.reason, selected.ready)
            assertEquals(161, selected.selectedDraws.size)
            assertEquals(firstId.toString().padStart(5, '0'), selected.selectedDraws.first().identity.drawId)
            assertEquals(latestId.toString().padStart(5, '0'), selected.selectedDraws.last().identity.drawId)
            if (product == LotteryProduct.LOTTO_5_35) {
                assertEquals("DAY_13", selected.selectedDraws.last().identity.drawSlot)
                assertEquals(setOf("DAY_13", "NIGHT_21"),
                    selected.selectedDraws.map { it.identity.drawSlot }.toSet())
            }
        }
    }

    @Test
    fun allFiveProductsReject160RowsBecauseCanonicalRequiresExactly161() {
        LotteryProduct.entries.forEach { product ->
            val selected = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                sequentialDraws(product.productId, 160),
                Instant.parse("2026-12-11T23:59:00Z")
            )
            assertFalse(product.productId + ": " + selected.reason, selected.ready)
            assertEquals(161, selected.requiredDrawCount)
            assertEquals(160, selected.availableNaturalDrawCount)
            assertEquals(0, selected.inputWindowDrawCount)
            assertTrue(selected.selectedDraws.isEmpty())
        }
    }

    @Test
    fun aGapInsideTheLatest161DrawIDsBlocksSelection() {
        val productId = LotteryProduct.MEGA_6_45.productId
        val rows = (0 until 190).filter { it != 100 }.mapIndexed { index, originalIndex ->
            draw(productId, (10_000 + originalIndex).toString().padStart(5, '0'), index)
        }
        val selected = TrainingHistoryWindowPolicy.selectInputWindow(
            productId, rows, Instant.parse("2026-12-11T23:59:00Z")
        )
        assertFalse(selected.reason, selected.ready)
        assertEquals(161, selected.requiredDrawCount)
        assertEquals(161, selected.inputWindowDrawCount)
        assertEquals(189, selected.availableNaturalDrawCount)
        assertFalse(selected.sequence?.isContiguous == true)
        assertEquals(1L, selected.sequence?.missingDrawIdCount)
        assertEquals("10028", selected.selectedDraws.first().identity.drawId)
        assertEquals("10189", selected.selectedDraws.last().identity.drawId)
    }

    @Test
    fun lottoUsesOneContinuous161IDWindowAcrossDayAndNightSessions() {
        val productId = LotteryProduct.LOTTO_5_35.productId
        val selected = TrainingHistoryWindowPolicy.selectInputWindow(
            productId,
            sequentialDraws(productId, 190),
            Instant.parse("2026-12-11T23:59:00Z")
        )
        assertTrue(selected.reason, selected.ready)
        assertEquals(161, selected.selectedDraws.size)
        assertEquals(80, selected.selectedDraws.count { it.identity.drawSlot == "DAY_13" })
        assertEquals(81, selected.selectedDraws.count { it.identity.drawSlot == "NIGHT_21" })
        assertEquals("10029", selected.selectedDraws.first().identity.drawId)
        assertEquals("10189", selected.selectedDraws.last().identity.drawId)
        assertTrue(selected.sequence?.isContiguous == true)
    }

    @Test
    fun trainingAdmissionRejectsAnyInputShorterThanExactly161Draws() {
        LotteryProduct.entries.forEach { product ->
            val enough = TrainingHistoryWindowPolicy.evaluate(
                snapshot(product.productId, sequentialDraws(product.productId, 161))
            )
            assertTrue(product.productId + ": " + enough.reason, enough.eligible)
            assertEquals(161, enough.requiredDrawCount)
            assertEquals(161, enough.observedDrawCount)
            assertTrue(enough.sequenceComplete)

            val oneShort = TrainingHistoryWindowPolicy.evaluate(
                snapshot(product.productId, sequentialDraws(product.productId, 160))
            )
            assertFalse(product.productId + ": " + oneShort.reason, oneShort.eligible)
            assertEquals(161, oneShort.requiredDrawCount)
            assertEquals(160, oneShort.observedDrawCount)
            assertTrue(oneShort.sequenceComplete)
        }
    }

    @Test
    fun duplicateNaturalIDsAreRejectedAtSnapshotBoundary() {
        val productId = LotteryProduct.MEGA_6_45.productId
        val rows = sequentialDraws(productId, 161).toMutableList()
        rows[160] = rows[160].copy(
            identity = rows[160].identity.copy(drawId = rows[158].identity.drawId)
        )
        assertFalse(runCatching { snapshot(productId, rows) }.isSuccess)
    }

    @Test
    fun irregularTimestampOrderDoesNotChangeNaturalDrawIDSelection() {
        val productId = LotteryProduct.POWER_6_55.productId
        val selected = TrainingHistoryWindowPolicy.selectInputWindow(
            productId,
            sequentialDraws(productId, 190).reversed(),
            Instant.parse("2026-12-11T23:59:00Z")
        )
        assertTrue(selected.reason, selected.ready)
        assertEquals("10029", selected.selectedDraws.first().identity.drawId)
        assertEquals("10189", selected.selectedDraws.last().identity.drawId)
    }
    
    @Test
    fun verifiedNewDrawSlidesTheWindowForwardAndDropsOnlyTheOldestDraw() {
        LotteryProduct.entries.forEach { product ->
            val existingWindow = sequentialDraws(product.productId, 161, firstId = 20_000)
            val nextDraw = draw(product.productId, "20161", 161)
            val before = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                existingWindow,
                Instant.parse("2026-12-11T23:59:00Z")
            )
            val after = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                existingWindow + nextDraw,
                Instant.parse("2026-12-12T23:59:00Z")
            )

            assertTrue(before.reason, before.ready)
            assertTrue(after.reason, after.ready)
            assertEquals(161, after.selectedDraws.size)
            assertEquals("20001", after.selectedDraws.first().identity.drawId)
            assertEquals("20161", after.selectedDraws.last().identity.drawId)
            assertFalse(after.selectedDraws.any { it.identity.drawId == "20000" })
        }
    }

    @Test
    fun trainingReadinessUses161DrawIdsWithoutA365DayCalendarGate() {
        LotteryProduct.entries.forEach { product ->
            val draws = sequentialDraws(product.productId, 161)
            val calendarSpanDays = java.time.Duration.between(
                draws.minOf { it.identity.drawAt },
                draws.maxOf { it.identity.drawAt }
            ).toDays()

            assertTrue(
                product.productId + " fixture must be materially shorter than 365 days.",
                calendarSpanDays < 90
            )

            val selection = TrainingHistoryWindowPolicy.selectInputWindow(
                product.productId,
                draws,
                Instant.parse("2026-12-11T23:59:00Z")
            )
            assertTrue(product.productId + ": " + selection.reason, selection.ready)
            assertEquals(161, selection.selectedDraws.size)

            val decision = TrainingHistoryWindowPolicy.evaluate(snapshot(product.productId, draws))
            assertTrue(product.productId + ": " + decision.reason, decision.eligible)
            assertEquals(161, decision.requiredDrawCount)
            assertEquals(161, decision.observedDrawCount)
        }
    }

}
