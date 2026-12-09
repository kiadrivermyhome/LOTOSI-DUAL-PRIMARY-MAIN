package com.lotosi.app.domain

/**
 * Code-defined model metadata only. This is not a durable Model Registry,
 * model loader, candidate selector, Champion record or Training trigger.
 */
enum class LOTOSIModelStreamStatus {
    SHADOW_DIAGNOSTIC_CONNECTED,
    SHADOW_FORECAST_EVALUATION_CONNECTED,
    G3_SHADOW_FORECAST_EVALUATION_CONNECTED,
    /** Product stream and result contract are registered; approved predictor source/runtime is not. */
    PREDICTOR_SOURCE_PENDING,
    NO_PREDICTOR_REGISTERED
}

data class LOTOSIModelPredictionContract(
    val mainNumberCount: Int,
    val mainNumberMax: Int,
    val bonusNumberCount: Int? = null,
    val bonusNumberMax: Int? = null,
    val bonusIsScoredSeparately: Boolean = true
) {
    init {
        require(mainNumberCount > 0)
        require(mainNumberMax >= mainNumberCount)
        require((bonusNumberCount == null) == (bonusNumberMax == null))
        require(bonusNumberCount == null || bonusNumberCount > 0)
        require(bonusNumberMax == null || bonusNumberMax >= bonusNumberCount!!)
    }
}

enum class LOTOSIModelTrainingInputScope {
    PRODUCT_HISTORY,
    ALL_SESSIONS
}

enum class LOTOSIModelEntryRole {
    SHADOW_PREDICTOR,
    SHADOW_METHOD,
    RANDOM_CONTROL_BASELINE
}

data class LOTOSIModelEntryDescriptor(
    val registryEntryId: String,
    val displayName: String,
    val predictorId: String,
    val predictorVersion: String,
    val predictionScope: String,
    val role: LOTOSIModelEntryRole,
    val methodId: String? = null
) {
    init {
        require(registryEntryId.isNotBlank())
        require(displayName.isNotBlank())
        require(predictorId.isNotBlank())
        require(predictorVersion.isNotBlank())
        require(predictionScope.isNotBlank())
        if (role == LOTOSIModelEntryRole.SHADOW_METHOD) {
            require(!methodId.isNullOrBlank())
        } else {
            require(methodId == null)
        }
    }
}

data class LOTOSIModelStreamDescriptor(
    val modelId: String,
    val productId: String,
    val poolId: String,
    val displayName: String,
    val drawSlots: List<String>,
    val trainingInputScope: LOTOSIModelTrainingInputScope,
    val status: LOTOSIModelStreamStatus,
    val entries: List<LOTOSIModelEntryDescriptor>,
    /** Typed product output contract; does not imply an executable predictor exists. */
    val predictionContract: LOTOSIModelPredictionContract? = null,
    val registrationDetail: String? = null,
    val championEntryId: String? = null,
    val candidateSelectionEnabled: Boolean = false,
    val trainingEnabled: Boolean = false,
    val promotionEnabled: Boolean = false
) {
    init {
        require(modelId.isNotBlank())
        require(productId.isNotBlank())
        require(poolId.isNotBlank())
        require(displayName.isNotBlank())
        require(drawSlots.isNotEmpty() && drawSlots.all { it.isNotBlank() })
        require(drawSlots.distinct().size == drawSlots.size)
        require(entries.map { it.registryEntryId }.distinct().size == entries.size)
        require(championEntryId == null)
        require(!candidateSelectionEnabled)
        require(!trainingEnabled)
        require(!promotionEnabled)
        if (status == LOTOSIModelStreamStatus.NO_PREDICTOR_REGISTERED ||
            status == LOTOSIModelStreamStatus.PREDICTOR_SOURCE_PENDING
        ) {
            require(entries.isEmpty())
        }
        require(registrationDetail == null || registrationDetail.isNotBlank())
    }
}

/**
 * Single code-defined inventory of the five product model streams.
 *
 * Engine IDs, versions, scopes and G3 method IDs are sourced from the existing
 * SHADOW engines and CandidateBank contract. Random control is classified as
 * a baseline diagnostic, never as a predictive candidate.
 */
object LOTOSIModelRegistry {
    private fun sixNumberEntry(modelId: String) = LOTOSIModelEntryDescriptor(
        registryEntryId = "${modelId}:six.shadow.online_logistic:online-logistic-v1",
        displayName = "Source-matched six-number online-logistic SHADOW scorer",
        predictorId = SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID,
        predictorVersion = SixNumberOnlineLogisticShadowEngine.PREDICTOR_VERSION,
        predictionScope = "MAIN_NUMBER_PER_NUMBER_RANKING",
        role = LOTOSIModelEntryRole.SHADOW_PREDICTOR
    )

