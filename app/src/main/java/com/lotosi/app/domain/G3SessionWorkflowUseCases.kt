package com.lotosi.app.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private val LOTOSI_SESSION_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

/** User-selected, local-date interval for a new immutable G3 Bank v2 manifest. */
data class G3SessionBankDeclarationRequest(
    val productId: String,
    val scope: ThreeDigitTopTenForecastScope,
    val startDate: LocalDate,
    val endDate: LocalDate,
    /** Original user action time for a single-session manual request. */
    val requestedAt: Instant? = null
)

/** Summary of one explicit batch action; pending targets are never scored as misses. */
data class G3SessionWorkflowSummary(
    val bankId: String,
    val targetSessionCount: Int,
    val completedCount: Int,
    val alreadyCompletedCount: Int = 0,
    val pendingCount: Int = 0,
    val rejectedCount: Int = 0,
    val details: List<String> = emptyList()
) {
    fun toDisplayText(): String = buildString {
        append("Bank ").append(bankId.take(12)).append("… · ")
        append(completedCount).append('/').append(targetSessionCount).append(" hoàn tất")
        if (alreadyCompletedCount > 0) append(" · ").append(alreadyCompletedCount).append(" đã có")
        if (pendingCount > 0) append(" · ").append(pendingCount).append(" chờ kết quả")
        if (rejectedCount > 0) append(" · ").append(rejectedCount).append(" bị từ chối")
        details.take(4).forEach { append("\n").append(it) }
    }
}

sealed interface G3SessionWorkflowResult {
    data class COMPLETED(val summary: G3SessionWorkflowSummary) : G3SessionWorkflowResult
    data class REJECTED(val reason: String) : G3SessionWorkflowResult
}

/** Narrow orchestration contracts used by the exact-target manual G3 request. */
fun interface G3SessionCandidateBankDeclarer {
    fun execute(request: G3SessionBankDeclarationRequest): ThreeDigitCandidateBankCreateResult
}

fun interface G3SessionCandidateBankFreezer {
    fun execute(bankId: String): G3SessionWorkflowResult
}

/**
 * Declares a session-bound Candidate Bank v2 from the product's canonical
 * schedule. Method families and predictor identities come only from the
 * existing source-backed engines / codec contract.
 */
