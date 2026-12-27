package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class VietVuDanhJsonlParserTest {
    private fun row(id: Int, result: String, date: String = "2026-12-11"): String =
        "{\"id\":\"" + id + "\",\"date\":\"" + date + "\",\"result\":" + result + "}"

    @Test
    fun capsMoreThan200RowsToTheNewest200NaturalDrawIds() {
        val body = (800..1000).joinToString("\n") { id ->
            row(id, "[1,2,3,4,5,6]")
        }.toByteArray(Charsets.UTF_8)

        val records = VietVuDanhJsonlParser.parse("MEGA_6_45", body)

        assertEquals(200, records.size)
        assertEquals("00801", records.first().drawId)
        assertEquals("01000", records.last().drawId)
        assertTrue(records.zipWithNext().all { (a, b) ->
            a.drawId.toLong() < b.drawId.toLong()
        })
    }

    @Test
    fun powerJackpot2IsIgnoredAndOnlySixMainNumbersDefineTheResult() {
        val record = VietVuDanhJsonlParser.parse(
            "POWER_6_55",
            row(1432, "[1,2,3,4,5,6,55]").toByteArray(Charsets.UTF_8)
        ).single()

        val payload = record.payload as LotteryResultPayload.NumberDraw
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), payload.mainNumbers)
        assertEquals(null, payload.specialNumber)
        assertEquals("1,2,3,4,5,6", record.normalizedResult)
    }

    @Test
    fun lottoSpecialNumberIsRetainedSeparatelyAndLimitedToOneThroughTwelve() {
        val record = VietVuDanhJsonlParser.parse(
            "LOTTO_5_35",
            row(1060, "[1,2,3,4,5,12]").toByteArray(Charsets.UTF_8)
        ).single()
        val payload = record.payload as LotteryResultPayload.NumberDraw

        assertEquals(listOf("1", "2", "3", "4", "5"), payload.mainNumbers)
        assertEquals("12", payload.specialNumber)

        val invalidBonus = row(1061, "[1,2,3,4,5,13]").toByteArray(Charsets.UTF_8)
        assertTrue(runCatching {
            VietVuDanhJsonlParser.parse("LOTTO_5_35", invalidBonus)
        }.isFailure)
    }

    @Test
    fun lottoFiveNumbersAreValidWithoutBonusAndBonusDoesNotChangeResultKey() {
        val mainOnly = VietVuDanhJsonlParser.parse(
            "LOTTO_5_35",
            row(1061, "[1,2,3,4,5]").toByteArray(Charsets.UTF_8)
        ).single()
        val withBonus = VietVuDanhJsonlParser.parse(
            "LOTTO_5_35",
            row(1062, "[1,2,3,4,5,12]").toByteArray(Charsets.UTF_8)
        ).single()

        assertEquals(null, (mainOnly.payload as LotteryResultPayload.NumberDraw).specialNumber)
        assertEquals("12", (withBonus.payload as LotteryResultPayload.NumberDraw).specialNumber)
        assertEquals("1,2,3,4,5", mainOnly.normalizedResult)
        assertEquals(mainOnly.normalizedResult, withBonus.normalizedResult)
    }

    @Test
    fun threeDigitPayloadRetainsRepeatedValuesAcrossAllTwentyPrizeEntries() {
        val prizeGroups = """{"SPECIAL":["001","001"],"FIRST":["003","004","005","006"],"SECOND":["007","008","009","010","011","012"],"THIRD":["013","014","015","016","017","018","019","020"]}"""
        val record = VietVuDanhJsonlParser.parse("MAX_3D", row(813, prizeGroups).toByteArray(Charsets.UTF_8))
            .single()
        val payload = record.payload as LotteryResultPayload.ThreeDigitDraw
        val values = payload.prizeGroups.values.flatten()

        assertEquals(20, values.size)
        assertEquals(2, values.count { it == "001" })
    }

    @Test
    fun rejectsDuplicateNaturalDrawIdentityInTheSameDataset() {
        val duplicate = listOf(
            row(1432, "[1,2,3,4,5,6]", "2026-12-11"),
            row(1432, "[1,2,3,4,5,7]", "2026-12-12")
        ).joinToString("\n").toByteArray(Charsets.UTF_8)

        assertTrue(runCatching {
            VietVuDanhJsonlParser.parse("MEGA_6_45", duplicate)
        }.isFailure)
    }

    @Test
    fun rejectsMalformedJsonAndInvalidNaturalDrawIds() {
        assertTrue(runCatching {
            VietVuDanhJsonlParser.parse("MEGA_6_45", "{not-json}".toByteArray())
        }.isFailure)
        assertTrue(runCatching {
            VietVuDanhJsonlParser.parse("MEGA_6_45", row(0, "[1,2,3,4,5,6]").toByteArray())
        }.isFailure)
        assertTrue(runCatching {
            VietVuDanhJsonlParser.parse("MEGA_6_45", row(1432, "[1,2,3,4,5]").toByteArray())
        }.isFailure)
    }

    @Test
    fun bindRequiresOneUnambiguousExternalIdentityAndNeverGuessesLottoSession() {
        val lottoRecord = VietVuDanhJsonlParser.parse(
            "LOTTO_5_35",
            row(1060, "[1,8,15,22,29,7]", "2026-12-25").toByteArray(Charsets.UTF_8)
        ).single()
        val lottoIdentity = DrawIdentity(
            "LOTTO_5_35",
            "01060",
            Instant.parse("2026-12-25T06:00:00Z"),
            "DAY_13"
        )
        val retrievedAt = Instant.parse("2026-12-25T07:00:00Z")

        assertEquals(null, VietVuDanhJsonlParser.bindToKnownIdentity(lottoRecord, emptyList(), retrievedAt))
        val bound = VietVuDanhJsonlParser.bindToKnownIdentity(
            lottoRecord, listOf(lottoIdentity), retrievedAt
        )
        assertEquals(lottoIdentity, bound?.observation?.identity)
        assertEquals("1,8,15,22,29", bound?.observation?.normalizedResult)
        assertEquals("7", (bound?.payload as LotteryResultPayload.NumberDraw).specialNumber)

        val conflictingIdentities = listOf(
            lottoIdentity,
            lottoIdentity.copy(drawAt = Instant.parse("2026-12-25T14:00:00Z"), drawSlot = "NIGHT_21")
        )
        assertEquals(
            null,
            VietVuDanhJsonlParser.bindToKnownIdentity(lottoRecord, conflictingIdentities, retrievedAt)
        )
    }

    @Test
    fun singleSlotVietVuDanhRowsUseConfiguredDrawScheduleWhenNoOtherIdentityExists() {
        val powerRecord = VietVuDanhJsonlParser.parse(
            "POWER_6_55",
            row(1437, "[4,27,37,39,42,49]", "2026-12-25").toByteArray(Charsets.UTF_8)
        ).single()
        val bound = VietVuDanhJsonlParser.bindToKnownIdentity(
            powerRecord,
            emptyList(),
            Instant.parse("2026-12-25T12:00:00Z")
        )

        assertEquals("01437", bound?.observation?.identity?.drawId)
        assertEquals("EVENING", bound?.observation?.identity?.drawSlot)
        assertEquals("4,27,37,39,42,49", bound?.observation?.normalizedResult)
    }

    @Test
    fun parsesBothThreeDigitProductsWithTheRequiredPrizeGroups() {
        val prizeGroups = """{"SPECIAL":["001","002"],"FIRST":["003","004","005","006"],"SECOND":["007","008","009","010","011","012"],"THIRD":["013","014","015","016","017","018","019","020"]}"""
        listOf("MAX_3D", "MAX_3D_PRO").forEach { productId ->
            val record = VietVuDanhJsonlParser.parse(
                productId,
                row(812, prizeGroups).toByteArray(Charsets.UTF_8)
            ).single()
            val payload = record.payload as LotteryResultPayload.ThreeDigitDraw
            assertEquals(setOf("SPECIAL", "FIRST", "SECOND", "THIRD"), payload.prizeGroups.keys)
        }
    }

    @Test
    fun captureBindingRequiresExactProductDrawIdAndLocalDrawDate() {
        val record = VietVuDanhJsonlParser.parse(
            "MEGA_6_45",
            row(1595, "[1,2,3,4,5,6]").toByteArray(Charsets.UTF_8)
        ).single()
        val identity = DrawIdentity(
            productId = "MEGA_6_45",
            drawId = "01595",
            drawAt = Instant.parse("2026-12-11T11:00:00Z"),
            drawSlot = "EVENING"
        )
        val capture = VietVuDanhJsonlParser.toCapture(
            record,
            identity,
            Instant.parse("2026-12-11T11:01:00Z")
        )

        assertEquals(PrimarySource.VIETVUDANH_GITHUB, capture.observation.source)
        assertEquals(identity, capture.observation.identity)
        assertEquals(record.normalizedResult, capture.observation.normalizedResult)
        assertEquals(
            VietVuDanhJsonlParser.urlFor("MEGA_6_45"),
            capture.sourceUrl
        )

        val wrongDate = identity.copy(drawAt = Instant.parse("2026-12-10T11:00:00Z"))
        assertTrue(runCatching {
            VietVuDanhJsonlParser.toCapture(record, wrongDate, Instant.parse("2026-12-11T11:01:00Z"))
        }.isFailure)
        val wrongId = identity.copy(drawId = "01596")
        assertTrue(runCatching {
            VietVuDanhJsonlParser.toCapture(record, wrongId, Instant.parse("2026-12-11T11:01:00Z"))
        }.isFailure)
    }
}
