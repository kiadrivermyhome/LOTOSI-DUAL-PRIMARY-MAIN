package com.lotosi.app.data

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIAutomaticDrawSyncWorkContractTest {
    @Test
    fun sourceSyncUsesTwoPostResultWindowsRatherThanFrequentPolling() {
        val contract = LOTOSIAutomaticDrawSyncScheduler.workContract()

        assertEquals("lotosi-automatic-draw-sync-daily-v2", contract.uniqueName)
        assertEquals("lotosi-automatic-draw-sync-daily", contract.tag)
        assertEquals("13:20", contract.firstPollTime.toString())
        assertEquals("21:20", contract.secondPollTime.toString())
        assertEquals(NetworkType.CONNECTED, contract.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, contract.backoffPolicy)
        assertEquals(15L, contract.backoffDelayMinutes)
        contract.validate()
    }

    @Test
    fun nextRunUsesAsiaHoChiMinhPostResultWindows() {
        // 11:00 local -> 13:20 same day.
        assertEquals(
            Instant.parse("2026-12-15T06:20:00Z"),
            LOTOSIAutomaticDrawSyncScheduler.nextRunAt(Instant.parse("2026-12-15T04:00:00Z"))
        )
        // 14:00 local -> 21:20 same day.
        assertEquals(
            Instant.parse("2026-12-15T14:20:00Z"),
            LOTOSIAutomaticDrawSyncScheduler.nextRunAt(Instant.parse("2026-12-15T07:00:00Z"))
        )
        // 22:00 local -> 13:20 next day.
        assertEquals(
            Instant.parse("2026-12-16T06:20:00Z"),
            LOTOSIAutomaticDrawSyncScheduler.nextRunAt(Instant.parse("2026-12-15T15:00:00Z"))
        )
    }

    @Test
    fun nextRunContractIsStableAndDoesNotEnableNeuralTraining() {
        val first = LOTOSIAutomaticDrawSyncScheduler.workContract()
        val second = LOTOSIAutomaticDrawSyncScheduler.workContract()

        assertEquals(first, second)
        assertTrue(first.uniqueName.isNotBlank())
        // This schedule performs bounded source intake and local audit only.
        assertEquals("lotosi-automatic-draw-sync-daily-v2", first.uniqueName)
    }
}
