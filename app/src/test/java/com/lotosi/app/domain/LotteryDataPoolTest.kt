package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LotteryDataPoolTest {
    @Test fun eachSixNumberGameRoutesToItsOwnParentPool() {
        assertEquals(LotteryDataPool.POWER_POOL, LotteryDataPool.forProduct("POWER_6_55"))
        assertEquals(LotteryDataPool.MEGA_POOL, LotteryDataPool.forProduct("MEGA_6_45"))
        assertEquals(LotteryDataPool.LOTTO_POOL, LotteryDataPool.forProduct("LOTTO_5_35"))
    }

    @Test fun max3dAndMax3dPlusAreOneCatalogProductAndShareOnePoolAndModelIdentity() {
        assertEquals("MAX_3D", LotteryProduct.MAX_3D.productId)
        assertEquals("Max 3D / Max 3D+", LotteryProduct.MAX_3D.displayName)
        assertEquals(1, LotteryProduct.entries.count { it.productId == "MAX_3D" })
        assertNull(LotteryProduct.entries.singleOrNull { it.productId == "3D_PLUS" })
        assertEquals(setOf("MAX_3D"), LotteryDataPool.THREED_SHARED_POOL.supportedProductIds)
        assertEquals(LotteryDataPool.THREED_SHARED_POOL, LotteryDataPool.forProduct("MAX_3D"))
        assertNull(LotteryDataPool.forProduct("3D_PLUS"))
    }

    @Test fun threeDigitProductsRouteToSeparateOrSharedPoolsAsSpecified() {
        assertEquals(LotteryDataPool.THREED_SHARED_POOL, LotteryDataPool.forProduct("MAX_3D"))
        assertNull(LotteryDataPool.forProduct("3D_PLUS"))
        assertEquals(LotteryDataPool.MAX_3D_PRO_POOL, LotteryDataPool.forProduct("MAX_3D_PRO"))
    }

    @Test fun everyCatalogProductBelongsToExactlyOneCanonicalPool() {
        val catalogIds = LotteryProduct.entries.map { it.productId }.toSet()
        val routedIds = LotteryDataPool.entries.flatMap { it.supportedProductIds }

        assertEquals(5, LotteryDataPool.entries.size)
        assertEquals(catalogIds, routedIds.toSet())
        assertEquals(routedIds.size, routedIds.distinct().size)
        assertEquals(LotteryDataPool.THREED_SHARED_POOL, LotteryDataPool.forProduct("MAX_3D"))
        assertEquals(LotteryDataPool.MAX_3D_PRO_POOL, LotteryDataPool.forProduct("MAX_3D_PRO"))
        assertNull(LotteryDataPool.forProduct("3D_PLUS"))
    }

    @Test fun unknownProductDoesNotRouteIntoAnyPool() {
        assertNull(LotteryDataPool.forProduct("UNKNOWN_PRODUCT"))
    }

    @Test fun abcGroupsAreExactMatchCountsAndDoNotOverlap() {
        assertEquals(emptySet<AbcOverlapGroup>(), AbcOverlapGroup.classify(2))
        assertEquals(setOf(AbcOverlapGroup.A), AbcOverlapGroup.classify(3))
        assertEquals(setOf(AbcOverlapGroup.B), AbcOverlapGroup.classify(4))
        assertEquals(setOf(AbcOverlapGroup.C), AbcOverlapGroup.classify(5))
        assertEquals(emptySet<AbcOverlapGroup>(), AbcOverlapGroup.classify(6))
    }

    @Test fun overlapIgnoresNumberPosition() {
        val result = NumberOverlapClassifier.compare(
            listOf("03", "12", "18", "25", "31", "42"),
            listOf("12", "03", "25", "18", "40", "31")
        )

        assertEquals(5, result.matchingCount)
        assertEquals(setOf("03", "12", "18", "25", "31"), result.matchingNumbers)
        assertEquals(setOf(AbcOverlapGroup.C), result.groups)
    }

    @Test fun duplicateInputIsRejectedRatherThanInflatingOverlap() {
        val failure = runCatching {
            NumberOverlapClassifier.compare(
                listOf("1", "1", "2", "3"),
                listOf("1", "2", "3", "4")
            )
        }
        assertTrue(failure.isFailure)
    }
}
