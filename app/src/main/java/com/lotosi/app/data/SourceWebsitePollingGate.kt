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
        if (previousAttempt > 0L && nowEpochMs - previousAttempt < INITIAL_BOOTSTRAP_RETRY_COOLDOWN_MS) {
            return false
        }
        return preferences.edit().putLong(attemptedKey, nowEpochMs).commit()
    }

    @Synchronized
    override fun markInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        check(preferences.edit().putBoolean(initialCompleteKey(productId, source), true).commit()) {
            "Could not persist initial provider capture checkpoint."
        }
    }

    @Synchronized
    override fun resetInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        check(preferences.edit().remove(initialCompleteKey(productId, source)).commit()) {
            "Could not reset missing initial provider capture checkpoint."
        }
    }

    private fun initialCompleteKey(productId: String, source: PrimarySource) =
        "initial-bootstrap-v2:$productId:${source.name}:complete"

    private fun initialAttemptKey(productId: String, source: PrimarySource) =
        "initial-bootstrap-v2:$productId:${source.name}:attempted-at"
}

/** Allows deterministic unit fixtures without Android SharedPreferences. */
class InMemorySourceIndexPollingGate : SourceIndexPollingGate {
    private val acquired = mutableSetOf<String>()
    private val completedInitial = mutableSetOf<String>()
    private val initialAttemptedAt = mutableMapOf<String, Long>()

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
        if (previous != null && nowEpochMs - previous < INITIAL_BOOTSTRAP_RETRY_COOLDOWN_MS) return false
        initialAttemptedAt[key] = nowEpochMs
        return true
    }

    @Synchronized
    override fun markInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        completedInitial += "$productId:${source.name}"
    }

    @Synchronized
    override fun resetInitialBootstrapCaptured(productId: String, source: PrimarySource) {
        completedInitial -= "$productId:${source.name}"
    }
}

const val INITIAL_BOOTSTRAP_RETRY_COOLDOWN_MS: Long = 24L * 60L * 60L * 1000L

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
