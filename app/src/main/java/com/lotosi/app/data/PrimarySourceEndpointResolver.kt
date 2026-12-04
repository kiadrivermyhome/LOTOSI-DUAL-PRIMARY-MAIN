package com.lotosi.app.data
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryProduct
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface PrimarySourceEndpointResolution {
    data class Resolved(val url: String) : PrimarySourceEndpointResolution
    data class Rejected(val reason: String) : PrimarySourceEndpointResolution
}

/** Resolves observed date-scoped routes; Lotto sessions remain separate. */
object PrimarySourceEndpointResolver {
    val LOTOSI_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val paddedDate = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)

    fun resolve(source: PrimarySource, identity: DrawIdentity): PrimarySourceEndpointResolution {
        val product = LotteryProduct.entries.firstOrNull { it.productId == identity.productId }
            ?: return PrimarySourceEndpointResolution.Rejected("Unknown LOTOSI product.")
        val local = identity.drawAt.atZone(LOTOSI_ZONE)
        val date = local.toLocalDate()
        val slot = product.drawSlots.firstOrNull { it.slotId == identity.drawSlot }
            ?: return PrimarySourceEndpointResolution.Rejected("Draw slot is not configured for this product.")
        if (date.dayOfWeek !in product.drawDays) {
            return PrimarySourceEndpointResolution.Rejected("Product is not scheduled on the requested local date.")
        }
        val time = local.toLocalTime()
        if (time.isBefore(slot.windowStart) || time.isAfter(slot.windowEnd)) {
            return PrimarySourceEndpointResolution.Rejected("Requested local draw time is outside the configured slot.")
        }
        val sourceDate = date.dayOfMonth.toString() + "-" + date.monthValue + "-" + date.year
        val padded = date.format(paddedDate)
        val path = when (source) {
            PrimarySource.XSKT_COM_VN -> when (product) {
                LotteryProduct.LOTTO_5_35 -> {
                    val session = when (identity.drawSlot) {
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
}
