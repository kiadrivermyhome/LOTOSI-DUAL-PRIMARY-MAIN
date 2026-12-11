package com.lotosi.app.domain

import kotlin.math.sqrt

/**
 * Product-stream-scoped P3 semantic catalog. Catalogs remain DRAFT until the owner
 * records explicit approval evidence; calculators are deterministic and side-effect free.
 */
data class StandardFeatureModelCatalog(
    val productId: String,
    val poolId: String,
    val trainingScope: String,
    /** ALL_PRIZES and SPECIAL_ONLY are separate feature scopes within each 3D product. */
    val featureScope: String,
    val schema: FeatureSchemaDefinition,
    val catalog: FeatureSemanticCatalog
)

object StandardFeatureModelCatalogRegistry {
    const val CATALOG_VERSION = "p3-semantic-draw-id-v4-161-input"
    const val SCHEMA_VERSION = "p3-candidate-features-draw-id-v4-161-input"
    const val FORMULA_VERSION = "1.0.0"

    private enum class Metric(
        val fieldToken: String,
        val displayName: String,
        val unit: String,
        val formulaId: String,
        val expression: String,
        val description: String,
        val minimum: Double?
    ) {
        FREQUENCY(
            "FREQUENCY", "Frequency count", "occurrences",
            "lotosi.number.frequency.count",
            "count of appearances of this candidate in its own number channel within the declared pre-target window",
            "Number of times the exact candidate appeared in the selected main or special/bonus channel.",
            0.0
        ),
        DENSITY(
            "DENSITY", "Adjacent-number density", "neighborOccurrences",
            "lotosi.number.density.adjacent-count",
            "count of appearances of candidate-1 and candidate+1 in the same channel within the declared pre-target window; edge values are clipped to the channel range",
            "Occurrence count of the two immediate numeric neighbours; the candidate itself is excluded.",
            0.0
        ),
        HEAVY_LIGHT(
            "HEAVY_LIGHT", "Heavy/light baseline z-score", "standardScore",
            "lotosi.number.heavy-light.binomial-zscore",
            "(observedCount - N*p) / sqrt(N*p*(1-p)); p=mainNumberCount/mainNumberMax for MAIN and p=1/channelMax for SPECIAL or BONUS",
            "Signed deviation from the uniform per-draw inclusion baseline, scaled by the Bernoulli variance across independent draws.",
            null
        ),
        GAP(
            "GAP", "Gap in draws", "draws",
            "lotosi.number.gap.draw-count",
            "number of prior draws from the candidate's latest appearance through the immediately preceding draw; 1 means it appeared in the immediately preceding draw; no hit in window maps to windowDrawCount+1",
            "Draw-count recency in the candidate's own channel; no appearance in the declared window is represented as window size plus one.",
            0.0
        )
    }

    private enum class ThreeDigitMetric(
        val fieldToken: String,
        val displayName: String,
        val unit: String,
        val formulaId: String,
        val expression: String,
        val description: String,
        val minimum: Double?
    ) {
        FREQUENCY(
            "FREQUENCY", "Token frequency", "tokenOccurrences",
            "lotosi.threed.frequency.token-count",
            "count of exact three-character token appearances across all 20 validated SPECIAL/FIRST/SECOND/THIRD prize values in every prior draw in the snapshot",
            "Exact zero-padded token occurrence count within the explicitly selected prize scope.",
            0.0
        ),
        DENSITY(
            "DENSITY", "Adjacent-token density", "neighborOccurrences",
            "lotosi.threed.density.adjacent-token-count",
            "count of occurrences of the immediately adjacent numeric tokens token-1 and token+1 across all prize groups; three-character formatting is preserved and domain edges are clipped to 000..999",
            "Occurrence count for the two neighbouring three-digit tokens within the explicitly selected prize scope; candidate token is excluded.",
            0.0
        ),
        HEAVY_LIGHT(
            "HEAVY_LIGHT", "Uniform baseline deviation", "tokenOccurrences",
            "lotosi.threed.heavy-light.uniform-mean-delta",
            "observedTokenOccurrences - (allPrizeTokenOccurrences / 1000.0) over the same prior-history window",
            "Descriptive signed deviation from the equal-token mean within the explicitly selected prize scope; not a significance score or proof of predictive advantage.",
            null
        ),
        GAP(
            "GAP", "Token gap in draws", "draws",
            "lotosi.threed.gap.draw-count",
            "number of prior draws from the token's latest appearance in any prize group through the immediately preceding draw; 1 means it appeared in the immediately preceding draw; no hit maps to windowDrawCount+1",
            "Draw-count recency for the exact token within the explicitly selected prize scope.",
            0.0
        )
    }

