package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LOTOSITime
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface PrimarySourceEndpointResolution {
    data class Resolved(val url: String) : PrimarySourceEndpointResolution
    data class Rejected(val reason: String) : PrimarySourceEndpointResolution
}

/**
 * Resolves product history/index pages first. Provider-issued draw IDs are
 * extracted from those pages and drive selection/backfill. Date-scoped URLs
 * remain available only as a targeted evidence route when a date is already
 * known from a provider-issued record; they are not the primary discovery key.
 */
object PrimarySourceEndpointResolver {
    val LOTOSI_ZONE: ZoneId = LOTOSITime.zoneId
    private val paddedDate = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)

    fun resolveDiscovery(
        source: PrimarySource,
        productId: String,
        localDate: LocalDate?,
        drawSlot: String,
        targetDrawId: String? = null
    ): PrimarySourceEndpointResolution {
        val product = LotteryProduct.entries.singleOrNull { it.productId == productId }
            ?: return PrimarySourceEndpointResolution.Rejected("Unknown LOTOSI product.")
        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
        val slot = if (lottoAllSessions) null else product.drawSlots.singleOrNull {
            it.slotId == drawSlot
        } ?: return PrimarySourceEndpointResolution.Rejected("Draw slot is not configured for this product.")
        if (targetDrawId != null && !DrawIdSequenceAuditor.isNaturalDrawId(targetDrawId)) {
            return PrimarySourceEndpointResolution.Rejected("Target draw ID must be a positive natural-number code.")
        }

        val path = if (localDate == null) {
            indexPath(source, product)
                ?: return PrimarySourceEndpointResolution.Rejected("Historical sources cannot be queried.")
        } else {
            val concreteSlot = slot?.slotId
                ?: return PrimarySourceEndpointResolution.Rejected("Exact-date Lotto lookup requires a concrete session slot.")
            datedPath(source, product, localDate, concreteSlot)
                ?: return PrimarySourceEndpointResolution.Rejected("Historical sources cannot be queried.")
        }
        val host = approvedHost(source)
            ?: return PrimarySourceEndpointResolution.Rejected("Historical sources cannot be queried.")
        return PrimarySourceEndpointResolution.Resolved(host + path)
    }

    private fun indexPath(source: PrimarySource, product: LotteryProduct): String? = when (source) {
        PrimarySource.XSKT_COM_VN -> when (product) {
            LotteryProduct.MEGA_6_45 -> "/xsmega645/200-ngay"
            LotteryProduct.POWER_6_55 -> "/xspower/200-ngay"
            LotteryProduct.MAX_3D -> "/xsmax3d/200-ngay"
            LotteryProduct.MAX_3D_PRO -> "/xsmax3dpro/200-ngay"
            LotteryProduct.LOTTO_5_35 -> "/xslotto-5-35/200-ngay"
        }
        PrimarySource.MINH_CHINH -> when (product) {
            LotteryProduct.MEGA_6_45 -> "/truc-tiep-xo-so-tu-chon-mega-645.html"
            LotteryProduct.POWER_6_55 -> "/truc-tiep-xo-so-tu-chon-power-655.html"
            LotteryProduct.MAX_3D -> "/truc-tiep-xo-so-tu-chon-max-3d.html"
            LotteryProduct.MAX_3D_PRO -> "/truc-tiep-xo-so-tu-chon-max3d-pro.html"
            LotteryProduct.LOTTO_5_35 -> "/truc-tiep-xo-so-tu-chon-lotto-535.html"
        }
        PrimarySource.VIETVUDANH_GITHUB -> null // Dedicated JSONL dataset adapter; not an HTML endpoint.
        PrimarySource.MINH_NGOC_NET_VN -> when (product) {
            LotteryProduct.MEGA_6_45 -> "/kqxs-mega-645"
            LotteryProduct.POWER_6_55 -> "/kqxs-power-655"
            LotteryProduct.MAX_3D -> "/kqxs-max3d"
            LotteryProduct.MAX_3D_PRO -> "/kqxs-max3d-pro"
            LotteryProduct.LOTTO_5_35 -> "/kqxs-lotto-535"
        }
        PrimarySource.XOSO_XYZ,
        PrimarySource.XOSO_XYZ_ARCHIVED -> null
    }

    private fun datedPath(
        source: PrimarySource,
        product: LotteryProduct,
        localDate: LocalDate,
        drawSlot: String
    ): String? {
        val sourceDate = localDate.dayOfMonth.toString() + "-" +
            localDate.monthValue + "-" + localDate.year
        val padded = localDate.format(paddedDate)
        return when (source) {
            PrimarySource.XSKT_COM_VN -> when (product) {
                LotteryProduct.LOTTO_5_35 -> {
                    val session = when (drawSlot) {
                        "DAY_13" -> "13h"
                        "NIGHT_21" -> "21h"
                        else -> return null
                    }
                    "/xslotto-" + session + "/ngay-" + sourceDate
                }
                else -> "/ngay/" + sourceDate
            }
            PrimarySource.MINH_CHINH -> "/xo-so-dien-toan/" + padded + ".html"
            PrimarySource.VIETVUDANH_GITHUB -> null // Dedicated JSONL dataset adapter.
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
            PrimarySource.XOSO_XYZ_ARCHIVED -> null
        }
    }

    private fun approvedHost(source: PrimarySource): String? = when (source) {
        PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn"
        PrimarySource.MINH_CHINH -> "https://www.minhchinh.com"
        PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn"
        PrimarySource.VIETVUDANH_GITHUB -> "https://raw.githubusercontent.com"
        PrimarySource.XOSO_XYZ,
        PrimarySource.XOSO_XYZ_ARCHIVED -> null
    }

    /** A full canonical identity still resolves through its provider date archive. */
    fun resolve(
        source: PrimarySource,
        identity: DrawIdentity
    ): PrimarySourceEndpointResolution {
        val product = LotteryProduct.entries.singleOrNull { it.productId == identity.productId }
            ?: return PrimarySourceEndpointResolution.Rejected("Unknown LOTOSI product.")
        val slot = product.drawSlots.singleOrNull { it.slotId == identity.drawSlot }
            ?: return PrimarySourceEndpointResolution.Rejected("Draw slot is not configured for this product.")
        if (!DrawIdSequenceAuditor.isNaturalDrawId(identity.drawId)) {
            return PrimarySourceEndpointResolution.Rejected("Provider draw ID must be a positive natural-number code.")
        }
        val localDate = identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        return resolveDiscovery(source, product.productId, localDate, slot.slotId, identity.drawId)
    }
}
