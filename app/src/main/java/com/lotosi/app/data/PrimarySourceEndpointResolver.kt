package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryProduct
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface PrimarySourceEndpointResolution {
    data class Resolved(val url: String) : PrimarySourceEndpointResolution
    data class Rejected(val reason: String) : PrimarySourceEndpointResolution
}

/**
 * Resolves date-scoped provider pages. Discovery does not require a draw ID;
 * the result parser must extract and validate it from the fetched raw page.
 * Lotto 13:00 and 21:00 remain separate XSKT endpoint routes.
 */
object PrimarySourceEndpointResolver {
    val LOTOSI_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val paddedDate = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)

    /**
     * Resolves an endpoint from the product/date/slot only. This is the entry
     * point for discovery before a provider draw ID has been parsed.
     */
    fun resolveDiscovery(
        source: PrimarySource,
        productId: String,
        localDate: LocalDate,
        drawSlot: String
    ): PrimarySourceEndpointResolution {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return PrimarySourceEndpointResolution.Rejected("Unknown LOTOSI product.")
        if (localDate.dayOfWeek !in product.drawDays) {
            return PrimarySourceEndpointResolution.Rejected("Product is not scheduled on the requested local date.")
        }
        val slot = product.drawSlots.singleOrNull { it.slotId == drawSlot }
            ?: return PrimarySourceEndpointResolution.Rejected("Draw slot is not configured for this product.")

        val sourceDate = localDate.dayOfMonth.toString() + "-" +
            localDate.monthValue + "-" + localDate.year
        val padded = localDate.format(paddedDate)
        val path = when (source) {
            PrimarySource.XSKT_COM_VN -> when (product) {
                LotteryProduct.LOTTO_5_35 -> {
                    val session = when (slot.slotId) {
                        "DAY_13" -> "13h"
                        "NIGHT_21" -> "21h"
                        else -> return PrimarySourceEndpointResolution.Rejected("Unsupported Lotto slot.")
                    }
                    "/xslotto-" + session + "/ngay-" + sourceDate
                }
                else -> "/ngay/" + sourceDate
            }
            PrimarySource.MINH_CHINH -> "/xo-so-dien-toan/" + padded + ".html"
            PrimarySource.MINH_NGOC_NET_VN -> {
                val route = when (product) {
                    LotteryProduct.MEGA_6_45 -> "kqxs-mega-645"
                    LotteryProduct.POWER_6_55 -> "kqxs-power-655"
                    LotteryProduct.MAX_3D -> "kqxs-max3d"
                    LotteryProduct.MAX_3D_PRO -> "kqxs-max3d-pro"
                    LotteryProduct.LOTTO_5_35 -> "kqxs-lotto-535"
                }
                "/" + route + "-ngay-" + padded
            }
            PrimarySource.XOSO_XYZ,
            PrimarySource.XOSO_XYZ_ARCHIVED ->
                return PrimarySourceEndpointResolution.Rejected("Historical sources cannot be queried.")
        }
        val host = when (source) {
            PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn"
            PrimarySource.MINH_CHINH -> "https://www.minhchinh.com"
            PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn"
            PrimarySource.XOSO_XYZ,
            PrimarySource.XOSO_XYZ_ARCHIVED -> error("Historical source was already rejected.")
        }
        return PrimarySourceEndpointResolution.Resolved(host + path)
    }

    /**
     * Validates a complete known draw identity, including scheduled time, then
     * delegates URL construction to the ID-independent discovery resolver.
     */
    fun resolve(
        source: PrimarySource,
        identity: DrawIdentity
    ): PrimarySourceEndpointResolution {
        val product = LotteryProduct.entries.singleOrNull { it.productId == identity.productId }
            ?: return PrimarySourceEndpointResolution.Rejected("Unknown LOTOSI product.")
        val local = identity.drawAt.atZone(LOTOSI_ZONE)
        val slot = product.drawSlots.singleOrNull { it.slotId == identity.drawSlot }
            ?: return PrimarySourceEndpointResolution.Rejected("Draw slot is not configured for this product.")
        if (local.dayOfWeek !in product.drawDays) {
            return PrimarySourceEndpointResolution.Rejected("Product is not scheduled on the requested local date.")
        }
        val time = local.toLocalTime()
        if (time.isBefore(slot.windowStart) || time.isAfter(slot.windowEnd)) {
            return PrimarySourceEndpointResolution.Rejected("Requested local draw time is outside the configured slot.")
        }
        return resolveDiscovery(source, product.productId, local.toLocalDate(), slot.slotId)
    }
}
