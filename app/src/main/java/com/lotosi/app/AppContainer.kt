package com.lotosi.app

import android.content.Context
import com.lotosi.app.data.FileDatasetSnapshotRepository
import com.lotosi.app.data.FileFeatureArtifactRepository
import com.lotosi.app.data.FileFeatureSemanticCatalogRepository
import com.lotosi.app.data.FileForecastReceiptRepository
import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.FileThreeDigitTopTenForecastRepository
import com.lotosi.app.data.FileThreeDigitCandidateBankRepository
import com.lotosi.app.data.FileThreeDigitCandidateBankOosReportRepository
import com.lotosi.app.data.FileP6PairedChampionChallengerReportRepository
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.FileNeuralCheckpointRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.ApprovedPrimarySourceHttpClient
import com.lotosi.app.data.RawWebsiteCaptureClient
import com.lotosi.app.data.RawWebsiteCaptureInventory
import com.lotosi.app.data.FileRawWebsiteCaptureRepository
import com.lotosi.app.data.HttpPrimarySourceAdapter
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.BulkSourceReservoirCoordinator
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
import com.lotosi.app.domain.EvaluateMaturedForecastReceiptsUseCase
import com.lotosi.app.domain.EvaluateThreeDigitTopTenForecastUseCase
import com.lotosi.app.domain.CreateThreeDigitCandidateBankUseCase
import com.lotosi.app.domain.CreateG3SessionCandidateBankUseCase
import com.lotosi.app.domain.FreezeG3CandidateBankSessionForecastsUseCase
import com.lotosi.app.domain.RequestG3SessionForecastUseCase
import com.lotosi.app.domain.EvaluateG3CandidateBankSessionForecastsUseCase
import com.lotosi.app.domain.CompareAndPersistThreeDigitCandidateBankOosUseCase
import com.lotosi.app.domain.RunStoredThreeDigitCandidateBankOosUseCase
import com.lotosi.app.domain.RunReadyG3CandidateBankOosUseCase
import com.lotosi.app.domain.G3CandidateBankOosRunner
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosInventoryUseCase
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosReportInventoryUseCase
import com.lotosi.app.domain.P6PairedChampionChallengerComparisonUseCase
import com.lotosi.app.domain.CompareAndPersistP6PairedChampionChallengerUseCase
import com.lotosi.app.domain.ReadP6PairedReportInventoryUseCase
import com.lotosi.app.domain.InspectP6PairedTrackInventoryUseCase
import com.lotosi.app.domain.RunStoredP6PairedOosComparisonUseCase
import com.lotosi.app.domain.PlanP6ShadowChallengerRotationUseCase
import com.lotosi.app.domain.FreezeThreeDigitTopTenForecastUseCase
import com.lotosi.app.domain.ThreeDigitTopTenForecastStore
import com.lotosi.app.domain.RollingForecastOosEvaluationUseCase
import com.lotosi.app.domain.FreezeForecastReceiptUseCase
import com.lotosi.app.domain.FreezeSixNumberShadowForecastUseCase
import com.lotosi.app.domain.FreezeLottoFiveThirtyFiveShadowForecastUseCase
import com.lotosi.app.domain.RunLottoFiveThirtyFiveShadowDiagnosticUseCase
import com.lotosi.app.domain.CreateDatasetSnapshotUseCase
import com.lotosi.app.domain.CreateValidatedFeatureArtifactUseCase
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.LOTOSIGlobalSupervisor
import com.lotosi.app.domain.LOTOSIArchitectureTopology
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase
import com.lotosi.app.domain.AuditCanonicalHistoryCoverageUseCase
import com.lotosi.app.domain.ReadCanonicalPairwiseOverlapHistoryUseCase
import com.lotosi.app.domain.ReadValidatedFeatureDatasetUseCase
import com.lotosi.app.domain.RunSixNumberShadowDiagnosticUseCase
import com.lotosi.app.domain.InspectFeatureStoreInventoryUseCase
import com.lotosi.app.domain.SeedStandardFeatureCatalogsUseCase
import com.lotosi.app.domain.InspectFeedbackReplayDatasetUseCase
import com.lotosi.app.domain.BuildForecastFeedbackAttributionUseCase
import com.lotosi.app.domain.PrepareAutomaticFeatureDatasetsUseCase
import com.lotosi.app.domain.FeatureValueCalculator
import com.lotosi.app.domain.StandardFeatureModelCatalogRegistry
import com.lotosi.app.domain.LOTOSITime
import java.time.Clock

