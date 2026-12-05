package com.lotosi.app

import android.content.Context
import com.lotosi.app.data.FileDatasetSnapshotRepository
import com.lotosi.app.data.FileFeatureArtifactRepository
import com.lotosi.app.data.FileFeatureSemanticCatalogRepository
import com.lotosi.app.data.FileForecastReceiptRepository
import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.SharedPreferencesDrawSyncCheckpointStore
import com.lotosi.app.data.FileNeuralCheckpointRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.ApprovedPrimarySourceHttpClient
import com.lotosi.app.data.HttpPrimarySourceAdapter
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.UpdateAllGamesCoordinator
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.PrimarySource
import com.lotosi.app.data.PrimarySourceHtmlParser
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.AdmittedNeuralTrainingPipeline
import com.lotosi.app.domain.BuildP9NeuralTrainingAuditReportUseCase
import com.lotosi.app.domain.BuildPersistFeatureDatasetUseCase
import com.lotosi.app.domain.CreateSnapshotAndBuildFeatureDatasetUseCase
import com.lotosi.app.domain.DeterministicFeatureDatasetBuilder
import com.lotosi.app.domain.ForecastReceiptStore
import com.lotosi.app.domain.ForecastEvaluationStore
import com.lotosi.app.domain.EvaluateForecastAgainstCanonicalDrawUseCase
import com.lotosi.app.domain.RollingForecastOosEvaluationUseCase
import com.lotosi.app.domain.FreezeForecastReceiptUseCase
import com.lotosi.app.domain.CreateDatasetSnapshotUseCase
import com.lotosi.app.domain.CreateValidatedFeatureArtifactUseCase
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.LOTOSIGlobalSupervisor
import com.lotosi.app.domain.LOTOSIArchitectureTopology
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase
import com.lotosi.app.domain.ReadCanonicalPairwiseOverlapHistoryUseCase
import com.lotosi.app.domain.ReadValidatedFeatureDatasetUseCase
import java.time.Clock
import java.time.ZoneId

