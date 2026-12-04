package com.lotosi.app.data

/**
 * Validates the syntax of an HTTP Age response field without imposing a
 * freshness threshold. Absence is explicitly distinct from Age: 0.
 */
internal sealed interface HttpAgeHeaderStatus {
    data object Missing : HttpAgeHeaderStatus
    data class Valid(val deltaSeconds: String) : HttpAgeHeaderStatus
    data object Invalid : HttpAgeHeaderStatus
}

internal object HttpAgeHeaderValidator {
    /**
     * RFC delta-seconds uses one or more ASCII decimal digits. The value is
     * retained as text so very large valid values are not silently overflowed.
     * A missing Age field means "not reported", never an inferred age of zero.
     */
    fun inspect(headers: Map<String, String>): HttpAgeHeaderStatus {
        val values = headers.entries
            .filter { (name, _) -> name.equals("age", ignoreCase = true) }
            .map { it.value }

        if (values.isEmpty()) return HttpAgeHeaderStatus.Missing
        if (values.size != 1) return HttpAgeHeaderStatus.Invalid

        val value = values.single().trim(' ', '\t')
        if (!value.matches(Regex("[0-9]+"))) return HttpAgeHeaderStatus.Invalid

        return HttpAgeHeaderStatus.Valid(value)
    }
}
