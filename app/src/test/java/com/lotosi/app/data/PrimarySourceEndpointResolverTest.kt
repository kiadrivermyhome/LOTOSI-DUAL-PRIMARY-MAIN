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

    @Test fun rejectsUnscheduledDrawsAndHistoricalSources() {
        val wrongDay = id("MEGA_6_45", "2026-11-28T11:00:00Z", "EVENING")
        val wrongSlot = id("LOTTO_5_35", "2026-12-03T06:00:00Z", "EVENING")
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.XSKT_COM_VN, wrongDay) is PrimarySourceEndpointResolution.Rejected)
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.MINH_NGOC_NET_VN, wrongSlot) is PrimarySourceEndpointResolution.Rejected)
        assertTrue(PrimarySourceEndpointResolver.resolve(PrimarySource.XOSO_XYZ, id("MEGA_6_45", "2026-11-27T11:00:00Z", "EVENING")) is PrimarySourceEndpointResolution.Rejected)
    }
}