class AppContainer(context: Context) {
    // One injectable wall-time source for sync planning and dashboard timestamps.
    val clock: Clock = LOTOSITime.systemClock()
    // Static architecture contract; it does not start prediction or training.
    val architectureTopology = LOTOSIArchitectureTopology()
    // Deterministic control-plane routing; this does not start prediction or training.
    val globalSupervisor = LOTOSIGlobalSupervisor()
    val getProductCatalog = GetProductCatalogUseCase()
    // One physical Master Raw Lake; parser-verified evidence and UNPARSED captures
    // remain in separate typed namespaces with lossless, idempotent legacy migration.
    val masterRawLakeStorage = com.lotosi.app.data.MasterRawLakeStorage(context.filesDir)
    val immutableEvidenceRepository = masterRawLakeStorage.immutableEvidenceRepository
    val rawWebsiteCaptureRepository = masterRawLakeStorage.rawWebsiteCaptureRepository
    val canonicalDrawHistoryRepository = SqliteCanonicalDrawHistoryRepository(context)
    val backupCoordinator = LOTOSIBackupCoordinator(context.applicationContext, canonicalDrawHistoryRepository)
    val backupRestoreCoordinator = LOTOSIBackupRestoreCoordinator(context.applicationContext, canonicalDrawHistoryRepository)
    val githubDataPoolBootstrapper = com.lotosi.app.data.GitHubDataPoolBootstrapper(
        context.applicationContext,
        canonicalDrawHistoryRepository,
        immutableEvidenceRepository,
        rawWebsiteCaptureRepository,
        backupRestoreCoordinator
    )
    val githubDeviceAuthRepository =
        com.lotosi.app.data.GitHubAppDeviceFlowAuthRepository(context.applicationContext)
    val githubDeviceSyncSnapshotExporter = com.lotosi.app.data.LOTOSIDeviceSyncSnapshotExporter(
        context.applicationContext,
        canonicalDrawHistoryRepository,
        immutableEvidenceRepository,
        rawWebsiteCaptureRepository
    )
    val githubDeviceSyncUploader = com.lotosi.app.data.GitHubDeviceSyncUploader(
        context.applicationContext,
        githubDeviceAuthRepository
    )
    // Provider requests are bounded per product/source/day; Lotto keeps distinct
    // DAY_13 and NIGHT_21 request windows. Exact dated pages are attempted once per Draw ID.
    val sourceIndexPollingGate = com.lotosi.app.data.SharedPreferencesSourceIndexPollingGate(
        context.getSharedPreferences("lotosi-source-index-polling-v1", Context.MODE_PRIVATE)
    )
    val exactDrawLookupGate = com.lotosi.app.data.SharedPreferencesExactDrawLookupGate(
        context.getSharedPreferences("lotosi-exact-draw-lookup-v1", Context.MODE_PRIVATE)
    )
    // Immutable forecast/evaluation journals are passive until an approved predictor caller supplies a receipt.
    val forecastReceiptRepository: ForecastReceiptStore = FileForecastReceiptRepository(
        java.io.File(context.filesDir, "forecast-receipts")
    )
    val forecastEvaluationRepository: ForecastEvaluationStore = FileForecastEvaluationRepository(
        java.io.File(context.filesDir, "forecast-evaluations")
    )
    // G3 Top-10 forecasts have their own typed pre-draw receipt; their outcome
    // is written to the shared ForecastEvaluationStore above, never a second journal.
    val g3TopTenForecastRepository: ThreeDigitTopTenForecastStore = FileThreeDigitTopTenForecastRepository(
        java.io.File(context.filesDir, "g3-top10-forecast-receipts")
    )
    val evaluateG3TopTenForecast = EvaluateThreeDigitTopTenForecastUseCase(
        g3TopTenForecastRepository,
        forecastEvaluationRepository,
        canonicalDrawHistoryRepository
    )
    // Predeclared G3 method families are stored independently from forecast/evaluation outcomes.
    // Creating a bank is an explicit manifest operation; it does not run candidates or promote a model.
    val g3CandidateBankRepository = FileThreeDigitCandidateBankRepository(
        java.io.File(context.filesDir, "g3-candidate-banks")
    )
    val createG3CandidateBank = CreateThreeDigitCandidateBankUseCase(
        g3CandidateBankRepository,
        clock
    )
    val createG3SessionCandidateBank = CreateG3SessionCandidateBankUseCase(
        createG3CandidateBank,
        clock,
        BuildConfig.SOURCE_COMMIT_SHA
    )
    val g3CandidateBankOosReportRepository = FileThreeDigitCandidateBankOosReportRepository(
        java.io.File(context.filesDir, "g3-candidate-oos-reports")
    )
    val compareAndPersistG3CandidateBankOos = CompareAndPersistThreeDigitCandidateBankOosUseCase(
        g3CandidateBankOosReportRepository
    )
    // Read-only G3 report history; this never reruns OOS or rewrites report files.
    val readG3OosReportInventory = ReadThreeDigitCandidateBankOosReportInventoryUseCase(
        g3CandidateBankOosReportRepository
    )
    // Explicit OOS runs read immutable Forecast/Evaluation journals only; they do not
    // create draws, forecasts, evaluations, alter weights or enable production training.
    val runStoredG3CandidateBankOos = RunStoredThreeDigitCandidateBankOosUseCase(
        g3CandidateBankRepository,
        g3TopTenForecastRepository,
        forecastEvaluationRepository,
        compareAndPersistG3CandidateBankOos
    )
    // Read-only inventory for the Archive screen; no receipts are created or modified.
    val readG3OosInventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
        g3CandidateBankRepository,
        g3TopTenForecastRepository,
        forecastEvaluationRepository
    )
    // Post-result OOS dispatch; only complete, unambiguous v2 session banks can run.
    val runReadyG3CandidateBankOos = RunReadyG3CandidateBankOosUseCase(
        g3CandidateBankRepository,
        { readG3OosInventory.execute() },
        G3CandidateBankOosRunner { request -> runStoredG3CandidateBankOos.execute(request) }
    )
    // P6 aggregate Champion–Challenger reports are stored separately from per-target
    // Evaluation receipts; this journal is passive until a validated comparison is supplied.
    val p6PairedReportRepository = FileP6PairedChampionChallengerReportRepository(
        java.io.File(context.filesDir, "p6-paired-champion-reports")
    )
    val compareAndPersistP6PairedChampionChallenger =
        CompareAndPersistP6PairedChampionChallengerUseCase(
            P6PairedChampionChallengerComparisonUseCase(),
            p6PairedReportRepository
        )
    // Read-only Archive inventory; no comparison is executed and no report is mutated.
    val readP6PairedReportInventory = ReadP6PairedReportInventoryUseCase(
        p6PairedReportRepository
    )
    val inspectP6PairedTrackInventory = InspectP6PairedTrackInventoryUseCase(
        forecastReceiptRepository,
        forecastEvaluationRepository
    )
    // Runs only after explicit user selection of a Champion and predeclared Challenger family.
    val runStoredP6PairedChampionChallenger = RunStoredP6PairedOosComparisonUseCase(
        inspectP6PairedTrackInventory,
        compareAndPersistP6PairedChampionChallenger
    )
    // Read-only, predeclared-evidence rotation recommendation; never starts training or promotion.
    val planP6ShadowChallengerRotation = PlanP6ShadowChallengerRotationUseCase()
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
    val auditCanonicalHistoryCoverage = AuditCanonicalHistoryCoverageUseCase(
        readCanonicalPoolHistory,
        clock
    )
    // P6 reconciles matured forecasts into the one shared Evaluation journal; no draw writes or training.
    val evaluateMaturedForecastReceipts = EvaluateMaturedForecastReceiptsUseCase(
        forecastReceiptRepository,
        forecastEvaluationRepository,
        readCanonicalPoolHistory
    )
    val readCanonicalPairwiseOverlapHistory = ReadCanonicalPairwiseOverlapHistoryUseCase(
        canonicalDrawHistoryRepository
    )
    val datasetSnapshotRepository = FileDatasetSnapshotRepository(
        java.io.File(context.filesDir, "dataset-snapshots")
    )
    // Passive pre-draw freeze boundary for the isolated G3 Top-10 SHADOW tracks.
    val freezeG3TopTenForecast = FreezeThreeDigitTopTenForecastUseCase(
        datasetSnapshotRepository,
        g3TopTenForecastRepository
    )
    val createDatasetSnapshot = CreateDatasetSnapshotUseCase(
        canonicalDrawHistoryRepository,
        immutableEvidenceRepository,
        datasetSnapshotRepository,
        readCanonicalPoolHistory,
        globalSupervisor
    )
    // Explicit G2 diagnostic path: verified snapshot -> unchanged six-number SHADOW scorer.
    val runSixNumberShadowDiagnostic = RunSixNumberShadowDiagnosticUseCase(createDatasetSnapshot)
    val freezeG3CandidateBankForecasts = FreezeG3CandidateBankSessionForecastsUseCase(
        g3CandidateBankRepository,
        createDatasetSnapshot,
        datasetSnapshotRepository,
        immutableEvidenceRepository,
        g3TopTenForecastRepository,
        freezeG3TopTenForecast,
        clock
    )
    val evaluateG3CandidateBankForecasts = EvaluateG3CandidateBankSessionForecastsUseCase(
        g3CandidateBankRepository,
        g3TopTenForecastRepository,
        forecastEvaluationRepository,
        canonicalDrawHistoryRepository,
        evaluateG3TopTenForecast,
        clock
    )
    val requestG3SessionForecast = RequestG3SessionForecastUseCase(
        createG3SessionCandidateBank,
        freezeG3CandidateBankForecasts,
        g3CandidateBankRepository,
        g3TopTenForecastRepository,
        clock
    )
    // Semantic catalogs are persisted independently from generated feature vectors.
    val featureSemanticCatalogRepository = FileFeatureSemanticCatalogRepository(
        java.io.File(context.filesDir, "feature-catalog")
    )
    // Catalog generation and persistence are deferred to the explicit P3 inventory action.
    // App startup performs no large catalog allocation or filesystem writes.
    val seedStandardFeatureCatalogs = SeedStandardFeatureCatalogsUseCase(
        catalogStore = featureSemanticCatalogRepository,
        catalogs = { StandardFeatureModelCatalogRegistry.models }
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
    // G2 SHADOW tickets are frozen into the shared P5 immutable receipt journal.
    val freezeSixNumberShadowForecast = FreezeSixNumberShadowForecastUseCase(
        freezeForecastReceipt
    )
    // LOTTO 5/35 reuses the existing online-logistic method with independent MAIN/BONUS channels.
    val runLottoFiveThirtyFiveShadowDiagnostic = RunLottoFiveThirtyFiveShadowDiagnosticUseCase(
        createDatasetSnapshot
    )
    val freezeLottoFiveThirtyFiveShadowForecast = FreezeLottoFiveThirtyFiveShadowForecastUseCase(
        freezeForecastReceipt
    )
    val deterministicFeatureDatasetBuilder = DeterministicFeatureDatasetBuilder(
        LOTOSITime.zoneId
    )
    // This workflow remains fail-closed until the corresponding DRAFT catalog is reviewed
    // and explicit approval evidence is supplied for the requested model stream.
    val buildPersistFeatureDataset = BuildPersistFeatureDatasetUseCase(
        datasetSnapshotRepository,
        deterministicFeatureDatasetBuilder,
        createValidatedFeatureArtifact,
        readValidatedFeatureDataset
    )
    // Automatic Feature Dataset preparation is driven only by the fixed 161 natural
    // provider Draw-ID input gate. Calendar-day coverage never substitutes for Draw IDs.
    // It preserves DRAFT metadata and immutable artifact lineage; duplicate builds are skipped.
    val prepareAutomaticFeatureDatasets = PrepareAutomaticFeatureDatasetsUseCase(
        snapshotCreator = createDatasetSnapshot,
        buildPersistFeatureDataset = buildPersistFeatureDataset,
        artifactStore = featureArtifactRepository,
        featureDatasetReader = readValidatedFeatureDataset
    )
    val createSnapshotAndBuildFeatureDataset = CreateSnapshotAndBuildFeatureDatasetUseCase(
        createDatasetSnapshot,
        buildPersistFeatureDataset
    )
    // Deterministic formula implementations are registered for audit and replay.
    // They do not self-approve DRAFT catalogs and therefore cannot open production builds.
    private val registeredFeatureCalculators: List<FeatureValueCalculator> =
        StandardFeatureModelCatalogRegistry.calculators
    val inspectFeatureStoreInventory = InspectFeatureStoreInventoryUseCase(
        catalogStore = featureSemanticCatalogRepository,
        artifactStore = featureArtifactRepository,
        snapshotStore = datasetSnapshotRepository,
        featureDatasetReader = readValidatedFeatureDataset,
        calculators = registeredFeatureCalculators,
        knownSchemasProvider = { StandardFeatureModelCatalogRegistry.models.map { it.schema } }
    )
    // Read-only feedback projection over existing Forecast/Evaluation journals and canonical TRUE history.
    // Deterministic, read-only attribution replays only the exact frozen Snapshot and registered SHADOW engine.
    val buildForecastFeedbackAttribution = BuildForecastFeedbackAttributionUseCase(datasetSnapshotRepository)
    val inspectFeedbackReplayDataset = InspectFeedbackReplayDatasetUseCase(
        forecastStore = forecastReceiptRepository,
        g3ForecastStore = g3TopTenForecastRepository,
        evaluationStore = forecastEvaluationRepository,
        canonicalHistory = canonicalDrawHistoryRepository,
        feedbackAttributionBuilder = buildForecastFeedbackAttribution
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
    // One app-scoped admission service is shared by canonical-pool admission and neural training.
    // Both consumers use the same immutable evidence store and policy; do not instantiate a second gate.
    val evaluateStoredTrainingAdmission = EvaluateStoredTrainingAdmissionUseCase(
        immutableEvidenceRepository
    )
    // Deliberately disabled until a separately audited production trainer is connected.
    val admittedNeuralTrainingPipeline = AdmittedNeuralTrainingPipeline(
        admission = evaluateStoredTrainingAdmission,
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
    val createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
        evaluateStoredTrainingAdmission
    )
    // Provider-scoped raw intake is independent from the strict parser/quorum pipeline.
    // It accepts only HTTPS hosts belonging to one of the three approved sources and
    // persists provenance-complete UNPARSED captures; it never writes Canonical History.
    val rawWebsiteCaptureClient = RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)
    val primarySourceHttpClient = ApprovedPrimarySourceHttpClient()
    val primarySourceHtmlParser = PrimarySourceHtmlParser()
    val rawWebsiteCaptureInventory = RawWebsiteCaptureInventory(
        store = rawWebsiteCaptureRepository,
        parser = primarySourceHtmlParser
    )
    val primarySourceAdapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
        HttpPrimarySourceAdapter(source, primarySourceHttpClient, primarySourceHtmlParser, evidenceStore = immutableEvidenceRepository)
    }
    val manualRefreshCoordinator = ManualRefreshCoordinator(
        adapters = primarySourceAdapters,
        evidenceStore = immutableEvidenceRepository,
        createVerifiedPoolRecord = createVerifiedPoolRecord,
        historyRepository = canonicalDrawHistoryRepository,
        reconciliationAuditStore = canonicalDrawHistoryRepository
    )
    // One app-scoped updater serializes all six sessions across ViewModel recreation.
    // Bulk acquisition fills the local raw-evidence reservoir before the
    // unchanged exact 2-of-3 gate admits rows into Canonical History.
    val updateAllGamesCoordinator = BulkSourceReservoirCoordinator(
        getProductCatalog = getProductCatalog,
        httpFetcher = primarySourceHttpClient,
        rawCaptureClient = rawWebsiteCaptureClient,
        parser = primarySourceHtmlParser,
        evidenceStore = immutableEvidenceRepository,
        manualRefresh = manualRefreshCoordinator,
        historyReader = canonicalDrawHistoryRepository,
        clock = clock,
        maxRecordsPerProduct = 200,
        // Bulk intake batches all Canonical/evidence writes and requests one sync
        // after the complete run, rather than replacing WorkManager work per draw.
        onDataChanged = {
            com.lotosi.app.data.LOTOSIDeviceSyncScheduler.syncNow(context.applicationContext)
        },
        sourceIndexPollingGate = sourceIndexPollingGate,
        exactDrawLookupGate = exactDrawLookupGate
    )
}
