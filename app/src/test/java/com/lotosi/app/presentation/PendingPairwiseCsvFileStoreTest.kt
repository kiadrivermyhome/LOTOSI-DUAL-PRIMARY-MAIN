package com.lotosi.app.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PendingPairwiseCsvFileStoreTest {

    @Test
    fun pendingCsvCanBeRestoredByANewStoreInstance() {
        val cacheDir = Files.createTempDirectory("lotosi-pending-csv").toFile()
        try {
            val csv = "product,category\r\nLOTTO_5_35,A\r\nGHI_CHU,\"Kết quả xác minh\""
            val originalStore = PendingPairwiseCsvFileStore(cacheDir)
            val path = originalStore.save(csv)

            val recreatedStore = PendingPairwiseCsvFileStore(cacheDir)
            assertEquals(csv, recreatedStore.read(path))
            assertTrue(recreatedStore.delete(path))
            assertNull(recreatedStore.read(path))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun storeDoesNotReadOrDeleteFilesOutsideItsPrivateDirectory() {
        val cacheDir = Files.createTempDirectory("lotosi-pending-csv-scope").toFile()
        val externalFile = File(cacheDir, "outside.csv")
        try {
            externalFile.writeText("must stay untouched")
            val store = PendingPairwiseCsvFileStore(cacheDir)

            assertNull(store.read(externalFile.absolutePath))
            assertFalse(store.delete(externalFile.absolutePath))
            assertTrue(externalFile.isFile)
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
