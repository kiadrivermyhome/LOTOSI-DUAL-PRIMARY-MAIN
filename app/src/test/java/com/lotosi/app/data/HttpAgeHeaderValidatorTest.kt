package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpAgeHeaderValidatorTest {

    @Test
    fun missingAgeIsNotInventedAsZero() {
        assertEquals(HttpAgeHeaderStatus.Missing, HttpAgeHeaderValidator.inspect(emptyMap()))
    }

    @Test
    fun validAgeIsPreservedAsDecimalText() {
        listOf("0", "710", "0007", "999999999999999999999999999999").forEach { value ->
            assertEquals(
                HttpAgeHeaderStatus.Valid(value),
                HttpAgeHeaderValidator.inspect(mapOf("age" to value))
            )
        }
    }

    @Test
    fun acceptsOptionalHttpWhitespaceAroundAgeValue() {
        assertEquals(
            HttpAgeHeaderStatus.Valid("710"),
            HttpAgeHeaderValidator.inspect(mapOf("Age" to " \t710 \t"))
        )
    }

    @Test
    fun rejectsNonDecimalOrCombinedAgeValues() {
        listOf("", "-1", "+1", "1.5", "unknown", "1, 2", "７１０").forEach { value ->
            assertEquals(
                "Age value should be rejected: '$value'",
                HttpAgeHeaderStatus.Invalid,
                HttpAgeHeaderValidator.inspect(mapOf("age" to value))
            )
        }
    }

    @Test
    fun rejectsDuplicateAgeFieldsWithDifferentCasing() {
        assertEquals(
            HttpAgeHeaderStatus.Invalid,
            HttpAgeHeaderValidator.inspect(mapOf("age" to "10", "Age" to "20"))
        )
    }
}
