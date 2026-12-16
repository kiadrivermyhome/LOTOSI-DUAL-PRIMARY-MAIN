package com.lotosi.app.data
import com.lotosi.app.domain.DrawIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PrimarySourceEndpointResolverTest {
    private fun id(product: String, instant: String, slot: String) =
        DrawIdentity(product, "00001", Instant.parse(instant), slot)

    @Test fun resolvesAllThreeSourceRoutes() {
        val draw = id("MEGA_6_45", "2026-11-27T11:00:00Z", "EVENING")
        assertEquals("https://xskt.com.vn/ngay/27-11-2026",
            (PrimarySourceEndpointResolver.resolve(PrimarySource.XSKT_COM_VN, draw) as PrimarySourceEndpointResolution.Resolved).url)
        assertEquals("https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html",
            (PrimarySourceEndpointResolver.resolve(PrimarySource.MINH_CHINH, draw) as PrimarySourceEndpointResolution.Resolved).url)
        assertEquals("https://xosominhngoc.net.vn/kqxs-mega-645-ngay-27-11-2026",
            (PrimarySourceEndpointResolver.resolve(PrimarySource.MINH_NGOC_NET_VN, draw) as PrimarySourceEndpointResolution.Resolved).url)
    }

    @Test fun keepsLottoSessionRoutesSeparate() {
        val day = id("LOTTO_5_35", "2026-12-03T06:00:00Z", "DAY_13")
        val night = id("LOTTO_5_35", "2026-12-03T14:00:00Z", "NIGHT_21")
        assertEquals("https://xskt.com.vn/xslotto-13h/ngay-3-12-2026",
            (PrimarySourceEndpointResolver.resolve(PrimarySource.XSKT_COM_VN, day) as PrimarySourceEndpointResolution.Resolved).url)
        assertEquals("https://xskt.com.vn/xslotto-21h/ngay-3-12-2026",
            (PrimarySourceEndpointResolver.resolve(PrimarySource.XSKT_COM_VN, night) as PrimarySourceEndpointResolution.Resolved).url)
    }

    @Test
    fun resolvesProviderProductIndexPagesWithoutAnyCalendarDate() {
        val expected = mapOf(
            Triple(PrimarySource.XSKT_COM_VN, "MEGA_6_45", "EVENING") to "https://xskt.com.vn/xsmega645/200-ngay",
            Triple(PrimarySource.XSKT_COM_VN, "POWER_6_55", "EVENING") to "https://xskt.com.vn/xspower/200-ngay",
            Triple(PrimarySource.XSKT_COM_VN, "MAX_3D", "EVENING") to "https://xskt.com.vn/xsmax3d/200-ngay",
            Triple(PrimarySource.XSKT_COM_VN, "MAX_3D_PRO", "EVENING") to "https://xskt.com.vn/xsmax3dpro/200-ngay",
            Triple(PrimarySource.XSKT_COM_VN, "LOTTO_5_35", "DAY_13") to "https://xskt.com.vn/xslotto-5-35/200-ngay",
            Triple(PrimarySource.XSKT_COM_VN, "LOTTO_5_35", "NIGHT_21") to "https://xskt.com.vn/xslotto-5-35/200-ngay",
            Triple(PrimarySource.MINH_CHINH, "MEGA_6_45", "EVENING") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html",
            Triple(PrimarySource.MINH_CHINH, "POWER_6_55", "EVENING") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-power-655.html",
            Triple(PrimarySource.MINH_CHINH, "MAX_3D", "EVENING") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max-3d.html",
            Triple(PrimarySource.MINH_CHINH, "MAX_3D_PRO", "EVENING") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max3d-pro.html",
            Triple(PrimarySource.MINH_CHINH, "LOTTO_5_35", "DAY_13") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html",
            Triple(PrimarySource.MINH_CHINH, "LOTTO_5_35", "NIGHT_21") to "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MEGA_6_45", "EVENING") to "https://xosominhngoc.net.vn/kqxs-mega-645",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "POWER_6_55", "EVENING") to "https://xosominhngoc.net.vn/kqxs-power-655",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MAX_3D", "EVENING") to "https://xosominhngoc.net.vn/kqxs-max3d",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MAX_3D_PRO", "EVENING") to "https://xosominhngoc.net.vn/kqxs-max3d-pro",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "LOTTO_5_35", "DAY_13") to "https://xosominhngoc.net.vn/kqxs-lotto-535",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "LOTTO_5_35", "NIGHT_21") to "https://xosominhngoc.net.vn/kqxs-lotto-535"
        )
        expected.forEach { (key, url) ->
            val result = PrimarySourceEndpointResolver.resolveDiscovery(
                source = key.first,
                productId = key.second,
                localDate = null,
                drawSlot = key.third
            )
            assertEquals(url, (result as PrimarySourceEndpointResolution.Resolved).url)
        }
    }

    @Test fun resolvesProductSpecificMinhNgocRoutes() {
        val cases = listOf(
            Triple("POWER_6_55", "2026-11-28T11:00:00Z", "https://xosominhngoc.net.vn/kqxs-power-655-ngay-28-11-2026"),
            Triple("MAX_3D_PRO", "2026-11-28T11:00:00Z", "https://xosominhngoc.net.vn/kqxs-max3d-pro-ngay-28-11-2026"),
            Triple("MAX_3D", "2026-11-27T11:00:00Z", "https://xosominhngoc.net.vn/kqxs-max3d-ngay-27-11-2026")
        )
        cases.forEach { (product, at, expected) ->
            val resolved = PrimarySourceEndpointResolver.resolve(PrimarySource.MINH_NGOC_NET_VN, id(product, at, "EVENING"))
            assertEquals(expected, (resolved as PrimarySourceEndpointResolution.Resolved).url)
        }
    }

    @Test
    fun resolvesDiscoveryEndpointsWithoutKnowingDrawIdForEveryProductAndSlot() {
        val dateMega = java.time.LocalDate.parse("2026-12-02")
        val datePower = java.time.LocalDate.parse("2026-12-03")
        val dateLotto = java.time.LocalDate.parse("2026-12-03")

        val cases = listOf(
            Triple(PrimarySource.XSKT_COM_VN, "MEGA_6_45", dateMega) to
                "https://xskt.com.vn/ngay/2-12-2026",
            Triple(PrimarySource.XSKT_COM_VN, "POWER_6_55", datePower) to
                "https://xskt.com.vn/ngay/3-12-2026",
            Triple(PrimarySource.XSKT_COM_VN, "MAX_3D", dateMega) to
                "https://xskt.com.vn/ngay/2-12-2026",
            Triple(PrimarySource.XSKT_COM_VN, "MAX_3D_PRO", datePower) to
                "https://xskt.com.vn/ngay/3-12-2026",
            Triple(PrimarySource.MINH_CHINH, "MEGA_6_45", dateMega) to
                "https://www.minhchinh.com/xo-so-dien-toan/02-12-2026.html",
            Triple(PrimarySource.MINH_CHINH, "POWER_6_55", datePower) to
                "https://www.minhchinh.com/xo-so-dien-toan/03-12-2026.html",
            Triple(PrimarySource.MINH_CHINH, "MAX_3D", dateMega) to
                "https://www.minhchinh.com/xo-so-dien-toan/02-12-2026.html",
            Triple(PrimarySource.MINH_CHINH, "MAX_3D_PRO", datePower) to
                "https://www.minhchinh.com/xo-so-dien-toan/03-12-2026.html",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MEGA_6_45", dateMega) to
                "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-02-12-2026",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "POWER_6_55", datePower) to
                "https://xosominhngoc.net.vn/kqxs-power-655-ngay-03-12-2026",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MAX_3D", dateMega) to
                "https://xosominhngoc.net.vn/kqxs-max3d-ngay-02-12-2026",
            Triple(PrimarySource.MINH_NGOC_NET_VN, "MAX_3D_PRO", datePower) to
                "https://xosominhngoc.net.vn/kqxs-max3d-pro-ngay-03-12-2026"
        )
        cases.forEach { (key, expected) ->
            val slot = "EVENING"
            val result = PrimarySourceEndpointResolver.resolveDiscovery(
                key.first, key.second, key.third, slot
            )
            assertEquals(expected, (result as PrimarySourceEndpointResolution.Resolved).url)
        }

        val lottoCases = listOf(
            PrimarySource.XSKT_COM_VN to listOf(
                "DAY_13" to "https://xskt.com.vn/xslotto-13h/ngay-3-12-2026",
                "NIGHT_21" to "https://xskt.com.vn/xslotto-21h/ngay-3-12-2026"
            ),
            PrimarySource.MINH_CHINH to listOf(
                "DAY_13" to "https://www.minhchinh.com/xo-so-dien-toan/03-12-2026.html",
                "NIGHT_21" to "https://www.minhchinh.com/xo-so-dien-toan/03-12-2026.html"
            ),
            PrimarySource.MINH_NGOC_NET_VN to listOf(
                "DAY_13" to "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-03-12-2026",
                "NIGHT_21" to "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-03-12-2026"
            )
        )
        lottoCases.forEach { (source, sessions) ->
            sessions.forEach { (slot, expected) ->
                val result = PrimarySourceEndpointResolver.resolveDiscovery(
                    source, "LOTTO_5_35", dateLotto, slot
                )
                assertEquals(expected, (result as PrimarySourceEndpointResolution.Resolved).url)
            }
        }
    }

    @Test
    fun discoveryResolverAcceptsNonDrawDatesAsSourceLocatorsButRejectsInvalidSlotsAndHistoricalProviders() {
        val nonDrawDate = java.time.LocalDate.parse("2026-12-06")
        assertTrue(
            PrimarySourceEndpointResolver.resolveDiscovery(
                PrimarySource.XSKT_COM_VN, "POWER_6_55", nonDrawDate, "EVENING"
            ) is PrimarySourceEndpointResolution.Resolved
        )
        assertTrue(
            PrimarySourceEndpointResolver.resolveDiscovery(
                PrimarySource.XSKT_COM_VN, "LOTTO_5_35", nonDrawDate, "DAY_13"
            ) is PrimarySourceEndpointResolution.Resolved
        )
        assertTrue(
            PrimarySourceEndpointResolver.resolveDiscovery(
                PrimarySource.XSKT_COM_VN, "LOTTO_5_35", nonDrawDate, "EVENING"
            ) is PrimarySourceEndpointResolution.Rejected
        )
        assertTrue(
            PrimarySourceEndpointResolver.resolveDiscovery(
                PrimarySource.XOSO_XYZ_ARCHIVED, "MEGA_6_45",
                java.time.LocalDate.parse("2026-12-02"), "EVENING"
            ) is PrimarySourceEndpointResolution.Rejected
        )
    }

    @Test fun sourceIdentityDoesNotRejectAWeekendOrOutOfWindowTime() {
        val nonDrawDate = id("MEGA_6_45", "2026-11-28T03:00:00Z", "EVENING")
        val invalidSlot = id("LOTTO_5_35", "2026-12-03T06:00:00Z", "EVENING")
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.XSKT_COM_VN, nonDrawDate) is PrimarySourceEndpointResolution.Resolved)
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.MINH_NGOC_NET_VN, invalidSlot) is PrimarySourceEndpointResolution.Rejected)
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.XOSO_XYZ, id("MEGA_6_45", "2026-11-27T11:00:00Z", "EVENING")) is PrimarySourceEndpointResolution.Rejected)
    }
}
