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
    fun confirmedNotPublishedDateExpiresAndCanBeRecheckedForLateProviderUpdates() {
        val ttl = SharedPreferencesDrawSyncCheckpointStore.DEFAULT_CONFIRMED_NOT_PUBLISHED_TTL_MS
        val store = InMemoryDrawSyncCheckpointStore(confirmedNotPublishedTtlMs = ttl)

        store.markConfirmedNotPublished(query, date, 1_000L)

        assertTrue(store.isConfirmedNotPublished(query, date, 1_001L))
        assertFalse(store.canAttempt(query, date, 1_001L))
        assertFalse(store.isConfirmedNotPublished(query, date, 1_000L + ttl))
        assertTrue(store.canAttempt(query, date, 1_000L + ttl))
    }

    @Test
    fun futureDatedNoResultCheckpointExpiresFailOpen() {
        val store = InMemoryDrawSyncCheckpointStore()
        store.markConfirmedNotPublished(query, date, 10_000L)

        assertFalse(store.isConfirmedNotPublished(query, date, 9_999L))
        assertTrue(store.canAttempt(query, date, 9_999L))
    }

    @Test
    fun explicitClearRemovesBothAttemptAndNoResultCheckpoint() {
        val store = InMemoryDrawSyncCheckpointStore()
        store.markAttempt(query, date, 1_000L)
        store.markConfirmedNotPublished(query, date, 2_000L)

        store.clear(query, date)

        assertFalse(store.isConfirmedNotPublished(query, date, 2_001L))
        assertTrue(store.canAttempt(query, date, 2_001L))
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
