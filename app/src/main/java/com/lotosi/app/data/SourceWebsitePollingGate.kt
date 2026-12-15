package com.lotosi.app.data

import android.content.SharedPreferences
import com.lotosi.app.domain.DrawIdentity
import java.time.LocalDate

/**
 * Persistent network budget for provider discovery indexes.
 * A source/product/window/date can be requested once only. Lotto has two
 * windows per local draw date; other products have one.
 */
interface SourceIndexPollingGate {
    fun tryAcquire(productId: String, source: PrimarySource, window: String, date: LocalDate): Boolean
    /** Atomically reserves the one-time history bootstrap for this installed app/product. */
    fun tryBeginInitialBootstrap(productId: String): Boolean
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
        // Synchronous commit: after a process kill, the same source window
        // must not be fetched a second time.
        return preferences.edit().putLong(key, System.currentTimeMillis()).commit()
    }

    @Synchronized
    override fun tryBeginInitialBootstrap(productId: String): Boolean {
        require(productId.isNotBlank())
        val key = "initial-bootstrap-v1:$productId"
        if (preferences.contains(key)) return false
        return preferences.edit().putLong(key, System.currentTimeMillis()).commit()
    }
}

/** Allows existing unit fixtures to exercise the coordinator without Android preferences. */
class InMemorySourceIndexPollingGate : SourceIndexPollingGate {
    private val acquired = mutableSetOf<String>()

    @Synchronized
    override fun tryAcquire(
        productId: String,
        source: PrimarySource,
        window: String,
        date: LocalDate
    ): Boolean = acquired.add("$productId:${source.name}:$date:$window")

    @Synchronized
    override fun tryBeginInitialBootstrap(productId: String): Boolean =
        acquired.add("initial-bootstrap:$productId")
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
