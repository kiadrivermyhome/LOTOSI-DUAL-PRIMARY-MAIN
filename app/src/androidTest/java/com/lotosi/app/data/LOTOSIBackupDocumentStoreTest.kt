package com.lotosi.app.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LOTOSIBackupDocumentStoreTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val collectionUri: Uri
        get() = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    @Before
    fun clearFixedBackupRows() {
        deleteRows(LOTOSIBackupDocumentStore.BACKUP_FILE_NAME)
        deleteRows(".LOTOSI_BACKUP.lotosi.pending")
    }

    @After
    fun removeFixedBackupRows() {
        deleteRows(LOTOSIBackupDocumentStore.BACKUP_FILE_NAME)
        deleteRows(".LOTOSI_BACKUP.lotosi.pending")
    }

    @Test
    fun repeatedBackupReplacesOneFixedDownloadFileInsteadOfCreatingCopies() = runBlocking {
        val store = LOTOSIBackupDocumentStore(context)

        store.writeFixedBackup { output ->
            output.write("first encrypted backup".toByteArray())
        }
        store.writeFixedBackup { output ->
            output.write("latest encrypted backup".toByteArray())
        }

        val rows = queryRows(LOTOSIBackupDocumentStore.BACKUP_FILE_NAME)
        assertEquals(1, rows.size)
        assertEquals(
            LOTOSIBackupDocumentStore.BACKUP_FILE_NAME,
            queryString(rows.single(), MediaStore.MediaColumns.DISPLAY_NAME)
        )
        assertEquals(
            LOTOSIBackupDocumentStore.RELATIVE_PATH,
            queryString(rows.single(), MediaStore.MediaColumns.RELATIVE_PATH)
        )
        val latest = store.readFixedBackup { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("latest encrypted backup", latest)
        assertEquals(1, queryRows(LOTOSIBackupDocumentStore.BACKUP_FILE_NAME).size)
        assertEquals(0, queryRows(".LOTOSI_BACKUP.lotosi.pending").size)

        val inspection = store.inspectFixedBackup()
        assertTrue(inspection.isUnique)
        assertEquals(1, inspection.matchCount)
        assertEquals("latest encrypted backup".toByteArray().size.toLong(), inspection.byteCount)
        assertTrue(inspection.sha256.orEmpty().matches(Regex("[a-f0-9]{64}")))
    }

    @Test
    fun inspectionReportsMissingBackupInsteadOfTreatingCacheAsDeviceStorage() = runBlocking {
        val inspection = LOTOSIBackupDocumentStore(context).inspectFixedBackup()
        assertEquals(0, inspection.matchCount)
        assertFalse(inspection.isUnique)
        assertEquals(null, inspection.byteCount)
        assertEquals(null, inspection.sha256)
    }

    private fun queryRows(displayName: String): List<Uri> {
        val rows = mutableListOf<Uri>()
        val selection =
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        context.contentResolver.query(
            collectionUri,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            arrayOf(displayName, LOTOSIBackupDocumentStore.RELATIVE_PATH),
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                rows += ContentUris.withAppendedId(collectionUri, cursor.getLong(idColumn))
            }
        }
        return rows
    }

    private fun queryString(uri: Uri, column: String): String {
        context.contentResolver.query(uri, arrayOf(column), null, null, null).use { cursor ->
            check(cursor != null && cursor.moveToFirst())
            return cursor.getString(cursor.getColumnIndexOrThrow(column))
        }
    }

    private fun deleteRows(displayName: String) {
        queryRows(displayName).forEach { context.contentResolver.delete(it, null, null) }
    }
}
