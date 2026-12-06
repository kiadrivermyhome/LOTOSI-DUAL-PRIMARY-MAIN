package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LOTOSIManagementTopologyTest {
    private val supervisor = LOTOSIGlobalSupervisor()

    @Test
    fun topologyContainsOneSupervisorAndExactlyThreeGameManagers() {
        val route = supervisor.route(identity("POWER_6_55", "EVENING"))
        assertEquals(LOTOSIGlobalSupervisor.SUPERVISOR_ID, route?.supervisorId)
        assertEquals(LOTOSIGlobalSupervisor.SIX_NUMBER_MANAGER,
            supervisor.managerIdFor(LotteryProduct.POWER_6_55.productId))
        assertEquals(LOTOSIGlobalSupervisor.LOTTO_MANAGER,
            supervisor.managerIdFor(LotteryProduct.LOTTO_5_35.productId))
        assertEquals(LOTOSIGlobalSupervisor.THREE_DIGIT_MANAGER,
            supervisor.managerIdFor(LotteryProduct.MAX_3D.productId))
        assertEquals(LOTOSIGlobalSupervisor.THREE_DIGIT_MANAGER,
            supervisor.managerIdFor(LotteryProduct.MAX_3D_PRO.productId))
        assertEquals(LOTOSIGlobalSupervisor.SIX_NUMBER_MANAGER,
            supervisor.managerIdFor(LotteryProduct.MEGA_6_45.productId))
    }

    @Test
    fun everyCatalogProductHasExactlyOneIndependentModelRoute() {
        val modelIds = LotteryProduct.entries.map { product ->
            val modelId = supervisor.modelIdFor(product.productId)
            assertNotNull("Missing model route for ${product.productId}", modelId)
            modelId!!
        }

        assertEquals(LotteryProduct.entries.size, modelIds.distinct().size)
        assertNull(supervisor.modelIdFor("3D_PLUS"))
        assertNull(supervisor.managerIdFor("UNKNOWN_PRODUCT"))
    }

    @Test
    fun max3dPlusAliasUsesMax3dModelWhileProKeepsIndependentModelAndPool() {
        val max3d = supervisor.route(identity("MAX_3D", "EVENING"))
        val max3dPro = supervisor.route(identity("MAX_3D_PRO", "EVENING"))

        assertNotNull(max3d)
        assertNotNull(max3dPro)
        assertEquals("AI_MAX3D", max3d?.modelId)
        assertEquals("AI_MAX3D_PRO", max3dPro?.modelId)
        assertEquals(max3d?.managerId, max3dPro?.managerId)
        assertFalse(max3d?.poolId == max3dPro?.poolId)
        assertFalse(max3d?.modelId == max3dPro?.modelId)
        assertEquals("THREED_SHARED_POOL", max3d?.poolId)
        assertEquals("MAX_3D_PRO_POOL", max3dPro?.poolId)
    }

    @Test
    fun routesUseTheCanonicalProductPools() {
        assertEquals("POWER_POOL", supervisor.route(identity("POWER_6_55", "EVENING"))?.poolId)
        assertEquals("MEGA_POOL", supervisor.route(identity("MEGA_6_45", "EVENING"))?.poolId)
        assertEquals("LOTTO_POOL", supervisor.route(identity("LOTTO_5_35", "DAY_13"))?.poolId)
        assertEquals("THREED_SHARED_POOL", supervisor.route(identity("MAX_3D", "EVENING"))?.poolId)
        assertEquals("MAX_3D_PRO_POOL", supervisor.route(identity("MAX_3D_PRO", "EVENING"))?.poolId)
    }

    @Test
    fun lottoDayAndNightSlotsRemainDistinctUnderTheSameManagerAndModel() {
        val day = supervisor.route(identity("LOTTO_5_35", "DAY_13"))
        val night = supervisor.route(identity("LOTTO_5_35", "NIGHT_21"))

        assertNotNull(day)
        assertNotNull(night)
        assertEquals(day?.managerId, night?.managerId)
        assertEquals(day?.modelId, night?.modelId)
        assertEquals("DAY_13", day?.drawSlot)
        assertEquals("NIGHT_21", night?.drawSlot)
        assertFalse(day?.drawSlot == night?.drawSlot)
    }

    @Test
    fun invalidSlotAndUnregisteredProductCannotBeRouted() {
        assertNull(supervisor.route(identity("LOTTO_5_35", "EVENING")))
        assertNull(supervisor.route(identity("3D_PLUS", "EVENING")))
    }

    @Test
    fun duplicateOrIncompleteManagerTopologyIsRejected() {
        val failure = runCatching {
            LOTOSIGlobalSupervisor(
                listOf(SixNumberGameManager(), LottoFiveThirtyFiveGameManager(), SixNumberGameManager())
            )
        }

        assertTrue(failure.isFailure)
    }

    private fun identity(productId: String, slot: String) = DrawIdentity(
        productId = productId,
        drawId = "TEST-DRAW",
        drawAt = Instant.parse("2026-12-04T13:00:00Z"),
        drawSlot = slot
    )
}