class CreateG3SessionCandidateBankUseCase(
    private val createBank: CreateThreeDigitCandidateBankUseCase,
    private val clock: Clock,
    private val sourceCommitSha: String
) : G3SessionCandidateBankDeclarer {
    override fun execute(request: G3SessionBankDeclarationRequest): ThreeDigitCandidateBankCreateResult {
        val product = LotteryProduct.entries.singleOrNull { it.productId == request.productId }
            ?: return rejected("Sản phẩm G3 không tồn tại trong catalog LOTOSI.")
        if (product != LotteryProduct.MAX_3D && product != LotteryProduct.MAX_3D_PRO) {
            return rejected("Candidate Bank G3 chỉ hỗ trợ Max 3D hoặc Max 3D Pro.")
        }
        if (request.endDate.isBefore(request.startDate)) {
            return rejected("Ngày kết thúc không được trước ngày bắt đầu.")
        }
        if (request.startDate.isBefore(product.firstDrawDate)) {
            return rejected("Khoảng ngày bắt đầu trước kỳ quay đầu tiên của sản phẩm.")
        }
        val spanDays = ChronoUnit.DAYS.between(request.startDate, request.endDate)
        if (spanDays < 0L || spanDays > 36_500L) {
            return rejected("Khoảng ngày vượt giới hạn khai báo Candidate Bank.")
        }
        val slot = product.drawSlots.singleOrNull()
            ?: return rejected("Sản phẩm G3 phải có đúng một draw slot được cấu hình.")
        val sessions = (0..spanDays.toInt()).mapNotNull { offset ->
            val date = request.startDate.plusDays(offset.toLong())
            if (product.isScheduled(date.dayOfWeek, slot.slotId)) {
                ThreeDigitTargetSessionKeyCodec.create(product.productId, date, slot.slotId)
            } else {
                null
            }
        }
        if (sessions.isEmpty()) {
            return rejected("Khoảng ngày không có phiên quay hợp lệ theo lịch sản phẩm.")
        }
        if (sessions.size > 10_000) {
            return rejected("Số phiên khai báo vượt giới hạn 10.000.")
        }

        val currentAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val declaredAt = request.requestedAt ?: currentAt
        if (declaredAt.nano % 1_000_000 != 0 || declaredAt.isAfter(currentAt)) {
            return rejected("Thời điểm yêu cầu G3 phải dùng millisecond và không được nằm trong tương lai.")
        }
        val trainingFreezeAt = declaredAt.plusMillis(1)
        val firstWindow = ThreeDigitTargetSessionKeyCodec.window(sessions.first())
        if (!trainingFreezeAt.isBefore(firstWindow.windowStartAt)) {
            return rejected("Phiên đầu tiên đã mở cửa sổ công bố; không được khai báo hoặc đóng băng hồi tố.")
        }
        val predictor = when (request.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID to
                    ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                ThreeDigitV32ShadowEngine.PREDICTOR_ID to
                    ThreeDigitV32ShadowEngine.PREDICTOR_VERSION
        }
        val pool = LotteryDataPool.forProduct(product.productId)
            ?: return rejected("Sản phẩm G3 chưa có canonical data pool.")
        val createRequest = ThreeDigitCandidateBankRequest(
            bankVersion = "g3-bank-v2",
            productId = product.productId,
            poolId = pool.poolId,
            drawSlot = slot.slotId,
            scope = request.scope,
            predictorId = predictor.first,
            predictorVersion = predictor.second,
            modelVersion = G3SessionWorkflowContract.MODEL_VERSION,
            scorePolicyVersion = G3SessionWorkflowContract.SCORE_POLICY_VERSION,
            sourceCommitSha = sourceCommitSha,
            declaredAt = declaredAt,
            trainingFreezeAt = trainingFreezeAt,
            oosStartAt = sessions.first().targetLocalDate.atStartOfDay(LOTOSI_SESSION_ZONE).toInstant(),
            oosEndAt = sessions.last().targetLocalDate.plusDays(1)
                .atStartOfDay(LOTOSI_SESSION_ZONE).toInstant().minusMillis(1),
            expectedTargetDrawAts = emptyList(),
            methodIds = ThreeDigitCandidateBankCodec.supportedMethodIds(request.scope),
            expectedTargetSessions = sessions
        )
        return createBank.execute(createRequest)
    }

    private fun rejected(reason: String) =
        ThreeDigitCandidateBankCreateResult.REJECTED(reason)
}

/** Stable receipt IDs tie each frozen session to one immutable Bank manifest. */
object G3SessionForecastIdentity {
    fun runToken(
        bank: ThreeDigitCandidateBank,
        session: ThreeDigitTargetSessionKey
    ): String {
        require(bank.formatVersion == 2)
        require(session in bank.expectedTargetSessions)
        return bank.bankId.take(16) + "-" + session.sessionKeySha256.take(16)
    }

    fun forecastRunId(
        bank: ThreeDigitCandidateBank,
        session: ThreeDigitTargetSessionKey
    ): String =
        "g3.${bank.productId}.${bank.scope.name}.${runToken(bank, session)}"
}

/**
 * Computes one immutable product snapshot at the Bank's declared training
 * cutoff, then freezes all session forecasts before the first target window.
 * A partial immutable batch is reported and never overwritten/retried blindly.
 */
