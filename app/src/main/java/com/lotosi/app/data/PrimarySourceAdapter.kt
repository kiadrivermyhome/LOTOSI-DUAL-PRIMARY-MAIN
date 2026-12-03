package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation

sealed interface SourceFetchResult {
    data class Found(val observation: SourceObservation) : SourceFetchResult
    data object NotPublished : SourceFetchResult
    data class Unavailable(val reason: String) : SourceFetchResult
    data class Invalid(val reason: String) : SourceFetchResult
}

interface PrimarySourceAdapter {
    val source: PrimarySource
    suspend fun fetch(identity: DrawIdentity): SourceFetchResult
}