    private class NumberMetricCalculator(
        override val formulaId: String,
        private val metric: Metric
    ) : FeatureValueCalculator {
        override val formulaVersion: String = FORMULA_VERSION

        override fun calculate(
            definition: FeatureSemanticDefinition,
            context: FeatureCalculationContext
        ): Double? {
            val parts = definition.fieldId.split('.')
            if (parts.size < 4) return null
            val stats = context.candidateStatistics(parts.take(2).joinToString(".")) ?: return null
            return when (metric) {
                Metric.FREQUENCY -> stats.frequencyCount.toDouble()
                Metric.DENSITY -> stats.adjacentDensityCount.toDouble()
                Metric.HEAVY_LIGHT -> stats.heavyLightScore
                Metric.GAP -> stats.gapDrawCount.toDouble()
            }
        }
    }

    private class ThreeDigitMetricCalculator(
        override val formulaId: String,
        private val metric: ThreeDigitMetric
    ) : FeatureValueCalculator {
        override val formulaVersion: String = FORMULA_VERSION

        override fun calculate(
            definition: FeatureSemanticDefinition,
            context: FeatureCalculationContext
        ): Double? {
            val parts = definition.fieldId.split('.')
            if (parts.size < 5) return null
            val stats = context.candidateStatistics(parts.take(3).joinToString(".")) ?: return null
            return when (metric) {
                ThreeDigitMetric.FREQUENCY -> stats.frequencyCount.toDouble()
                ThreeDigitMetric.DENSITY -> stats.adjacentDensityCount.toDouble()
                ThreeDigitMetric.HEAVY_LIGHT -> stats.heavyLightScore
                ThreeDigitMetric.GAP -> stats.gapDrawCount.toDouble()
            }
        }
    }

    val calculators: List<FeatureValueCalculator> by lazy {
        Metric.entries.map { NumberMetricCalculator(it.formulaId, it) } +
            ThreeDigitMetric.entries.map { ThreeDigitMetricCalculator(it.formulaId, it) }
    }

    val models: List<StandardFeatureModelCatalog> by lazy {
        val numberModels = listOf(
            LotteryProduct.POWER_6_55.productId,
            LotteryProduct.MEGA_6_45.productId,
            LotteryProduct.LOTTO_5_35.productId
        ).map { productId -> createModel(productId, "NUMBER_CHANNELS") }
        val threeDigitModels = listOf(
            LotteryProduct.MAX_3D.productId,
            LotteryProduct.MAX_3D_PRO.productId
        ).flatMap { productId ->
            listOf("ALL_PRIZES", "SPECIAL_ONLY").map { scope ->
                createModel(productId, scope)
            }
        }
        numberModels + threeDigitModels
    }

    private fun createModel(
        productId: String,
        featureScope: String
    ): StandardFeatureModelCatalog {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val pool = requireNotNull(LotteryDataPool.forProduct(productId))
        val sessionSlot = product.drawSlots.first().slotId
        val trainingScope = requireNotNull(DatasetSnapshotScope.trainingScope(productId, sessionSlot))
        val definitions = if (product.mainNumberCount != null) {
            buildNumberDefinitions(product)
        } else {
            require(featureScope == "ALL_PRIZES" || featureScope == "SPECIAL_ONLY")
            buildThreeDigitDefinitions(featureScope)
        }
        require(definitions.size <= FeatureSchemaCodec.MAX_FEATURE_FIELDS) {
            "Standard P3 feature catalog exceeds the schema field limit for " + productId
        }
        val scopedSchemaVersion = if (product.mainNumberCount == null) {
            SCHEMA_VERSION + "-" + featureScope.lowercase().replace('_', '-')
        } else {
            SCHEMA_VERSION
        }
        val schema = FeatureSchemaCodec.create(
            productId = productId,
            poolId = pool.poolId,
            drawSlot = trainingScope,
            schemaVersion = scopedSchemaVersion,
            fields = definitions.map { FeatureFieldDefinition(it.fieldId) }
        )
        val scopedCatalogVersion = if (product.mainNumberCount == null) {
            CATALOG_VERSION + "-" + featureScope.lowercase().replace('_', '-')
        } else {
            CATALOG_VERSION
        }
        val catalog = FeatureSemanticCatalogCodec.create(
            schema = schema,
            catalogVersion = scopedCatalogVersion,
            definitions = definitions
        )
        return StandardFeatureModelCatalog(
            productId = productId,
            poolId = pool.poolId,
            trainingScope = trainingScope,
            featureScope = featureScope,
            schema = schema,
            catalog = catalog
        )
    }