class FreezeG3CandidateBankSessionForecastsUseCase(
    private val bankStore: ThreeDigitCandidateBankStore,
    private val snapshotCreator: CreateDatasetSnapshotUseCase,
    private val snapshotStore: DatasetSnapshotStore,
    private val evidenceStore: SourceEvidenceStore,
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val freezeForecast: FreezeThreeDigitTopTenForecastUseCase,
    private val clock: Clock
) : G3SessionCandidateBankFreezer {
    override fun execute(bankId: String): G3SessionWorkflowResult {
        val bank = bankStore.read(bankId)
            ?: return rejected("Không tìm thấy Candidate Bank hoặc Bank không hợp lệ.")
        if (ThreeDigitCandidateBankCodec.validate(bank) != null || bank.formatVersion != 2) {
            return rejected("Chỉ Candidate Bank v2 hợp lệ mới được đóng băng Forecast session.")
        }
        if (bank.expectedTargetSessions.isEmpty()) {
            return rejected("Candidate Bank không có target session đã khai báo.")
        }
        val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        if (now.isBefore(bank.trainingFreezeAt)) {
            return rejected("Training freeze boundary chưa đến; chưa thể tạo snapshot.")
        }
        val firstWindow = ThreeDigitTargetSessionKeyCodec.window(bank.expectedTargetSessions.first())
        if (!now.isBefore(firstWindow.windowStartAt)) {
            return rejected("Cửa sổ phiên đầu tiên đã mở; hệ thống chặn đóng băng Forecast hồi tố.")
        }

        val runIds = bank.expectedTargetSessions.map { G3SessionForecastIdentity.forecastRunId(bank, it) }
        val existing = runIds.map { forecastStore.read(it) }
        if (existing.any { it != null }) {
            if (existing.all { it != null }) {
                val receipts = existing.filterNotNull()
                val valid = receipts.indices.all { index ->
                    val receipt = receipts[index]
                    ThreeDigitTopTenForecastReceiptCodec.validate(receipt) == null &&
                        receipt.forecastRunId == runIds[index] &&
                        receipt.targetSessionKey == bank.expectedTargetSessions[index] &&
                        receipt.productId == bank.productId &&
                        receipt.poolId == bank.poolId &&
                        receipt.drawSlot == bank.drawSlot &&
                        receipt.scope == bank.scope &&
                        receipt.predictorId == bank.predictorId &&
                        receipt.predictorVersion == bank.predictorVersion &&
                        receipt.modelVersion == bank.modelVersion &&
                        receipt.scorePolicyVersion == bank.scorePolicyVersion &&
                        receipt.inputCutoffAt == bank.trainingFreezeAt &&
                        receipts.all { it.inputSnapshotId == receipt.inputSnapshotId &&
                            it.historyFingerprint == receipt.historyFingerprint }
                }
                if (valid) {
                    return G3SessionWorkflowResult.COMPLETED(
                        G3SessionWorkflowSummary(
                            bankId, bank.expectedTargetSessions.size,
                            bank.expectedTargetSessions.size,
                            alreadyCompletedCount = bank.expectedTargetSessions.size,
                            details = listOf("Forecast receipts đã tồn tại và vượt qua kiểm tra lineage.")
                        )
                    )
                }
            }
            return rejected(
                "Journal Forecast có batch một phần hoặc lineage xung đột. Không ghi đè; cần audit receipt bất biến trước khi tiếp tục."
            )
        }

        val snapshot = when (val result = snapshotCreator.execute(
            CreateDatasetSnapshotRequest(
                productId = bank.productId,
                cutoffAt = bank.trainingFreezeAt,
                drawSlot = bank.drawSlot
            )
        )) {
            is DatasetSnapshotCreateResult.CREATED -> result.snapshot
            is DatasetSnapshotCreateResult.REJECTED -> return rejected(
                "Không tạo được snapshot từ canonical history + evidence: ${result.reason}"
            )
        }
        val persistedSnapshot = snapshotStore.read(snapshot.snapshotId)
            ?: return rejected("Snapshot không tồn tại sau khi ghi; không thể đóng băng Forecast.")
        if (DatasetSnapshotCodec.validate(persistedSnapshot) != null ||
            persistedSnapshot != snapshot
        ) return rejected("Snapshot read-back không khớp nội dung đã tạo.")
        // A historical draw ingested after the declared freeze time is not
        // admissible training evidence for this prospective SHADOW forecast.
        for (draw in persistedSnapshot.draws) {
            for (recordId in draw.evidenceRecordIdsBySource.values) {
                val evidence = evidenceStore.read(recordId)
                    ?: return rejected("Snapshot evidence is missing at the G3 freeze boundary.")
                if (evidence.observation.identity != draw.identity ||
                    evidence.observation.retrievedAt.isAfter(bank.trainingFreezeAt)
                ) return rejected("Snapshot contains source evidence captured after the declared training freeze.")
            }
        }
        if (snapshot.cutoffAt != bank.trainingFreezeAt ||
            snapshot.productId != bank.productId ||
            snapshot.poolId != bank.poolId ||
            snapshot.drawSlot != bank.drawSlot
        ) return rejected("Snapshot không khớp chính xác Bank freeze boundary.")

        val specialOutput = if (bank.scope == ThreeDigitTopTenForecastScope.SPECIAL_ONLY) {
            when (val result = ThreeDigitProspectiveSpecialShadowEngine.evaluate(snapshot)) {
                is ThreeDigitProspectiveShadowResult.READY -> result.output
                is ThreeDigitProspectiveShadowResult.REJECTED -> return rejected(result.reason)
            }
        } else null
        val v32Output = if (bank.scope == ThreeDigitTopTenForecastScope.V32_ALL_PRIZES) {
            when (val result = ThreeDigitV32ShadowEngine.evaluate(snapshot)) {
                is ThreeDigitV32ShadowResult.READY -> result.output
                is ThreeDigitV32ShadowResult.REJECTED -> return rejected(result.reason)
            }
        } else null
        val generatedMethods = specialOutput?.methods?.map { it.methodId } ?: listOf("ADAPTIVE_FINAL")
        if (generatedMethods != bank.candidates.map { it.methodId }) {
            return rejected("SHADOW engine method family differs from the immutable Bank manifest.")
        }

        var frozen = 0
        val details = mutableListOf<String>()
        for (session in bank.expectedTargetSessions) {
            val context = ThreeDigitTopTenSessionForecastContext(
                runToken = G3SessionForecastIdentity.runToken(bank, session),
                forecastCreatedAt = now,
                targetSessionKey = session,
                modelVersion = bank.modelVersion,
                scorePolicyVersion = bank.scorePolicyVersion
            )
            val result = when (bank.scope) {
                ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                    freezeForecast.freezeSpecialSession(requireNotNull(specialOutput), context)
                ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                    freezeForecast.freezeV32Session(requireNotNull(v32Output), context)
            }
            when (result) {
                is ThreeDigitTopTenFreezeResult.FROZEN -> frozen++
                is ThreeDigitTopTenFreezeResult.REJECTED -> {
                    details += "${session.targetLocalDate}/${session.drawSlot}: ${result.reason}"
                    return G3SessionWorkflowResult.COMPLETED(
                        G3SessionWorkflowSummary(
                            bankId, bank.expectedTargetSessions.size, frozen,
                            pendingCount = bank.expectedTargetSessions.size - frozen,
                            rejectedCount = 1,
                            details = details + "Batch đã ghi một phần; không tự ghi đè receipt."
                        )
                    )
                }
            }
        }
        return G3SessionWorkflowResult.COMPLETED(
            G3SessionWorkflowSummary(
                bankId, bank.expectedTargetSessions.size, frozen,
                details = listOf("Snapshot ${snapshot.snapshotId.take(12)}… · SHADOW only")
            )
        )
    }

    private fun rejected(reason: String) = G3SessionWorkflowResult.REJECTED(reason)
}

