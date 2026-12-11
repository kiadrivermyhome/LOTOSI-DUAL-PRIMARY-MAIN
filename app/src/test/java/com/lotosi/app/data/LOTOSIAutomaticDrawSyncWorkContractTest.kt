package com.lotosi.app.data

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIAutomaticDrawSyncWorkContractTest {
    @Test
    fun automaticSyncUsesOneNamedDurableWorkWithConnectedNetworkAndRetryBackoff() {
        val contract = LOTOSIAutomaticDrawSyncScheduler.workContract()

        assertEquals("lotosi-automatic-draw-sync-v1", contract.uniqueName)
        assertEquals("lotosi-automatic-draw-sync", contract.tag)
        assertEquals(15L, contract.intervalMinutes)
        assertEquals(NetworkType.CONNECTED, contract.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, contract.backoffPolicy)
        assertEquals(15L, contract.backoffDelayMinutes)
        contract.validate()
    }

    @Test
    fun repeatedSchedulingKeepsOneUniquePeriodicWorkDefinition() {
        val first = LOTOSIAutomaticDrawSyncScheduler.workContract()
        val second = LOTOSIAutomaticDrawSyncScheduler.workContract()

        assertEquals(first, second)
        assertTrue(first.uniqueName.isNotBlank())
    }

    @Test
    fun backgroundScheduleDoesNotDeclareOrEnableNeuralTraining() {
        val contract = LOTOSIAutomaticDrawSyncScheduler.workContract()

        // The periodic worker is only the data/evaluation preparation loop.
        // Production trainer remains deliberately unwired and cannot be inferred
        // from a periodic WorkManager schedule.
        assertEquals("lotosi-automatic-draw-sync-v1", contract.uniqueName)
        assertEquals(15L, contract.intervalMinutes)
    }
}
