package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.data.UpdateAllGamesRunner
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.BuildP9NeuralTrainingAuditReportUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.ReadCanonicalPairwiseOverlapHistoryUseCase
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosInventoryUseCase
import com.lotosi.app.domain.RunStoredThreeDigitCandidateBankOosUseCase
import com.lotosi.app.domain.ReadP6PairedReportInventoryUseCase
import com.lotosi.app.domain.InspectP6PairedTrackInventoryUseCase
import com.lotosi.app.domain.RunStoredP6PairedOosComparisonUseCase
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosReportInventoryUseCase
import com.lotosi.app.domain.CreateG3SessionCandidateBankUseCase
import com.lotosi.app.domain.FreezeG3CandidateBankSessionForecastsUseCase
import com.lotosi.app.domain.RunSixNumberShadowDiagnosticUseCase
import com.lotosi.app.domain.FreezeSixNumberShadowForecastUseCase
import com.lotosi.app.domain.EvaluateMaturedForecastReceiptsUseCase
import com.lotosi.app.domain.InspectFeatureStoreInventoryUseCase
import com.lotosi.app.domain.SeedStandardFeatureCatalogsUseCase
import com.lotosi.app.domain.InspectFeedbackReplayDatasetUseCase
import com.lotosi.app.domain.RequestG3SessionForecastUseCase
import com.lotosi.app.domain.AuditCanonicalHistoryCoverageUseCase
import com.lotosi.app.domain.PrepareAutomaticFeatureDatasetsUseCase
import com.lotosi.app.domain.RunLottoFiveThirtyFiveShadowDiagnosticUseCase
import com.lotosi.app.domain.FreezeLottoFiveThirtyFiveShadowForecastUseCase
import com.lotosi.app.domain.LOTOSITime
import java.time.Clock

class DashboardViewModelFactory(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val updateAllGamesRunner: UpdateAllGamesRunner,
    private val getDashboardArchiveOverview: GetDashboardArchiveOverviewUseCase,
    private val clock: Clock = LOTOSITime.systemClock(),
    private val readCanonicalPairwiseOverlapHistory: ReadCanonicalPairwiseOverlapHistoryUseCase? = null,
    private val buildP9NeuralTrainingAuditReport: BuildP9NeuralTrainingAuditReportUseCase? = null,
    private val backupCoordinator: LOTOSIBackupCoordinator? = null,
    private val backupRestoreCoordinator: LOTOSIBackupRestoreCoordinator? = null,
    private val readG3OosInventory: ReadThreeDigitCandidateBankOosInventoryUseCase? = null,
    private val runStoredG3OosUseCase: RunStoredThreeDigitCandidateBankOosUseCase? = null,
    private val readP6PairedReportInventory: ReadP6PairedReportInventoryUseCase? = null,
    private val readG3OosReportInventory: ReadThreeDigitCandidateBankOosReportInventoryUseCase? = null,
    private val createG3SessionCandidateBank: CreateG3SessionCandidateBankUseCase? = null,
    private val freezeG3CandidateBankForecasts: FreezeG3CandidateBankSessionForecastsUseCase? = null,
    private val runSixNumberShadowDiagnosticUseCase: RunSixNumberShadowDiagnosticUseCase? = null,
    private val inspectFeatureStoreInventoryUseCase: InspectFeatureStoreInventoryUseCase? = null,
    private val inspectFeedbackReplayDatasetUseCase: InspectFeedbackReplayDatasetUseCase? = null,
    private val seedStandardFeatureCatalogsUseCase: SeedStandardFeatureCatalogsUseCase? = null,
    private val freezeSixNumberShadowForecastUseCase: FreezeSixNumberShadowForecastUseCase? = null,
    private val evaluateMaturedForecastReceiptsUseCase: EvaluateMaturedForecastReceiptsUseCase? = null,
    private val inspectP6PairedTrackInventoryUseCase: InspectP6PairedTrackInventoryUseCase? = null,
    private val runStoredP6PairedOosComparisonUseCase: RunStoredP6PairedOosComparisonUseCase? = null,
    private val requestG3SessionForecastUseCase: RequestG3SessionForecastUseCase? = null,
    private val auditCanonicalHistoryCoverageUseCase: AuditCanonicalHistoryCoverageUseCase? = null,
    private val runLottoFiveThirtyFiveShadowDiagnosticUseCase: RunLottoFiveThirtyFiveShadowDiagnosticUseCase? = null,
    private val freezeLottoFiveThirtyFiveShadowForecastUseCase: FreezeLottoFiveThirtyFiveShadowForecastUseCase? = null,
    private val rawWebsiteCaptureInventory: com.lotosi.app.data.RawWebsiteCaptureInventory? = null,
    private val prepareAutomaticFeatureDatasetsUseCase: PrepareAutomaticFeatureDatasetsUseCase? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
            "Unsupported ViewModel: " + modelClass.name
        }
        return DashboardViewModel(
            getProductCatalog,
            updateAllGamesRunner,
            getDashboardArchiveOverview,
            clock,
            readCanonicalPairwiseOverlapHistory,
            buildP9NeuralTrainingAuditReport,
            backupCoordinator,
            backupRestoreCoordinator,
            readG3OosInventory,
            runStoredG3OosUseCase,
            readP6PairedReportInventory,
            readG3OosReportInventory,
            createG3SessionCandidateBank,
            freezeG3CandidateBankForecasts,
            runSixNumberShadowDiagnosticUseCase,
            inspectFeatureStoreInventoryUseCase,
            inspectFeedbackReplayDatasetUseCase,
            seedStandardFeatureCatalogsUseCase,
            freezeSixNumberShadowForecastUseCase,
            evaluateMaturedForecastReceiptsUseCase,
            inspectP6PairedTrackInventoryUseCase,
            runStoredP6PairedOosComparisonUseCase,
            requestG3SessionForecastUseCase,
            auditCanonicalHistoryCoverageUseCase,
            runLottoFiveThirtyFiveShadowDiagnosticUseCase,
            freezeLottoFiveThirtyFiveShadowForecastUseCase,
            rawWebsiteCaptureInventory,
            prepareAutomaticFeatureDatasetsUseCase
        ) as T
    }
}