class AppContainer(context: Context) {
    // One injectable wall-time source for sync planning and dashboard timestamps.
    val clock: Clock = Clock.systemUTC()
    // Static architecture contract; it does not start prediction or training.
    val architectureTopology = LOTOSIArchitectureTopology()
    // Deterministic control-plane routing; this does not start prediction or training.
    val globalSupervisor = LOTOSIGlobalSupervisor()
    val getProductCatalog = GetProductCatalogUseCase()
    val immutableEvidenceRepository = FileImmutableEvidenceRepository(
        java.io.File(context.filesDir, "immutable-source-evidence")
    )
    val canonicalDrawHistoryRepository = SqliteCanonicalDrawHistoryRepository(context)
    val backupCoordinator = LOTOSIBackupCoordinator(context.applicationContext, canonicalDrawHistoryRepository)
    val backupRestoreCoordinator = LOTOSIBackupRestoreCoordinator(context.applicationContext, canonicalDrawHistoryRepository)
    // Immutable forecast/evaluation journals are passive until an approved predictor caller supplies a receipt.
    val forecastReceiptRepository: ForecastReceiptStore = FileForecastReceiptRepository(
        java.io.File(context.filesDir, "forecast-receipts")
    )
    val forecastEvaluationRepository: ForecastEvaluationStore = FileForecastEvaluationRepository(
        java.io.File(context.filesDir, "forecast-evaluations")
    )
    val evaluateForecastAgainstCanonicalDraw = EvaluateForecastAgainstCanonicalDrawUseCase()
    val rollingForecastOosEvaluation = RollingForecastOosEvaluationUseCase(
        evaluateForecastAgainstCanonicalDraw,
        forecastEvaluationRepository
    )
    val getDashboardArchiveOverview = GetDashboardArchiveOverviewUseCase(
        historyReader = canonicalDrawHistoryRepository,
        evidenceReader = immutableEvidenceRepository,
        getProductCatalog = getProductCatalog
    )
    val readCanonicalPoolHistory = ReadCanonicalPoolHistoryUseCase(canonicalDrawHistoryRepository)
    val readCanonicalPairwiseOverlapHistory = ReadCanonicalPairwiseOverlapHistoryUseCase(
        canonicalDrawHistoryRepository
    )
    val datasetSnapshotRepository = FileDatasetSnapshotRepository(
        java.io.File(context.filesDir, "dataset-snapshots")
    )
    val createDatasetSnapshot = CreateDatasetSnapshotUseCase(
        canonicalDrawHistoryRepository,
        immutableEvidenceRepository,
        datasetSnapshotRepository,
        readCanonicalPoolHistory
    )
    // Semantic catalogs are persisted independently from generated feature vectors.
    val featureSemanticCatalogRepository = FileFeatureSemanticCatalogRepository(
        java.io.File(context.filesDir, "feature-catalog")
    )
    // Feature Store is independently persisted; only schema-bound artifacts pass its read gate.
    val featureArtifactRepository = FileFeatureArtifactRepository(
        java.io.File(context.filesDir, "feature-store")
    )
    val createValidatedFeatureArtifact = CreateValidatedFeatureArtifactUseCase(
        datasetSnapshotRepository,
        featureArtifactRepository
    )
    val readValidatedFeatureDataset = ReadValidatedFeatureDatasetUseCase(
        datasetSnapshotRepository,
        featureArtifactRepository
    )
    // Pre-draw freeze checks the exact persisted snapshot and optional validated feature lineage.
    val freezeForecastReceipt = FreezeForecastReceiptUseCase(
        snapshotStore = datasetSnapshotRepository,
        forecastReceiptStore = forecastReceiptRepository,
        featureDatasetReader = readValidatedFeatureDataset
    )
    val deterministicFeatureDatasetBuilder = DeterministicFeatureDatasetBuilder(
        ZoneId.of("Asia/Ho_Chi_Minh")
    )
    // This workflow is connected but remains fail-closed until reviewed catalog
    // entries and calculators are explicitly supplied for the requested schema.
    val buildPersistFeatureDataset = BuildPersistFeatureDatasetUseCase(
        datasetSnapshotRepository,
        deterministicFeatureDatasetBuilder,
        createValidatedFeatureArtifact,
        readValidatedFeatureDataset
    )
    val createSnapshotAndBuildFeatureDataset = CreateSnapshotAndBuildFeatureDatasetUseCase(
        createDatasetSnapshot,
        buildPersistFeatureDataset
    )
    val neuralCheckpointRepository = FileNeuralCheckpointRepository(
        java.io.File(context.filesDir, "neural-checkpoints")
    )
    val trainingReceiptRepository = FileTrainingReceiptRepository(
        java.io.File(context.filesDir, "training-receipts")
    )
    // Read-only P9 audit reconciles persisted receipts/checkpoints; it never triggers training.
    val p9NeuralTrainingAuditReport = BuildP9NeuralTrainingAuditReportUseCase(
        receiptStore = trainingReceiptRepository,
        checkpointStore = neuralCheckpointRepository,
        snapshotStore = datasetSnapshotRepository,
        featureDatasetReader = readValidatedFeatureDataset
    )
    // Deliberately disabled until a separately audited production trainer is connected.
    val admittedNeuralTrainingPipeline = AdmittedNeuralTrainingPipeline(
        admission = EvaluateStoredTrainingAdmissionUseCase(immutableEvidenceRepository),
        snapshotStore = datasetSnapshotRepository,
        checkpointStore = neuralCheckpointRepository,
        receiptStore = trainingReceiptRepository,
        executor = object : com.lotosi.app.domain.NeuralTrainingExecutor {
            override fun execute(
                command: com.lotosi.app.domain.NeuralTrainingCommand,
                featureDataset: com.lotosi.app.domain.FeatureDataset
            ) = com.lotosi.app.domain.NeuralTrainingExecutionResult(
                command.runId, false, "No production trainer is wired; execution remains disabled."
            )
        },
        featureDatasetReader = readValidatedFeatureDataset
    )
    val evaluateStoredTrainingAdmission = EvaluateStoredTrainingAdmissionUseCase(
        immutableEvidenceRepository
    )
    val createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
        evaluateStoredTrainingAdmission
    )
    val primarySourceHttpClient = ApprovedPrimarySourceHttpClient()
    val primarySourceHtmlParser = PrimarySourceHtmlParser()
    val primarySourceAdapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
        HttpPrimarySourceAdapter(source, primarySourceHttpClient, primarySourceHtmlParser)
    }
    val drawSyncCheckpointStore = SharedPreferencesDrawSyncCheckpointStore(
        context.getSharedPreferences("lotosi-draw-sync-checkpoints-v1", Context.MODE_PRIVATE)
    )
    val manualRefreshCoordinator = ManualRefreshCoordinator(
        adapters = primarySourceAdapters,
        evidenceStore = immutableEvidenceRepository,
        createVerifiedPoolRecord = createVerifiedPoolRecord,
        historyRepository = canonicalDrawHistoryRepository,
        reconciliationAuditStore = canonicalDrawHistoryRepository
    )
    // Date-scoped discovery shares the approved adapters but never writes history or trains.
    // The ViewModel chooses one exact missing/new date; production discovery must not
    // crawl backward across already-inspected dates.
    val latestDrawDiscoveryCoordinator = LatestDrawDiscoveryCoordinator(
        primarySourceAdapters,
        maxLookbackDays = 1,
        clock = clock
    )
    // One app-scoped updater serializes all six sessions across ViewModel recreation.
    val updateAllGamesCoordinator = UpdateAllGamesCoordinator(
        getProductCatalog = getProductCatalog,
        historyReader = canonicalDrawHistoryRepository,
        latestDrawDiscovery = latestDrawDiscoveryCoordinator,
        manualRefresh = manualRefreshCoordinator,
        drawSyncCheckpoints = drawSyncCheckpointStore,
        clock = clock
    )
}
