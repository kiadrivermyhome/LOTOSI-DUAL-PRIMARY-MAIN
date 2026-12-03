package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class GetProductCatalogUseCaseTest {
    @Test
    fun returnsExactlyTheFiveConfiguredProducts() {
        val products = GetProductCatalogUseCase().invoke()
        assertEquals(5, products.size)
        assertEquals(
            setOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            products.map { it.productId }.toSet()
        )
    }
}
