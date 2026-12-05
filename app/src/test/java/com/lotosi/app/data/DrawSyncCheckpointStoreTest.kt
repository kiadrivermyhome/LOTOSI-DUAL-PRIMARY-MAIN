package com.lotosi.app.data

import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DrawSyncCheckpointStoreTest {
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
    private val date = LocalDate.of(2026, 12, 4)

    @Test
    fun repeatedAttemptsAreHeldUntilTheCooldownExpires() {
        val store = InMemoryDrawSyncCheckpointStore(retryCooldownMs = 60_000L)

        assertTrue(store.canAttempt(query, date, 1_000L))
        store.markAttempt(query, date, 1_000L)

        assertFalse(store.canAttempt(query, date, 60_999L))
        assertTrue(store.canAttempt(query, date, 61_000L))
    }

    @Test
    fun confirmedNotPublishedDateIsNotScannedAgainUntilExplicitlyCleared() {
        val store = InMemoryDrawSyncCheckpointStore()

        store.markConfirmedNotPublished(query, date)

        assertTrue(store.isConfirmedNotPublished(query, date))
        assertFalse(store.canAttempt(query, date, Long.MAX_VALUE))

        store.clear(query, date)

        assertFalse(store.isConfirmedNotPublished(query, date))
        assertTrue(store.canAttempt(query, date, 1_000L))
    }

    @Test
    fun checkpointsAreIsolatedByProductSlotAndDate() {
        val store = InMemoryDrawSyncCheckpointStore()
        val otherSlot = LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21")

        store.markAttempt(query, date, 5_000L)

        assertTrue(store.canAttempt(otherSlot, date, 5_000L))
        assertTrue(store.canAttempt(query, date.plusDays(1), 5_000L))
    }
}
