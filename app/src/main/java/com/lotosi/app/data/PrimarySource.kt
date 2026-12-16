package com.lotosi.app.data

enum class PrimarySource {
    XSKT_COM_VN,
    MINH_CHINH,
    MINH_NGOC_NET_VN,
    VIETVUDANH_GITHUB,

    /**
     * Historical enum literal used by previously persisted evidence records.
     * Retained for valueOf() compatibility only; never an active source.
     */
    @Deprecated("Historical persisted identity; excluded from active source quorum.")
    XOSO_XYZ,

    /**
     * Historical alias introduced during source retirement.
     * Retained for records already written with this literal; never active.
     */
    @Deprecated("Historical archived identity; excluded from active source quorum.")
    XOSO_XYZ_ARCHIVED;

    companion object {
        /** Minimum matching providers required for a valid primary-source quorum. */
        const val MINIMUM_PRIMARY_QUORUM: Int = 2

        val ACTIVE_PRIMARY_SOURCES: Set<PrimarySource> = setOf(
            XSKT_COM_VN,
            MINH_CHINH,
            MINH_NGOC_NET_VN,
            VIETVUDANH_GITHUB
        )
    }
}
