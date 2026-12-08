package com.lotosi.app.presentation

import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Writes a CSV document with a UTF-8 BOM for spreadsheet compatibility.
 * The caller owns and closes the supplied output stream.
 */
internal object PairwiseCsvDocumentWriter {
    fun write(output: OutputStream, csv: String) {
        output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        output.write(csv.toByteArray(StandardCharsets.UTF_8))
    }
}
