package com.lotosi.app.presentation

import com.lotosi.app.data.PrimarySource
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.VerificationDecision

data class DashboardUiState(
    val title: String = "LOTOSI",
    val products: List<ProductRowUiState> = emptyList()
)

data class VerificationSummary(
    val status: String,
    val agreeingSources: List<String>,
    val dissentingSources: List<String>,
    val unusableSources: List<String>
) {
    fun toDisplayText(): String = buildList {
        add("KẾT QUẢ ĐỐI CHIẾU: $status")
        if (agreeingSources.isNotEmpty()) {
            add("NGUỒN KHỚP: ${agreeingSources.joinToString(", ")}")
        }
        if (dissentingSources.isNotEmpty()) {
            add("NGUỒN BẤT ĐỒNG: ${dissentingSources.joinToString(", ")}")
        }
        if (unusableSources.isNotEmpty()) {
            add("NGUỒN KHÔNG HỢP LỆ: ${unusableSources.joinToString(", ")}")
        }
    }.joinToString("\n")

    companion object {
        fun from(decision: VerificationDecision): VerificationSummary {
            fun label(source: PrimarySource): String = when (source) {
                PrimarySource.XSKT_COM_VN -> "XSKT.com.vn"
                PrimarySource.MINH_CHINH -> "Minh Chính"
                PrimarySource.MINH_NGOC_NET_VN -> "Xổ Số Minh Ngọc"
                else -> source.name
            }

            fun ordered(sources: Set<PrimarySource>): List<String> {
                val sourceOrder = mapOf(
                    PrimarySource.XSKT_COM_VN to 0,
                    PrimarySource.MINH_CHINH to 1,
                    PrimarySource.MINH_NGOC_NET_VN to 2
                )
                return sources
                    .sortedBy { sourceOrder[it] ?: Int.MAX_VALUE }
                    .map(::label)
            }

            return VerificationSummary(
                status = decision.status.name,
                agreeingSources = ordered(decision.agreeingSources),
                dissentingSources = ordered(decision.dissentingSources),
                unusableSources = ordered(decision.unusableSources)
            )
        }
    }
}

data class ProductRowUiState(
    val productId: String,
    val name: String,
    val slotId: String,
    val schedule: String,
    val isDiscovering: Boolean = false,
    val isRefreshing: Boolean = false,
    val discoveryStatus: LatestDrawDiscoveryStatus? = null,
    val inspectedDate: String? = null,
    val reason: String? = null,
    val sourceOutcomes: Map<String, String> = emptyMap(),
    val verificationSummary: VerificationSummary? = null,
    val refreshCandidate: DrawIdentity? = null,
    val lastRefreshStatus: String? = null
) {
    val rowId: String
        get() = "$productId::$slotId"
}