/**
 * Evaluates only forecasts whose exact session has one canonical TRUE actual.
 * Results are appended to the application's shared ForecastEvaluationStore.
 */
class EvaluateG3CandidateBankSessionForecastsUseCase(
    private val bankStore: ThreeDigitCandidateBankStore,
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val canonicalHistoryReader: CanonicalDrawHistoryReader,
    private val evaluateForecast: EvaluateThreeDigitTopTenForecastUseCase,
    private val clock: Clock
) {
    fun execute(bankId: String): G3SessionWorkflowResult {
        val bank = bankStore.read(bankId)
            ?: return rejected("Không tìm thấy Candidate Bank hoặc Bank không hợp lệ.")
        if (ThreeDigitCandidateBankCodec.validate(bank) != null || bank.formatVersion != 2) {
            return rejected("Chỉ Candidate Bank v2 hợp lệ mới được Evaluation.")
        }
        val journal = evaluationStore.readAll()
        if (journal.any { it is ForecastEvaluationReadResult.Invalid }) {
            return rejected("Shared Forecast Evaluation journal có record lỗi; fail-closed, không append.")
        }
        // The evaluator accepts the unprefixed token, then persists a scope-qualified
        // version. Use that exact persisted form for idempotent replay/conflict checks.
        val evaluationVersion = G3SessionWorkflowContract.EVALUATION_VERSION
        val persistedEvaluationVersion =
            G3SessionWorkflowContract.persistedEvaluationVersion(bank.scope)
        val validEvaluations = journal.filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .map { it.receipt }
        var evaluated = 0
        var already = 0
        var pending = 0
        var rejectedCount = 0
        val details = mutableListOf<String>()

        for (session in bank.expectedTargetSessions) {
            val runId = G3SessionForecastIdentity.forecastRunId(bank, session)
            val forecast = forecastStore.read(runId)
            if (forecast == null) {
                pending++
                details += "${session.targetLocalDate}: chưa có Forecast receipt."
                continue
            }
            if (ThreeDigitTopTenForecastReceiptCodec.validate(forecast) != null ||
                forecast.formatVersion != 3 ||
                forecast.forecastRunId != runId ||
                forecast.targetSessionKey != session ||
                forecast.productId != bank.productId ||
                forecast.poolId != bank.poolId ||
                forecast.drawSlot != bank.drawSlot ||
                forecast.scope != bank.scope ||
                forecast.predictorId != bank.predictorId ||
                forecast.predictorVersion != bank.predictorVersion ||
                forecast.modelVersion != bank.modelVersion ||
                forecast.scorePolicyVersion != bank.scorePolicyVersion ||
                forecast.inputCutoffAt != bank.trainingFreezeAt
            ) {
                rejectedCount++
                details += "${session.targetLocalDate}: Forecast lineage không khớp Bank."
                continue
            }

            val window = ThreeDigitTargetSessionKeyCodec.window(session)
            val matchingActuals = canonicalHistoryReader.readPoolHistory(
                poolId = bank.poolId,
                fromEpochMs = window.windowStartAt.toEpochMilli(),
                toEpochMs = window.windowEndAt.toEpochMilli(),
                drawSlot = bank.drawSlot
            ).filter { actual ->
                actual.identity.productId == bank.productId &&
                    actual.identity.drawSlot == bank.drawSlot &&
                    actual.identity.drawAt.atZone(LOTOSI_SESSION_ZONE).toLocalDate() ==
                    session.targetLocalDate
            }
            if (matchingActuals.isEmpty()) {
                pending++
                details += "${session.targetLocalDate}: chưa có canonical actual."
                continue
            }
            if (matchingActuals.size != 1) {
                rejectedCount++
                details += "${session.targetLocalDate}: canonical actual bị trùng/không đơn trị."
                continue
            }
            val actual = matchingActuals.single()
            if (actual.poolId != bank.poolId ||
                ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(session, actual.identity.drawAt) != null
            ) {
                rejectedCount++
                details += "${session.targetLocalDate}: actual pool/timestamp không khớp session."
                continue
            }
            if (actual.verificationStatus != VerificationStatus.TRUE.name) {
                pending++
                details += "${session.targetLocalDate}: actual chưa đạt TRUE."
                continue
            }

            val sameRunEvaluations = validEvaluations.filter { it.forecastRunId == runId }
            if (sameRunEvaluations.isNotEmpty()) {
                val exact = sameRunEvaluations.singleOrNull()?.let {
                    it.forecastReceiptSha256 == forecast.receiptSha256 &&
                        it.actualIdentity == actual.identity &&
                        it.evaluationVersion == persistedEvaluationVersion
                } == true
                if (exact) {
                    already++
                } else {
                    rejectedCount++
                    details += "${session.targetLocalDate}: Evaluation journal đã có lineage/version xung đột."
                }
                continue
            }

            when (val result = evaluateForecast.execute(
                forecastRunId = runId,
                actual = actual,
                evaluationVersion = evaluationVersion,
                evaluatedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
            )) {
                is ThreeDigitTopTenEvaluationResult.SCORED -> evaluated++
                is ThreeDigitTopTenEvaluationResult.REJECTED -> {
                    rejectedCount++
                    details += "${session.targetLocalDate}: ${result.reason}"
                }
            }
        }

        return G3SessionWorkflowResult.COMPLETED(
            G3SessionWorkflowSummary(
                bankId = bankId,
                targetSessionCount = bank.expectedTargetSessions.size,
                completedCount = evaluated + already,
                alreadyCompletedCount = already,
                pendingCount = pending,
                rejectedCount = rejectedCount,
                details = details
            )
        )
    }

    private fun rejected(reason: String) = G3SessionWorkflowResult.REJECTED(reason)
}

object G3SessionWorkflowContract {
    const val MODEL_VERSION = "g3-shadow-model-v1"
    const val SCORE_POLICY_VERSION = "g3-top10-score-v1"
    const val EVALUATION_VERSION = "session-v1"

    /** Exact version string written into the shared Evaluation journal for this scope. */
    fun persistedEvaluationVersion(scope: ThreeDigitTopTenForecastScope): String =
        "g3-top10-${scope.name.lowercase()}-$EVALUATION_VERSION"
}