    private fun lottoEntries(modelId: String) = listOf(
        LOTOSIModelEntryDescriptor(
            registryEntryId = "$modelId:lotto.shadow.online_logistic:MAIN",
            displayName = "LOTTO 5/35 MAIN 5/35 online-logistic SHADOW scorer",
            predictorId = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID,
            predictorVersion = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION,
            predictionScope = "MAIN_NUMBER_5_OF_35",
            role = LOTOSIModelEntryRole.SHADOW_PREDICTOR
        ),
        LOTOSIModelEntryDescriptor(
            registryEntryId = "$modelId:lotto.shadow.online_logistic:BONUS",
            displayName = "LOTTO 5/35 BONUS 1/12 independent online-logistic SHADOW scorer",
            predictorId = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID,
            predictorVersion = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION,
            predictionScope = "BONUS_NUMBER_1_OF_12",
            role = LOTOSIModelEntryRole.SHADOW_PREDICTOR
        )
    )

    private fun specialEntries(modelId: String) =
        ThreeDigitCandidateBankCodec.supportedMethodIds(ThreeDigitTopTenForecastScope.SPECIAL_ONLY)
            .map { methodId ->
                LOTOSIModelEntryDescriptor(
                    registryEntryId = "${modelId}:${ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID}:$methodId",
                    displayName = "Prospective SPECIAL-only SHADOW method",
                    predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
                    predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
                    predictionScope = "SPECIAL_ONLY_TOP_10",
                    role = LOTOSIModelEntryRole.SHADOW_METHOD,
                    methodId = methodId
                )
            }

    private fun v32Entries(modelId: String) = listOf(
        LOTOSIModelEntryDescriptor(
            registryEntryId = "${modelId}:${ThreeDigitV32ShadowEngine.PREDICTOR_ID}:ADAPTIVE_FINAL",
            displayName = "V3.2 all-prize pooled SHADOW method",
            predictorId = ThreeDigitV32ShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitV32ShadowEngine.PREDICTOR_VERSION,
            predictionScope = "ALL_PRIZES_POOLED_TOP_10",
            role = LOTOSIModelEntryRole.SHADOW_METHOD,
            methodId = "ADAPTIVE_FINAL"
        )
    )

    private fun randomControlEntry(modelId: String) = LOTOSIModelEntryDescriptor(
        registryEntryId = "${modelId}:${ThreeDigitMonteCarloRandomControlShadowEngine.PREDICTOR_ID}",
        displayName = "V3.2 random-control diagnostic baseline",
        predictorId = ThreeDigitMonteCarloRandomControlShadowEngine.PREDICTOR_ID,
        predictorVersion = ThreeDigitMonteCarloRandomControlShadowEngine.PREDICTOR_VERSION,
        predictionScope = "ALL_PRIZES_POOLED_RANDOM_CONTROL",
        role = LOTOSIModelEntryRole.RANDOM_CONTROL_BASELINE
    )

    private fun sixNumberStream(product: LotteryProduct, modelId: String) =
        LOTOSIModelStreamDescriptor(
            modelId = modelId,
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            displayName = product.displayName,
            drawSlots = product.drawSlots.map { it.slotId },
            trainingInputScope = LOTOSIModelTrainingInputScope.PRODUCT_HISTORY,
            status = LOTOSIModelStreamStatus.SHADOW_DIAGNOSTIC_CONNECTED,
            entries = listOf(sixNumberEntry(modelId))
        )

    private fun threeDigitStream(product: LotteryProduct, modelId: String) =
        LOTOSIModelStreamDescriptor(
            modelId = modelId,
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            displayName = product.displayName,
            drawSlots = product.drawSlots.map { it.slotId },
            trainingInputScope = LOTOSIModelTrainingInputScope.PRODUCT_HISTORY,
            status = LOTOSIModelStreamStatus.G3_SHADOW_FORECAST_EVALUATION_CONNECTED,
            entries = specialEntries(modelId) + v32Entries(modelId) + randomControlEntry(modelId)
        )

    val streams: List<LOTOSIModelStreamDescriptor> = listOf(
        sixNumberStream(LotteryProduct.POWER_6_55, "AI_POWER"),
        sixNumberStream(LotteryProduct.MEGA_6_45, "AI_MEGA"),
        LOTOSIModelStreamDescriptor(
            modelId = "AI_LOTTO",
            productId = LotteryProduct.LOTTO_5_35.productId,
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            displayName = LotteryProduct.LOTTO_5_35.displayName,
            drawSlots = listOf("DAY_13", "NIGHT_21"),
            trainingInputScope = LOTOSIModelTrainingInputScope.ALL_SESSIONS,
            status = LOTOSIModelStreamStatus.SHADOW_FORECAST_EVALUATION_CONNECTED,
            entries = lottoEntries("AI_LOTTO"),
            predictionContract = LOTOSIModelPredictionContract(
                mainNumberCount = 5,
                mainNumberMax = 35,
                bonusNumberCount = 1,
                bonusNumberMax = 12,
                bonusIsScoredSeparately = true
            ),
            registrationDetail = "LOTTO 5/35 SHADOW is connected to the existing online-logistic method with independent MAIN 5/35 and BONUS 1/12 scores. Inputs use ALL_SESSIONS; forecast target retains DAY_13/NIGHT_21. Neural Training and Promotion remain disabled."
        ),
        threeDigitStream(LotteryProduct.MAX_3D, "AI_MAX3D"),
        threeDigitStream(LotteryProduct.MAX_3D_PRO, "AI_MAX3D_PRO")
    )