    /**
     * Enforces the canonical P3 semantic crosswalk for standard catalogs.
     * Approval metadata may differ, but every operational definition must
     * exactly match the registered field/formula/version/expression/source/
     * lookback/cutoff/unit/range contract. This prevents a field metric from
     * being rebound to a different calculator while still passing shape checks.
     */
    fun validateStandardCatalogSemantics(
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog
    ): String? {
        val legacySchema = schema.schemaVersion.startsWith("p3-candidate-features-draw-id-v2") ||
            schema.schemaVersion.startsWith("p3-candidate-features-draw-id-v3-160-input")
        val legacyCatalog = catalog.catalogVersion.startsWith("p3-semantic-draw-id-v2") ||
            catalog.catalogVersion.startsWith("p3-semantic-draw-id-v3-160-input")
        if (legacySchema || legacyCatalog) {
            return "Legacy standard feature Catalog is incompatible with the fixed 161-draw input contract; regenerate as DRAFT v4."
        }
        val standardSchema = schema.schemaVersion.startsWith(SCHEMA_VERSION)
        val standardCatalog = catalog.catalogVersion.startsWith(CATALOG_VERSION)
        if (!standardSchema && !standardCatalog) return null
        if (standardSchema != standardCatalog) {
            return "Standard feature schema and semantic Catalog versions must be registered together."
        }
        val expected = models.singleOrNull {
            it.productId == schema.productId &&
                it.poolId == schema.poolId &&
                it.trainingScope == schema.drawSlot &&
                it.schema.schemaVersion == schema.schemaVersion &&
                it.catalog.catalogVersion == catalog.catalogVersion
        } ?: return "Standard feature catalog identity is not registered for this product/scope/version."

        if (schema.schemaId != expected.schema.schemaId ||
            schema.fields != expected.schema.fields ||
            catalog.schemaId != schema.schemaId
        ) return "Standard feature catalog schema differs from its registered ordered field contract."
        if (catalog.definitions.size != expected.catalog.definitions.size) {
            return "Standard feature catalog definition count differs from its registered contract."
        }

        expected.catalog.definitions.zip(catalog.definitions).forEachIndexed { index, (registered, actual) ->
            if (registered.fieldId != actual.fieldId) {
                return "Standard feature catalog field order/identity differs at index $index."
            }
            val expectedWithApproval = registered.copy(
                approvalStatus = actual.approvalStatus,
                approvalReference = actual.approvalReference,
                approvedBy = actual.approvedBy,
                approvedAt = actual.approvedAt
            )
            if (actual != expectedWithApproval) {
                return "Standard feature semantic definition differs from its registered formula/metric contract: ${actual.fieldId}."
            }
        }
        return null
    }

