package com.lotosi.app.data

import android.content.SharedPreferences
import com.lotosi.app.domain.DrawIdentity
import java.time.LocalDate

/**
 * Persistent network budget for provider discovery indexes.
 *
 * Initial history capture is tracked per source/product, independently of
 * Canonical row count. A successful raw capture is complete even if its
 * parser currently yields no candidates: the immutable UNPARSED body is kept
 * for offline inspection/re-processing and must not be downloaded repeatedly.
 */
interface SourceIndexPollingGate {
    fun tryAcquire(productId: String, source: PrimarySource, window: String, date: LocalDate): Boolean

    fun hasPendingInitialBootstrap(productId: String): Boolean
    fun isInitialBootstrapCaptured(productId: String, source: PrimarySource): Boolean
    fun tryBeginInitialBootstrap(productId: String, source: PrimarySource, nowEpochMs: Long): Boolean
    fun markInitialBootstrapCaptured(productId: String, source: PrimarySource)
    fun resetInitialBootstrapCaptured(productId: String, source: PrimarySource)

    /** Provider-wide circuit breaker after an explicit access-throttle/challenge response. */
    fun isSourceCoolingDown(source: PrimarySource, nowEpochMs: Long): Boolean
    fun markSourceThrottled(source: PrimarySource, nowEpochMs: Long)
}

class SharedPreferencesSourceIndexPollingGate(
    private val preferences: SharedPreferences
) : SourceIndexPollingGate {
    @Synchronized
    override fun tryAcquire(
        productId: String,
        source: PrimarySource,
        window: String,
        date: LocalDate
    ): Boolean {
        require(productId.isNotBlank() && window.isNotBlank())
        val key = "index:v1:$productId:${source.name}:$date:$window"
        if (preferences.contains(key)) return false
        return preferences.edit().putLong(key, System.currentTimeMillis()).commit()
    }

    @Synchronized
    override fun hasPendingInitialBootstrap(productId: String): Boolean =
        PrimarySource.ACTIVE_PRIMARY_SOURCES.any { !isInitialBootstrapCaptured(productId, it) }

    @Synchronized
    override fun isInitialBootstrapCaptured(productId: String, source: PrimarySource): Boolean =
        preferences.getBoolean(initialCompleteKey(productId, source), false)

    @Synchronized
    override fun tryBeginInitialBootstrap(
        productId: String,
        source: PrimarySource,
        nowEpochMs: Long
    ): Boolean {
        require(productId.isNotBlank())
        if (isInitialBootstrapCaptured(productId, source)) return false
        val attemptedKey = initialAttemptKey(productId, source)
        val previousAttempt = preferences.getLong(attemptedKey, 0L)
        val attemptCount = preferences.getInt(initialAttemptCountKey(productId, source), 0)
        if (previousAttempt > 0L &&
            nowEpochMs - previousAttempt < initialBootstrapRetryCooldownMs(attemptCount)
        ) {
            return false
        }
        return preferences.edit()
            .putLong(attemptedKey, nowEpochMs)
            .putInt(initialAttemptCountKey(productId, source), attemptCount + 1)
            .commit()
    }

    @Synchronized
    override fun markInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        check(preferences.edit()
            .putBoolean(initialCompleteKey(productId, source), true)
            .remove(initialAttemptKey(productId, source))
            .remove(initialAttemptCountKey(productId, source))
            .commit()
        ) {
            "Could not persist initial provider capture checkpoint."
        }
    }

    @Synchronized
    override fun resetInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        check(preferences.edit().remove(initialCompleteKey(productId, source)).commit()) {
            "Could not reset missing initial provider capture checkpoint."
        }
    }

    @Synchronized
    override fun isSourceCoolingDown(source: PrimarySource, nowEpochMs: Long): Boolean {
        val key = sourceThrottleKey(source)
        val until = preferences.getLong(key, Long.MIN_VALUE)
        if (until == Long.MIN_VALUE) return false
        if (nowEpochMs < until) return true
        check(preferences.edit().remove(key).commit()) {
            "Could not clear expired provider throttle checkpoint."
        }
        return false
    }

    @Synchronized
    override fun markSourceThrottled(source: PrimarySource, nowEpochMs: Long) {
        val until = nowEpochMs + SOURCE_ACCESS_THROTTLE_COOLDOWN_MS
        check(preferences.edit().putLong(sourceThrottleKey(source), until).commit()) {
            "Could not persist provider-wide access-throttle checkpoint."
        }
    }

    private fun sourceThrottleKey(source: PrimarySource) =
        "provider-throttle-v1:" + source.name + ":until"
    private fun initialCompleteKey(productId: String, source: PrimarySource) =
        "initial-bootstrap-v2:$productId:${source.name}:complete"

    private fun initialAttemptKey(productId: String, source: PrimarySource) =
        "initial-bootstrap-v2:$productId:${source.name}:attempted-at"

    private fun initialAttemptCountKey(productId: String, source: PrimarySource) =
        "initial-bootstrap-v2:$productId:${source.name}:attempt-count"
}

