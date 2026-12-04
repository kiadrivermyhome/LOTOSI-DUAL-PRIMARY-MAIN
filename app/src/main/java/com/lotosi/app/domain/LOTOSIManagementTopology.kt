package com.lotosi.app.domain

/**
 * A product-level management route. A manager groups products for orchestration;
 * every product still owns its own pool and model identity.
 */
data class ManagedProductModel(
    val productId: String,
    val poolId: String,
    val modelId: String
) {
    init {
        require(productId.isNotBlank())
        require(poolId.isNotBlank())
        require(modelId.isNotBlank())
    }
}

data class GameManagerDescriptor(
    val managerId: String,
    val products: List<ManagedProductModel>
) {
    init {
        require(managerId.isNotBlank())
        require(products.isNotEmpty())
        require(products.map { it.productId }.distinct().size == products.size) {
            "A game manager cannot register the same product twice."
        }
    }
}

interface LOTOSIGameManager {
    val descriptor: GameManagerDescriptor
}

class SixNumberGameManager : LOTOSIGameManager {
    override val descriptor = GameManagerDescriptor(
        managerId = LOTOSIGlobalSupervisor.SIX_NUMBER_MANAGER,
        products = listOf(
            ManagedProductModel(
                productId = LotteryProduct.POWER_6_55.productId,
                poolId = LotteryDataPool.POWER_POOL.poolId,
                modelId = "AI_POWER"
            ),
            ManagedProductModel(
                productId = LotteryProduct.MEGA_6_45.productId,
                poolId = LotteryDataPool.MEGA_POOL.poolId,
                modelId = "AI_MEGA"
            )
        )
    )
}

class LottoFiveThirtyFiveGameManager : LOTOSIGameManager {
    override val descriptor = GameManagerDescriptor(
        managerId = LOTOSIGlobalSupervisor.LOTTO_MANAGER,
        products = listOf(
            ManagedProductModel(
                productId = LotteryProduct.LOTTO_5_35.productId,
                poolId = LotteryDataPool.LOTTO_POOL.poolId,
                modelId = "AI_LOTTO"
            )
        )
    )
}

class ThreeDigitGameManager : LOTOSIGameManager {
    override val descriptor = GameManagerDescriptor(
        managerId = LOTOSIGlobalSupervisor.THREE_DIGIT_MANAGER,
        products = listOf(
            ManagedProductModel(
                productId = LotteryProduct.MAX_3D.productId,
                poolId = LotteryDataPool.THREED_SHARED_POOL.poolId,
                modelId = "AI_MAX3D"
            ),
            ManagedProductModel(
                productId = LotteryProduct.MAX_3D_PRO.productId,
                poolId = LotteryDataPool.MAX_3D_PRO_POOL.poolId,
                modelId = "AI_MAX3D_PRO"
            )
        )
    )
}

/** Resolved route preserves the draw slot; it never combines Lotto sessions. */
data class LOTOSIManagementRoute(
    val supervisorId: String,
    val managerId: String,
    val productId: String,
    val drawSlot: String,
    val poolId: String,
    val modelId: String
)

/**
 * Deterministic management topology: one global supervisor routes to exactly
 * three game managers. This is a control/ownership registry only; it does not
 * fetch data, calculate predictions, mutate weights, or start AI training.
 */
class LOTOSIGlobalSupervisor(
    managers: List<LOTOSIGameManager> = listOf(
        SixNumberGameManager(),
        LottoFiveThirtyFiveGameManager(),
        ThreeDigitGameManager()
    )
) {
    private val routesByProduct: Map<String, Pair<String, ManagedProductModel>>

    init {
        require(managers.size == 3) {
            "LOTOSI requires exactly three game managers."
        }

        val managerIds = managers.map { it.descriptor.managerId }
        require(managerIds.distinct().size == managerIds.size) {
            "Game manager IDs must be unique."
        }
        require(managerIds.toSet() == REQUIRED_MANAGER_IDS) {
            "Global supervisor requires the six-number, Lotto 5/35 and 3D managers."
        }

        val registrations = managers.flatMap { manager ->
            manager.descriptor.products.map { manager.descriptor.managerId to it }
        }
        val productIds = registrations.map { it.second.productId }
        require(productIds.distinct().size == productIds.size) {
            "A product must be owned by exactly one game manager."
        }

        val catalogProductIds = LotteryProduct.entries.map { it.productId }.toSet()
        require(productIds.toSet() == catalogProductIds) {
            "Every catalog product must be registered exactly once; no unverified product may be registered."
        }

        registrations.forEach { (_, product) ->
            val expectedProduct = LotteryProduct.entries.single { it.productId == product.productId }
            val expectedPool = LotteryDataPool.forProduct(expectedProduct.productId)
            require(expectedPool != null && expectedPool.poolId == product.poolId &&
                expectedPool.accepts(product.productId)
            ) {
                "Manager pool does not match the canonical pool for ${product.productId}."
            }
        }

        val modelIds = registrations.map { it.second.modelId }
        require(modelIds.distinct().size == modelIds.size) {
            "Each product must have its own model ID."
        }

        routesByProduct = registrations.associate { (managerId, product) ->
            product.productId to (managerId to product)
        }
    }

    fun route(identity: DrawIdentity): LOTOSIManagementRoute? {
        val (managerId, product) = routesByProduct[identity.productId] ?: return null
        val configuredSlot = LotteryProduct.entries
            .single { it.productId == identity.productId }
            .drawSlots
            .any { it.slotId == identity.drawSlot }
        if (!configuredSlot) return null

        return LOTOSIManagementRoute(
            supervisorId = SUPERVISOR_ID,
            managerId = managerId,
            productId = product.productId,
            drawSlot = identity.drawSlot,
            poolId = product.poolId,
            modelId = product.modelId
        )
    }

    fun managerIdFor(productId: String): String? =
        routesByProduct[productId]?.first

    fun modelIdFor(productId: String): String? =
        routesByProduct[productId]?.second?.modelId

    companion object {
        const val SUPERVISOR_ID = "LOTOSI_GLOBAL_SUPERVISOR"
        const val SIX_NUMBER_MANAGER = "SIX_NUMBER_MANAGER"
        const val LOTTO_MANAGER = "LOTTO_5_35_MANAGER"
        const val THREE_DIGIT_MANAGER = "THREE_DIGIT_MANAGER"

        private val REQUIRED_MANAGER_IDS = setOf(
            SIX_NUMBER_MANAGER,
            LOTTO_MANAGER,
            THREE_DIGIT_MANAGER
        )
    }
}
