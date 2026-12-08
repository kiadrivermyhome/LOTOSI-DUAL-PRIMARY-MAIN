package com.lotosi.app.presentation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class PairwiseCsvDocumentWriterTest {

    @Test
    fun writesUtf8BomAndPreservesVietnameseCsvContent() {
        val output = ByteArrayOutputStream()
        val csv = "product,matching_numbers\r\nLOTTO_5_35,\"01 02 03\"\r\nGHI_CHU,\"Kết quả xác minh\""

        PairwiseCsvDocumentWriter.write(output, csv)

        val bytes = output.toByteArray()
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.copyOfRange(0, 3))
        assertEquals(csv, String(bytes.copyOfRange(3, bytes.size), StandardCharsets.UTF_8))
    }

    @Test
    fun writerDoesNotCloseCallerOwnedOutputStream() {
        val output = TrackingOutputStream()

        PairwiseCsvDocumentWriter.write(output, "header\r\nvalue")

        assertFalse(output.wasClosed)
        assertEquals("\uFEFFheader\r\nvalue", output.toString("UTF-8"))
    }

    private class TrackingOutputStream : ByteArrayOutputStream() {
        var wasClosed: Boolean = false
            private set

        override fun close() {
            wasClosed = true
            super.close()
        }
    }
}
