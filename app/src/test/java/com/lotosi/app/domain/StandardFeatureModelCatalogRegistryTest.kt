package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardFeatureModelCatalogRegistryTest {
    @Test
    fun registersSevenSchemaBoundDraftCatalogsWithAllExpectedDefinitions() {
        val models = StandardFeatureModelCatalogRegistry.models
        val expectedCounts = mapOf(
            "MEGA_6_45/NUMBER_CHANNELS" to 540,
            "POWER_6_55/NUMBER_CHANNELS" to 1_320,
            "LOTTO_5_35/NUMBER_CHANNELS" to 752,
            "MAX_3D/ALL_PRIZES" to 4_000,
            "MAX_3D/SPECIAL_ONLY" to 4_000,
            "MAX_3D_PRO/ALL_PRIZES" to 4_000,
            "MAX_3D_PRO/SPECIAL_ONLY" to 4_000
        )

        assertEquals(7, models.size)
        assertEquals(expectedCounts, models.associate {
            (it.productId + "/" + it.featureScope) to it.catalog.definitions.size
        })
        assertEquals(18_612, models.sumOf { it.catalog.definitions.size })

        models.forEach { model ->
            assertNull(FeatureSchemaCodec.validate(model.schema))
            assertNull(FeatureSemanticCatalogCodec.validate(model.schema, model.catalog))
            assertEquals(model.schema.fields.map { it.fieldId }, model.catalog.definitions.map { it.fieldId })
            assertEquals(model.productId, model.schema.productId)
            assertEquals(model.poolId, model.schema.poolId)
            assertEquals(model.trainingScope, model.schema.drawSlot)
            assertTrue(model.catalog.definitions.all {
                it.approvalStatus == FeatureDefinitionApproval.DRAFT &&
                    it.approvalReference == null &&
                    it.approvedBy == null &&
                    it.approvedAt == null
            })
            assertFalse(FeatureSemanticCatalogCodec.isApprovedForBuild(model.schema, model.catalog))
        }
    }

    @Test
    fun calculatorRegistryCoversEveryCatalogFormulaWithoutDuplicateIdentities() {
        val calculators = StandardFeatureModelCatalogRegistry.calculators
        val identities = calculators.map { FeatureFormulaIdentity(it.formulaId, it.formulaVersion) }

        assertEquals(8, calculators.size)
        assertEquals(8, identities.distinct().size)
        val registered = identities.toSet()
        StandardFeatureModelCatalogRegistry.models
            .flatMap { it.catalog.definitions }
            .map { FeatureFormulaIdentity(it.formulaId, it.formulaVersion) }
            .toSet()
            .forEach { identity -> assertTrue("Missing calculator " + identity, identity in registered) }
    }

    @Test
    fun numberProductsUseNaturalDrawCountWindowsAndLottoUsesOneAllSessionsStream() {
        val lotto = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId
        }

        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, lotto.trainingScope)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, lotto.schema.drawSlot)
        assertEquals(
            setOf(30, 60, 120, 180),
            lotto.catalog.definitions
                .mapNotNull { (it.lookback as? FeatureLookbackWindow.DrawCount)?.count }
                .toSet()
        )
        assertTrue(lotto.catalog.definitions.all {
            it.cutoffPolicy == FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET
        })
        val mega = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MEGA_6_45.productId
        }
        val power = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.POWER_6_55.productId
        }
        val expectedSixNumberWindows = setOf(39, 78, 117)
        listOf(mega, power).forEach { model ->
            assertEquals(
                expectedSixNumberWindows,
                model.catalog.definitions
                    .mapNotNull { (it.lookback as? FeatureLookbackWindow.DrawCount)?.count }
                    .toSet()
            )
            assertTrue(model.catalog.definitions.all {
                it.cutoffPolicy == FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET
            })
        }
        assertTrue(lotto.catalog.definitions.any { it.fieldId.startsWith("MAIN.") })
        assertTrue(lotto.catalog.definitions.any { it.fieldId.startsWith("BONUS.") })
    }

    @Test
    fun max3dScopesAndProductsRemainIndependentAndPreserveCode000() {
        val max3dAll = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MAX_3D.productId && it.featureScope == "ALL_PRIZES"
        }
        val max3dSpecial = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MAX_3D.productId && it.featureScope == "SPECIAL_ONLY"
        }
        val proAll = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MAX_3D_PRO.productId && it.featureScope == "ALL_PRIZES"
        }
        val proSpecial = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MAX_3D_PRO.productId && it.featureScope == "SPECIAL_ONLY"
        }

        assertNotEquals(max3dAll.poolId, proAll.poolId)
        assertNotEquals(max3dAll.schema.schemaId, max3dSpecial.schema.schemaId)
        assertNotEquals(proAll.schema.schemaId, proSpecial.schema.schemaId)
        listOf(max3dAll, max3dSpecial, proAll, proSpecial).forEach { model ->
            assertEquals(4_000, model.catalog.definitions.size)
            assertTrue(model.catalog.definitions.any { it.fieldId.startsWith("CODE.000.") })
            assertTrue(model.catalog.definitions.all {
                it.lookback == FeatureLookbackWindow.AllAvailablePriorHistory
            })
        }
    }

    @Test
    fun standardCatalogSemanticCrosswalkRejectsMetricFormulaMismatches() {
        val models = StandardFeatureModelCatalogRegistry.models
        models.forEach { model ->
            assertNull(
                StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(
                    model.schema, model.catalog
                )
            )
        }

        val mega = models.single { it.productId == LotteryProduct.MEGA_6_45.productId }
        val mismatchedDefinitions = mega.catalog.definitions.map { definition ->
            if (definition.fieldId.contains(".FREQUENCY.")) {
                definition.copy(formulaId = "lotosi.number.gap.draw-count")
            } else {
                definition
            }
        }
        val mismatched = FeatureSemanticCatalogCodec.create(
            mega.schema, mega.catalog.catalogVersion, mismatchedDefinitions
        )
        assertTrue(
            StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(
                mega.schema, mismatched
            )?.contains("formula/metric contract") == true
        )

        val unregisteredVersion = FeatureSemanticCatalogCodec.create(
            mega.schema,
            "custom-unregistered-catalog-v1",
            mega.catalog.definitions
        )
        assertTrue(
            StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(
                mega.schema, unregisteredVersion
            )?.contains("versions must be registered together") == true
        )
    }

    @Test
    fun threeDigitFrequencyAndGapFormulaIdsAreScopeNeutral() {
        val models = StandardFeatureModelCatalogRegistry.models.filter {
            it.productId == LotteryProduct.MAX_3D.productId ||
                it.productId == LotteryProduct.MAX_3D_PRO.productId
        }
        val ids = models.flatMap { model ->
            model.catalog.definitions.map { it.formulaId }
        }.toSet()

        assertTrue("Neutral three-digit frequency formula ID is missing.", 
            "lotosi.threed.frequency.token-count" in ids)
        assertTrue("Neutral three-digit gap formula ID is missing.",
            "lotosi.threed.gap.draw-count" in ids)
        assertTrue(ids.none { it.contains("all-prize-token-count") || it.contains("all-prize-draw-count") })
    }

}
