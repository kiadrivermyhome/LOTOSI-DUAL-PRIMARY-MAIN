package com.lotosi.app.data

import android.content.SharedPreferences
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import java.time.LocalDate

/**
 * Per-product/session/source-date retry checkpoint.
 *
 * Calendar dates are only provider-page locators. A confirmed NOT_PUBLISHED
 * observation is cached for a bounded TTL so a delayed provider correction can
 * be discovered on a later backfill. This TTL never creates or removes a draw
 * ID and is not used to infer sequence completeness.
 */
interface DrawSyncCheckpointStore {
    fun canAttempt(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long): Boolean
    fun markAttempt(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long)
    fun markConfirmedNotPublished(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long)
    fun isConfirmedNotPublished(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long): Boolean
    fun clear(query: LatestDrawDiscoveryQuery, date: LocalDate)
}

class SharedPreferencesDrawSyncCheckpointStore(
    private val preferences: SharedPreferences,
    private val retryCooldownMs: Long = DEFAULT_RETRY_COOLDOWN_MS,
    private val confirmedNotPublishedTtlMs: Long = DEFAULT_CONFIRMED_NOT_PUBLISHED_TTL_MS
) : DrawSyncCheckpointStore {
    init {
        require(retryCooldownMs > 0L)
        require(confirmedNotPublishedTtlMs > 0L)
    }

    override fun canAttempt(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate,
        nowEpochMs: Long
    ): Boolean {
        if (isConfirmedNotPublished(query, date, nowEpochMs)) return false
        val lastAttempt = preferences.getLong(attemptKey(query, date), NO_ATTEMPT)
        return lastAttempt == NO_ATTEMPT || nowEpochMs - lastAttempt >= retryCooldownMs
    }

    override fun markAttempt(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long) {
        preferences.edit()
            .putLong(attemptKey(query, date), nowEpochMs)
            .apply()
    }

    override fun markConfirmedNotPublished(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate,
        nowEpochMs: Long
    ) {
        preferences.edit()
            .remove(attemptKey(query, date))
            .putLong(noDrawKey(query, date), nowEpochMs)
            .apply()
    }

    override fun isConfirmedNotPublished(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate,
        nowEpochMs: Long
    ): Boolean {
        val key = noDrawKey(query, date)
        val confirmedAt = preferences.getLong(key, NO_ATTEMPT)
        if (confirmedAt == NO_ATTEMPT) return false
        val age = nowEpochMs - confirmedAt
        if (age >= 0L && age < confirmedNotPublishedTtlMs) return true
        // Expire stale or future-dated checkpoints fail-open so source data can be rechecked.
        preferences.edit().remove(key).apply()
        return false
    }

    override fun clear(query: LatestDrawDiscoveryQuery, date: LocalDate) {
        preferences.edit()
            .remove(attemptKey(query, date))
            .remove(noDrawKey(query, date))
            .apply()
    }

    private fun attemptKey(query: LatestDrawDiscoveryQuery, date: LocalDate) =
        "attempt:${query.productId}:${query.drawSlot}:$date"

    private fun noDrawKey(query: LatestDrawDiscoveryQuery, date: LocalDate) =
        "not_published:${query.productId}:${query.drawSlot}:$date"

    companion object {
        const val DEFAULT_RETRY_COOLDOWN_MS: Long = 60L * 60L * 1000L
        const val DEFAULT_CONFIRMED_NOT_PUBLISHED_TTL_MS: Long =
            30L * 24L * 60L * 60L * 1000L
        private const val NO_ATTEMPT = Long.MIN_VALUE
    }
}

/** Deterministic implementation for unit tests and non-Android orchestration. */
class InMemoryDrawSyncCheckpointStore(
    private val retryCooldownMs: Long = SharedPreferencesDrawSyncCheckpointStore.DEFAULT_RETRY_COOLDOWN_MS,
    private val confirmedNotPublishedTtlMs: Long =
        SharedPreferencesDrawSyncCheckpointStore.DEFAULT_CONFIRMED_NOT_PUBLISHED_TTL_MS
) : DrawSyncCheckpointStore {
    private val attempts = mutableMapOf<String, Long>()
    private val confirmedNoDraw = mutableMapOf<String, Long>()

    init {
        require(retryCooldownMs > 0L)
        require(confirmedNotPublishedTtlMs > 0L)
    }

    @Synchronized
    override fun canAttempt(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long): Boolean {
        val key = key(query, date)
        if (isConfirmedNotPublished(query, date, nowEpochMs)) return false
        val previous = attempts[key] ?: return true
        return nowEpochMs - previous >= retryCooldownMs
    }

    @Synchronized
    override fun markAttempt(query: LatestDrawDiscoveryQuery, date: LocalDate, nowEpochMs: Long) {
        attempts[key(query, date)] = nowEpochMs
    }

    @Synchronized
    override fun markConfirmedNotPublished(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate,
        nowEpochMs: Long
    ) {
        val key = key(query, date)
        attempts.remove(key)
        confirmedNoDraw[key] = nowEpochMs
    }

    @Synchronized
    override fun isConfirmedNotPublished(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate,
        nowEpochMs: Long
    ): Boolean {
        val key = key(query, date)
        val confirmedAt = confirmedNoDraw[key] ?: return false
        val age = nowEpochMs - confirmedAt
        if (age >= 0L && age < confirmedNotPublishedTtlMs) return true
        confirmedNoDraw.remove(key)
        return false
    }

    @Synchronized
    override fun clear(query: LatestDrawDiscoveryQuery, date: LocalDate) {
        val key = key(query, date)
        attempts.remove(key)
        confirmedNoDraw.remove(key)
    }

    private fun key(query: LatestDrawDiscoveryQuery, date: LocalDate) =
        "${query.productId}:${query.drawSlot}:$date"
}
