package com.lotosi.app

import android.content.Context
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase

class AppContainer(context: Context) {
    val getProductCatalog = GetProductCatalogUseCase()
    val immutableEvidenceRepository = FileImmutableEvidenceRepository(
        java.io.File(context.filesDir, "immutable-source-evidence")
    )
    val canonicalDrawHistoryRepository = SqliteCanonicalDrawHistoryRepository(context)
    val readCanonicalPoolHistory = ReadCanonicalPoolHistoryUseCase(canonicalDrawHistoryRepository)
    val evaluateStoredTrainingAdmission = EvaluateStoredTrainingAdmissionUseCase(
        immutableEvidenceRepository
    )
    val createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
        evaluateStoredTrainingAdmission
    )
}
