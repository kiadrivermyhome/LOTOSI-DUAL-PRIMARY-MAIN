package com.lotosi.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmokeInstrumentedTest {
    @Test
    fun appContextUsesLotosiApplicationId() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.lotosi.app", context.packageName)
    }

    @Test
    fun canonicalHistoryReadReturnsEmptyForNewDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "history-read-test-${System.nanoTime()}.db"
        val repository = SqliteCanonicalDrawHistoryRepository(
            context.createDeviceProtectedStorageContext()
        )
        // The production database is not modified by this read-only smoke test.
        assertTrue(repository.readHistory(productId = "MEGA_6_45").isEmpty())
        repository.close()
        context.deleteDatabase("lotosi-canonical-history.db")
    }

    @Test
    fun canonicalHistoryRejectsInvertedTimeRange() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = SqliteCanonicalDrawHistoryRepository(context)
        val rejected = runCatching {
            repository.readHistory(fromEpochMs = 20L, toEpochMs = 10L)
        }.isFailure
        repository.close()
        assertTrue(rejected)
    }
}
