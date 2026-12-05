package com.lotosi.app.presentation

import com.lotosi.app.data.PrimarySource
import com.lotosi.app.domain.VerificationDecision
import com.lotosi.app.domain.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardVerificationSummaryTest {

    @Test
    fun displaysTheExactAgreeingPairAndThirdSourceDissent() {
        val summary = VerificationSummary.from(
            VerificationDecision(
                status = VerificationStatus.TRUE,
                trainingEligible = false,
                agreeingSources = setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
                dissentingSources = setOf(PrimarySource.MINH_NGOC_NET_VN),
                unusableSources = emptySet(),
                reason = "A matching pair reached quorum."
            )
        )

        assertEquals(
            "KẾT QUẢ ĐỐI CHIẾU: TRUE\n" +
                "NGUỒN KHỚP: XSKT.com.vn, Minh Chính\n" +
                "NGUỒN BẤT ĐỒNG: Xổ Số Minh Ngọc",
            summary.toDisplayText()
        )
    }

    @Test
    fun displaysPendingAndUnusableSourceWithoutClaimingQuorum() {
        val summary = VerificationSummary.from(
            VerificationDecision(
                status = VerificationStatus.PENDING,
                trainingEligible = false,
                agreeingSources = emptySet(),
                dissentingSources = emptySet(),
                unusableSources = setOf(PrimarySource.MINH_NGOC_NET_VN),
                reason = "Fewer than two valid matching sources."
            )
        )

        assertEquals(
            "KẾT QUẢ ĐỐI CHIẾU: PENDING\n" +
                "NGUỒN KHÔNG HỢP LỆ: Xổ Số Minh Ngọc",
            summary.toDisplayText()
        )
    }

    @Test
    fun omitsEmptyDissentAndUnusableSectionsWhenAllThreeSourcesAgree() {
        val summary = VerificationSummary.from(
            VerificationDecision(
                status = VerificationStatus.TRUE,
                trainingEligible = false,
                agreeingSources = setOf(
                    PrimarySource.MINH_NGOC_NET_VN,
                    PrimarySource.MINH_CHINH,
                    PrimarySource.XSKT_COM_VN
                ),
                dissentingSources = emptySet(),
                unusableSources = emptySet(),
                reason = "All three active primary sources agree."
            )
        )

        assertEquals(
            "KẾT QUẢ ĐỐI CHIẾU: TRUE\n" +
                "NGUỒN KHỚP: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc",
            summary.toDisplayText()
        )
    }
}