    fun validate(): String? {
        val catalogIds = LotteryProduct.entries.map { it.productId }.toSet()
        if (streams.size != LotteryProduct.entries.size ||
            streams.map { it.productId }.toSet() != catalogIds
        ) return "Model Registry must contain each catalog product exactly once."

        if (streams.map { it.productId }.distinct().size != streams.size ||
            streams.map { it.modelId }.distinct().size != streams.size
        ) return "Model Registry contains duplicate product or model identities."

        val supervisor = LOTOSIGlobalSupervisor()
        for (stream in streams) {
            val product = LotteryProduct.entries.singleOrNull { it.productId == stream.productId }
                ?: return "Model Registry contains an unknown product."
            val expectedPool = LotteryDataPool.forProduct(product.productId)
                ?: return "Model Registry product has no canonical pool."
            if (stream.poolId != expectedPool.poolId ||
                stream.modelId != supervisor.modelIdFor(product.productId)
            ) return "Model Registry product/pool/model route is inconsistent."
            if (stream.drawSlots != product.drawSlots.map { it.slotId }) {
                return "Model Registry draw slots differ from the product catalog."
            }
        }

        val lotto = streams.single { it.productId == LotteryProduct.LOTTO_5_35.productId }
        if (lotto.modelId != "AI_LOTTO" ||
            lotto.poolId != LotteryDataPool.LOTTO_POOL.poolId ||
            lotto.trainingInputScope != LOTOSIModelTrainingInputScope.ALL_SESSIONS ||
            lotto.drawSlots != listOf("DAY_13", "NIGHT_21") ||
            lotto.entries.size != 2 ||
            lotto.status != LOTOSIModelStreamStatus.SHADOW_FORECAST_EVALUATION_CONNECTED ||
            lotto.entries.any {
                it.predictorId != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID ||
                    it.predictorVersion != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION ||
                    it.role != LOTOSIModelEntryRole.SHADOW_PREDICTOR
            } ||
            lotto.entries.map { it.predictionScope }.toSet() !=
                setOf("MAIN_NUMBER_5_OF_35", "BONUS_NUMBER_1_OF_12") ||
            lotto.predictionContract != LOTOSIModelPredictionContract(
                mainNumberCount = 5,
                mainNumberMax = 35,
                bonusNumberCount = 1,
                bonusNumberMax = 12,
                bonusIsScoredSeparately = true
            ) ||
            lotto.registrationDetail.isNullOrBlank()
        ) return "Lotto 5/35 must keep one ALL_SESSIONS stream, independently registered MAIN/BONUS SHADOW channels and disabled Training/Promotion."

        val sixNumber = streams.filter {
            it.productId == LotteryProduct.POWER_6_55.productId ||
                it.productId == LotteryProduct.MEGA_6_45.productId
        }
        if (sixNumber.any { stream ->
                stream.entries.size != 1 ||
                    stream.entries.single().predictorId != SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID ||
                    stream.entries.single().role != LOTOSIModelEntryRole.SHADOW_PREDICTOR
            }
        ) return "Mega/Power registry entries must match the existing per-number SHADOW scorer."

        val threeDigit = streams.filter {
            it.productId == LotteryProduct.MAX_3D.productId ||
                it.productId == LotteryProduct.MAX_3D_PRO.productId
        }
        if (threeDigit.any { stream ->
                stream.entries.count { it.role == LOTOSIModelEntryRole.SHADOW_METHOD } != 5 ||
                    stream.entries.count { it.role == LOTOSIModelEntryRole.RANDOM_CONTROL_BASELINE } != 1
            }
        ) return "3D registry must keep the exact source-backed method family and separate random baseline."

        if (threeDigit.any { stream ->
                stream.entries.filter { it.role == LOTOSIModelEntryRole.SHADOW_METHOD }
                    .map { it.predictionScope }.toSet() !=
                    setOf("SPECIAL_ONLY_TOP_10", "ALL_PRIZES_POOLED_TOP_10")
            }
        ) return "3D SPECIAL-only and V3.2 pooled scopes must remain separately represented."

        if (streams.any { stream ->
                stream.championEntryId != null || stream.candidateSelectionEnabled ||
                    stream.trainingEnabled || stream.promotionEnabled
            }
        ) return "Metadata inventory must not activate Champion, selection, Training or Promotion."

        return null
    }
}
