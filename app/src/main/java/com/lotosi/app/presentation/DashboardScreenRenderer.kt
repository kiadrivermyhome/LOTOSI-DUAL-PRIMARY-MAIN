package com.lotosi.app.presentation

import android.content.Context
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.util.TypedValue
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.ThreeDigitTopTenForecastScope
import com.lotosi.app.domain.TrainingHistoryWindowPolicy

/**
 * Quotes CSV cells and neutralizes spreadsheet formula prefixes from externally
 * sourced identifiers/text. Quoting alone does not prevent formula execution.
 */
internal fun encodePairwiseCsvCell(value: String): String {
    val firstRelevant = value.firstOrNull { !it.isWhitespace() }
    val formulaPrefix = firstRelevant == '=' || firstRelevant == '+' ||
        firstRelevant == '-' || firstRelevant == '@' ||
        firstRelevant == '\t' || firstRelevant == '\r' || firstRelevant == '\n'
    val safeValue = if (formulaPrefix) "'$value" else value
    return "\"${safeValue.replace("\"", "\"\"")}\""
}

/**
 * One trend point per complete second-draw identity. Lotto 5/35 can have
 * two sessions on the same date; drawId alone is not a unique identity.
 */
internal data class PairwiseTrendPoint(
    val drawId: String,
    val drawSlot: String,
    val drawAtEpochMs: Long,
    val a: Float,
    val b: Float,
    val c: Float
)

internal fun buildPairwiseTrendPoints(
    pairs: List<PairwiseOverlapPairUiState>
): List<PairwiseTrendPoint> {
    return pairs
        .filter { it.category == "A" || it.category == "B" || it.category == "C" }
        .groupBy { Triple(it.secondDrawId, it.secondDrawSlot, it.secondDrawAtEpochMs) }
        .map { (identity, rows) ->
            val denominator = rows.size.toFloat()
            fun percentage(category: String): Float =
                rows.count { it.category == category } * 100f / denominator

            PairwiseTrendPoint(
                drawId = identity.first,
                drawSlot = identity.second,
                drawAtEpochMs = identity.third,
                a = percentage("A"),
                b = percentage("B"),
                c = percentage("C")
            )
        }
        .sortedWith(
            compareBy<PairwiseTrendPoint> { it.drawAtEpochMs }
                .thenBy { it.drawSlot }
                .thenBy { it.drawId }
        )
}

/**
 * Orders pairwise results by the target draw newest-first. Source-draw time
 * provides a deterministic tie-break when several comparisons share a target.
 */
internal fun sortPairwiseResultsNewestFirst(
    pairs: List<PairwiseOverlapPairUiState>
): List<PairwiseOverlapPairUiState> = pairs.sortedWith(
    compareByDescending<PairwiseOverlapPairUiState> { it.secondDrawAtEpochMs }
        .thenByDescending { it.secondDrawSlot }
        .thenByDescending { it.secondDrawId }
        .thenByDescending { it.firstDrawAtEpochMs }
        .thenByDescending { it.firstDrawId }
        .thenBy { it.category }
)

/**
 * Deep Navy / Sapphire dashboard shell.
 * All displayed values come from DashboardUiState; this class performs no I/O.
 */