    private fun buildNumberDefinitions(product: LotteryProduct): List<FeatureSemanticDefinition> {
        val windows = when (product) {
            LotteryProduct.MEGA_6_45,
            LotteryProduct.POWER_6_55 -> listOf(
                FeatureLookbackWindow.DrawCount(39),
                FeatureLookbackWindow.DrawCount(78),
                FeatureLookbackWindow.DrawCount(117)
            )
            LotteryProduct.LOTTO_5_35 -> listOf(
                FeatureLookbackWindow.DrawCount(30),
                FeatureLookbackWindow.DrawCount(60),
                FeatureLookbackWindow.DrawCount(120),
                FeatureLookbackWindow.DrawCount(160)
            )
            else -> error("Number feature windows are not configured for " + product.productId)
        }

        val channels = mutableListOf<Pair<String, Int>>()
        channels += "MAIN" to requireNotNull(product.mainNumberMax)
        when (product) {
            LotteryProduct.POWER_6_55 -> channels += "SPECIAL" to 55
            LotteryProduct.LOTTO_5_35 -> channels += "BONUS" to 12
            else -> Unit
        }

        return buildList {
            channels.forEach { (channel, maximum) ->
                for (candidate in 1..maximum) {
                    val subjectId = channel + "." + candidate.toString().padStart(2, '0')
                    windows.forEach { window ->
                        val token = windowToken(window)
                        Metric.entries.forEach { metric ->
                            val p = if (channel == "MAIN") {
                                requireNotNull(product.mainNumberCount).toDouble() /
                                    requireNotNull(product.mainNumberMax).toDouble()
                            } else {
                                1.0 / maximum.toDouble()
                            }
                            val expression = if (metric == Metric.HEAVY_LIGHT) {
                                "(observedCount - N*" + p + ") / sqrt(N*" + p + "*(1-" + p + "))"
                            } else {
                                metric.expression
                            }
                            add(
                                FeatureSemanticDefinition(
                                    fieldId = subjectId + "." + metric.fieldToken + "." + token,
                                    displayName = channel + " " + candidate + " " +
                                        metric.displayName + " (" + token + ")",
                                    description = metric.description,
                                    formulaId = metric.formulaId,
                                    formulaVersion = FORMULA_VERSION,
                                    formulaExpression = expression,
                                    valueType = FeatureSemanticValueType.FLOAT64,
                                    unit = metric.unit,
                                    sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
                                    lookback = window,
                                    cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET,
                                    missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
                                    minimumInclusive = metric.minimum
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun buildThreeDigitDefinitions(scope: String): List<FeatureSemanticDefinition> =
        buildList {
            for (candidate in 0..999) {
                val subjectId = "CODE." + candidate.toString().padStart(3, '0') + "." + scope
                ThreeDigitMetric.entries.forEach { metric ->
                    add(
                        FeatureSemanticDefinition(
                            fieldId = subjectId + "." + metric.fieldToken + ".ALL",
                            displayName = subjectId + " " + metric.displayName + " (ALL PRIOR DRAWS)",
                            description = metric.description,
                            formulaId = metric.formulaId,
                            formulaVersion = FORMULA_VERSION,
                            formulaExpression = when (metric) {
                                ThreeDigitMetric.FREQUENCY ->
                                    "count of exact three-character token appearances within " + scope + " for every prior draw"
                                ThreeDigitMetric.DENSITY ->
                                    "count of adjacent numeric token appearances within " + scope + "; candidate-1 and candidate+1, clipped to 000..999"
                                ThreeDigitMetric.HEAVY_LIGHT -> if (scope == "SPECIAL_ONLY") {
                                    "observedSpecialTokenCount - (specialTokenCount / 1000.0) within the prior-history window"
                                } else {
                                    "observedAllPrizeTokenCount - (allPrizeTokenCount / 1000.0) within the prior-history window"
                                }
                                ThreeDigitMetric.GAP ->
                                    "draw-count gap from latest appearance within " + scope + "; no appearance maps to priorDrawCount+1"
                            },
                            valueType = FeatureSemanticValueType.FLOAT64,
                            unit = metric.unit,
                            sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
                            lookback = FeatureLookbackWindow.AllAvailablePriorHistory,
                            cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
                            missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
                            minimumInclusive = metric.minimum
                        )
                    )
                }
            }
        }

    private fun windowToken(window: FeatureLookbackWindow): String = when (window) {
        is FeatureLookbackWindow.DrawCount -> window.count.toString() + "DRAWS"
        is FeatureLookbackWindow.CalendarDuration ->
            window.amount.toString() + when (window.unit) {
                FeatureLookbackDurationUnit.HOURS -> "H"
                FeatureLookbackDurationUnit.DAYS -> "D"
                FeatureLookbackDurationUnit.WEEKS -> "W"
                FeatureLookbackDurationUnit.MONTHS -> "M"
            }
        FeatureLookbackWindow.AllAvailablePriorHistory -> "ALL"
    }
}

/** Immutable summary indexed once per input-window context and reused by all candidate fields. */
data class CandidateFeatureStatistics(
    val frequencyCount: Int,
    val adjacentDensityCount: Int,
    val heavyLightScore: Double,
    val gapDrawCount: Int
)

internal object CandidateFeatureStatisticsIndex {
    fun build(draws: List<DatasetSnapshotDraw>): Map<String, CandidateFeatureStatistics> {
        if (draws.isEmpty()) return emptyMap()
        val product = LotteryProduct.entries.singleOrNull {
            it.productId == draws.first().identity.productId
        } ?: return emptyMap()

        if (product.mainNumberCount != null && product.mainNumberMax != null) {
            val main = buildNumberChannel(
                draws = draws,
                channel = "MAIN",
                maximum = product.mainNumberMax,
                expectedHitsPerDraw = product.mainNumberCount.toDouble()
            ) { payload -> payload.mainNumbers }

            val specialChannel = when (product) {
                LotteryProduct.POWER_6_55 -> "SPECIAL" to 55
                LotteryProduct.LOTTO_5_35 -> "BONUS" to 12
                else -> null
            }
            val special = specialChannel?.let { (channel, maximum) ->
                buildNumberChannel(
                    draws = draws,
                    channel = channel,
                    maximum = maximum,
                    expectedHitsPerDraw = 1.0
                ) { payload -> listOfNotNull(payload.specialNumber) }
            }.orEmpty()
            return main + special
        }

        return buildThreeDigitChannel(draws, "ALL_PRIZES") { payload ->
            payload.prizeGroups.values.flatten()
        } + buildThreeDigitChannel(draws, "SPECIAL_ONLY") { payload ->
            payload.prizeGroups["SPECIAL"].orEmpty()
        }
    }

    private fun buildNumberChannel(
        draws: List<DatasetSnapshotDraw>,
        channel: String,
        maximum: Int,
        expectedHitsPerDraw: Double,
        values: (LotteryResultPayload.NumberDraw) -> List<String>
    ): Map<String, CandidateFeatureStatistics> {
        val frequency = IntArray(maximum + 1)
        val density = IntArray(maximum + 1)
        val lastIndex = IntArray(maximum + 1) { -1 }

        draws.forEachIndexed { drawIndex, draw ->
            val payload = draw.payload as? LotteryResultPayload.NumberDraw ?: return@forEachIndexed
            values(payload).forEach { token ->
                val number = token.toIntOrNull() ?: return@forEach
                if (number !in 1..maximum) return@forEach
                frequency[number]++
                lastIndex[number] = drawIndex
                if (number > 1) density[number - 1]++
                if (number < maximum) density[number + 1]++
            }
        }

        val n = draws.size.toDouble()
        val p = expectedHitsPerDraw / maximum.toDouble()
        val expected = n * p
        val standardDeviation = sqrt(n * p * (1.0 - p))
        return (1..maximum).associate { candidate ->
            val gap = if (lastIndex[candidate] < 0) {
                draws.size + 1
            } else {
                draws.size - lastIndex[candidate]
            }
            channel + "." + candidate.toString().padStart(2, '0') to
                CandidateFeatureStatistics(
                    frequencyCount = frequency[candidate],
                    adjacentDensityCount = density[candidate],
                    heavyLightScore = if (standardDeviation == 0.0) 0.0 else
                        (frequency[candidate] - expected) / standardDeviation,
                    gapDrawCount = gap
                )
        }
    }

    private fun buildThreeDigitChannel(
        draws: List<DatasetSnapshotDraw>,
        scope: String,
        tokensForDraw: (LotteryResultPayload.ThreeDigitDraw) -> List<String>
    ): Map<String, CandidateFeatureStatistics> {
        val frequency = IntArray(1_000)
        val density = IntArray(1_000)
        val lastIndex = IntArray(1_000) { -1 }
        var totalPrizeTokens = 0

        draws.forEachIndexed { drawIndex, draw ->
            val payload = draw.payload as? LotteryResultPayload.ThreeDigitDraw ?: return@forEachIndexed
            tokensForDraw(payload).forEach { token ->
                val number = token.toIntOrNull() ?: return@forEach
                if (number !in 0..999) return@forEach
                frequency[number]++
                lastIndex[number] = drawIndex
                totalPrizeTokens++
                if (number > 0) density[number - 1]++
                if (number < 999) density[number + 1]++
            }
        }

        val uniformMean = totalPrizeTokens.toDouble() / 1_000.0
        return (0..999).associate { candidate ->
            val gap = if (lastIndex[candidate] < 0) {
                draws.size + 1
            } else {
                draws.size - lastIndex[candidate]
            }
            "CODE." + candidate.toString().padStart(3, '0') + "." + scope to
                CandidateFeatureStatistics(
                    frequencyCount = frequency[candidate],
                    adjacentDensityCount = density[candidate],
                    heavyLightScore = frequency[candidate] - uniformMean,
                    gapDrawCount = gap
                )
        }
    }
}
