package com.lotosi.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Owns exactly one user-visible backup in Download/LOTOSI. A staged MediaStore
 * row is written first; only a completed encrypted file is published under the
 * permanent name. This avoids timestamped backup copies and collision renames.
 */
class LOTOSIBackupDocumentStore(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val collectionUri =
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    suspend fun <T> writeFixedBackup(writer: suspend (OutputStream) -> T): T {
        operationMutex.lock()
        try {
            return withContext(Dispatchers.IO) {
                deleteRows(PENDING_FILE_NAME)
                val pendingUri = requireNotNull(
                    resolver.insert(collectionUri, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, PENDING_FILE_NAME)
                        put(MediaStore.MediaColumns.MIME_TYPE, MIME_TYPE)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    })
                ) { "Android không tạo được vùng lưu bản sao lưu." }

                var published = false
                try {
                    val result = requireNotNull(resolver.openOutputStream(pendingUri, "w")) {
                        "Android không mở được vùng lưu bản sao lưu."
                    }.use { output ->
                        writer(output)
                    }

                    check(resolver.update(
                        pendingUri,
                        ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                            put(MediaStore.MediaColumns.MIME_TYPE, MIME_TYPE)
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        },
                        null,
                        null
                    ) == 1) { "Không thể công bố tệp sao lưu cố định." }
                    published = true

                    queryRows(BACKUP_FILE_NAME)
                        .filter { it != pendingUri }
                        .forEach { duplicate ->
                            check(resolver.delete(duplicate, null, null) == 1) {
                                "Không thể dọn tệp sao lưu trùng tên."
                            }
                        }
                    check(queryRows(BACKUP_FILE_NAME) == listOf(pendingUri)) {
                        "Không xác nhận được duy nhất một tệp sao lưu LOTOSI."
                    }
                    deleteRows(PENDING_FILE_NAME)
                    result
                } catch (error: Throwable) {
                    if (!published) resolver.delete(pendingUri, null, null)
                    throw error
                }
            }
        } finally {
            operationMutex.unlock()
        }
    }

    suspend fun <T> readFixedBackup(reader: suspend (InputStream) -> T): T {
        operationMutex.lock()
        try {
            return withContext(Dispatchers.IO) {
                val matches = queryRows(BACKUP_FILE_NAME)
                check(matches.size == 1) {
                    when (matches.size) {
                        0 -> "Không tìm thấy $BACKUP_FILE_NAME trong Download/LOTOSI."
                        else -> "Có nhiều tệp trùng tên $BACKUP_FILE_NAME. Khôi phục bị dừng để tránh chọn nhầm."
                    }
                }
                val input = requireNotNull(resolver.openInputStream(matches.single())) {
                    "Không mở được tệp sao lưu cố định."
                }
                input.use { reader(it) }
            }
        } finally {
            operationMutex.unlock()
        }
    }

    private fun queryRows(displayName: String): List<Uri> {
        val result = mutableListOf<Uri>()
        val selection =
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        resolver.query(
            collectionUri,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            arrayOf(displayName, RELATIVE_PATH),
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                result += ContentUris.withAppendedId(collectionUri, cursor.getLong(idColumn))
            }
        }
        return result
    }

    private fun deleteRows(displayName: String) {
        queryRows(displayName).forEach { uri ->
            resolver.delete(uri, null, null)
        }
    }

    companion object {
        const val BACKUP_FILE_NAME = "LOTOSI_BACKUP.lotosi"
        const val RELATIVE_PATH = "Download/LOTOSI/"
        const val MIME_TYPE = "application/octet-stream"
        private const val PENDING_FILE_NAME = ".LOTOSI_BACKUP.lotosi.pending"
        private val operationMutex = Mutex()
    }
}