internal class DashboardScreenRenderer(
    private val context: Context,
    private val onUpdateAll: () -> Unit,
    private val onRefreshArchive: () -> Unit,
    private val onCreateBackup: () -> Unit,
    private val onRestoreBackup: () -> Unit,
    private val onAnalyzePairwiseOverlap: () -> Unit,
    private val onAuditNeuralTraining: () -> Unit,
    private val onRunStoredG3Oos: (String, String) -> Unit,
    private val onCreateG3CandidateBank: (String, ThreeDigitTopTenForecastScope, LocalDate, LocalDate) -> Unit = { _, _, _, _ -> },
    private val onFreezeG3Forecasts: (String) -> Unit = {},
    private val onRequestForecast: (String, String) -> Unit = { _, _ -> },
    private val onRequestLottoForecast: (String) -> Unit = {},
    private val onAuditFeatureStore: () -> Unit = {},
    private val onInspectFeedbackReplayDataset: () -> Unit = {},
    private val onRunP6PairedComparison: (String, List<String>) -> Unit = { _, _ -> },
    private val onRequestG3Forecast: (String, ThreeDigitTopTenForecastScope) -> Unit = { _, _ -> },
    private val onAuditCanonicalHistoryCoverage: () -> Unit = {},
    private val onExportPairwiseCsv: (String) -> Unit = {},
    private val onInspectBackupFile: () -> Unit = {},
    private val githubSyncConfigured: Boolean = false,
    private val githubSyncAuthorized: Boolean = false,
    private val onConnectGitHubSync: () -> Unit = {},
    private val onAuditRawWebsiteCaptureInventory: () -> Unit = {}
) {
    private enum class Destination { HOME, ARCHIVE, STATISTICS, REPORTS, SETTINGS }

    private var selectedPairCategory: String = "ALL"
    private var pairwiseFromDate: LocalDate? = null
    private var pairwiseToDate: LocalDate? = null
    private var pairwisePage: Int = 0
    private val pairwisePageSize = 50
    private val lotosiZone: ZoneId = LOTOSITime.zoneId
    private val pairwiseDateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    // All destinations share the approved LOTOSI v1.0.2 design tokens.
    private val backgroundColor = LOTOSIUiTheme.background
    private val headerColor = LOTOSIUiTheme.header
    private val surfaceColor = LOTOSIUiTheme.surface
    private val elevatedColor = LOTOSIUiTheme.elevated
    private val sapphireColor = LOTOSIUiTheme.sapphire
    private val cyanColor = LOTOSIUiTheme.cyan
    private val primaryTextColor = LOTOSIUiTheme.textPrimary
    private val secondaryTextColor = LOTOSIUiTheme.textSecondary
    private val mutedTextColor = LOTOSIUiTheme.textMuted
    private val borderColor = LOTOSIUiTheme.border
    private val successColor = LOTOSIUiTheme.success
    private val warningColor = LOTOSIUiTheme.warning
    private val errorColor = LOTOSIUiTheme.error
    private val groupAColor = LOTOSIUiTheme.groupA
    private val groupBColor = LOTOSIUiTheme.groupB
    private val groupCColor = LOTOSIUiTheme.groupC

    private var state = DashboardUiState()
    private var destination = Destination.HOME

    val root: LinearLayout
    private val scrollView: ScrollView
    private val content: LinearLayout
    private val homeNavigation: TextView
    private val archiveNavigation: TextView
    private val statisticsNavigation: TextView
    private val reportsNavigation: TextView
    private val settingsNavigation: TextView
    private var selectedStatisticsProductId: String? = null
    private var githubDataPoolSyncStatus: String = "Chưa có yêu cầu đồng bộ Data Pool."

    /** Refreshes the visible GitHub Data Pool worker state without performing I/O. */
    fun updateGitHubDataPoolSyncStatus(message: String) {
        if (githubDataPoolSyncStatus == message) return
        githubDataPoolSyncStatus = message
        // A WorkManager transition must not rebuild the Archive/Statistics/
        // Reports view. Those screens can contain large inventories; refresh
        // only when Settings is actually visible to avoid unnecessary UI work.
        if (destination == Destination.SETTINGS) {
            render(state, preserveScroll = true)
        }
    }

    init {
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                LOTOSIUiTheme.screenGradient
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(createHeader())

        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(20))
        }
        scrollView = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                content,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(
            scrollView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val navigation = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(6), dp(5), dp(6))
            background = roundedDrawable(headerColor, borderColor, 18)
        }
        homeNavigation = navigationItem("⌂", "TRANG CHỦ")
        archiveNavigation = navigationItem("▤", "KHO DỮ LIỆU")
        statisticsNavigation = navigationItem("▥", "THỐNG KÊ")
        reportsNavigation = navigationItem("▧", "BÁO CÁO")
        settingsNavigation = navigationItem("⚙", "CÀI ĐẶT")
        homeNavigation.setOnClickListener { navigate(Destination.HOME) }
        archiveNavigation.setOnClickListener { navigate(Destination.ARCHIVE) }
        statisticsNavigation.setOnClickListener { navigate(Destination.STATISTICS) }
        reportsNavigation.setOnClickListener { navigate(Destination.REPORTS) }
        settingsNavigation.setOnClickListener { navigate(Destination.SETTINGS) }
        listOf(homeNavigation, archiveNavigation, statisticsNavigation, reportsNavigation, settingsNavigation)
            .forEach { item ->
                navigation.addView(item, LinearLayout.LayoutParams(0, dp(58), 1f))
            }
        root.addView(
            navigation,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), dp(4), dp(8), dp(10)) }
        )
        render(state, preserveScroll = false)
    }

    fun render(newState: DashboardUiState) {
        val shouldRedraw = when (destination) {
            Destination.ARCHIVE ->
                state.archive != newState.archive ||
                    state.canonicalHistoryCoverage != newState.canonicalHistoryCoverage ||
                    state.rawWebsiteCaptureInventory != newState.rawWebsiteCaptureInventory ||
                    state.pairwiseOverlap != newState.pairwiseOverlap ||
                    state.neuralAudit != newState.neuralAudit ||
                    state.g3OosInventory != newState.g3OosInventory ||
                    state.g3OosRun != newState.g3OosRun ||
                    state.g3OosReports != newState.g3OosReports ||
                    state.p6PairedReports != newState.p6PairedReports ||
                    state.p6PairedTracks != newState.p6PairedTracks ||
                    state.featureStoreInventory != newState.featureStoreInventory ||
                    state.feedbackReplayDataset != newState.feedbackReplayDataset ||
                    state.modelRegistryStreams != newState.modelRegistryStreams ||
                    state.g3WorkflowMessage != newState.g3WorkflowMessage ||
                    state.g3WorkflowRunning != newState.g3WorkflowRunning
            Destination.STATISTICS ->
                state.pairwiseOverlap != newState.pairwiseOverlap ||
                    state.archive.recentRecords != newState.archive.recentRecords
            Destination.SETTINGS -> state.archive != newState.archive
            // Home and Reports currently combine several live projections. Keep
            // their full-state invalidation until their render dependencies are
            // separated into explicit, tested projections.
            Destination.HOME, Destination.REPORTS -> state != newState
        }
        state = newState
        if (shouldRedraw) {
            render(state, preserveScroll = true)
        }
    }

    private fun navigate(next: Destination) {
        if (destination == next) return
        destination = next
        render(state, preserveScroll = false)
    }

    private fun render(current: DashboardUiState, preserveScroll: Boolean) {
        val previousScroll = if (preserveScroll) scrollView.scrollY else 0
        content.removeAllViews()
        when (destination) {
            Destination.HOME -> renderHome(current)
            Destination.ARCHIVE -> renderArchive(
                current.archive,
                current.canonicalHistoryCoverage,
                current.rawWebsiteCaptureInventory,
                current.pairwiseOverlap,
                current.neuralAudit,
                current.g3OosInventory,
                current.g3OosRun,
                current.g3OosReports,
                current.p6PairedReports,
                current.p6PairedTracks,
                current.featureStoreInventory,
                current.feedbackReplayDataset,
                current.modelRegistryStreams,
                current.g3WorkflowMessage,
                current.g3WorkflowRunning
            )
            Destination.STATISTICS -> renderStatistics(current.pairwiseOverlap, current.archive.recentRecords)
            Destination.REPORTS -> renderReports(current)
            Destination.SETTINGS -> renderSettings(current.archive, githubDataPoolSyncStatus)
        }
        updateNavigationAppearance()
        content.post {
            val maximum = (content.height - scrollView.height).coerceAtLeast(0)
            scrollView.scrollTo(0, previousScroll.coerceAtMost(maximum))
        }
    }

    private fun createHeader(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(22), dp(22), dp(18))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            LOTOSIUiTheme.headerGradient
        )

        val brandRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = TextView(context).apply {
            text = "L"
            textSize = 25f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, cyanColor, 16)
        }
        brandRow.addView(mark, LinearLayout.LayoutParams(dp(48), dp(48)))

        val brandText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brandText.addView(styledText("LOTOSI v1.0.2", 25f, primaryTextColor, true))
        brandText.addView(styledText("DỰ BÁO · PHÂN TÍCH AI", 11f, cyanColor, true))
        brandRow.addView(
            brandText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val verificationPill = TextView(context).apply {
            text = "QUORUM\n2 / 4"
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(cyanColor)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedDrawable(surfaceColor, borderColor, 14)
        }
        brandRow.addView(
            verificationPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        )
        addView(brandRow)
        addView(
            styledText(
                "Đối chiếu nguồn · Lưu trữ lịch sử · Kiểm soát dữ liệu",
                12f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )
    }

    private fun renderHome(current: DashboardUiState) {
        addPageHeading("TRANG CHỦ", "Theo dõi đồng bộ và trạng thái của từng phiên quay.")

        val productCount = current.products.map { it.productId }.distinct().size
        val sessionCount = current.products.size
        val summaryCard = card()
        summaryCard.addView(styledText("ĐỒNG BỘ DỮ LIỆU", 12f, cyanColor, true))
        summaryCard.addView(
            styledText(
                "Một thao tác cập nhật cho toàn bộ sản phẩm và phiên quay.",
                18f,
                primaryTextColor,
                true
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        val facts = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
        }
        facts.addView(factPill("$productCount SẢN PHẨM"), weightedLayout())
        facts.addView(
            factPill("$sessionCount PHIÊN QUAY"),
            weightedLayout().apply { marginStart = dp(6) }
        )
        facts.addView(
            factPill("QUORUM 2/4"),
            weightedLayout().apply { marginStart = dp(6) }
        )
        summaryCard.addView(facts)

        val update = current.updateAll
        val progressTitle = when {
            update.isRunning -> "ĐANG CẬP NHẬT"
            update.startedAt != null -> "LẦN CẬP NHẬT GẦN NHẤT"
            else -> "TIẾN ĐỘ TRONG PHIÊN ỨNG DỤNG NÀY"
        }
        summaryCard.addView(styledText(progressTitle, 11f, secondaryTextColor, true))
        summaryCard.addView(
            styledText(
                "${update.completedSlots.coerceIn(0, update.totalSlots.coerceAtLeast(1))} / ${update.totalSlots} phiên",
                15f,
                primaryTextColor,
                true
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )

        val progress = ProgressBar(
            context,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = update.totalSlots.coerceAtLeast(1)
            this.progress = update.completedSlots.coerceIn(0, max)
            progressTintList = ColorStateList.valueOf(cyanColor)
            progressBackgroundTintList = ColorStateList.valueOf(borderColor)
        }
        summaryCard.addView(
            progress,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(7)
            ).apply {
                topMargin = dp(9)
                bottomMargin = dp(11)
            }
        )
        summaryCard.addView(styledText(update.summary, 12f, primaryTextColor))
        val storedCountLabel = when {
            current.archive.isLoading -> "TỔNG BẢN GHI CANONICAL TRONG SQLITE: ĐANG ĐỐI CHIẾU..."
            current.archive.error != null -> "TỔNG BẢN GHI CANONICAL TRONG SQLITE: CHƯA ĐỌC ĐƯỢC"
            else -> "TỔNG BẢN GHI CANONICAL ĐÃ LƯU TRONG SQLITE: ${current.archive.totalRecords}"
        }
        summaryCard.addView(styledText(
            storedCountLabel,
            11f,
            if (current.archive.error == null) cyanColor else errorColor,
            true
        ))
        update.currentSlotLabel?.let {
            summaryCard.addView(styledText("ĐANG XỬ LÝ: $it", 12f, cyanColor, true))
        }
        update.startedAt?.let {
            summaryCard.addView(styledText("BẮT ĐẦU: $it", 11f, secondaryTextColor))
        }
        update.completedAt?.let {
            summaryCard.addView(styledText("KẾT THÚC: $it", 11f, secondaryTextColor))
        }

        val updateButton = Button(context).apply {
            text = if (update.isRunning) {
                "ĐANG CẬP NHẬT ${update.completedSlots}/${update.totalSlots} PHIÊN..."
            } else {
                "CẬP NHẬT TẤT CẢ TRÒ CHƠI"
            }
            isEnabled = !update.isRunning
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = if (update.isRunning) {
                roundedDrawable(elevatedColor, borderColor, 16)
            } else {
                roundedGradientDrawable(
                    LOTOSIUiTheme.primaryActionGradient,
                    cyanColor,
                    LOTOSIUiTheme.PRIMARY_BUTTON_RADIUS_DP
                )
            }
            minHeight = dp(54)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { onUpdateAll() }
        }
        summaryCard.addView(
            updateButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        )
        summaryCard.addView(
            styledText(
                "Kết quả chỉ được ghi vào lịch sử khi đúng danh tính kỳ quay và vượt qua đối chiếu 2/4. Kỳ chưa công bố, thiếu nguồn hoặc mâu thuẫn không được tự động ghi.",
                11f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )
        addCard(summaryCard)


        addSectionHeading(
            "G2 SHADOW · MEGA 6/45 & POWER 6/55",
            "Chỉ Mega 6/45 và Power 6/55 có G2 SHADOW engine. Mỗi lần bấm khóa kỳ kế tiếp tại thời điểm yêu cầu; nếu xử lý vượt giờ quay thì từ chối, không tự chuyển kỳ."
        )
        val sixNumberShadowCard = card()
        sixNumberShadowCard.addView(
            styledText(
                "G2 SHADOW · VÉ NÓNG/LẠNH TRỘN THEO ĐIỂM",
                11f,
                warningColor,
                true
            )
        )
        listOf(LotteryProduct.MEGA_6_45, LotteryProduct.POWER_6_55).forEach { product ->
            val runButton = Button(context).apply {
                text = if (current.sixNumberShadow.isRunning &&
                    current.sixNumberShadow.productId == product.productId
                ) {
                    "ĐANG XỬ LÝ ${product.displayName.uppercase(Locale.ROOT)}..."
                } else {
                    "YÊU CẦU DỰ BÁO · ${product.displayName.uppercase(Locale.ROOT)} (SHADOW)"
                }
                val slot = product.drawSlots.singleOrNull()
                isEnabled = !current.sixNumberShadow.isRunning && slot != null
                isAllCaps = false
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(primaryTextColor)
                background = roundedDrawable(
                    if (isEnabled) sapphireColor else elevatedColor,
                    if (isEnabled) cyanColor else borderColor,
                    13
                )
                minHeight = dp(46)
                setOnClickListener {
                    slot?.let { onRequestForecast(product.productId, it.slotId) }
                }
            }
            sixNumberShadowCard.addView(
                runButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )
        }
        val shadow = current.sixNumberShadow
        when {
            shadow.isRunning -> sixNumberShadowCard.addView(
                styledText(
                    "ĐANG TẠO SNAPSHOT VÀ CHẤM ĐIỂM... TARGET ĐÃ KHÓA: ${shadow.forecastTargetDate} · ${shadow.forecastTargetSlot} · ${shadow.forecastTargetDrawAt}",
                    11f,
                    warningColor,
                    true
                )
            )
            shadow.error != null -> {
                shadow.forecastTargetDate?.let {
                    sixNumberShadowCard.addView(
                        styledText(
                            "TARGET ĐÃ KHÓA: " + it + " · " +
                                shadow.forecastTargetSlot + " · " + shadow.forecastTargetDrawAt,
                            10f,
                            warningColor,
                            true
                        )
                    )
                }
                sixNumberShadowCard.addView(
                    styledText("SHADOW BỊ TỪ CHỐI: ${shadow.error}", 11f, errorColor)
                )
            }
            shadow.snapshotId != null -> {
                sixNumberShadowCard.addView(
                    styledText(
                        "${shadow.productName} · ${shadow.trainingDrawCount} kỳ · ${shadow.predictorVersion}",
                        11f,
                        cyanColor,
                        true
                    )
                )
                sixNumberShadowCard.addView(
                    styledText("Snapshot: ${shadow.snapshotId.take(20)}…", 9f, mutedTextColor)
                )
                sixNumberShadowCard.addView(
                    styledText(
                        "History fingerprint: ${shadow.historyFingerprint?.take(20)}…",
                        9f,
                        mutedTextColor
                    )
                )
                sixNumberShadowCard.addView(
                    styledText("Cutoff: ${shadow.inputCutoffAt}", 9f, secondaryTextColor)
                )
                sixNumberShadowCard.addView(
                    styledText(
                        "TOP 7 THEO ĐIỂM · " + shadow.rankedNumbers.joinToString("  ") {
                            "%02d".format(Locale.ROOT, it.number)
                        },
                        12f,
                        primaryTextColor,
                        true
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                )
                shadow.forecastStatus?.let { freezeStatus ->
                    sixNumberShadowCard.addView(
                        styledText(
                            "P5 FORECAST: " + freezeStatus,
                            10f,
                            if (shadow.forecastRunId != null) successColor else warningColor,
                            true
                        ),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    )
                }
                shadow.forecastRunId?.let { runId ->
                    sixNumberShadowCard.addView(
                        styledText("RECEIPT RUN: " + runId, 9f, mutedTextColor)
                    )
                }
                shadow.forecastTargetDate?.let { targetDate ->
                    val receiptHash = shadow.forecastReceiptSha256
                    sixNumberShadowCard.addView(
                        styledText(
                            "TARGET ĐÃ KHÓA: " + targetDate + " · " +
                                shadow.forecastTargetSlot + " · " + shadow.forecastTargetDrawAt +
                                (receiptHash?.let { "\nSHA-256: " + it.take(24) + "…" } ?: ""),
                            9f,
                            secondaryTextColor
                        )
                    )
                }
                shadow.forecastError?.let { reason ->
                    sixNumberShadowCard.addView(
                        styledText("P5 FREEZE: " + reason, 10f, errorColor)
                    )
                }
                if (shadow.weightedTickets.isNotEmpty()) {
                    sixNumberShadowCard.addView(
                        styledText(
                            "PHÂN BỐ ỨNG VIÊN · NÓNG " + shadow.hotCandidateCount +
                                "  ·  TRUNG TÍNH " + shadow.neutralCandidateCount +
                                "  ·  LẠNH " + shadow.coldCandidateCount,
                            10f,
                            cyanColor,
                            true
                        ),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(10) }
                    )
                    sixNumberShadowCard.addView(
                        styledText("5 VÉ NGẪU NHIÊN CÓ TRỌNG SỐ · SÁU SỐ KHÔNG TRÙNG", 11f, warningColor, true)
                    )
                    shadow.weightedTickets.forEach { ticket ->
                        val numberText = ticket.numbers.joinToString("  ") { item ->
                            val bandLabel = when (item.heatBand) {
                                "HOT" -> "N"
                                "NEUTRAL" -> "T"
                                else -> "L"
                            }
                            "%02d(%s)".format(Locale.ROOT, item.number, bandLabel)
                        }
                        sixNumberShadowCard.addView(
                            styledText(
                                "VÉ " + ticket.ticketIndex + " · " + numberText +
                                    "\nN" + ticket.hotCount + " / T" + ticket.neutralCount +
                                    " / L" + ticket.coldCount +
                                    "  ·  Điểm tổng " + "%.4f".format(Locale.ROOT, ticket.totalModelScore),
                                12f,
                                primaryTextColor,
                                true
                            ),
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(6) }
                        )
                    }
                    sixNumberShadowCard.addView(
                        styledText(
                            "Seed: " + shadow.randomSeed + " · " + shadow.selectorVersion,
                            9f,
                            mutedTextColor
                        )
                    )
                }
                sixNumberShadowCard.addView(
                    styledText(
                        "N = nóng · T = trung tính · L = lạnh. Đây là Forecast Receipt thuộc G2 SHADOW để kiểm thử, chưa phải Champion hoặc dự báo production được phê duyệt; không có bảo đảm trúng.",
                        10f,
                        secondaryTextColor
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(7) }
                )
            }
            else -> sixNumberShadowCard.addView(
                styledText(
                    "Chưa chạy. Cần có lịch sử canonical TRUE và immutable evidence hợp lệ cho sản phẩm.",
                    10f,
                    secondaryTextColor
                )
            )
        }
        addCard(sixNumberShadowCard)

        addSectionHeading(
            "LOTTO 5/35 SHADOW · MAIN 5/35 + BONUS 1/12",
            "Dùng chung phương pháp online-logistic của MEGA/POWER. Hai kênh MAIN và BONUS có trọng số riêng; dữ liệu lấy từ ALL_SESSIONS, còn kỳ mục tiêu khóa riêng theo giờ quay."
        )
        val lottoShadowCard = card()
        lottoShadowCard.addView(
            styledText("AI_LOTTO · ALL_SESSIONS · SHADOW ONLY", 11f, warningColor, true)
        )
        LotteryProduct.LOTTO_5_35.drawSlots.forEach { slot ->
            val runButton = Button(context).apply {
                text = if (current.lottoFiveThirtyFiveShadow.isRunning &&
                    current.lottoFiveThirtyFiveShadow.targetSlot == slot.slotId
                ) {
                    "ĐANG XỬ LÝ " + slot.slotId + "..."
                } else {
                    "DỰ BÁO LOTTO 5/35 · " + slot.slotId + " (SHADOW)"
                }
                isEnabled = !current.lottoFiveThirtyFiveShadow.isRunning
                isAllCaps = false
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(primaryTextColor)
                background = roundedDrawable(
                    if (isEnabled) sapphireColor else elevatedColor,
                    if (isEnabled) cyanColor else borderColor,
                    13
                )
                minHeight = dp(44)
                setOnClickListener { onRequestLottoForecast(slot.slotId) }
            }
            lottoShadowCard.addView(
                runButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(7) }
            )
        }
        val lottoShadow = current.lottoFiveThirtyFiveShadow
        when {
            lottoShadow.isRunning -> lottoShadowCard.addView(
                styledText(
                    "ĐANG ĐỌC ALL_SESSIONS VÀ CHẤM ĐIỂM... TARGET ĐÃ KHÓA: " +
                        lottoShadow.targetDate + " · " + lottoShadow.targetSlot + " · " + lottoShadow.targetDrawAt,
                    11f,
                    warningColor,
                    true
                )
            )
            lottoShadow.error != null -> {
                lottoShadowCard.addView(
                    styledText("LOTTO SHADOW BỊ TỪ CHỐI: " + lottoShadow.error, 11f, errorColor)
                )
                lottoShadow.targetDate?.let {
                    lottoShadowCard.addView(
                        styledText(
                            "TARGET: " + it + " · " + lottoShadow.targetSlot + " · " + lottoShadow.targetDrawAt,
                            10f,
                            secondaryTextColor
                        )
                    )
                }
            }
            lottoShadow.snapshotId != null -> {
                lottoShadowCard.addView(
                    styledText(
                        lottoShadow.trainingDrawCount.toString() + " kỳ đã replay · " +
                            lottoShadow.predictorVersion,
                        11f,
                        cyanColor,
                        true
                    )
                )
                lottoShadowCard.addView(
                    styledText(
                        "Snapshot: " + lottoShadow.snapshotId.take(20) + "… · Cutoff: " +
                            lottoShadow.inputCutoffAt,
                        9f,
                        mutedTextColor
                    )
                )
                lottoShadowCard.addView(
                    styledText(
                        "TARGET ĐÃ KHÓA: " + lottoShadow.targetDate + " · " +
                            lottoShadow.targetSlot + " · " + lottoShadow.targetDrawAt,
                        10f,
                        secondaryTextColor,
                        true
                    )
                )
                lottoShadowCard.addView(
                    styledText(
                        "MAIN TOP 10 · " + lottoShadow.mainRankedNumbers.joinToString("  ") {
                            "%02d".format(Locale.ROOT, it.number)
                        },
                        12f,
                        primaryTextColor,
                        true
                    )
                )
                lottoShadowCard.addView(
                    styledText(
                        "BONUS TOP 8 · " + lottoShadow.bonusRankedNumbers.joinToString("  ") {
                            "%02d".format(Locale.ROOT, it.number)
                        },
                        11f,
                        cyanColor,
                        true
                    )
                )
                lottoShadow.forecastStatus?.let { status ->
                    lottoShadowCard.addView(
                        styledText("P5 FORECAST: " + status, 10f,
                            if (lottoShadow.forecastRunId != null) successColor else warningColor, true)
                    )
                }
                lottoShadow.forecastRunId?.let { runId ->
                    lottoShadowCard.addView(styledText("RECEIPT RUN: " + runId, 9f, mutedTextColor))
                }
                lottoShadow.forecastError?.let { reason ->
                    lottoShadowCard.addView(styledText("P5 FREEZE: " + reason, 10f, errorColor))
                }
                lottoShadow.tickets.forEach { ticket ->
                    val mainText = ticket.mainNumbers.joinToString("  ") { item ->
                        val band = when (item.heatBand) {
                            "HOT" -> "N"
                            "NEUTRAL" -> "T"
                            else -> "L"
                        }
                        "%02d(%s)".format(Locale.ROOT, item.number, band)
                    }
                    lottoShadowCard.addView(
                        styledText(
                            "VÉ " + ticket.ticketIndex + " · " + mainText +
                                "  +  BONUS " + "%02d".format(Locale.ROOT, ticket.bonusNumber) +
                                "\nMAIN " + "%.4f".format(Locale.ROOT, ticket.mainModelScore) +
                                " · BONUS " + "%.4f".format(Locale.ROOT, ticket.bonusScore) +
                                " · N/T/L " + ticket.hotCount + "/" + ticket.neutralCount + "/" + ticket.coldCount,
                            11f,
                            primaryTextColor,
                            true
                        ),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(7) }
                    )
                }
                lottoShadowCard.addView(
                    styledText(
                        "Seed: " + lottoShadow.randomSeed + " · " + lottoShadow.selectorVersion +
                            "\nMAIN và BONUS được chấm riêng; điểm Receipt chỉ dùng MAIN. Đây là SHADOW để kiểm định, chưa phải Champion/Promotion.",
                        9f,
                        secondaryTextColor
                    )
                )
                lottoShadow.forecastReceiptSha256?.let { hash ->
                    lottoShadowCard.addView(
                        styledText("Receipt SHA-256: " + hash.take(28) + "…", 9f, mutedTextColor)
                    )
                }
            }
            else -> lottoShadowCard.addView(
                styledText(
                    "Chưa chạy LOTTO 5/35 SHADOW. Chọn đúng phiên DAY_13 hoặc NIGHT_21 để khóa kỳ mục tiêu.",
                    10f,
                    secondaryTextColor
                )
            )
        }
        addCard(lottoShadowCard)

        val storedHistoryCard = card()
        storedHistoryCard.addView(styledText("LỊCH SỬ ĐÃ LƯU BỀN VỮNG", 12f, cyanColor, true))
        when {
            current.archive.isLoading -> storedHistoryCard.addView(
                styledText("ĐANG ĐỌC LẠI KHO SQLITE...", 13f, secondaryTextColor)
            )
            current.archive.error != null -> storedHistoryCard.addView(
                styledText(current.archive.error, 12f, errorColor)
            )
            else -> {
                storedHistoryCard.addView(
                    styledText(
                        "BẢN GHI CHUẨN: " + current.archive.totalRecords +
                            "  ·  EVIDENCE RECORDS: " + current.archive.evidenceRecordCount +
                            "  ·  RAW BLOBS: " + current.archive.evidenceRawBlobCount +
                            "  ·  AUDIT: " + current.archive.auditAttemptCount,
                        12f,
                        primaryTextColor,
                        true
                    )
                )
                storedHistoryCard.addView(
                    styledText("LƯU GẦN NHẤT: " + current.archive.latestSavedAt, 11f, secondaryTextColor)
                )
            }
        }
        addCard(storedHistoryCard)

        addSectionHeading(
            "SẢN PHẨM & LỊCH QUAY",
            "Mỗi phiên giữ trạng thái và kết quả xác minh riêng."
        )
        val groups = current.products.groupBy { it.productId }
        groups.values.forEach { rows -> addCard(createProductCard(rows)) }
        if (current.products.isEmpty()) {
            addCard(
                messageCard(
                    "CHƯA CÓ DANH MỤC SẢN PHẨM",
                    "Không có dữ liệu sản phẩm để hiển thị từ catalog hiện tại."
                )
            )
        }

        addSectionHeading(
            "KẾT QUẢ KỲ MỚI NHẤT",
            "Một kết quả mới nhất cho từng sản phẩm/phiên quay. Lotto 5/35 giữ riêng hai phiên 13:00 và 21:00."
        )
        val drawDateParser = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val latestByConfiguredSlot = current.products.mapNotNull { product ->
            val latest = current.archive.recentRecords
                .asSequence()
                .filter { it.productId == product.productId && it.drawSlot == product.slotId }
                .maxByOrNull { record ->
                    runCatching { LocalDate.parse(record.drawAt, drawDateParser).toEpochDay() }
                        .getOrDefault(Long.MIN_VALUE)
                }
            latest?.let { product to it }
        }
        val latestResultsCard = card()
        val latestHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(9), dp(5), dp(9))
            background = roundedGradientDrawable(
                intArrayOf(Color.rgb(0, 91, 164), Color.rgb(0, 39, 87)),
                cyanColor,
                9
            )
        }
        listOf("TRÒ CHƠI / PHIÊN", "KỲ MỚI NHẤT", "TRẠNG THÁI").forEachIndexed { index, label ->
            latestHeader.addView(
                styledText(label, 8.5f, primaryTextColor, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                },
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    listOf(1.18f, 0.92f, 0.82f)[index]
                ).apply { if (index > 0) marginStart = dp(3) }
            )
        }
        latestResultsCard.addView(latestHeader)
        if (latestByConfiguredSlot.isEmpty()) {
            latestResultsCard.addView(
                styledText(
                    "Chưa có kỳ quay canonical TRUE trong kho để hiển thị.",
                    11f,
                    secondaryTextColor
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
        } else {
            latestByConfiguredSlot.forEachIndexed { index, (product, record) ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(5), dp(10), dp(5), dp(10))
                    background = roundedDrawable(
                        if (index % 2 == 0) Color.rgb(7, 35, 72) else Color.rgb(4, 25, 55),
                        blend(borderColor, backgroundColor, 0.42f),
                        8
                    )
                }
                val gameCell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(styledText(product.name, 10f, primaryTextColor, true))
                    addView(
                        styledText(product.slotId, 8.5f, cyanColor, true),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(3) }
                    )
                }
                val drawCell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(styledText("#" + record.drawId.removePrefix("#"), 10f, primaryTextColor, true))
                    addView(
                        styledText(record.drawAt, 8.5f, secondaryTextColor),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(3) }
                    )
                }
                val statusCell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(styledText("✓ ĐÃ LƯU", 9f, successColor, true))
                    addView(
                        styledText("${record.evidenceCount}/4", 8f, mutedTextColor),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(3) }
                    )
                }
                listOf(gameCell, drawCell, statusCell).forEachIndexed { cellIndex, cell ->
                    row.addView(
                        cell,
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            listOf(1.18f, 0.92f, 0.82f)[cellIndex]
                        ).apply { if (cellIndex > 0) marginStart = dp(3) }
                    )
                }
                latestResultsCard.addView(row)
                if (index < latestByConfiguredSlot.lastIndex) latestResultsCard.addView(divider())
            }
        }
        addCard(latestResultsCard)

        val shortcut = Button(context).apply {
            text = "▥  KẾT QUẢ TRÙNG A – B – C"
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedGradientDrawable(LOTOSIUiTheme.primaryActionGradient, cyanColor, 15)
            minHeight = dp(54)
            setOnClickListener { navigate(Destination.STATISTICS) }
        }
        addCard(card().apply {
            addView(shortcut, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(styledText(
                "Phân tích số cặp đã phân loại theo nhóm 3, 4 và 5 số trùng.",
                10f,
                secondaryTextColor
            ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) })
        })
    }

    private fun createProductCard(rows: List<ProductRowUiState>): LinearLayout = card().apply {
        val first = rows.first()
        addView(styledText(first.name, 17f, primaryTextColor, true))
        rows.forEachIndexed { index, product ->
            if (index > 0) addView(divider())
            val session = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, if (index == rows.lastIndex) 0 else dp(4))
            }

            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(
                styledText(product.slotId, 12f, cyanColor, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val status = sessionStatus(product)
            top.addView(TextView(context).apply {
                text = status
                textSize = 10f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(statusColor(product))
                setPadding(dp(9), dp(6), dp(9), dp(6))
                background = roundedDrawable(
                    blend(statusColor(product), backgroundColor, 0.14f),
                    blend(statusColor(product), backgroundColor, 0.40f),
                    12
                )
            })
            session.addView(top)
            session.addView(
                styledText(product.schedule, 11f, secondaryTextColor),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(5) }
            )
            product.inspectedDate?.let {
                session.addView(styledText("NGÀY KỲ QUAY: $it", 11f, secondaryTextColor))
            }
            product.inspectedDrawId?.let {
                session.addView(styledText("MÃ KỲ: $it", 11f, secondaryTextColor))
            }
            product.reason?.let {
                session.addView(
                    styledText(it, 11f, secondaryTextColor),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5) }
                )
            }
            if (product.sourceOutcomes.isNotEmpty()) {
                session.addView(
                    styledText(
                        product.sourceOutcomes.entries.joinToString("  ·  ") { (source, outcome) ->
                            "$source: $outcome"
                        },
                        10f,
                        mutedTextColor
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5) }
                )
            }
            product.verificationSummary?.let { summary ->
                session.addView(
                    styledText(summary.toDisplayText(), 10f, cyanColor),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5) }
                )
            }
            addView(session)
        }
    }


    private fun showCreateG3CandidateBankDialog() {
        val products = listOf(LotteryProduct.MAX_3D, LotteryProduct.MAX_3D_PRO)
        val scopes = ThreeDigitTopTenForecastScope.entries
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val productSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                products.map { it.displayName }
            )
        }
        val scopeSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                scopes.map {
                    when (it) {
                        ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> "SPECIAL_ONLY · 4 phương pháp"
                        ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> "V32_ALL_PRIZES · ADAPTIVE_FINAL"
                    }
                }
            )
        }
        val startDate = EditText(context).apply {
            hint = "Ngày bắt đầu · YYYY-MM-DD"
            setSingleLine(true)
            textSize = 14f
        }
        val endDate = EditText(context).apply {
            hint = "Ngày kết thúc · YYYY-MM-DD"
            setSingleLine(true)
            textSize = 14f
        }
        panel.addView(styledText("SẢN PHẨM", 10f, mutedTextColor, true))
        panel.addView(productSpinner)
        panel.addView(styledText("PHẠM VI", 10f, mutedTextColor, true))
        panel.addView(scopeSpinner)
        panel.addView(startDate)
        panel.addView(endDate)
        panel.addView(
            styledText(
                "Ứng dụng chỉ tạo các phiên đúng lịch sản phẩm. Không nhập số dự báo hoặc tự chọn phương pháp. Bank chỉ được khai báo khi phiên đầu tiên còn ở tương lai.",
                10f,
                secondaryTextColor
            )
        )
        val dialog = AlertDialog.Builder(context)
            .setTitle("KHAI BÁO G3 CANDIDATE BANK V2")
            .setView(panel)
            .setNegativeButton("HỦY", null)
            .setPositiveButton("KHAI BÁO", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val start = runCatching { LocalDate.parse(startDate.text.toString().trim()) }.getOrNull()
                val end = runCatching { LocalDate.parse(endDate.text.toString().trim()) }.getOrNull()
                if (start == null || end == null) {
                    Toast.makeText(context, "Ngày phải theo định dạng YYYY-MM-DD.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (end.isBefore(start)) {
                    Toast.makeText(context, "Ngày kết thúc không được trước ngày bắt đầu.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                onCreateG3CandidateBank(
                    products[productSpinner.selectedItemPosition].productId,
                    scopes[scopeSpinner.selectedItemPosition],
                    start,
                    end
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showRequestG3ForecastDialog() {
        val products = listOf(LotteryProduct.MAX_3D, LotteryProduct.MAX_3D_PRO)
        val scopes = ThreeDigitTopTenForecastScope.entries
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val productSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                products.map { it.displayName }
            )
        }
        val scopeSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                scopes.map {
                    when (it) {
                        ThreeDigitTopTenForecastScope.SPECIAL_ONLY -> "SPECIAL_ONLY · 4 phương pháp"
                        ThreeDigitTopTenForecastScope.V32_ALL_PRIZES -> "V32_ALL_PRIZES · ADAPTIVE_FINAL"
                    }
                }
            )
        }
        panel.addView(styledText("SẢN PHẨM G3", 10f, mutedTextColor, true))
        panel.addView(productSpinner)
        panel.addView(styledText("PHẠM VI PREDICTOR ĐÃ ĐĂNG KÝ", 10f, mutedTextColor, true))
        panel.addView(scopeSpinner)
        panel.addView(
            styledText(
                "Một lần yêu cầu chỉ khóa đúng một phiên kế tiếp còn ở tương lai theo lịch LOTOSI và múi giờ Asia/Ho_Chi_Minh. Bank V2 chỉ chứa một session; Forecast Receipt vẫn thuộc G3 SHADOW. Không đoán draw ID/giờ thực tế, không tự tạo dự báo cho kỳ sau.",
                10f,
                secondaryTextColor
            )
        )
        val dialog = AlertDialog.Builder(context)
            .setTitle("YÊU CẦU DỰ BÁO G3 · MỘT PHIÊN")
            .setView(panel)
            .setNegativeButton("HỦY", null)
            .setPositiveButton("YÊU CẦU DỰ BÁO", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                onRequestG3Forecast(
                    products[productSpinner.selectedItemPosition].productId,
                    scopes[scopeSpinner.selectedItemPosition]
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun renderStatistics(
        overlap: PairwiseOverlapUiState,
        recentRecords: List<ArchiveRecordUiState>
    ) {
        addPageHeading(
            "THỐNG KÊ TRÙNG A – B – C",
            "Phân loại cặp kết quả đã lưu theo số lượng số trùng."
        )

        val productChips = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val selectedProduct = selectedStatisticsProductId
            ?.let { id -> overlap.products.firstOrNull { it.productId == id } }
            ?: overlap.products.firstOrNull()
        if (selectedProduct != null) selectedStatisticsProductId = selectedProduct.productId

        overlap.products.forEach { product ->
            val chip = TextView(context).apply {
                text = product.displayName
                textSize = 10f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (product.productId == selectedProduct?.productId) primaryTextColor else secondaryTextColor)
                setPadding(dp(8), dp(9), dp(8), dp(9))
                background = roundedDrawable(
                    if (product.productId == selectedProduct?.productId) sapphireColor else surfaceColor,
                    if (product.productId == selectedProduct?.productId) cyanColor else borderColor,
                    15
                )
                setOnClickListener {
                    selectedStatisticsProductId = product.productId
                    render(state, preserveScroll = false)
                }
            }
            productChips.addView(
                chip,
                LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(5) }
            )
        }
        if (overlap.products.isNotEmpty()) addCard(productChips)

        data class MeaningItem(
            val key: String,
            val title: String,
            val description: String,
            val color: Int
        )
        val meaningCard = card()
        meaningCard.addView(styledText("Ý NGHĨA NHÓM KẾT QUẢ", 14f, cyanColor, true))
        listOf(
            MeaningItem("A", "A – TRÙNG ĐÚNG 3 SỐ", "Cặp kỳ quay có đúng 3 số chính trùng nhau.", cyanColor),
            MeaningItem("B", "B – TRÙNG ĐÚNG 4 SỐ", "Cặp kỳ quay có đúng 4 số chính trùng nhau.", warningColor),
            MeaningItem("C", "C – TRÙNG ĐÚNG 5 SỐ", "Cặp kỳ quay có đúng 5 số chính trùng nhau.", groupCColor)
        ).forEachIndexed { index, item ->
            val meaningRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = roundedDrawable(
                    blend(item.color, surfaceColor, 0.16f),
                    item.color,
                    13
                )
            }
            val group = TextView(context).apply {
                text = item.key
                gravity = Gravity.CENTER
                textSize = 20f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(item.color)
                    setStroke(dp(1), Color.WHITE)
                }
            }
            meaningRow.addView(group, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
            val copy = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(styledText(item.title, 12f, primaryTextColor, true))
                addView(styledText(item.description, 10f, secondaryTextColor))
            }
            meaningRow.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            meaningCard.addView(meaningRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = if (index == 0) dp(8) else dp(6) })
        }
        addCard(meaningCard)

        val summary = card()
        summary.addView(styledText("KẾT QUẢ PHÂN LOẠI", 12f, cyanColor, true))
        when {
            overlap.isLoading -> summary.addView(styledText("ĐANG PHÂN TÍCH LỊCH SỬ...", 12f, warningColor, true))
            overlap.error != null -> summary.addView(styledText(overlap.error, 11f, errorColor, true))
            !overlap.hasRun || selectedProduct == null -> summary.addView(
                styledText("Chưa có báo cáo thống kê A/B/C. Bấm nút phân tích để đọc lịch sử đã xác minh.", 11f, secondaryTextColor)
            )
            else -> {
                summary.addView(
                    styledText(selectedProduct.displayName, 16f, primaryTextColor, true),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = dp(8) }
                )
                val total = selectedProduct.classifiedPairCount
                summary.addView(
                    styledText("TỔNG CẶP ĐÃ PHÂN LOẠI: $total", 11f, secondaryTextColor, true),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = dp(5); bottomMargin = dp(10) }
                )
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                fun ratio(value: Int): String =
                    if (total > 0) String.format(Locale.ROOT, "%.1f%%", value * 100.0 / total) else "—"
                val metrics = listOf(
                    Triple("A · 3 SỐ", selectedProduct.aCount, cyanColor),
                    Triple("B · 4 SỐ", selectedProduct.bCount, warningColor),
                    Triple("C · 5 SỐ", selectedProduct.cCount, groupCColor)
                )
                metrics.forEachIndexed { index, metric ->
                    val item = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(dp(5), dp(12), dp(5), dp(12))
                        background = roundedDrawable(blend(metric.third, surfaceColor, 0.18f), metric.third, 15)
                        addView(styledText(metric.first, 10f, metric.third, true))
                        addView(
                            styledText(metric.second.toString(), 22f, primaryTextColor, true),
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                                .apply { topMargin = dp(4) }
                        )
                        addView(styledText(ratio(metric.second), 10f, secondaryTextColor))
                    }
                    row.addView(
                        item,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (index > 0) marginStart = dp(6)
                        }
                    )
                }
                summary.addView(row)
                selectedProduct.specialSixCount?.let { count ->
                    summary.addView(
                        styledText("SPECIAL · ĐÚNG 6/6 SỐ: $count CẶP", 11f, cyanColor, true),
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = dp(12) }
                    )
                }
            }
        }
        summary.addView(
            styledText(
                "A = đúng 3 số · B = đúng 4 số · C = đúng 5 số. Danh sách bên dưới chỉ lấy từ các cặp kỳ quay đã được lưu và xác minh.",
                10f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
        )
        val analyze = Button(context).apply {
            text = if (overlap.isLoading) "ĐANG PHÂN TÍCH..." else "PHÂN TÍCH LỊCH SỬ A/B/C"
            isEnabled = !overlap.isLoading
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 14)
            minHeight = dp(48)
            setOnClickListener { onAnalyzePairwiseOverlap() }
        }
        summary.addView(
            analyze,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
        )
        addCard(summary)
        if (selectedProduct != null && overlap.hasRun && overlap.error == null) {
            val selectedPairs = overlap.pairsByProduct[selectedProduct.productId].orEmpty()
            renderLatestPairwiseResult(selectedProduct, selectedPairs, recentRecords)
            renderPairwiseSummaryVisuals(selectedProduct)
            renderPairwiseDetailList(selectedProduct, selectedPairs)
        }
    }


    private fun renderLatestPairwiseResult(
        product: PairwiseOverlapProductUiState,
        allPairs: List<PairwiseOverlapPairUiState>,
        recentRecords: List<ArchiveRecordUiState>
    ) {
        val dateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val latestRecord = recentRecords
            .asSequence()
            .filter { it.productId == product.productId }
            .maxWithOrNull(
                compareBy<ArchiveRecordUiState> {
                    runCatching { LocalDate.parse(it.drawAt, dateFormatter).toEpochDay() }
                        .getOrDefault(Long.MIN_VALUE)
                }.thenBy {
                    when (it.drawSlot) {
                        "NIGHT_21" -> 2
                        "DAY_13" -> 1
                        else -> 0
                    }
                }.thenBy { it.drawId }
            )

        val latestCard = card()
        latestCard.addView(styledText("KẾT QUẢ KỲ GẦN NHẤT", 14f, cyanColor, true))
        if (latestRecord == null) {
            latestCard.addView(styledText(
                "Chưa có kết quả đã xác minh của ${product.displayName} trong kho.",
                11f, secondaryTextColor
            ))
            addCard(latestCard)
            return
        }

        latestCard.addView(styledText(
            "Kỳ: #${latestRecord.drawId}  |  Ngày: ${latestRecord.drawAt}  |  ${latestRecord.drawSlot}",
            11f, secondaryTextColor, true
        ))
        val mainNumbers = latestRecord.result
            .substringBefore(" | Bonus:")
            .split("-")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val balls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        mainNumbers.forEachIndexed { index, number ->
            val ball = TextView(context).apply {
                text = number
                gravity = Gravity.CENTER
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.rgb(8, 24, 44))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                    setStroke(dp(2), Color.rgb(220, 32, 45))
                }
            }
            balls.addView(ball, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginStart = if (index == 0) 0 else dp(4)
                marginEnd = if (index == mainNumbers.lastIndex) 0 else dp(4)
            })
        }
        latestCard.addView(balls, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(52)
        ).apply { topMargin = dp(10); bottomMargin = dp(7) })

        val matchingPairs = allPairs.filter {
            it.secondDrawId == latestRecord.drawId &&
                it.category in setOf("A", "B", "C")
        }
        val latestCounts = listOf("A", "B", "C").associateWith { category ->
            matchingPairs.count { it.category == category }
        }
        val matchSummary = if (matchingPairs.isEmpty()) {
            "Chưa có cặp A/B/C được phân loại cho kỳ này."
        } else {
            "Đối chiếu kỳ gần nhất: A ${latestCounts["A"]} cặp · " +
                "B ${latestCounts["B"]} cặp · C ${latestCounts["C"]} cặp"
        }
        latestCard.addView(styledText(matchSummary, 11f, primaryTextColor, true))
        latestCard.addView(styledText(
            "Chỉ hiển thị số chính; số Bonus/Special không tham gia phân loại A/B/C.",
            9f, mutedTextColor
        ))
        addCard(latestCard)
    }

    private fun renderPairwiseSummaryVisuals(product: PairwiseOverlapProductUiState) {
        addSectionHeading(
            "TỔNG HỢP TOÀN BỘ",
            "Tỷ lệ A/B/C trên tổng số cặp kỳ quay đã phân loại của ${product.displayName}."
        )
        val total = product.aCount + product.bCount + product.cCount
        val visualCard = card()
        val contentRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val donut = object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(19).toFloat()
                strokeCap = Paint.Cap.BUTT
            }
            private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primaryTextColor
                textAlign = Paint.Align.CENTER
                textSize = dp(16).toFloat()
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val diameter = (minOf(width, height) - dp(24)).coerceAtLeast(dp(30)).toFloat()
                val left = (width - diameter) / 2f + dp(9)
                val top = (height - diameter) / 2f + dp(9)
                val bounds = android.graphics.RectF(left, top, left + diameter - dp(18), top + diameter - dp(18))
                val counts = listOf(product.aCount, product.bCount, product.cCount)
                val colors = listOf(groupAColor, groupBColor, groupCColor)
                if (total > 0) {
                    var start = -90f
                    counts.forEachIndexed { index, count ->
                        val sweep = 360f * count.toFloat() / total.toFloat()
                        paint.color = colors[index]
                        canvas.drawArc(bounds, start, sweep, false, paint)
                        start += sweep
                    }
                } else {
                    paint.color = borderColor
                    canvas.drawArc(bounds, 0f, 360f, false, paint)
                }
                canvas.drawText(
                    if (total > 0) total.toString() else "0",
                    width / 2f,
                    height / 2f + centerPaint.textSize / 3f,
                    centerPaint
                )
            }
        }
        contentRow.addView(donut, LinearLayout.LayoutParams(dp(148), dp(148)))
        val legend = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        listOf(
            Triple("A – Trùng 3 số", product.aCount, groupAColor),
            Triple("B – Trùng 4 số", product.bCount, groupBColor),
            Triple("C – Trùng 5 số", product.cCount, groupCColor)
        ).forEach { item ->
            val percentage = if (total > 0) {
                String.format(Locale.ROOT, "%.1f%%", item.second * 100.0 / total)
            } else "0.0%"
            legend.addView(styledText(
                "${item.first}: ${item.second} ($percentage)",
                10f, item.third, true
            ), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) })
        }
        contentRow.addView(legend, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        visualCard.addView(contentRow)
        visualCard.addView(styledText(
            "Tổng cộng: $total cặp · 100% khi có dữ liệu.",
            10f, secondaryTextColor
        ))
        addCard(visualCard)
    }

    private fun renderPairwiseDetailList(
        product: PairwiseOverlapProductUiState,
        allPairs: List<PairwiseOverlapPairUiState>
    ) {
        addSectionHeading(
            "CHI TIẾT KẾT QUẢ A – B – C",
            "Mỗi dòng là một cặp kỳ quay đã xác minh. Bộ lọc ngày áp dụng cho kỳ quay thứ hai trong cặp."
        )
        val categories = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("ALL" to "Tất cả", "A" to "A · 3 số", "B" to "B · 4 số", "C" to "C · 5 số")
            .forEachIndexed { index, option ->
                val chip = TextView(context).apply {
                    text = option.second
                    textSize = 10f
                    gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(if (selectedPairCategory == option.first) primaryTextColor else secondaryTextColor)
                    setPadding(dp(7), dp(10), dp(7), dp(10))
                    val accent = when (option.first) {
                        "A" -> groupAColor
                        "B" -> groupBColor
                        "C" -> groupCColor
                        else -> cyanColor
                    }
                    background = if (selectedPairCategory == option.first) {
                        roundedGradientDrawable(
                            when (option.first) {
                                "B" -> LOTOSIUiTheme.groupBGradient
                                "C" -> LOTOSIUiTheme.groupCGradient
                                else -> LOTOSIUiTheme.groupAGradient
                            },
                            accent,
                            14
                        )
                    } else {
                        roundedDrawable(surfaceColor, blend(borderColor, backgroundColor, 0.55f), 14)
                    }
                    setOnClickListener {
                        selectedPairCategory = option.first
                        pairwisePage = 0
                        render(state, preserveScroll = true)
                    }
                }
                categories.addView(chip, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    if (index > 0) marginStart = dp(4)
                })
            }
        addCard(categories)

        val dateLabel = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val dateControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dateControls.addView(
            pairwiseFilterButton("TỪ NGÀY\n" + (pairwiseFromDate?.format(dateLabel) ?: "Tất cả")) {
                showPairwiseDatePicker(true)
            },
            LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(5) }
        )
        dateControls.addView(
            pairwiseFilterButton("ĐẾN NGÀY\n" + (pairwiseToDate?.format(dateLabel) ?: "Tất cả")) {
                showPairwiseDatePicker(false)
            },
            LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginStart = dp(5) }
        )
        dateControls.addView(
            pairwiseFilterButton("XÓA\nLỌC") {
                pairwiseFromDate = null
                pairwiseToDate = null
                pairwisePage = 0
                render(state, preserveScroll = true)
            },
            LinearLayout.LayoutParams(dp(74), dp(54)).apply { marginStart = dp(5) }
        )
        addCard(dateControls)

        val abcPairs = allPairs.filter { it.category == "A" || it.category == "B" || it.category == "C" }
        renderPairwisePeriodStatistics(product, abcPairs)
        val filtered = sortPairwiseResultsNewestFirst(
            abcPairs.filter { selectedPairCategory == "ALL" || it.category == selectedPairCategory }
                .filter { pair ->
                    val date = Instant.ofEpochMilli(pair.secondDrawAtEpochMs).atZone(lotosiZone).toLocalDate()
                    (pairwiseFromDate == null || !date.isBefore(pairwiseFromDate)) &&
                        (pairwiseToDate == null || !date.isAfter(pairwiseToDate))
                }
        )
        val pageCount = ((filtered.size + pairwisePageSize - 1) / pairwisePageSize).coerceAtLeast(1)
        pairwisePage = pairwisePage.coerceIn(0, pageCount - 1)
        val pageRows = filtered.drop(pairwisePage * pairwisePageSize).take(pairwisePageSize)

        val rowsCard = card()
        rowsCard.addView(styledText(
            product.displayName + " · " + filtered.size + " cặp phù hợp · " +
                "hiển thị ${pageRows.size}/50 mỗi trang",
            11f, cyanColor, true
        ))
        rowsCard.addView(styledText(
            "MỚI NHẤT ĐỨNG ĐẦU · 1–6 là các kết quả gần hôm nay nhất",
            10f, successColor, true
        ), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(5); bottomMargin = dp(8) })
        if (filtered.isEmpty()) {
            rowsCard.addView(styledText(
                "Không có cặp kết quả phù hợp. Chỉ dữ liệu canonical TRUE mới được hiển thị.",
                11f, secondaryTextColor
            ))
        } else {
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(9), dp(4), dp(9))
                background = roundedGradientDrawable(
                    intArrayOf(Color.rgb(0, 87, 158), Color.rgb(0, 42, 91)),
                    cyanColor,
                    9
                )
            }
            listOf("KỲ QUAY", "NGÀY", "SỐ TRÙNG", "NHÓM").forEachIndexed { index, label ->
                val cell = styledText(label, 8f, primaryTextColor, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
                header.addView(
                    cell,
                    LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        listOf(0.92f, 1.05f, 1.35f, 0.62f)[index]
                    ).apply { if (index > 0) marginStart = dp(2) }
                )
            }
            rowsCard.addView(header, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })

            pageRows.forEachIndexed { index, pair ->
                val secondDate = Instant.ofEpochMilli(pair.secondDrawAtEpochMs)
                    .atZone(lotosiZone).toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                val firstDate = Instant.ofEpochMilli(pair.firstDrawAtEpochMs)
                    .atZone(lotosiZone).toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                val categoryColor = when (pair.category) {
                    "A" -> cyanColor
                    "B" -> warningColor
                    else -> groupCColor
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(10), dp(4), dp(9))
                    background = roundedDrawable(
                        if (index % 2 == 0) Color.rgb(7, 34, 70) else Color.rgb(4, 24, 54),
                        blend(borderColor, backgroundColor, 0.38f),
                        7
                    )
                }
                val drawId = pair.secondDrawId.let { if (it.startsWith("#")) it else "#$it" }
                val cells = listOf(drawId, secondDate, pair.matchingNumbers.joinToString(" "), pair.category)
                cells.forEachIndexed { cellIndex, value ->
                    val cell = styledText(
                        value,
                        if (cellIndex == 2) 9f else 8.5f,
                        when (cellIndex) {
                            2 -> primaryTextColor
                            3 -> categoryColor
                            else -> secondaryTextColor
                        },
                        cellIndex == 0 || cellIndex == 3
                    ).apply {
                        gravity = Gravity.CENTER
                        maxLines = if (cellIndex == 2) 2 else 1
                    }
                    row.addView(
                        cell,
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            listOf(0.92f, 1.05f, 1.35f, 0.62f)[cellIndex]
                        ).apply { if (cellIndex > 0) marginStart = dp(2) }
                    )
                }
                val rowPanel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(row)
                    addView(styledText(
                        "ĐỐI CHIẾU KỲ GỐC: #${pair.firstDrawId} · $firstDate · ${pair.firstDrawSlot}  |  KỲ ĐÍCH: ${pair.secondDrawSlot}",
                        8f,
                        mutedTextColor
                    ), LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(3); bottomMargin = dp(4) })
                }
                rowsCard.addView(rowPanel)
                if (index < pageRows.lastIndex) rowsCard.addView(divider())
            }
        }
        addCard(rowsCard)

        if (filtered.isNotEmpty()) {
            val pages = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val previous = pairwiseFilterButton("‹ TRƯỚC") {
                pairwisePage = (pairwisePage - 1).coerceAtLeast(0)
                render(state, preserveScroll = true)
            }
            previous.isEnabled = pairwisePage > 0
            val pageLabel = styledText(
                (pairwisePage + 1).toString() + " / " + pageCount,
                12f, primaryTextColor, true
            ).apply { gravity = Gravity.CENTER }
            val next = pairwiseFilterButton("SAU ›") {
                pairwisePage = (pairwisePage + 1).coerceAtMost(pageCount - 1)
                render(state, preserveScroll = true)
            }
            next.isEnabled = pairwisePage < pageCount - 1
            pages.addView(previous, LinearLayout.LayoutParams(0, dp(44), 1f))
            pages.addView(pageLabel, LinearLayout.LayoutParams(0, dp(44), 1f))
            pages.addView(next, LinearLayout.LayoutParams(0, dp(44), 1f))
            addCard(pages)
        }

        val export = Button(context).apply {
            text = "XUẤT DANH SÁCH CSV"
            isEnabled = true
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedGradientDrawable(
                LOTOSIUiTheme.primaryActionGradient, cyanColor, 14
            )
            contentDescription = if (filtered.isEmpty()) {
                "Xuất CSV tiêu đề; hiện chưa có dòng A/B/C đã xác minh"
            } else {
                "Xuất ${filtered.size} dòng A/B/C đã xác minh"
            }
            setOnClickListener {
                if (filtered.isEmpty()) {
                    Toast.makeText(
                        context,
                        "Chưa có cặp A/B/C canonical TRUE. Tệp CSV chỉ có tiêu đề cột, không chứa dữ liệu giả.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                onExportPairwiseCsv(buildPairwiseCsv(product, filtered))
            }
        }
        addCard(card().apply {
            addView(export, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        })
    }


    private fun renderPairwisePeriodStatistics(
        product: PairwiseOverlapProductUiState,
        abcPairs: List<PairwiseOverlapPairUiState>
    ) {
        addSectionHeading(
            "THỐNG KÊ THEO GIAI ĐOẠN",
            product.displayName + " · Đếm cặp A/B/C theo ngày kỳ quay thứ hai. Mốc là kỳ đích mới nhất có cặp A/B/C trong dữ liệu; tỷ lệ tính trên tổng cặp A/B/C của từng giai đoạn."
        )
        val latestEpoch = abcPairs.maxOfOrNull { it.secondDrawAtEpochMs }
        if (latestEpoch == null) {
            addCard(messageCard(
                "CHƯA CÓ DỮ LIỆU THỐNG KÊ",
                "Chưa có cặp A/B/C đã phân loại trong lịch sử canonical TRUE."
            ))
            addSectionHeading(
                "XU HƯỚNG TỶ LỆ · 10 KỲ ĐÍCH GẦN NHẤT CÓ CẶP A/B/C",
                "Mỗi điểm là tỷ trọng A/B/C của các cặp có cùng kỳ quay thứ hai. Trục dọc: phần trăm."
            )
            addCard(messageCard(
                "CHƯA ĐỦ DỮ LIỆU XU HƯỚNG",
                "Biểu đồ xuất hiện khi lịch sử có cặp A/B/C đã phân loại."
            ))
            return
        }

        val latestDate = Instant.ofEpochMilli(latestEpoch).atZone(lotosiZone).toLocalDate()
        val windowCard = card()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("GIAI ĐOẠN", "SỐ CẶP", "A · 3", "B · 4", "C · 5").forEachIndexed { index, label ->
            val cell = styledText(label, 9f, cyanColor, true).apply { gravity = Gravity.CENTER }
            header.addView(cell, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, if (index == 0) 1.15f else 1f
            ).apply { if (index > 0) marginStart = dp(3) })
        }
        windowCard.addView(header)
        listOf(3, 6, 9).forEach { months ->
            val startDate = latestDate.minusMonths(months.toLong())
            val selected = abcPairs.filter { pair ->
                val date = Instant.ofEpochMilli(pair.secondDrawAtEpochMs).atZone(lotosiZone).toLocalDate()
                !date.isBefore(startDate) && !date.isAfter(latestDate)
            }
            val countA = selected.count { it.category == "A" }
            val countB = selected.count { it.category == "B" }
            val countC = selected.count { it.category == "C" }
            val total = countA + countB + countC
            fun percentage(value: Int): String =
                if (total > 0) String.format(Locale.ROOT, "%.1f%%", value * 100.0 / total) else "—"
            windowCard.addView(divider())
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val values = listOf(
                "$months tháng",
                total.toString(),
                "$countA\n${percentage(countA)}",
                "$countB\n${percentage(countB)}",
                "$countC\n${percentage(countC)}"
            )
            values.forEachIndexed { index, value ->
                val tint = when (index) {
                    2 -> cyanColor
                    3 -> warningColor
                    4 -> groupCColor
                    else -> primaryTextColor
                }
                val cell = styledText(value, if (index == 0) 10f else 9f, tint, index == 1)
                    .apply { gravity = Gravity.CENTER }
                row.addView(cell, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, if (index == 0) 1.15f else 1f
                ).apply { if (index > 0) marginStart = dp(3) })
            }
            windowCard.addView(row)
        }
        windowCard.addView(styledText(
            "Mốc cuối: $latestDate · Chỉ tính dữ liệu có sẵn; không tự suy diễn độ phủ đủ 3/6/9 tháng.",
            9f, secondaryTextColor
        ))
        addCard(windowCard)

        addSectionHeading(
            "XU HƯỚNG TỶ LỆ · 10 KỲ ĐÍCH GẦN NHẤT CÓ CẶP A/B/C",
            "Mỗi điểm là tỷ trọng A/B/C của các cặp có cùng kỳ quay thứ hai. Trục dọc: phần trăm."
        )
        val trendPoints = buildPairwiseTrendPoints(abcPairs).takeLast(10)

        if (trendPoints.isEmpty()) {
            addCard(messageCard(
                "CHƯA ĐỦ DỮ LIỆU XU HƯỚNG",
                "Chưa có kỳ đích A/B/C để dựng biểu đồ."
            ))
            return
        }
        val chartCard = card()
        val chart = object : View(context) {
            private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = borderColor
                strokeWidth = dp(1).toFloat()
                style = Paint.Style.STROKE
            }
            private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = secondaryTextColor
                textSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    9f,
                    context.resources.displayMetrics
                )
                textAlign = Paint.Align.RIGHT
            }
            private val series = listOf(
                cyanColor to trendPoints.map { it.a },
                warningColor to trendPoints.map { it.b },
                groupCColor to trendPoints.map { it.c }
            )

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val left = dp(34).toFloat()
                val right = (width - dp(10)).toFloat()
                val top = dp(12).toFloat()
                val bottom = (height - dp(28)).toFloat()
                val graphWidth = (right - left).coerceAtLeast(1f)
                val graphHeight = (bottom - top).coerceAtLeast(1f)
                listOf(0, 50, 100).forEach { tick ->
                    val y = bottom - graphHeight * tick / 100f
                    canvas.drawLine(left, y, right, y, gridPaint)
                    canvas.drawText("$tick%", left - dp(5).toFloat(), y + dp(3).toFloat(), axisPaint)
                }
                val labels = Paint(axisPaint).apply { textAlign = Paint.Align.CENTER }
                if (trendPoints.size == 1) {
                    canvas.drawText("1", left + graphWidth / 2f, height - dp(7).toFloat(), labels)
                } else {
                    trendPoints.indices.forEach { index ->
                        if (index == 0 || index == trendPoints.lastIndex || trendPoints.size <= 5) {
                            val x = left + graphWidth * index / (trendPoints.size - 1).toFloat()
                            canvas.drawText((index + 1).toString(), x, height - dp(7).toFloat(), labels)
                        }
                    }
                }
                series.forEach { (color, values) ->
                    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color
                        strokeWidth = dp(2).toFloat()
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                    }
                    val line = Path()
                    values.forEachIndexed { index, value ->
                        val x = if (trendPoints.size == 1) left + graphWidth / 2f
                            else left + graphWidth * index / (trendPoints.size - 1).toFloat()
                        val y = bottom - graphHeight * value.coerceIn(0f, 100f) / 100f
                        if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
                    }
                    canvas.drawPath(line, linePaint)
                    val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color
                        style = Paint.Style.FILL
                    }
                    values.forEachIndexed { index, value ->
                        val x = if (trendPoints.size == 1) left + graphWidth / 2f
                            else left + graphWidth * index / (trendPoints.size - 1).toFloat()
                        val y = bottom - graphHeight * value.coerceIn(0f, 100f) / 100f
                        canvas.drawCircle(x, y, dp(3).toFloat(), pointPaint)
                    }
                }
            }
        }.apply {
            contentDescription = "Biểu đồ tỷ trọng A/B/C theo 10 kỳ đích gần nhất"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190)
            )
        }
        chartCard.addView(chart)
        val legend = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(
            "● A · 3 số" to cyanColor,
            "● B · 4 số" to warningColor,
            "● C · 5 số" to groupCColor
        ).forEach { item ->
            legend.addView(
                styledText(item.first, 10f, item.second, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        chartCard.addView(legend)
        chartCard.addView(styledText(
            "Từ kỳ ${trendPoints.first().drawId} · ${trendPoints.first().drawSlot} đến kỳ ${trendPoints.last().drawId} · ${trendPoints.last().drawSlot} · ${trendPoints.size} kỳ đích có dữ liệu.",
            9f, secondaryTextColor
        ))
        addCard(chartCard)
    }


    private fun pairwiseFilterButton(label: String, action: () -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 10f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, borderColor, 13)
            minHeight = dp(44)
            setPadding(dp(5), dp(4), dp(5), dp(4))
            setOnClickListener { action() }
        }

    private fun showPairwiseDatePicker(isFromDate: Boolean) {
        val current = if (isFromDate) pairwiseFromDate else pairwiseToDate
        val initial = current ?: LocalDate.now(lotosiZone)
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val picked = LocalDate.of(year, month + 1, day)
                val from = if (isFromDate) picked else pairwiseFromDate
                val to = if (isFromDate) pairwiseToDate else picked
                if (from != null && to != null && from.isAfter(to)) {
                    Toast.makeText(context, "Ngày bắt đầu không được sau ngày kết thúc.", Toast.LENGTH_LONG).show()
                } else {
                    pairwiseFromDate = from
                    pairwiseToDate = to
                    pairwisePage = 0
                    render(state, preserveScroll = true)
                }
            },
            initial.year, initial.monthValue - 1, initial.dayOfMonth
        ).show()
    }

    private fun buildPairwiseCsv(
        product: PairwiseOverlapProductUiState,
        pairs: List<PairwiseOverlapPairUiState>
    ): String {
        val rows = mutableListOf(
            listOf(
                "product", "category", "matching_count", "matching_numbers",
                "first_draw_id", "first_draw_slot", "first_draw_at",
                "second_draw_id", "second_draw_slot", "second_draw_at"
            ).joinToString(",")
        )
        pairs.forEach { pair ->
            rows += listOf(
                product.productId, pair.category, pair.matchingNumberCount.toString(),
                pair.matchingNumbers.joinToString(" "), pair.firstDrawId, pair.firstDrawSlot,
                Instant.ofEpochMilli(pair.firstDrawAtEpochMs).atZone(lotosiZone).toString(),
                pair.secondDrawId, pair.secondDrawSlot,
                Instant.ofEpochMilli(pair.secondDrawAtEpochMs).atZone(lotosiZone).toString()
            ).joinToString(",") { encodePairwiseCsvCell(it) }
        }
        return rows.joinToString("\r\n")
    }


    private fun renderReports(current: DashboardUiState) {
        addPageHeading(
            "BÁO CÁO & KIỂM ĐỊNH",
            "Tổng hợp trạng thái audit, Feature Store, Replay và báo cáo OOS đã lưu."
        )

        val neural = current.neuralAudit
        val neuralCard = card()
        neuralCard.addView(styledText("NEURAL TRAINING AUDIT · READ-ONLY", 12f, cyanColor, true))
        when {
            neural.isLoading -> neuralCard.addView(styledText("ĐANG KIỂM TRA RECEIPT/CHECKPOINT...", 11f, warningColor))
            neural.error != null -> neuralCard.addView(styledText(neural.error, 11f, errorColor))
            !neural.hasRun -> neuralCard.addView(styledText("Chưa chạy kiểm tra Neural audit.", 11f, secondaryTextColor))
            else -> {
                neuralCard.addView(styledText("Receipt đọc: ${neural.receiptRecordsRead}", 11f, primaryTextColor))
                neuralCard.addView(styledText("Checkpoint đọc: ${neural.checkpointRecordsRead}", 11f, primaryTextColor))
                neuralCard.addView(styledText("Checkpoint xác minh: ${neural.verifiedCheckpointCount}", 11f, successColor, true))
                neuralCard.addView(styledText("Vấn đề phát hiện: ${neural.problemCount}", 11f, if (neural.problemCount == 0) successColor else warningColor, true))
                neural.generatedAt?.let { neuralCard.addView(styledText("Kiểm tra lúc: $it", 9f, mutedTextColor)) }
            }
        }
        val neuralButton = Button(context).apply {
            text = if (neural.isLoading) "ĐANG KIỂM TRA..." else "KIỂM TRA NEURAL RECEIPTS"
            isEnabled = !neural.isLoading
            isAllCaps = false
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 13)
            setOnClickListener { onAuditNeuralTraining() }
        }
        neuralCard.addView(neuralButton)
        addCard(neuralCard)

        val feature = current.featureStoreInventory
        val featureCard = card()
        featureCard.addView(styledText("FEATURE STORE · CATALOG AUDIT", 12f, cyanColor, true))
        when {
            feature.isLoading -> featureCard.addView(styledText("ĐANG ĐỌC FEATURE STORE...", 11f, warningColor))
            feature.error != null -> featureCard.addView(styledText(feature.error, 11f, errorColor))
            !feature.hasRun -> featureCard.addView(styledText("Chưa kiểm kê Feature Store.", 11f, secondaryTextColor))
            else -> {
                featureCard.addView(styledText("Catalog: ${feature.readableCatalogCount}/${feature.catalogFileCount} đọc được · ${feature.buildReadyCatalogCount} build-ready", 11f, primaryTextColor))
                featureCard.addView(styledText("Artifact: ${feature.validArtifactCount}/${feature.artifactFileCount} hợp lệ · ${feature.invalidArtifactCount} lỗi", 11f, if (feature.invalidArtifactCount == 0) successColor else warningColor))
                featureCard.addView(styledText("Calculator: ${feature.registeredCalculatorCount} · identity trùng: ${feature.duplicateCalculatorIdentityCount}", 10f, secondaryTextColor))
            }
        }
        val featureButton = Button(context).apply {
            text = if (feature.isLoading) "ĐANG KIỂM KÊ..." else "KIỂM KÊ FEATURE STORE"
            isEnabled = !feature.isLoading
            isAllCaps = false
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, borderColor, 13)
            setOnClickListener { onAuditFeatureStore() }
        }
        featureCard.addView(featureButton)
        addCard(featureCard)

        val replay = current.feedbackReplayDataset
        val replayCard = card()
        replayCard.addView(styledText("FEEDBACK REPLAY · READ-ONLY", 12f, cyanColor, true))
        when {
            replay.isLoading -> replayCard.addView(styledText("ĐANG KIỂM TRA REPLAY RECEIPTS...", 11f, warningColor))
            replay.error != null -> replayCard.addView(styledText(replay.error, 11f, errorColor))
            !replay.hasRun -> replayCard.addView(styledText("Chưa kiểm tra Feedback Replay Dataset.", 11f, secondaryTextColor))
            else -> {
                replayCard.addView(styledText("Forecast receipt: ${replay.validForecastReceiptCount}/${replay.forecastReceiptFileCount} hợp lệ", 11f, primaryTextColor))
                replayCard.addView(styledText("Evaluation receipt: ${replay.validEvaluationReceiptCount}/${replay.evaluationReceiptFileCount} hợp lệ", 11f, primaryTextColor))
                replayCard.addView(styledText("Mẫu đủ điều kiện: ${replay.eligibleSampleCount} · lỗi lineage: ${replay.lineageMismatchCount}", 10f, secondaryTextColor))
                replayCard.addView(styledText("G3 mẫu đủ điều kiện: ${replay.eligibleG3SampleCount} · actual chưa xác minh: ${replay.unverifiedG3ActualCount}", 10f, secondaryTextColor))
            }
        }
        val replayButton = Button(context).apply {
            text = if (replay.isLoading) "ĐANG KIỂM TRA..." else "KIỂM TRA FEEDBACK REPLAY"
            isEnabled = !replay.isLoading
            isAllCaps = false
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, borderColor, 13)
            setOnClickListener { onInspectFeedbackReplayDataset() }
        }
        replayCard.addView(replayButton)
        addCard(replayCard)

        val g3 = current.g3OosReports
        val p6 = current.p6PairedReports
        val reportCard = card()
        reportCard.addView(styledText("OOS / PAIRED REPORT INVENTORY", 12f, cyanColor, true))
        reportCard.addView(styledText(
            "G3 OOS: ${g3.validReportCount}/${g3.totalFileCount} hợp lệ · ${g3.invalidReportCount} lỗi",
            11f, if (g3.invalidReportCount == 0) successColor else warningColor, true
        ))
        reportCard.addView(styledText(
            "P6 Paired: ${p6.validReportCount}/${p6.totalFileCount} hợp lệ · ${p6.invalidReportCount} lỗi",
            11f, if (p6.invalidReportCount == 0) successColor else warningColor, true
        ))
        reportCard.addView(styledText(
            "Chỉ đọc báo cáo đã lưu; không tự chạy OOS, chọn Champion hoặc bật Training/Promotion.",
            10f, secondaryTextColor
        ))
        addCard(reportCard)
    }

    private fun renderSettings(archive: ArchiveOverviewUiState, dataPoolSyncStatus: String) {
        addPageHeading(
            "CÀI ĐẶT & SAO LƯU",
            "Quản lý bản sao lưu cục bộ và phục hồi dữ liệu LOTOSI."
        )
        val backupCard = card()
        backupCard.addView(styledText("BACKUP / RESTORE", 14f, cyanColor, true))
        backupCard.addView(
            styledText(
                "Một tệp duy nhất, tên cố định. Mỗi lần Backup thay thế bản cũ; không tạo bản sao theo thời gian.",
                11f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(7); bottomMargin = dp(12) }
        )
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backupButton = Button(context).apply {
            text = "BACKUP\nSAO LƯU"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedGradientDrawable(LOTOSIUiTheme.primaryActionGradient, cyanColor, 15)
            minHeight = dp(62)
            setOnClickListener { onCreateBackup() }
        }
        val restoreButton = Button(context).apply {
            text = "RESTORE\nPHỤC HỒI"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 15)
            minHeight = dp(62)
            setOnClickListener { onRestoreBackup() }
        }
        actions.addView(backupButton, LinearLayout.LayoutParams(0, dp(62), 1f).apply { marginEnd = dp(5) })
        actions.addView(restoreButton, LinearLayout.LayoutParams(0, dp(62), 1f).apply { marginStart = dp(5) })
        backupCard.addView(actions)
        backupCard.addView(styledText("TÊN TỆP", 10f, mutedTextColor, true))
        backupCard.addView(styledText("LOTOSI_BACKUP.lotosi", 13f, primaryTextColor, true))
        backupCard.addView(styledText("VỊ TRÍ: Download/LOTOSI/", 11f, secondaryTextColor))
        backupCard.addView(styledText("MẬT KHẨU: chỉ gồm chữ số 0–9, tối thiểu 8 chữ số. Yêu cầu khi sao lưu và phục hồi.", 10f, secondaryTextColor))
        backupCard.addView(styledText("MÃ HÓA: AES-256-GCM · PBKDF2-HMAC-SHA256. Sai mật khẩu hoặc tệp bị sửa sẽ bị từ chối.", 10f, secondaryTextColor))
        val inspectBackup = Button(context).apply {
            text = "KIỂM TRA TỆP BACKUP TRÊN ĐIỆN THOẠI"
            isAllCaps = false
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedGradientDrawable(
                LOTOSIUiTheme.primaryActionGradient,
                cyanColor,
                13
            )
            setOnClickListener { onInspectBackupFile() }
        }
        backupCard.addView(inspectBackup, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply { topMargin = dp(10) })
        addCard(backupCard)

        val githubSyncCard = card()
        githubSyncCard.addView(styledText("ĐỒNG BỘ ĐIỆN THOẠI ↔ GITHUB", 13f, cyanColor, true))
        val githubSyncMessage = when {
            !githubSyncConfigured ->
                "Chưa cấu hình GitHub App Client ID. Cần đăng ký GitHub App, bật Device Flow và cài app vào repository LOTOSI."
            githubSyncAuthorized ->
                "Đã có phiên GitHub được mã hóa trong Android Keystore. Dữ liệu canonical và immutable evidence sẽ tự tải lên kho riêng của LOTOSI."
            else ->
                "Chưa liên kết thiết bị. Kết nối một lần bằng mã GitHub Device Flow để cho phép đồng bộ tự động."
        }
        githubSyncCard.addView(
            styledText(githubSyncMessage, 11f, secondaryTextColor),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8); bottomMargin = dp(10) }
        )
        val githubSyncButton = Button(context).apply {
            text = when {
                !githubSyncConfigured -> "TẢI DATA POOL CÔNG KHAI NGAY"
                githubSyncAuthorized -> "TẢI / ĐỒNG BỘ DATA POOL NGAY"
                else -> "LIÊN KẾT ĐIỆN THOẠI VỚI GITHUB"
            }
            isAllCaps = false
            // This remains actionable even when the APK was built without an
            // App Client ID. The click opens the exact one-time setup guidance
            // instead of presenting an inert "wait" control.
            isEnabled = true
            setTextColor(primaryTextColor)
            background = roundedGradientDrawable(
                LOTOSIUiTheme.primaryActionGradient,
                cyanColor,
                13
            )
            setOnClickListener { onConnectGitHubSync() }
        }
        githubSyncCard.addView(
            githubSyncButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50))
        )
        val dataPoolStatusColor = when {
            dataPoolSyncStatus.startsWith("LỖI") ||
                dataPoolSyncStatus.startsWith("THẤT BẠI") -> errorColor
            dataPoolSyncStatus.startsWith("ĐANG") ||
                dataPoolSyncStatus.startsWith("CHỜ") -> warningColor
            dataPoolSyncStatus.startsWith("ĐÃ") ||
                dataPoolSyncStatus.startsWith("KHO ĐÃ") -> successColor
            else -> secondaryTextColor
        }
        githubSyncCard.addView(
            styledText(
                "TRẠNG THÁI DATA POOL",
                10f,
                cyanColor,
                true
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        githubSyncCard.addView(
            styledText(dataPoolSyncStatus, 10f, dataPoolStatusColor, true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
        )
        githubSyncCard.addView(
            styledText(
                if (!githubSyncConfigured) {
                    "Data Pool công khai có thể tải ngay không cần Client ID. Muốn liên kết thiết bị và đồng bộ hai chiều: cấu hình GitHub App Client ID trong Repository Variables rồi build lại APK. Không nhập private key vào APK."
                } else {
                    "Tải Data Pool theo yêu cầu hoặc đồng bộ thiết bị khi đã liên kết GitHub. Chỉ SQLite Canonical và immutable evidence; không gửi AI weights."
                },
                10f,
                mutedTextColor
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        )
        addCard(githubSyncCard)

        val storageCard = card()
        storageCard.addView(styledText("TÌNH TRẠNG KHO TRÊN THIẾT BỊ", 12f, cyanColor, true))
        when {
            archive.isLoading -> storageCard.addView(styledText("ĐANG ĐỌC KHO...", 11f, warningColor))
            archive.error != null -> storageCard.addView(styledText(archive.error, 11f, errorColor))
            else -> {
                storageCard.addView(styledText("Bản ghi: ${archive.totalRecords} · Evidence records: ${archive.evidenceRecordCount} · Raw blobs duy nhất: ${archive.evidenceRawBlobCount} · Audit: ${archive.auditAttemptCount}", 11f, primaryTextColor))
                storageCard.addView(styledText("SQLite: ${archive.databaseSize} · Evidence: ${archive.evidenceStorageSize} · Tổng: ${archive.totalStorageSize}", 10f, secondaryTextColor))
                storageCard.addView(styledText("Khoảng ngày: ${archive.drawDateRange}", 10f, secondaryTextColor))
                storageCard.addView(styledText("Lưu gần nhất: ${archive.latestSavedAt}", 10f, secondaryTextColor))
            }
        }
        val refresh = Button(context).apply {
            text = if (archive.isLoading) "ĐANG ĐỌC..." else "LÀM MỚI THÔNG TIN KHO"
            isEnabled = !archive.isLoading
            isAllCaps = false
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, borderColor, 13)
            setOnClickListener { onRefreshArchive() }
        }
        storageCard.addView(refresh)
        addCard(storageCard)
        addCard(messageCard(
            "LƯU Ý AN TOÀN",
            "Hãy giữ mật khẩu ở nơi an toàn. LOTOSI không lưu hoặc khôi phục lại mật khẩu. Khôi phục chỉ được phép khi kho canonical hiện tại trống; dữ liệu đang có sẽ không bị ghi đè."
        ))

        val securityCard = card()
        securityCard.addView(styledText("BẢO MẬT NỀN TẢNG", 13f, cyanColor, true))
        listOf(
            "HTTPS-only · HTTP không mã hóa bị chặn",
            "TLS trust · chỉ chấp nhận chứng chỉ CA hệ thống",
            "Provider allowlist · host và redirect được xác minh từng bước",
            "Android Cloud Backup / Device Transfer · đã tắt",
            "Quyền truy cập · chỉ launcher Activity được export",
            "Release · tắt debug, bật R8 và resource shrinking"
        ).forEach { item ->
            securityCard.addView(
                styledText("✓  $item", 10f, successColor, true),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(7) }
            )
        }
        securityCard.addView(
            styledText(
                "Bản sao lưu thủ công LOTOSI là luồng riêng: một tệp AES-256-GCM, có manifest SHA-256 và kiểm tra trước khi phục hồi.",
                10f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        addCard(securityCard)
    }

    private fun renderArchive(
        archive: ArchiveOverviewUiState,
        canonicalHistoryCoverage: CanonicalHistoryCoverageUiState,
        rawWebsiteCaptureInventory: RawWebsiteCaptureInventoryUiState,
        pairwiseOverlap: PairwiseOverlapUiState,
        neuralAudit: NeuralAuditUiState,
        g3OosInventory: G3OosInventoryUiState,
        g3OosRun: G3OosRunUiState,
        g3OosReports: G3OosReportInventoryUiState,
        p6PairedReports: P6PairedReportInventoryUiState,
        p6PairedTracks: P6PairedTrackInventoryUiState,
        featureStoreInventory: FeatureStoreInventoryUiState,
        feedbackReplayDataset: FeedbackReplayDatasetUiState,
        modelRegistryStreams: List<ModelRegistryStreamUiState>,
        g3WorkflowMessage: String?,
        g3WorkflowRunning: Boolean
    ) {
        addPageHeading(
            "KHO DỮ LIỆU",
            "Lịch sử chuẩn, bằng chứng nguồn và nhật ký đối chiếu."
        )

        val summaryCard = card()
        summaryCard.addView(styledText("TỔNG QUAN LƯU TRỮ", 12f, cyanColor, true))
        if (archive.isLoading) {
            summaryCard.addView(
                styledText("ĐANG ĐỌC DỮ LIỆU ĐÃ LƯU...", 14f, primaryTextColor),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
        } else if (archive.error != null) {
            summaryCard.addView(
                styledText(archive.error, 13f, errorColor),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
        } else {
            val metrics = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, dp(8))
            }
            metrics.addView(metricCard("BẢN GHI", archive.totalRecords.toString()), weightedLayout())
            metrics.addView(
                metricCard("RAW EVIDENCE", archive.evidenceRecordCount.toString()),
                weightedLayout().apply { marginStart = dp(8) }
            )
            metrics.addView(
                metricCard("AUDIT", archive.auditAttemptCount.toString()),
                weightedLayout().apply { marginStart = dp(8) }
            )
            summaryCard.addView(metrics)
            summaryCard.addView(
                styledText(
                    "Raw body đã nén và dùng chung theo SHA-256: ${archive.evidenceRawBlobCount} blob cho ${archive.evidenceRecordCount} evidence records.",
                    10f,
                    secondaryTextColor
                )
            )

            summaryCard.addView(styledText("KHOẢNG NGÀY KỲ QUAY", 10f, mutedTextColor, true))
            summaryCard.addView(styledText(archive.drawDateRange, 13f, primaryTextColor, true))
            summaryCard.addView(styledText("LẦN LƯU MỚI NHẤT", 10f, mutedTextColor, true))
            summaryCard.addView(styledText(archive.latestSavedAt, 12f, primaryTextColor))
            summaryCard.addView(styledText("DUNG LƯỢNG KHO", 10f, mutedTextColor, true))
            summaryCard.addView(
                styledText(
                    "SQLite: ${archive.databaseSize}  ·  Evidence: ${archive.evidenceStorageSize}  ·  Tổng: ${archive.totalStorageSize}",
                    11f,
                    secondaryTextColor
                )
            )
            summaryCard.addView(styledText("LẦN ĐỐI CHIẾU MỚI NHẤT", 10f, mutedTextColor, true))
            summaryCard.addView(styledText(archive.latestAuditAt, 12f, primaryTextColor))
            if (archive.productCounts.isNotEmpty()) {
                summaryCard.addView(styledText("BẢN GHI THEO SẢN PHẨM", 10f, mutedTextColor, true))
                archive.productCounts.forEach {
                    summaryCard.addView(styledText(it, 12f, secondaryTextColor))
                }
            }
        }

        val refreshButton = Button(context).apply {
            text = if (archive.isLoading) "ĐANG KIỂM TRA KHO..." else "KIỂM TRA LẠI KHO ĐÃ LƯU"
            isEnabled = !archive.isLoading
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedGlossDrawable(
                LOTOSIUiTheme.metricGradient,
                cyanColor,
                14
            )
            elevation = dp(2).toFloat()
            minHeight = dp(48)
            setOnClickListener { onRefreshArchive() }
        }
        summaryCard.addView(
            refreshButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        )

        summaryCard.addView(
            styledText(
                "Backup và Restore được đặt trong tab CÀI ĐẶT để tách biệt với cập nhật dữ liệu.",
                10f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )
        addCard(summaryCard)

        val rawInventoryCard = card()
        rawInventoryCard.addView(styledText("RAW DATA LAKE · UNPARSED", 12f, cyanColor, true))
        rawInventoryCard.addView(
            styledText(
                "Kho RAW tách biệt Canonical và RAW Evidence. Kiểm kê chỉ đọc các capture đã lưu, không truy cập website và không ghi kết quả.",
                10f,
                secondaryTextColor
            )
        )
        when {
            rawWebsiteCaptureInventory.isLoading -> rawInventoryCard.addView(
                styledText("ĐANG KIỂM KÊ CAPTURE RAW ĐÃ LƯU...", 11f, warningColor, true)
            )
            rawWebsiteCaptureInventory.error != null -> rawInventoryCard.addView(
                styledText(rawWebsiteCaptureInventory.error, 11f, errorColor, true)
            )
            rawWebsiteCaptureInventory.hasRun -> {
                rawInventoryCard.addView(
                    styledText(
                        "CAPTURE FILES ${rawWebsiteCaptureInventory.totalStoredCaptureFiles} · ĐỌC ĐƯỢC ${rawWebsiteCaptureInventory.readableCaptureCount} · LỖI ${rawWebsiteCaptureInventory.unreadableCaptureCount}",
                        10f,
                        primaryTextColor,
                        true
                    )
                )
                rawInventoryCard.addView(
                    styledText(
                        "DISCOVERY ${rawWebsiteCaptureInventory.discoveryCaptureCount} · DATED RESULT ${rawWebsiteCaptureInventory.datedResultCaptureCount} · BODY BLOB ${rawWebsiteCaptureInventory.rawBodyBlobCount} · ${rawWebsiteCaptureInventory.rawStorageBytes} B",
                        10f,
                        secondaryTextColor
                    )
                )
                rawInventoryCard.addView(
                    styledText(
                        "MỤC TIÊU RAW: TỐI THIỂU 199 ID TỰ NHIÊN LIÊN TỤC · TỐI ĐA 200. CANONICAL CẦN 161 ID TRUE RIÊNG.",
                        10f,
                        cyanColor,
                        true
                    )
                )
                rawWebsiteCaptureInventory.products.forEach { product ->
                    rawInventoryCard.addView(
                        styledText(
                            product.productName + " · " +
                                (if (product.targetReached) "RAW PASS" else "RAW CHƯA ĐẠT") +
                                " · LIÊN TỤC " + product.contiguousLatestDrawCount +
                                "/" + product.maximumCaptureDrawCount,
                            11f,
                            if (product.targetReached) cyanColor else warningColor,
                            true
                        )
                    )
                    rawInventoryCard.addView(
                        styledText(
                            "Candidate ${product.candidateObservationCount} · ID duy nhất ${product.distinctNaturalDrawIdCount} · ID không mơ hồ ${product.unambiguousNaturalDrawIdCount} · mới nhất #${product.latestNaturalDrawId ?: "—"}",
                            9f,
                            secondaryTextColor
                        )
                    )
                    if (product.latestGapDrawIdPreview.isNotEmpty()) {
                        rawInventoryCard.addView(
                            styledText(
                                "Mã kỳ thiếu gần nhất: " +
                                    product.latestGapDrawIdPreview.joinToString(", ") { "#$it" },
                                9f,
                                warningColor
                            )
                        )
                    }
                    if (product.ambiguousDrawIdCount > 0 || product.conflictingPayloadDrawIdCount > 0) {
                        rawInventoryCard.addView(
                            styledText(
                                "ID mơ hồ ${product.ambiguousDrawIdCount} · xung đột payload ${product.conflictingPayloadDrawIdCount}",
                                9f,
                                warningColor
                            )
                        )
                    }
                }
                rawInventoryCard.addView(styledText("CHI TIẾT THEO NGUỒN", 10f, mutedTextColor, true))
                rawWebsiteCaptureInventory.rows.forEach { row ->
                    rawInventoryCard.addView(
                        styledText(
                            row.sourceLabel + " · " + row.productName +
                                " · capture " + row.captureCount +
                                " · parsed " + row.parsedCandidateCount +
                                " · ID duy nhất " + row.distinctNaturalDrawIdCount +
                                " · liên tục " + row.contiguousLatestDrawCount +
                                " · mới nhất #" + (row.latestNaturalDrawId ?: "—"),
                            9f,
                            primaryTextColor
                        )
                    )
                    if (row.latestGapDrawIdPreview.isNotEmpty()) {
                        rawInventoryCard.addView(
                            styledText(
                                "  Thiếu gần nhất: " +
                                    row.latestGapDrawIdPreview.take(5).joinToString(", ") { "#$it" },
                                8f,
                                warningColor
                            )
                        )
                    }
                    if (row.accessThrottleCaptureCount > 0 || row.parseFailureCount > 0 ||
                        row.ambiguousDrawIdCount > 0 || row.conflictingPayloadDrawIdCount > 0
                    ) {
                        rawInventoryCard.addView(
                            styledText(
                                "Throttle " + row.accessThrottleCaptureCount +
                                    " · parse empty/error " + row.parseFailureCount +
                                    " · ambiguous " + row.ambiguousDrawIdCount +
                                    " · payload conflict " + row.conflictingPayloadDrawIdCount,
                                8f,
                                warningColor
                            )
                        )
                    }
                }
                rawInventoryCard.addView(
                    styledText(
                        "Thiếu provenance/legacy ${rawWebsiteCaptureInventory.legacyOrMissingProvenanceCount}",
                        9f,
                        secondaryTextColor
                    )
                )
            }
            else -> rawInventoryCard.addView(
                styledText("Chưa chạy kiểm kê RAW. Thao tác này chỉ đọc dữ liệu trong thiết bị.", 10f, secondaryTextColor)
            )
        }
        val rawAuditButton = Button(context).apply {
            text = if (rawWebsiteCaptureInventory.isLoading) "ĐANG KIỂM KÊ RAW..." else "KIỂM KÊ RAW DATA LAKE"
            isEnabled = !rawWebsiteCaptureInventory.isLoading
            isAllCaps = false
            textSize = 12f
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 14)
            minHeight = dp(44)
            setOnClickListener { onAuditRawWebsiteCaptureInventory() }
        }
        rawInventoryCard.addView(
            rawAuditButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        addCard(rawInventoryCard)

        val coverage = canonicalHistoryCoverage
        addSectionHeading(
            "KIỂM ĐỊNH CHUỖI MÃ KỲ · READ-ONLY",
            "Chỉ dùng mã kỳ tự nhiên tăng dần theo từng sản phẩm. Ngày nghỉ hoặc khoảng cách ngày không tạo kỳ thiếu. Lotto 5/35 được đối chiếu chung hai phiên theo một chuỗi mã kỳ."
        )
        val coverageCard = card()
        when {
            coverage.isLoading -> coverageCard.addView(
                styledText("ĐANG KIỂM ĐỊNH CHUỖI MÃ KỲ...", 11f, warningColor, true)
            )
            coverage.error != null -> coverageCard.addView(
                styledText(coverage.error, 11f, errorColor, true)
            )
            coverage.hasRun -> {
                coverageCard.addView(
                    styledText(
                        "CANONICAL TRUE ${coverage.totalCanonicalRecordCount} · THIẾU MÃ ${coverage.totalMissingDrawIdCount} · TRÙNG ${coverage.totalDuplicateDrawIdCount} · MÃ SAI ${coverage.totalInvalidDrawIdCount}",
                        11f,
                        primaryTextColor,
                        true
                    )
                )
                coverage.slots.forEach { slot ->
                    coverageCard.addView(
                        styledText(
                            slot.displayName + " · " + slot.drawSlot,
                            11f,
                            cyanColor,
                            true
                        )
                    )
                    coverageCard.addView(
                        styledText(
                            "Đã xác minh ${slot.canonicalRecordCount} kỳ · mã đầu ${slot.firstDrawId ?: "—"} · mã cuối ${slot.lastDrawId ?: "—"}",
                            10f,
                            secondaryTextColor
                        )
                    )
                    coverageCard.addView(
                        styledText(
                            if (slot.sequenceComplete) "CHUỖI MÃ KỲ LIÊN TỤC · PASS" else "CHUỖI MÃ KỲ CẦN XỬ LÝ",
                            10f,
                            if (slot.sequenceComplete) secondaryTextColor else warningColor,
                            true
                        )
                    )
                    coverageCard.addView(
                        styledText(
                            if (slot.automaticTrainingEligible) {
                                "FEATURE WINDOW · PASS"
                            } else if (slot.automaticTrainingSequenceComplete) {
                                "ID LIÊN TỤC · CHƯA ĐỦ ĐỘ SÂU"
                            } else {
                                "ID CHƯA LIÊN TỤC · KHÓA HUẤN LUYỆN"
                            },
                            10f,
                            if (slot.automaticTrainingEligible) secondaryTextColor else warningColor,
                            true
                        )
                    )
                    coverageCard.addView(
                        styledText(
                            "Độ sâu theo số kỳ: ${slot.automaticTrainingObservedDrawCount}/${slot.automaticTrainingRequiredDrawCount} · không dùng ngày/tháng",
                            9f,
                            mutedTextColor
                        )
                    )
                    coverageCard.addView(styledText(slot.sequenceReason, 9f, mutedTextColor))
                    if (slot.missingDrawIdPreview.isNotEmpty()) {
                        coverageCard.addView(
                            styledText("MÃ KỲ THIẾU: " + slot.missingDrawIdPreview.joinToString(", "), 9f, warningColor)
                        )
                    }
                    if (slot.duplicateDrawIds.isNotEmpty()) {
                        coverageCard.addView(
                            styledText("MÃ KỲ TRÙNG: " + slot.duplicateDrawIds.joinToString(", "), 9f, errorColor)
                        )
                    }
                    if (slot.invalidDrawIds.isNotEmpty()) {
                        coverageCard.addView(
                            styledText("MÃ KỲ KHÔNG HỢP LỆ: " + slot.invalidDrawIds.joinToString(", "), 9f, errorColor)
                        )
                    }
                    if (slot.outOfOrderTransitions.isNotEmpty()) {
                        coverageCard.addView(
                            styledText("MÃ KỲ ĐẢO THỨ TỰ: " + slot.outOfOrderTransitions.joinToString(", "), 9f, errorColor)
                        )
                    }
                }
            }
            else -> coverageCard.addView(
                styledText(
                    "Chưa chạy kiểm định. Báo cáo chỉ đọc, không tự nạp bổ sung lịch sử.",
                    10f,
                    secondaryTextColor
                )
            )
        }
        coverage.auditedAt?.let {
            coverageCard.addView(styledText("Audit: $it", 9f, mutedTextColor))
        }
        val coverageButton = Button(context).apply {
            text = if (coverage.isLoading) "ĐANG KIỂM ĐỊNH..." else "KIỂM ĐỊNH CHUỖI MÃ KỲ"
            isEnabled = !coverage.isLoading
            isAllCaps = false
            textSize = 12f
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 14)
            minHeight = dp(46)
            setOnClickListener { onAuditCanonicalHistoryCoverage() }
        }
        coverageCard.addView(
            coverageButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        )
        addCard(coverageCard)
        addSectionHeading(
            "THỐNG KÊ CẶP KẾT QUẢ A/B/C",
            "Đối chiếu toàn bộ các cặp kỳ đã xác minh trong từng bể dữ liệu."
        )
        val pairwiseCard = card()
        when {
            pairwiseOverlap.isLoading -> pairwiseCard.addView(
                styledText("ĐANG PHÂN TÍCH TOÀN BỘ LỊCH SỬ...", 12f, warningColor, true)
            )
            pairwiseOverlap.error != null -> pairwiseCard.addView(
                styledText(pairwiseOverlap.error, 12f, errorColor)
            )
            pairwiseOverlap.hasRun -> pairwiseOverlap.products.forEach { product ->
                pairwiseCard.addView(
                    styledText(product.displayName, 14f, cyanColor, true)
                )
                pairwiseCard.addView(
                    styledText(
                        "A · đúng 3 số: " + product.aCount + " cặp    B · đúng 4 số: " + product.bCount + " cặp",
                        11f,
                        primaryTextColor
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5) }
                )
                pairwiseCard.addView(
                    styledText("C · đúng 5 số: " + product.cCount + " cặp", 11f, primaryTextColor)
                )
                product.specialSixCount?.let { count ->
                    pairwiseCard.addView(
                        styledText("SPECIAL · đúng 6/6 số: " + count + " cặp", 11f, cyanColor, true)
                    )
                }
                pairwiseCard.addView(
                    styledText(
                        "Tổng cặp thuộc các nhóm: " + product.classifiedPairCount,
                        10f,
                        secondaryTextColor
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(3); bottomMargin = dp(8) }
                )
            }
            else -> pairwiseCard.addView(
                styledText(
                    "Chưa chạy phân tích. Dữ liệu lịch sử không bị thay đổi khi phân tích.",
                    11f,
                    secondaryTextColor
                )
            )
        }
        pairwiseCard.addView(
            styledText(
                "LOTTO 5/35 dùng chung bể cho hai phiên 13h và 21h; khi so sánh không tách phiên. Mã phiên vẫn được giữ trong từng kỳ lịch sử.",
                10f,
                secondaryTextColor
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) }
        )
        val analyzeButton = Button(context).apply {
            text = if (pairwiseOverlap.isLoading) "ĐANG PHÂN TÍCH..." else "PHÂN TÍCH LỊCH SỬ A/B/C"
            isEnabled = !pairwiseOverlap.isLoading
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(
                if (pairwiseOverlap.isLoading) elevatedColor else sapphireColor,
                borderColor,
                14
            )
            minHeight = dp(48)
            setOnClickListener { onAnalyzePairwiseOverlap() }
        }
        pairwiseCard.addView(
            analyzeButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        addCard(pairwiseCard)

        addSectionHeading(
            "MODEL REGISTRY · METADATA ONLY",
            "Năm model stream theo sản phẩm và các SHADOW method đã có trong mã nguồn. Không có lưu trữ Registry bền vững, không chọn Champion, không kích hoạt Training/Promotion."
        )
        val modelRegistryCard = card()
        modelRegistryStreams.forEach { stream ->
            modelRegistryCard.addView(
                styledText(
                    "${stream.modelId} · ${stream.displayName}",
                    13f,
                    cyanColor,
                    true
                )
            )
            modelRegistryCard.addView(
                styledText(
                    "PRODUCT ${stream.productId} · POOL ${stream.poolId} · SLOT ${stream.drawSlots.joinToString(", ")}",
                    10f,
                    primaryTextColor
                )
            )
            modelRegistryCard.addView(
                styledText(
                    "${stream.statusLabel} · INPUT ${stream.trainingInputScopeLabel}",
                    10f,
                    if (stream.statusLabel.contains("PENDING") ||
                        stream.statusLabel == "NO PREDICTOR REGISTERED"
                    ) warningColor else secondaryTextColor,
                    true
                )
            )
            if (stream.entries.isEmpty()) {
                stream.predictionContractLabel?.let { contract ->
                    modelRegistryCard.addView(
                        styledText(
                            "OUTPUT CONTRACT · $contract",
                            10f,
                            primaryTextColor,
                            true
                        )
                    )
                }
                modelRegistryCard.addView(
                    styledText(
                        stream.registrationDetail
                            ?: "Chưa đăng ký predictor cho stream này; không tự suy ra model từ sản phẩm.",
                        10f,
                        warningColor
                    )
                )
            } else {
                stream.entries.forEach { entry ->
                    val method = entry.methodId?.let { " · METHOD $it" } ?: ""
                    modelRegistryCard.addView(
                        styledText(
                            "${entry.roleLabel} · ${entry.predictorId} / ${entry.predictorVersion}$method",
                            9f,
                            primaryTextColor
                        )
                    )
                    modelRegistryCard.addView(
                        styledText(
                            "${entry.displayName} · ${entry.predictionScope}",
                            9f,
                            secondaryTextColor
                        )
                    )
                }
            }
            modelRegistryCard.addView(
                styledText(
                    "CHAMPION: NONE · SELECTION: OFF · TRAINING: OFF · PROMOTION: OFF",
                    9f,
                    mutedTextColor
                )
            )
        }
        addCard(modelRegistryCard)

        addSectionHeading(
            "P3 · FEATURE STORE READINESS",
            "P3.1 Semantic Catalog → P3.2 Deterministic Builder → P3.3 Feature Store. Catalog được tạo khi chạy kiểm kê lần đầu."
        )
        val p3Card = card()
        p3Card.addView(
            styledText(
                "NGUỒN ĐỊNH NGHĨA: StandardFeatureModelCatalogRegistry.kt",
                10f,
                cyanColor,
                true
            )
        )
        p3Card.addView(
            styledText(
                "VỊ TRÍ LƯU TRÊN ĐIỆN THOẠI: filesDir/feature-catalog/{SHA-256}.catalog",
                10f,
                secondaryTextColor
            )
        )
        p3Card.addView(
            styledText(
                "NÚT TẠO/ĐỌC: KIỂM TRA FEATURE STORE (P3) · seed 7 catalog DRAFT rồi đọc kiểm kê.",
                10f,
                secondaryTextColor
            )
        )
        when {
            featureStoreInventory.isLoading -> p3Card.addView(
                styledText("ĐANG KIỂM TRA FEATURE STORE...", 11f, warningColor, true)
            )
            featureStoreInventory.error != null -> p3Card.addView(
                styledText(featureStoreInventory.error, 11f, errorColor, true)
            )
            featureStoreInventory.hasRun -> {
                p3Card.addView(
                    styledText(
                        "CATALOG FILES ${featureStoreInventory.catalogFileCount} · ĐỌC ĐƯỢC ${featureStoreInventory.readableCatalogCount} · CHƯA ĐỐI CHIẾU SCHEMA ${featureStoreInventory.unresolvedCatalogCount}",
                        10f,
                        primaryTextColor,
                        true
                    )
                )
                p3Card.addView(
                    styledText(
                        "APPROVED ${featureStoreInventory.fullyApprovedCatalogCount} · BUILD-READY ${featureStoreInventory.buildReadyCatalogCount}",
                        11f,
                        if (featureStoreInventory.buildReadyCatalogCount > 0) successColor else warningColor,
                        true
                    )
                )
                p3Card.addView(
                    styledText(
                        "ARTIFACT FILES ${featureStoreInventory.artifactFileCount} · VALID ${featureStoreInventory.validArtifactCount} · INVALID ${featureStoreInventory.invalidArtifactCount}",
                        10f,
                        if (featureStoreInventory.invalidArtifactCount == 0) successColor else errorColor
                    )
                )
                p3Card.addView(
                    styledText(
                        "CALCULATORS ${featureStoreInventory.registeredCalculatorCount} · ID TRÙNG ${featureStoreInventory.duplicateCalculatorIdentityCount}",
                        10f,
                        secondaryTextColor
                    )
                )
                val p3CatalogConnectionGreen =
                    featureStoreInventory.catalogFileCount == 7 &&
                    featureStoreInventory.readableCatalogCount == 7 &&
                    featureStoreInventory.unresolvedCatalogCount == 0 &&
                    featureStoreInventory.registeredCalculatorCount == 8 &&
                    featureStoreInventory.duplicateCalculatorIdentityCount == 0 &&
                    featureStoreInventory.invalidArtifactCount == 0
                p3Card.addView(
                    styledText(
                        if (p3CatalogConnectionGreen) {
                            "P3.3 CONNECTION: PASS · 7/7 CATALOG ĐỌC ĐƯỢC · 8 CALCULATOR · 0 ID TRÙNG"
                        } else {
                            "P3.3 CONNECTION: CHƯA XÁC NHẬN · KIỂM TRA CATALOG / CALCULATOR / ARTIFACT"
                        },
                        10f,
                        if (p3CatalogConnectionGreen) successColor else warningColor,
                        true
                    )
                )
                p3Card.addView(
                    styledText(
                        "LUỒNG ĐÃ NỐI: Snapshot → Deterministic Builder → FileFeatureArtifactRepository → ReadValidatedFeatureDatasetUseCase.",
                        10f,
                        if (p3CatalogConnectionGreen) successColor else secondaryTextColor
                    )
                )
                p3Card.addView(
                    styledText(
                        "TỔNG FIELD: " + featureStoreInventory.catalogs.sumOf { it.definitionCount } +
                            " · APPROVAL / BUILD-READY được theo dõi riêng, không tự chuyển DRAFT thành APPROVED.",
                        10f,
                        secondaryTextColor
                    )
                )
                if (featureStoreInventory.catalogs.isEmpty()) {
                    p3Card.addView(
                        styledText(
                            if (featureStoreInventory.catalogFileCount == 0) {
                                "CHƯA CÓ SEMANTIC CATALOG TRÊN THIẾT BỊ."
                            } else {
                                "Có catalog nhưng chưa có schema từ artifact hợp lệ để đọc/đối chiếu. Không tự đánh dấu Approved."
                            },
                            10f,
                            warningColor
                        )
                    )
                } else {
                    featureStoreInventory.catalogs.take(10).forEach { catalog ->
                        p3Card.addView(
                            styledText(
                                "${catalog.productId} · ${catalog.drawSlot} · ${catalog.catalogVersion}",
                                11f,
                                cyanColor,
                                true
                            )
                        )
                        p3Card.addView(
                            styledText(
                                "Fields ${catalog.definitionCount} · Approved ${catalog.approvedDefinitionCount}/${catalog.definitionCount} · thiếu calculator ${catalog.missingCalculatorFormulaCount}",
                                10f,
                                secondaryTextColor
                            )
                        )
                        p3Card.addView(
                            styledText(
                                when {
                                    catalog.isBuildReady -> "BUILD-READY — schema/catalog/calculators khớp"
                                    catalog.isFullyApproved -> "APPROVED nhưng calculator chưa đầy đủ"
                                    else -> "DRAFT / CHƯA ĐỦ APPROVAL — BUILD BỊ KHÓA"
                                },
                                10f,
                                if (catalog.isBuildReady) successColor else warningColor,
                                true
                            )
                        )
                    }
                    if (featureStoreInventory.catalogs.size > 10) {
                        p3Card.addView(
                            styledText(
                                "Hiển thị 10 / ${featureStoreInventory.catalogs.size} catalog đọc được.",
                                9f,
                                mutedTextColor
                            )
                        )
                    }
                }
                featureStoreInventory.artifacts.filter { !it.isValid }.take(5).forEach { artifact ->
                    p3Card.addView(
                        styledText(
                            "ARTIFACT LỖI ${artifact.artifactId.take(16)} · ${artifact.detail}",
                            9f,
                            errorColor
                        )
                    )
                }
                p3Card.addView(
                    styledText(
                        "Catalog không ghép được schema được tính là unresolved, không được tính Approved. P3 audit chỉ kiểm tra tồn tại/lineage; không chứng minh công thức có giá trị dự báo.",
                        10f,
                        secondaryTextColor
                    )
                )
            }
            else -> p3Card.addView(
                styledText(
                    "Chưa chạy P3 inventory. Kiểm tra này không ghi dữ liệu và không kích hoạt builder.",
                    10f,
                    secondaryTextColor
                )
            )
        }
        val p3Button = Button(context).apply {
            text = if (featureStoreInventory.isLoading) "ĐANG KIỂM TRA P3..." else "KIỂM TRA FEATURE STORE (P3)"
            isEnabled = !featureStoreInventory.isLoading
            isAllCaps = false
            textSize = 12f
            setTextColor(primaryTextColor)
            background = roundedDrawable(
                if (isEnabled) sapphireColor else elevatedColor,
                borderColor,
                14
            )
            minHeight = dp(46)
            setOnClickListener { onAuditFeatureStore() }
        }
        p3Card.addView(
            p3Button,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        )
        addCard(p3Card)

        addSectionHeading(
            "FEEDBACK REPLAY DATASET · READ ONLY",
            "Ghép Forecast Receipt đã đóng băng với Evaluation và canonical TRUE actual. Áp dụng cutoff nghiêm ngặt; không ghi journal, không huấn luyện."
        )
        val feedbackReplayCard = card()
        feedbackReplayDataset.evaluationReconciliationStatus?.let { reconciliation ->
            feedbackReplayCard.addView(
                styledText(
                    reconciliation,
                    10f,
                    if (feedbackReplayDataset.evaluationReconciliationHealthy) successColor else warningColor,
                    true
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )
        }
        when {
            feedbackReplayDataset.isLoading -> feedbackReplayCard.addView(
                styledText("ĐANG KIỂM TRA FEEDBACK REPLAY...", 11f, warningColor, true)
            )
            feedbackReplayDataset.error != null -> feedbackReplayCard.addView(
                styledText(feedbackReplayDataset.error, 11f, errorColor, true)
            )
            feedbackReplayDataset.hasRun -> {
                feedbackReplayCard.addView(
                    styledText(
                        "SỐ HỌC ${feedbackReplayDataset.eligibleSampleCount} · G3 TOP-10 ${feedbackReplayDataset.eligibleG3SampleCount} · CUTOFF ${feedbackReplayDataset.strictPriorCutoffAt}",
                        10f,
                        if (feedbackReplayDataset.eligibleSampleCount + feedbackReplayDataset.eligibleG3SampleCount > 0) successColor else warningColor,
                        true
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "FORECAST ${feedbackReplayDataset.validForecastReceiptCount}/${feedbackReplayDataset.forecastReceiptFileCount} HỢP LỆ · EVALUATION ${feedbackReplayDataset.validEvaluationReceiptCount}/${feedbackReplayDataset.evaluationReceiptFileCount} HỢP LỆ",
                        10f,
                        primaryTextColor
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "THIẾU ACTUAL ${feedbackReplayDataset.missingCanonicalActualCount} · SAI LINEAGE ${feedbackReplayDataset.lineageMismatchCount} · SAU CUTOFF ${feedbackReplayDataset.afterCutoffCount}",
                        10f,
                        if (feedbackReplayDataset.missingCanonicalActualCount +
                            feedbackReplayDataset.lineageMismatchCount +
                            feedbackReplayDataset.afterCutoffCount > 0
                        ) warningColor else secondaryTextColor
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "ORPHAN ${feedbackReplayDataset.orphanEvaluationCount} · RUN ID TRÙNG ${feedbackReplayDataset.duplicateForecastRunIdCount} · EVALUATION MÂU THUẪN ${feedbackReplayDataset.duplicateEvaluationConflictCount} · G3 TYPED ${feedbackReplayDataset.typedG3EvaluationCount} · FORECAST ${feedbackReplayDataset.validG3ForecastReceiptCount}/${feedbackReplayDataset.g3ForecastReceiptFileCount}",
                        9f,
                        secondaryTextColor
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "G3 THIẾU ACTUAL ${feedbackReplayDataset.missingG3CanonicalActualCount} · CHƯA TRUE ${feedbackReplayDataset.unverifiedG3ActualCount} · SAI LINEAGE ${feedbackReplayDataset.g3LineageMismatchCount} · SAU CUTOFF ${feedbackReplayDataset.afterCutoffG3Count} · EVAL XUNG ĐỘT ${feedbackReplayDataset.duplicateG3EvaluationConflictCount}",
                        9f,
                        if (feedbackReplayDataset.missingG3CanonicalActualCount +
                            feedbackReplayDataset.unverifiedG3ActualCount +
                            feedbackReplayDataset.g3LineageMismatchCount +
                            feedbackReplayDataset.afterCutoffG3Count +
                            feedbackReplayDataset.duplicateG3EvaluationConflictCount > 0
                        ) warningColor else secondaryTextColor
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "G3 Forecast chưa có Evaluation hợp lệ: ${feedbackReplayDataset.g3ForecastWithoutValidEvaluationCount} · orphan G3: ${feedbackReplayDataset.orphanG3EvaluationCount} · run ID trùng: ${feedbackReplayDataset.duplicateG3ForecastRunIdCount}",
                        9f,
                        secondaryTextColor
                    )
                )
                feedbackReplayCard.addView(
                    styledText(
                        "NUMERIC ATTRIBUTION · READY ${feedbackReplayDataset.attributedNumericSampleCount} · UNSUPPORTED ${feedbackReplayDataset.unsupportedNumericAttributionCount} · REJECTED ${feedbackReplayDataset.rejectedNumericAttributionCount}",
                        9f,
                        if (feedbackReplayDataset.unsupportedNumericAttributionCount + feedbackReplayDataset.rejectedNumericAttributionCount > 0) warningColor else secondaryTextColor,
                        true
                    )
                )
                feedbackReplayDataset.recentAttributionSamples.forEach { sample ->
                    feedbackReplayCard.addView(divider())
                    feedbackReplayCard.addView(
                        styledText(
                            "${sample.productId} · ${sample.targetDrawDate} · ${sample.drawSlot}",
                            10f,
                            primaryTextColor,
                            true
                        )
                    )
                    feedbackReplayCard.addView(
                        styledText(
                            "RUN ${sample.forecastRunId} · ${sample.predictorId}/${sample.predictorVersion}",
                            9f,
                            secondaryTextColor
                        )
                    )
                    if (sample.status != "READY") {
                        feedbackReplayCard.addView(
                            styledText(
                                "ATTRIBUTION: ${sample.status}",
                                9f,
                                warningColor,
                                true
                            )
                        )
                    } else {
                        sample.channels.forEach { channel ->
                            feedbackReplayCard.addView(
                                styledText(
                                    "${channel.channelId}: TRÚNG ${channel.hitCount} · DỰ BÁO SAI ${channel.falsePositiveCount} · BỎ SÓT ${channel.missedActualCount}",
                                    9f,
                                    primaryTextColor,
                                    true
                                )
                            )
                            val details = channel.entries.take(10).joinToString(" · ") { entry ->
                                val outcomeLabel = when (entry.outcome) {
                                    "HIT" -> "TRÚNG"
                                    "FALSE_POSITIVE" -> "SAI"
                                    "MISSED_ACTUAL" -> "BỎ SÓT"
                                    else -> entry.outcome
                                }
                                val heat = entry.heatBand?.let { " $it" }.orEmpty()
                                "${entry.number} $outcomeLabel #${entry.modelRank} score=${entry.modelScore} freq=${entry.historicalFrequency} recent20=${entry.recent20Frequency} gap=${entry.gapDraws}$heat"
                            }
                            if (details.isNotBlank()) {
                                feedbackReplayCard.addView(styledText(details, 8f, secondaryTextColor))
                            }
                        }
                    }
                }
                feedbackReplayDataset.recentG3AttributionSamples.forEach { sample ->
                    feedbackReplayCard.addView(divider())
                    feedbackReplayCard.addView(
                        styledText(
                            "${sample.productId} · ${sample.targetDrawDate} · ${sample.drawSlot} · ${sample.scope}",
                            10f,
                            primaryTextColor,
                            true
                        )
                    )
                    feedbackReplayCard.addView(
                        styledText(
                            "G3 RUN ${sample.forecastRunId} · ${sample.status} · ${sample.certificationStatus ?: "NO_CERTIFICATION"}",
                            9f,
                            if (sample.status == "READY") secondaryTextColor else warningColor
                        )
                    )
                    sample.methods.forEach { method ->
                        feedbackReplayCard.addView(
                            styledText(
                                "${method.methodId}: TRÚNG ${method.matchedCodes.size} · DỰ BÁO SAI ${method.falsePositiveCodes.size} · BỎ SÓT ${method.missedActuals.size}",
                                9f,
                                primaryTextColor,
                                true
                            )
                        )
                        feedbackReplayCard.addView(
                            styledText(
                                "TOP-10: ${method.topTen.joinToString(", ")}",
                                8f,
                                secondaryTextColor
                            )
                        )
                        if (method.falsePositiveCodes.isNotEmpty() || method.missedActuals.isNotEmpty()) {
                            val misses = method.missedActuals.take(10).joinToString(", ") {
                                "${it.code}#${it.preDrawRank}"
                            }
                            feedbackReplayCard.addView(
                                styledText(
                                    "SAI: ${method.falsePositiveCodes.take(10).joinToString(", ")} · BỎ SÓT: $misses",
                                    8f,
                                    secondaryTextColor
                                )
                            )
                        }
                        val explanations = method.codeExplanations.take(12).joinToString(" · ") { entry ->
                            val label = when (entry.outcome) {
                                "TRUE_POSITIVE" -> "TRÚNG"
                                "FALSE_POSITIVE" -> "SAI"
                                "MISSED_ACTUAL" -> "BỎ SÓT"
                                else -> entry.outcome
                            }
                            val rates = listOfNotNull(
                                entry.overallRate?.let { "all=$it" },
                                entry.recent30Rate?.let { "r30=$it" },
                                entry.recent100Rate?.let { "r100=$it" },
                                entry.recent300Rate?.let { "r300=$it" },
                                entry.decayedRate?.let { "decay=$it" }
                            ).joinToString("/")
                            val contributions = listOfNotNull(
                                entry.overallContribution?.let { "cAll=$it" },
                                entry.recent30Contribution?.let { "c30=$it" },
                                entry.recent100Contribution?.let { "c100=$it" },
                                entry.recent300Contribution?.let { "c300=$it" },
                                entry.decayedContribution?.let { "cDecay=$it" }
                            ).joinToString("/")
                            "${entry.code} $label #${entry.preDrawRank} score=${entry.preDrawScore} $rates $contributions"
                        }
                        if (explanations.isNotBlank()) {
                            feedbackReplayCard.addView(styledText(explanations, 8f, secondaryTextColor))
                        }
                    }
                    if (sample.ablations.isNotEmpty()) {
                        val ablationText = sample.ablations.joinToString(" · ") { item ->
                            "${item.variantId}: ${item.baselineHitCount}→${item.ablatedHitCount} (Δ${item.hitDelta})"
                        }
                        feedbackReplayCard.addView(
                            styledText("ABLATION DESCRIPTIVE: $ablationText", 8f, secondaryTextColor)
                        )
                    }
                }
                if (feedbackReplayDataset.recentAttributionSamples.any { it.status == "READY" }) {
                    feedbackReplayCard.addView(
                        styledText(
                            "Các chỉ số trên mô tả điểm và đặc trưng đã dùng trước kỳ quay; không chứng minh nguyên nhân của kết quả ngẫu nhiên và chưa kích hoạt huấn luyện.",
                            9f,
                            secondaryTextColor
                        )
                    )
                }
                feedbackReplayCard.addView(
                    styledText(
                        "Forecast không có Evaluation hợp lệ: ${feedbackReplayDataset.forecastWithoutValidEvaluationCount}. Dataset này chỉ là projection read-only; chưa phải lệnh huấn luyện.",
                        10f,
                        secondaryTextColor
                    )
                )
            }
            else -> feedbackReplayCard.addView(
                styledText(
                    "Chưa kiểm kê. Chỉ đọc Forecast receipts, Evaluation chung và canonical history; không tạo thêm dữ liệu.",
                    10f,
                    secondaryTextColor
                )
            )
        }
        val feedbackReplayButton = Button(context).apply {
            text = if (feedbackReplayDataset.isLoading) "ĐANG KIỂM TRA..." else "KIỂM TRA FEEDBACK REPLAY"
            isEnabled = !feedbackReplayDataset.isLoading
            isAllCaps = false
            textSize = 12f
            setTextColor(primaryTextColor)
            background = roundedDrawable(
                if (isEnabled) sapphireColor else elevatedColor,
                borderColor,
                14
            )
            minHeight = dp(46)
            setOnClickListener { onInspectFeedbackReplayDataset() }
        }
        feedbackReplayCard.addView(
            feedbackReplayButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        )
        addCard(feedbackReplayCard)

        addSectionHeading(
            "KIỂM TOÁN RECEIPT / CHECKPOINT (P9)",
            "Đối chiếu lineage và tính toàn vẹn. Chỉ đọc, không chạy huấn luyện hoặc phục hồi checkpoint."
        )
        val neuralAuditCard = card()
        when {
            neuralAudit.isLoading -> neuralAuditCard.addView(
                styledText("ĐANG KIỂM TRA RECEIPT / CHECKPOINT...", 12f, warningColor, true)
            )
            neuralAudit.error != null -> neuralAuditCard.addView(
                styledText(neuralAudit.error, 12f, errorColor)
            )
            neuralAudit.hasRun -> {
                neuralAuditCard.addView(
                    styledText("KẾT QUẢ P9 · CHỈ ĐỌC", 12f, cyanColor, true)
                )
                neuralAuditCard.addView(
                    styledText(
                        "Receipt đã đọc: ${neuralAudit.receiptRecordsRead} · Checkpoint đã đọc: ${neuralAudit.checkpointRecordsRead}",
                        11f,
                        primaryTextColor
                    )
                )
                neuralAuditCard.addView(
                    styledText(
                        "Checkpoint có lineage hợp lệ: ${neuralAudit.verifiedCheckpointCount} · Vấn đề toàn vẹn: ${neuralAudit.problemCount}",
                        11f,
                        if (neuralAudit.problemCount == 0) successColor else errorColor,
                        true
                    )
                )
                neuralAudit.generatedAt?.let {
                    neuralAuditCard.addView(styledText("Thời điểm kiểm tra: $it", 10f, secondaryTextColor))
                }
                if (neuralAudit.receiptRecordsRead == 0 && neuralAudit.checkpointRecordsRead == 0) {
                    neuralAuditCard.addView(
                        styledText(
                            "CHƯA CÓ RECEIPT / CHECKPOINT. Điều này không có nghĩa AI đã được huấn luyện.",
                            11f,
                            warningColor,
                            true
                        )
                    )
                } else if (neuralAudit.entries.isEmpty()) {
                    neuralAuditCard.addView(
                        styledText("Không phát hiện bản ghi cần cảnh báo.", 11f, secondaryTextColor)
                    )
                } else {
                    neuralAudit.entries.take(10).forEach { entry ->
                        val identity = listOfNotNull(
                            entry.runId?.take(16),
                            entry.checkpointId?.take(16)
                        ).joinToString(" · ")
                        neuralAuditCard.addView(
                            styledText(
                                "${entry.status.replace('_', ' ')}" +
                                    if (identity.isBlank()) "" else " · $identity",
                                10f,
                                if (entry.status == "VERIFIED_SUCCESS" ||
                                    entry.status == "VERIFIED_CHECKPOINT_LINEAGE"
                                ) successColor else warningColor,
                                true
                            )
                        )
                        neuralAuditCard.addView(
                            styledText(entry.detail.take(220), 10f, secondaryTextColor)
                        )
                    }
                    if (neuralAudit.entries.size > 10) {
                        neuralAuditCard.addView(
                            styledText("Hiển thị 10 / ${neuralAudit.entries.size} mục kiểm toán.", 10f, mutedTextColor)
                        )
                    }
                }
            }
            else -> neuralAuditCard.addView(
                styledText(
                    "Chưa chạy P9. Kiểm toán chỉ đọc các tệp hiện có và không thay đổi trạng thái AI.",
                    11f,
                    secondaryTextColor
                )
            )
        }
        neuralAuditCard.addView(
            styledText(
                "P9 không khởi động Training, không phục hồi checkpoint và không thay đổi dữ liệu.",
                10f,
                secondaryTextColor
            )
        )
        val neuralAuditButton = Button(context).apply {
            text = if (neuralAudit.isLoading) "ĐANG KIỂM TRA P9..." else "KIỂM TRA RECEIPT / CHECKPOINT (P9)"
            isEnabled = !neuralAudit.isLoading
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(
                if (neuralAudit.isLoading) elevatedColor else sapphireColor,
                borderColor,
                14
            )
            minHeight = dp(48)
            setOnClickListener { onAuditNeuralTraining() }
        }
        neuralAuditCard.addView(
            neuralAuditButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        addCard(neuralAuditCard)

        addSectionHeading(
            "KIỂM KÊ G3 CANDIDATE / FORECAST / EVALUATION",
            "Dùng receipt đã lưu trên thiết bị. Chỉ chạy OOS khi Candidate Bank và toàn bộ Forecast/Evaluation receipt khớp chính xác."
        )
        val g3Card = card()
        val g3ManualRequestButton = Button(context).apply {
            text = if (g3WorkflowRunning) "ĐANG XỬ LÝ G3..." else "YÊU CẦU DỰ BÁO G3 · MỘT PHIÊN (SHADOW)"
            isEnabled = !g3WorkflowRunning
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 14)
            minHeight = dp(48)
            setOnClickListener { showRequestG3ForecastDialog() }
        }
        g3Card.addView(
            g3ManualRequestButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) }
        )
        val g3CreateBankButton = Button(context).apply {
            text = if (g3WorkflowRunning) "ĐANG XỬ LÝ G3..." else "KHAI BÁO CANDIDATE BANK V2"
            isEnabled = !g3WorkflowRunning
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
            background = roundedDrawable(sapphireColor, cyanColor, 14)
            minHeight = dp(48)
            setOnClickListener { showCreateG3CandidateBankDialog() }
        }
        g3Card.addView(
            g3CreateBankButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )
        g3WorkflowMessage?.let {
            g3Card.addView(styledText(it, 10f, if (it.contains("TỪ CHỐI") || it.contains("LỖI")) errorColor else secondaryTextColor))
        }
        when {
            g3OosInventory.isLoading -> g3Card.addView(
                styledText("ĐANG KIỂM KÊ G3 RECEIPTS...", 12f, warningColor, true)
            )
            g3OosInventory.error != null -> g3Card.addView(
                styledText(g3OosInventory.error, 11f, errorColor)
            )
            g3OosInventory.hasRun -> {
                g3Card.addView(
                    styledText(
                        "Candidate Bank: ${g3OosInventory.validCandidateBankCount} hợp lệ / ${g3OosInventory.candidateBankFileCount} tệp · lỗi ${g3OosInventory.invalidCandidateBankCount}",
                        11f,
                        primaryTextColor,
                        true
                    )
                )
                g3Card.addView(
                    styledText(
                        "Forecast: ${g3OosInventory.validForecastReceiptCount} hợp lệ · lỗi ${g3OosInventory.invalidForecastReceiptCount}",
                        11f,
                        secondaryTextColor
                    )
                )
                g3Card.addView(
                    styledText(
                        "Evaluation: ${g3OosInventory.validEvaluationReceiptCount} hợp lệ · lỗi ${g3OosInventory.invalidEvaluationReceiptCount}",
                        11f,
                        secondaryTextColor
                    )
                )
                if (g3OosInventory.banks.isEmpty()) {
                    g3Card.addView(
                        styledText(
                            "CHƯA CÓ CANDIDATE BANK TRÊN THIẾT BỊ. Chưa thể chạy OOS từ dữ liệu hiện có.",
                            11f,
                            warningColor,
                            true
                        )
                    )
                } else {
                    g3OosInventory.banks.take(10).forEach { bank ->
                        g3Card.addView(
                            styledText(
                                (bank.productId ?: "BANK KHÔNG HỢP LỆ") +
                                    " · " + bank.drawSlot.orEmpty() +
                                    " · " + bank.scope.orEmpty(),
                                11f,
                                cyanColor,
                                true
                            )
                        )
                        if (!bank.isValid) {
                            g3Card.addView(
                                styledText(
                                    "BANK lỗi: ${bank.validationError ?: "không rõ nguyên nhân"}",
                                    10f,
                                    errorColor
                                )
                            )
                        } else {
                            if (bank.targetSessionLabels.isNotEmpty()) {
                                g3Card.addView(
                                    styledText(
                                        "Phiên mục tiêu: " + bank.targetSessionLabels.take(6).joinToString(", "),
                                        10f,
                                        secondaryTextColor
                                    )
                                )
                            }
                            g3Card.addView(
                                styledText(
                                    "Target: ${bank.expectedTargetCount} · Forecast duy nhất: ${bank.uniqueForecastTargetCount} · thiếu Forecast: ${bank.missingForecastTargets.size} · Forecast trùng: ${bank.ambiguousForecastTargets.size}",
                                    10f,
                                    secondaryTextColor
                                )
                            )
                            bank.validationError?.let { readinessBlock ->
                                g3Card.addView(
                                    styledText("OOS bị khóa: $readinessBlock", 10f, warningColor, true)
                                )
                            }
                            if (bank.targetSessionLabels.isNotEmpty()) {
                                val freezeForecastButton = Button(context).apply {
                                    text = "ĐÓNG BĂNG FORECAST TRƯỚC PHIÊN"
                                    isEnabled = !g3WorkflowRunning && !g3OosRun.isRunning && !bank.isReadyForOos
                                    isAllCaps = false
                                    textSize = 10f
                                    setTextColor(primaryTextColor)
                                    background = roundedDrawable(elevatedColor, borderColor, 12)
                                    minHeight = dp(42)
                                    setOnClickListener { onFreezeG3Forecasts(bank.bankId) }
                                }
                                g3Card.addView(
                                    freezeForecastButton,
                                    LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT
                                    ).apply { topMargin = dp(7) }
                                )
                                g3Card.addView(
                                    styledText(
                                        "EVALUATION TỰ ĐỘNG · WorkManager kiểm tra theo chu kỳ; chỉ ghi nhận khi Canonical TRUE khớp chính xác phiên.",
                                        10f,
                                        secondaryTextColor,
                                        true
                                    ),
                                    LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT
                                    ).apply { topMargin = dp(7) }
                                )
                            }
                            if (bank.orphanG3EvaluationCount > 0) {
                                g3Card.addView(
                                    styledText(
                                        "Evaluation mồ côi: ${bank.orphanG3EvaluationCount}",
                                        10f,
                                        warningColor
                                    )
                                )
                            }
                            if (bank.invalidJournalEntryCount > 0) {
                                g3Card.addView(
                                    styledText(
                                        "Receipt hỏng trong journal: ${bank.invalidJournalEntryCount}",
                                        10f,
                                        errorColor
                                    )
                                )
                            }
                            if (bank.evaluationVersions.isEmpty()) {
                                g3Card.addView(
                                    styledText("Chưa có Evaluation G3 khớp Forecast.", 10f, warningColor)
                                )
                            } else {
                                bank.evaluationVersions.forEach { version ->
                                    val versionLabel = version.evaluationVersion ?: "KHÔNG CÓ VERSION"
                                    g3Card.addView(
                                        styledText(
                                            "Eval $versionLabel · khớp ${version.coveredTargetCount}/${bank.expectedTargetCount} · thiếu ${version.missingTargetCount} · trùng ${version.ambiguousTargetCount} · sai lineage ${version.mismatchedTargetCount}",
                                            10f,
                                            if (version.isComplete) successColor else warningColor
                                        )
                                    )
                                    val selectedVersion = version.evaluationVersion
                                    if (bank.isReadyForOos && version.isComplete && !selectedVersion.isNullOrBlank()) {
                                        val runOosButton = Button(context).apply {
                                            text = "CHẠY OOS SHADOW · " + versionLabel
                                            isAllCaps = false
                                            textSize = 11f
                                            isEnabled = !g3OosRun.isRunning
                                            setTextColor(primaryTextColor)
                                            background = roundedDrawable(sapphireColor, borderColor, 12)
                                            minHeight = dp(42)
                                            setOnClickListener { onRunStoredG3Oos(bank.bankId, selectedVersion) }
                                        }
                                        g3Card.addView(
                                            runOosButton,
                                            LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT
                                            ).apply { topMargin = dp(7) }
                                        )
                                    }
                                }
                            }
                            g3Card.addView(
                                styledText(
                                    if (bank.isReadyForOos) {
                                        "ĐỦ RECEIPT CHO OOS · chưa phải chứng nhận thống kê/promotion"
                                    } else {
                                        "CHƯA ĐỦ RECEIPT CHO OOS"
                                    },
                                    10f,
                                    if (bank.isReadyForOos) successColor else warningColor,
                                    true
                                )
                            )
                        }
                    }
                    if (g3OosInventory.banks.size > 10) {
                        g3Card.addView(
                            styledText(
                                "Hiển thị 10 / ${g3OosInventory.banks.size} Candidate Bank.",
                                10f,
                                mutedTextColor
                            )
                        )
                    }
                }
            }
        }
        when {
            g3OosRun.isRunning -> g3Card.addView(
                styledText("ĐANG CHẠY OOS TỪ RECEIPT BẤT BIẾN ĐÃ LƯU...", 11f, warningColor, true)
            )
            g3OosRun.error != null -> g3Card.addView(
                styledText(g3OosRun.error, 11f, errorColor, true)
            )
            g3OosRun.reportId != null -> {
                g3Card.addView(
                    styledText(
                        "OOS REPORT " + g3OosRun.persistenceStatus + " · " +
                            g3OosRun.targetDrawCount + " target · " + g3OosRun.evaluationVersion,
                        11f, successColor, true
                    )
                )
                g3Card.addView(styledText("Report ID: " + g3OosRun.reportId, 9f, mutedTextColor))
                g3OosRun.candidateResults.forEach { candidate ->
                    val pValue = candidate.holmAdjustedPValue?.let {
                        " · Holm p=" + String.format(Locale.ROOT, "%.4f", it)
                    }.orEmpty()
                    g3Card.addView(
                        styledText(
                            candidate.methodId +
                                " · mean " + String.format(Locale.ROOT, "%.4f", candidate.averageHitsPerTopTen) +
                                " / baseline " + String.format(Locale.ROOT, "%.4f", candidate.averageBaselineExpectedHits) +
                                " · Δ " + String.format(Locale.ROOT, "%+.4f", candidate.meanBaselineDelta) +
                                " · n=" + candidate.sampleCount + pValue,
                            10f, secondaryTextColor
                        )
                    )
                }
                g3Card.addView(
                    styledText(
                        g3OosRun.certificationStatus ?: "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                        10f, warningColor, true
                    )
                )
            }
        }
        g3Card.addView(
            styledText(
                "ĐỦ RECEIPT chỉ xác nhận tính đầy đủ của dữ liệu. Báo cáo OOS luôn DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED; không thay đổi model/weights và không bật Training/Promotion.",
                10f, secondaryTextColor
            )
        )
        val refreshG3Button = Button(context).apply {
            text = "KIỂM KÊ LẠI RECEIPT G3"
            isAllCaps = false
            textSize = 12f
            setTextColor(primaryTextColor)
            background = roundedDrawable(elevatedColor, borderColor, 14)
            minHeight = dp(46)
            setOnClickListener { onRefreshArchive() }
        }
        g3Card.addView(
            refreshG3Button,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        )
        addCard(g3Card)

        val g3ReportsCard = card()
        g3ReportsCard.addView(styledText("G3 · LỊCH SỬ OOS REPORT", 12f, cyanColor, true))
        when {
            g3OosReports.isLoading ->
                g3ReportsCard.addView(styledText("ĐANG ĐỌC G3 OOS REPORT JOURNAL...", 11f, secondaryTextColor))
            g3OosReports.error != null ->
                g3ReportsCard.addView(styledText(g3OosReports.error, 11f, errorColor, true))
            !g3OosReports.hasRun ->
                g3ReportsCard.addView(styledText("CHƯA KIỂM KÊ G3 OOS REPORT JOURNAL.", 11f, secondaryTextColor))
            else -> {
                g3ReportsCard.addView(styledText(
                    "FILE ${g3OosReports.totalFileCount} · HỢP LỆ ${g3OosReports.validReportCount} · LỖI ${g3OosReports.invalidReportCount}",
                    10f,
                    if (g3OosReports.invalidReportCount == 0) successColor else warningColor,
                    true
                ))
                if (g3OosReports.reports.isEmpty()) {
                    g3ReportsCard.addView(styledText("CHƯA CÓ G3 OOS REPORT ĐÃ LƯU.", 11f, secondaryTextColor))
                }
                g3OosReports.reports.take(10).forEachIndexed { index, report ->
                    g3ReportsCard.addView(styledText(
                        (index + 1).toString() + ". " + report.productId + " · " +
                            report.drawSlot + " · " + report.scope + " · FORMAT v" + report.formatVersion,
                        11f, primaryTextColor, true
                    ))
                    g3ReportsCard.addView(styledText(
                        "Bank " + report.bankId.take(12) + "… · " + report.targetDrawCount +
                            " target · " + report.candidateCount + " candidate · Eval " + report.evaluationVersion,
                        10f, secondaryTextColor
                    ))
                    g3ReportsCard.addView(styledText(
                        "OOS: " + report.oosRange + " · " + report.familyWiseTestCount + " kiểm định gia đình",
                        10f, mutedTextColor
                    ))
                    report.results.forEach { result ->
                        val holm = result.holmAdjustedPValue?.let {
                            " · Holm p=" + String.format(Locale.ROOT, "%.4f", it)
                        } ?: " · Holm p: N/A"
                        g3ReportsCard.addView(styledText(
                            result.methodId +
                                " · mean " + String.format(Locale.ROOT, "%.3f", result.averageHitsPerTopTen) +
                                " / baseline " + String.format(Locale.ROOT, "%.3f", result.averageBaselineExpectedHits) +
                                " · Δ " + String.format(Locale.ROOT, "%+.3f", result.meanBaselineDelta) +
                                " · n=" + result.sampleCount + holm + " · " + result.statisticalStatus,
                            10f, secondaryTextColor
                        ))
                    }
                    g3ReportsCard.addView(styledText(report.certificationStatus, 9f, warningColor, true))
                    g3ReportsCard.addView(divider())
                }
                if (g3OosReports.reports.size > 10) {
                    g3ReportsCard.addView(styledText(
                        "Hiển thị 10 / ${g3OosReports.reports.size} báo cáo G3.",
                        10f, mutedTextColor
                    ))
                }
                g3OosReports.invalidEntries.take(5).forEach { invalid ->
                    g3ReportsCard.addView(styledText(
                        "REPORT LỖI " + invalid.storageKey + " · " + invalid.reason,
                        9f, errorColor
                    ))
                }
            }
        }
        g3ReportsCard.addView(styledText(
            "Kho G3 chỉ đọc report bất biến đã lưu. Không chạy lại OOS, không sửa kết quả, không chọn Champion và không bật Training/Promotion.",
            10f, secondaryTextColor
        ))
        addCard(g3ReportsCard)


        val p6TracksCard = card()
        p6TracksCard.addView(styledText("P6 · KIỂM KÊ MODEL TRACKS (READ-ONLY)", 12f, cyanColor, true))
        when {
            p6PairedTracks.isLoading ->
                p6TracksCard.addView(styledText("ĐANG ĐỌC FORECAST / EVALUATION JOURNALS...", 11f, secondaryTextColor))
            p6PairedTracks.error != null ->
                p6TracksCard.addView(styledText(p6PairedTracks.error, 11f, errorColor, true))
            !p6PairedTracks.hasRun ->
                p6TracksCard.addView(styledText("CHƯA KIỂM KÊ MODEL TRACKS.", 11f, secondaryTextColor))
            else -> {
                p6TracksCard.addView(styledText(
                    "FORECAST FILE " + p6PairedTracks.forecastFileCount +
                        " · NUMERIC HỢP LỆ " + p6PairedTracks.validNumericForecastCount +
                        " · LỖI " + p6PairedTracks.invalidForecastCount,
                    10f, if (p6PairedTracks.invalidForecastCount == 0) successColor else warningColor, true
                ))
                p6TracksCard.addView(styledText(
                    "SHARED EVALUATION JOURNAL " + p6PairedTracks.evaluationJournalEntryCount +
                        " · HỢP LỆ " + p6PairedTracks.validEvaluationReceiptCount +
                        " · LỖI " + p6PairedTracks.invalidEvaluationCount,
                    10f, if (p6PairedTracks.invalidEvaluationCount == 0) successColor else warningColor, true
                ))
                p6PairedTracks.comparisonMessage?.let { message ->
                    p6TracksCard.addView(styledText(
                        message,
                        10f,
                        if (message.startsWith("ĐÃ LƯU")) successColor else warningColor,
                        true
                    ))
                }
                if (p6PairedTracks.tracks.isEmpty()) {
                    p6TracksCard.addView(styledText("CHƯA CÓ NUMERIC FORECAST TRACK ĐỂ ĐỐI CHIẾU.", 11f, secondaryTextColor))
                }
                p6PairedTracks.tracks.take(20).forEachIndexed { index, track ->
                    p6TracksCard.addView(styledText(
                        (index + 1).toString() + ". " + track.productId + " · " + track.drawSlot +
                            " · " + track.predictorId + " " + track.predictorVersion,
                        11f, primaryTextColor, true
                    ))
                    p6TracksCard.addView(styledText(
                        "Track " + track.modelTrackId + " · Model " + track.modelVersion +
                            " · Policy " + track.scorePolicyVersion + " · Budget " + track.ticketBudget,
                        9f, mutedTextColor
                    ))
                    p6TracksCard.addView(styledText(
                        "Eval " + (track.evaluationVersion ?: "CHƯA CÓ") +
                            " · Forecast " + track.forecastCount +
                            " · Evaluation khớp " + track.matchedEvaluationCount +
                            " · Thiếu " + track.missingEvaluationCount +
                            " · Sai liên kết " + track.invalidEvaluationCount +
                            " · Trùng target " + track.duplicateTargetCount,
                        10f, secondaryTextColor
                    ))
                    p6TracksCard.addView(styledText(
                        "Target " + (track.firstTargetAt ?: "N/A") + " → " +
                            (track.lastTargetAt ?: "N/A") + " · Input cutoff mới nhất " +
                            (track.latestInputCutoffAt ?: "N/A"),
                        9f, mutedTextColor
                    ))
                    p6TracksCard.addView(styledText(
                        if (track.hasCompleteEvaluationCoverage)
                            "ĐỦ EVALUATION CHO TRACK NÀY · comparator vẫn phải xác minh track đối ứng"
                        else
                            "CHƯA ĐỦ ĐIỀU KIỆN · không dùng track này để so sánh",
                        9f, if (track.hasCompleteEvaluationCoverage) successColor else warningColor, true
                    ))
                    p6TracksCard.addView(divider())
                }
                if (p6PairedTracks.tracks.size > 20) {
                    p6TracksCard.addView(styledText(
                        "Hiển thị 20 / " + p6PairedTracks.tracks.size + " track.",
                        10f, mutedTextColor
                    ))
                }
                val eligibleTrackCount = p6PairedTracks.tracks.count {
                    it.hasCompleteEvaluationCoverage && !it.evaluationVersion.isNullOrBlank()
                }
                val pairedButton = Button(context).apply {
                    text = if (p6PairedTracks.isComparisonRunning) "ĐANG CHẠY PAIRED COMPARISON..."
                        else "CHỌN CHAMPION / CHALLENGER · CHẠY PAIRED"
                    isEnabled = !p6PairedTracks.isComparisonRunning && eligibleTrackCount >= 2
                    setOnClickListener { showP6ChampionSelection(p6PairedTracks.tracks) }
                }
                p6TracksCard.addView(
                    pairedButton,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                        topMargin = dp(8)
                    }
                )
                if (eligibleTrackCount < 2) {
                    p6TracksCard.addView(styledText(
                        "CẦN ÍT NHẤT 2 MODEL TRACK CÓ EVALUATION ĐẦY ĐỦ. KHÔNG TẠO DỮ LIỆU THAY THẾ.",
                        9f, mutedTextColor
                    ))
                }
            }
        }
        p6TracksCard.addView(styledText(
            "Chỉ đọc receipt đã lưu và tái kiểm tra score từ canonical TRUE. Không tự gán Champion/Challenger, không tạo dữ liệu và không bật Training/Promotion.",
            10f, secondaryTextColor
        ))
        addCard(p6TracksCard)

        val p6Card = card()
        p6Card.addView(styledText("P6 · BÁO CÁO PAIRED CHAMPION–CHALLENGER", 12f, cyanColor, true))
        when {
            p6PairedReports.isLoading ->
                p6Card.addView(styledText("ĐANG ĐỌC P6 REPORT JOURNAL...", 11f, secondaryTextColor))
            p6PairedReports.error != null ->
                p6Card.addView(styledText(p6PairedReports.error, 11f, errorColor, true))
            !p6PairedReports.hasRun ->
                p6Card.addView(styledText("CHƯA KIỂM KÊ P6 REPORT JOURNAL.", 11f, secondaryTextColor))
            else -> {
                p6Card.addView(styledText(
                    "FILE ${p6PairedReports.totalFileCount} · HỢP LỆ ${p6PairedReports.validReportCount} · LỖI ${p6PairedReports.invalidReportCount}",
                    10f,
                    if (p6PairedReports.invalidReportCount == 0) successColor else warningColor,
                    true
                ))
                if (p6PairedReports.reports.isEmpty()) {
                    p6Card.addView(styledText("CHƯA CÓ P6 PAIRED REPORT ĐÃ LƯU.", 11f, secondaryTextColor))
                }
                p6PairedReports.reports.take(10).forEachIndexed { index, report ->
                    p6Card.addView(styledText(
                        (index + 1).toString() + ". " + report.productId + " · " +
                            report.drawSlot + " · FORMAT v" + report.formatVersion,
                        11f, primaryTextColor, true
                    ))
                    p6Card.addView(styledText(
                        "Champion: " + report.championTrackId + " · " +
                            report.championPredictorVersion + " · Model " + report.championModelVersion,
                        10f, secondaryTextColor
                    ))
                    p6Card.addView(styledText(
                        "OOS: " + report.oosRange + " · " + report.targetDrawCount +
                            " target · Eval " + report.evaluationVersion,
                        10f, mutedTextColor
                    ))
                    p6Card.addView(styledText(
                        "Đánh giá: " + report.evaluatedAt + " · " +
                            report.challengerCount + " Challenger · " +
                            report.familyWiseTestCount + " kiểm định",
                        10f, mutedTextColor
                    ))
                    report.results.forEach { result ->
                        val interval = if (result.studentTLower95 != null && result.studentTUpper95 != null) {
                            " · t95 [" +
                                String.format(Locale.ROOT, "%.3f", result.studentTLower95) + ", " +
                                String.format(Locale.ROOT, "%.3f", result.studentTUpper95) + "]"
                        } else " · t95: N/A"
                        val holm = result.holmAdjustedPValue?.let {
                            " · Holm p=" + String.format(Locale.ROOT, "%.4f", it)
                        } ?: " · Holm p: N/A"
                        p6Card.addView(styledText(
                            result.challengerTrackId + " · Δ " +
                                String.format(Locale.ROOT, "%+.3f", result.meanHitsDeltaPerTicket) +
                                " hit/vé · Champion " +
                                String.format(Locale.ROOT, "%.3f", result.championAverageHitsPerTicket) +
                                " · Challenger " +
                                String.format(Locale.ROOT, "%.3f", result.challengerAverageHitsPerTicket) +
                                " · n=" + result.drawCount + interval + holm +
                                " · " + result.statisticalStatus,
                            10f, secondaryTextColor
                        ))
                    }
                    p6Card.addView(styledText(report.certificationStatus, 9f, warningColor, true))
                    p6Card.addView(divider())
                }
                if (p6PairedReports.reports.size > 10) {
                    p6Card.addView(styledText(
                        "Hiển thị 10 / ${p6PairedReports.reports.size} báo cáo P6.",
                        10f, mutedTextColor
                    ))
                }
                p6PairedReports.invalidEntries.take(5).forEach { invalid ->
                    p6Card.addView(styledText(
                        "REPORT LỖI " + invalid.storageKey + " · " + invalid.reason,
                        9f, errorColor
                    ))
                }
            }
        }
        p6Card.addView(styledText(
            "Kho này chỉ đọc báo cáo đã lưu. Không chạy lại so sánh, không chọn Champion, không đổi weights và không kích hoạt Training/Promotion.",
            10f, secondaryTextColor
        ))
        addCard(p6Card)

        addSectionHeading(
            "LỊCH SỬ KỲ QUAY",
            "Tối đa 50 bản ghi từ 5 sản phẩm / 6 phiên. Sắp xếp toàn cục theo NGÀY QUAY mới nhất trước; hàng 1–6 là sáu kỳ gần hôm nay nhất. Không dùng thời điểm lưu để xếp thứ tự."
        )
        when {
            archive.isLoading -> addCard(messageCard("ĐANG TẢI LỊCH SỬ", "Danh sách sẽ hiển thị sau khi đọc kho hoàn tất."))
            archive.error != null -> addCard(messageCard("CHƯA ĐỌC ĐƯỢC KHO", archive.error))
            archive.recentRecords.isEmpty() -> addCard(
                messageCard(
                    "CHƯA CÓ BẢN GHI",
                    "Chưa có kết quả đã được xác minh và lưu vào lịch sử chuẩn."
                )
            )
            else -> archive.recentRecords.forEachIndexed { index, record ->
                addCard(createArchiveRecordCard(index + 1, record))
            }
        }
    }

    private fun showP6ChampionSelection(allTracks: List<P6PairedTrackUiState>) {
        val eligible = allTracks.filter {
            it.hasCompleteEvaluationCoverage && !it.evaluationVersion.isNullOrBlank()
        }
        if (eligible.size < 2) {
            Toast.makeText(context, "Chưa đủ 2 track hợp lệ để so sánh P6.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = eligible.map(::p6TrackLabel).toTypedArray()
        var selectedChampion = 0
        AlertDialog.Builder(context)
            .setTitle("Chọn Champion đã được khai báo")
            .setSingleChoiceItems(labels, selectedChampion) { _, which -> selectedChampion = which }
            .setNegativeButton("HỦY", null)
            .setPositiveButton("TIẾP") { _, _ ->
                val champion = eligible[selectedChampion]
                val compatible = eligible.filter {
                    it.modelTrackId != champion.modelTrackId &&
                        it.productId == champion.productId &&
                        it.drawSlot == champion.drawSlot &&
                        it.evaluationVersion == champion.evaluationVersion &&
                        it.scorePolicyVersion == champion.scorePolicyVersion &&
                        it.ticketBudget == champion.ticketBudget
                }
                if (compatible.isEmpty()) {
                    Toast.makeText(context, "Không có Challenger cùng product/slot/policy/budget và evaluation version.", Toast.LENGTH_LONG).show()
                } else {
                    showP6ChallengerSelection(champion, compatible)
                }
            }
            .show()
    }

    private fun showP6ChallengerSelection(
        champion: P6PairedTrackUiState,
        candidates: List<P6PairedTrackUiState>
    ) {
        val labels = candidates.map(::p6TrackLabel).toTypedArray()
        val checked = BooleanArray(candidates.size)
        AlertDialog.Builder(context)
            .setTitle("Khai báo nhóm Challenger")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNegativeButton("HỦY", null)
            .setPositiveButton("CHẠY PAIRED") { _, _ ->
                val challengerIds = candidates.indices.filter { checked[it] }.map { candidates[it].selectionId }
                when {
                    challengerIds.isEmpty() -> Toast.makeText(context, "Phải chọn ít nhất một Challenger.", Toast.LENGTH_LONG).show()
                    challengerIds.size > 100 -> Toast.makeText(context, "Tối đa 100 Challenger cho một family.", Toast.LENGTH_LONG).show()
                    else -> onRunP6PairedComparison(champion.selectionId, challengerIds)
                }
            }
            .show()
    }

    private fun p6TrackLabel(track: P6PairedTrackUiState): String =
        track.productId + " · " + track.drawSlot + " · " +
            track.predictorId + " " + track.predictorVersion + " · " +
            track.modelVersion + " · eval " + track.evaluationVersion +
            " · n=" + track.forecastCount
    private fun createArchiveRecordCard(
        index: Int,
        record: ArchiveRecordUiState
    ): LinearLayout = card().apply {
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(
            styledText("$index. ${record.productId}", 13f, primaryTextColor, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        heading.addView(
            factPill(record.drawSlot),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        addView(heading)
        addView(styledText("MÃ KỲ: ${record.drawId}", 11f, cyanColor, true))
        addView(styledText("NGÀY QUAY: ${record.drawAt}", 11f, secondaryTextColor))
        addView(styledText("THỜI ĐIỂM LƯU: ${record.savedAt}", 11f, secondaryTextColor))
        addView(
            styledText("KẾT QUẢ: ${record.result}", 13f, primaryTextColor, true),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) }
        )
        addView(styledText("BẰNG CHỨNG LIÊN KẾT: ${record.evidenceCount}/4", 10f, mutedTextColor))
    }

    private fun addPageHeading(title: String, subtitle: String) {
        content.addView(styledText(title, 22f, primaryTextColor, true))
        content.addView(
            styledText(subtitle, 12f, secondaryTextColor),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5); bottomMargin = dp(16) }
        )
    }

    private fun addSectionHeading(title: String, subtitle: String) {
        content.addView(
            styledText(title, 15f, primaryTextColor, true),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        content.addView(
            styledText(subtitle, 11f, secondaryTextColor),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(10) }
        )
    }

    private fun addCard(view: View) {
        content.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        )
    }

    private fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(17), dp(16), dp(17), dp(16))
        background = roundedGlossDrawable(
            LOTOSIUiTheme.cardGradient,
            cyanColor,
            LOTOSIUiTheme.CARD_RADIUS_DP
        )
        elevation = dp(3).toFloat()
    }

    private fun metricCard(label: String, value: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(9), dp(11), dp(9), dp(11))
        background = roundedGlossDrawable(
            LOTOSIUiTheme.metricGradient,
            cyanColor,
            14
        )
        elevation = dp(2).toFloat()
        addView(styledText(label, 9f, secondaryTextColor, true))
        addView(
            styledText(value, 20f, cyanColor, true),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        )
    }

    private fun messageCard(title: String, message: String): LinearLayout = card().apply {
        addView(styledText(title, 13f, cyanColor, true))
        addView(
            styledText(message, 11f, secondaryTextColor),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
    }

    private fun factPill(label: String): TextView = TextView(context).apply {
        text = label
        textSize = 9f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        setTextColor(cyanColor)
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = roundedDrawable(elevatedColor, borderColor, 12)
    }

    private fun navigationItem(symbol: String, label: String): TextView =
        TextView(context).apply {
            text = "$symbol\n$label"
            textSize = 10f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }

    private fun updateNavigationAppearance() {
        styleNavigation(homeNavigation, destination == Destination.HOME)
        styleNavigation(archiveNavigation, destination == Destination.ARCHIVE)
        styleNavigation(statisticsNavigation, destination == Destination.STATISTICS)
        styleNavigation(reportsNavigation, destination == Destination.REPORTS)
        styleNavigation(settingsNavigation, destination == Destination.SETTINGS)
    }

    private fun styleNavigation(view: TextView, selected: Boolean) {
        view.setTextColor(if (selected) primaryTextColor else secondaryTextColor)
        view.background = if (selected) {
            roundedGradientDrawable(
                LOTOSIUiTheme.primaryActionGradient,
                cyanColor,
                13
            )
        } else {
            RippleDrawable(
                ColorStateList.valueOf(borderColor),
                roundedDrawable(surfaceColor, surfaceColor, 13),
                null
            )
        }
    }

    private fun sessionStatus(product: ProductRowUiState): String = when {
        product.isDiscovering -> "ĐANG TÌM KỲ"
        product.isRefreshing -> "ĐANG XÁC MINH"
        product.lastRefreshStatus != null -> refreshStatusLabel(product.lastRefreshStatus)
        else -> "CHƯA CẬP NHẬT"
    }

    private fun statusColor(product: ProductRowUiState): Int {
        if (product.isDiscovering || product.isRefreshing) return warningColor
        return when (product.lastRefreshStatus) {
            "SAVED", "ALREADY_CURRENT" -> successColor
            "PENDING", "PENDING_RETRY_COOLDOWN", "NO_DATA", "NOT_PUBLISHED" -> warningColor
            "CONFLICT", "FAILED", "FAILED_RETRY_COOLDOWN", "STORAGE_REJECTED",
            "ADMISSION_REJECTED", "INVALID_CAPTURE", "INVALID_SOURCE_SET" -> errorColor
            else -> mutedTextColor
        }
    }

    private fun refreshStatusLabel(status: String): String = when (status) {
        "SAVED" -> "ĐÃ LƯU MỚI"
        "ALREADY_CURRENT" -> "ĐÃ CÓ TRONG KHO"
        "PENDING", "PENDING_RETRY_COOLDOWN" -> "CHỜ XÁC MINH"
        "CONFLICT" -> "MÂU THUẪN NGUỒN"
        "STORAGE_REJECTED" -> "KHO TỪ CHỐI"
        "ADMISSION_REJECTED" -> "KIỂM ĐỊNH TỪ CHỐI"
        "INVALID_CAPTURE", "INVALID_SOURCE_SET" -> "NGUỒN/DỮ LIỆU KHÔNG HỢP LỆ"
        "REFRESHING", "VERIFYING" -> "ĐANG XÁC MINH"
        "DISCOVERING" -> "ĐANG TÌM KỲ"
        "NO_DATA", "NOT_PUBLISHED" -> "CHƯA CÓ KỲ ĐƯỢC CÔNG BỐ"
        "AMBIGUOUS" -> "MÃ KỲ CHƯA RÕ"
        "INVALID_QUERY" -> "YÊU CẦU KHÔNG HỢP LỆ"
        "FAILED", "FAILED_RETRY_COOLDOWN" -> "LỖI · KHÔNG XÁC NHẬN"
        else -> status.replace('_', ' ')
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(borderColor)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1)
        ).apply { topMargin = dp(8) }
    }

    private fun styledText(
        value: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun weightedLayout(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun roundedDrawable(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(blend(fill, Color.WHITE, 0.055f), fill)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(LOTOSIUiTheme.CARD_BORDER_DP), stroke)
        }

    private fun roundedGradientDrawable(colors: IntArray, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            colors.map(::darkenGradientForContrast).toIntArray()
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun roundedGlossDrawable(colors: IntArray, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun darkenGradientForContrast(color: Int): Int {
        val factor = 0.70f
        return Color.rgb(
            (Color.red(color) * factor).toInt(),
            (Color.green(color) * factor).toInt(),
            (Color.blue(color) * factor).toInt()
        )
    }

    private fun blend(foreground: Int, background: Int, ratio: Float): Int {
        val inverse = 1f - ratio
        return Color.rgb(
            (Color.red(foreground) * ratio + Color.red(background) * inverse).toInt(),
            (Color.green(foreground) * ratio + Color.green(background) * inverse).toInt(),
            (Color.blue(foreground) * ratio + Color.blue(background) * inverse).toInt()
        )
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
