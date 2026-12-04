package com.lotosi.app.data

enum class PrimarySource {
    XSKT_COM_VN,
    MINH_CHINH,
    MINH_NGOC_NET_VN,

    /**
     * Retained only so previously stored evidence records remain decodable.
     * This identity is not part of the active primary-source quorum.
     */
    XOSO_XYZ_ARCHIVED;

    companion object {
        val ACTIVE_PRIMARY_SOURCES: Set<PrimarySource> = setOf(
            XSKT_COM_VN,
            MINH_CHINH,
            MINH_NGOC_NET_VN
        )
    }
}