/** Allows deterministic unit fixtures without Android SharedPreferences. */
class InMemorySourceIndexPollingGate : SourceIndexPollingGate {
    private val acquired = mutableSetOf<String>()
    private val completedInitial = mutableSetOf<String>()
    private val initialAttemptedAt = mutableMapOf<String, Long>()
    private val initialAttemptCount = mutableMapOf<String, Int>()

    @Synchronized
    override fun tryAcquire(
        productId: String,
        source: PrimarySource,
        window: String,
        date: LocalDate
    ): Boolean = acquired.add("$productId:${source.name}:$date:$window")

    @Synchronized
    override fun hasPendingInitialBootstrap(productId: String): Boolean =
        PrimarySource.ACTIVE_PRIMARY_SOURCES.any { !isInitialBootstrapCaptured(productId, it) }

    @Synchronized
    override fun isInitialBootstrapCaptured(productId: String, source: PrimarySource): Boolean =
        "$productId:${source.name}" in completedInitial

    @Synchronized
    override fun tryBeginInitialBootstrap(
        productId: String,
        source: PrimarySource,
        nowEpochMs: Long
    ): Boolean {
        val key = "$productId:${source.name}"
        if (key in completedInitial) return false
        val previous = initialAttemptedAt[key]
        val attemptCount = initialAttemptCount[key] ?: 0
        if (previous != null &&
            nowEpochMs - previous < initialBootstrapRetryCooldownMs(attemptCount)
        ) return false
        initialAttemptedAt[key] = nowEpochMs
        initialAttemptCount[key] = attemptCount + 1
        return true
    }

    @Synchronized
    override fun markInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        val key = "$productId:${source.name}"
        completedInitial += key
        initialAttemptedAt.remove(key)
        initialAttemptCount.remove(key)
    }

    @Synchronized
    override fun resetInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        completedInitial -= "$productId:${source.name}"
    }

    private val sourceThrottleUntil = mutableMapOf<PrimarySource, Long>()

    @Synchronized
    override fun isSourceCoolingDown(source: PrimarySource, nowEpochMs: Long): Boolean {
        val until = sourceThrottleUntil[source] ?: return false
        if (nowEpochMs < until) return true
        sourceThrottleUntil.remove(source)
        return false
    }

    @Synchronized
    override fun markSourceThrottled(source: PrimarySource, nowEpochMs: Long) {
        sourceThrottleUntil[source] = nowEpochMs + SOURCE_ACCESS_THROTTLE_COOLDOWN_MS
    }
}

const val INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS: Long = 24L * 60L * 60L * 1000L
const val SOURCE_ACCESS_THROTTLE_COOLDOWN_MS: Long = 24L * 60L * 60L * 1000L
const val INITIAL_BOOTSTRAP_MAX_COOLDOWN_MS: Long = 7L * 24L * 60L * 60L * 1000L

/** 24h, 48h, 96h ... capped at 7 days after repeated provider refusals. */
fun initialBootstrapRetryCooldownMs(previousAttemptCount: Int): Long {
    val exponent = (previousAttemptCount - 1).coerceIn(0, 30)
    val multiplier = 1L shl exponent
    val candidate = if (INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS > Long.MAX_VALUE / multiplier) {
        Long.MAX_VALUE
    } else {
        INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS * multiplier
    }
    return candidate.coerceAtMost(INITIAL_BOOTSTRAP_MAX_COOLDOWN_MS)
}

/** Exact dated-result pages are permitted once per provider-issued draw identity. */
interface ExactDrawLookupGate {
    fun tryAcquire(identity: DrawIdentity, source: PrimarySource): Boolean
}

class SharedPreferencesExactDrawLookupGate(
    private val preferences: SharedPreferences
) : ExactDrawLookupGate {
    @Synchronized
    override fun tryAcquire(identity: DrawIdentity, source: PrimarySource): Boolean {
        val key = "exact:v1:${source.name}:${identity.productId}:${identity.drawId}:${identity.drawAt.epochSecond}:${identity.drawSlot}"
        if (preferences.contains(key)) return false
        return preferences.edit().putBoolean(key, true).commit()
    }
}

class InMemoryExactDrawLookupGate : ExactDrawLookupGate {
    private val acquired = mutableSetOf<String>()

    @Synchronized
    override fun tryAcquire(identity: DrawIdentity, source: PrimarySource): Boolean =
        acquired.add("${source.name}:${identity.productId}:${identity.drawId}:${identity.drawAt.epochSecond}:${identity.drawSlot}")
}
