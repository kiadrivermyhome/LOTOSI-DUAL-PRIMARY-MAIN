package com.lotosi.app

import android.content.Context
import com.lotosi.app.data.FileDatasetSnapshotRepository
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase
import com.lotosi.app.domain.CreateDatasetSnapshotUseCase
import com.lotosi.app.domain.AdmittedNeuralTrainingPipeline

class AppContainer(context: Context) {
    val getProductCatalog = GetProductCatalogUseCase()
    val immutableEvidenceRepository = FileImmutableEvidenceRepository(
        java.io.File(context.filesDir, "immutable-source-evidence")
    )
    val canonicalDrawHistoryRepository = SqliteCanonicalDrawHistoryRepository(context)
    val readCanonicalPoolHistory = ReadCanonicalPoolHistoryUseCase(canonicalDrawHistoryRepository)
    val datasetSnapshotRepository = FileDatasetSnapshotRepository(
        java.io.File(context.filesDir, "dataset-snapshots")
    )
    val createDatasetSnapshot = CreateDatasetSnapshotUseCase(
        canonicalDrawHistoryRepository,
        immutableEvidenceRepository,
        datasetSnapshotRepository
    )
    val trainingReceiptRepository = FileTrainingReceiptRepository(
        java.io.File(context.filesDir, "training-receipts")
    )
    // Deliberately disabled until a separately audited production trainer is connected.
    val admittedNeuralTrainingPipeline = AdmittedNeuralTrainingPipeline(
        admission = EvaluateStoredTrainingAdmissionUseCase(immutableEvidenceRepository),
        snapshotStore = datasetSnapshotRepository,
        receiptStore = trainingReceiptRepository,
        executor = object : com.lotosi.app.domain.NeuralTrainingExecutor {
            override fun execute(command: com.lotosi.app.domain.NeuralTrainingCommand) =
                com.lotosi.app.domain.NeuralTrainingExecutionResult(
                    command.runId, false, "No production trainer is wired; execution remains disabled."
                )
        }
    )
    val evaluateStoredTrainingAdmission = EvaluateStoredTrainingAdmissionUseCase(
        immutableEvidenceRepository
    )
    val createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
        evaluateStoredTrainingAdmission
    )
}
