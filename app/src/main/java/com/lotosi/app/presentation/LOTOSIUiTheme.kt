package com.lotosi.app.presentation

import android.graphics.Color

/**
 * Approved shared LOTOSI Android visual system, based on the v1.0.2 navy/neon UI.
 *
 * Keep these semantic tokens consistent across every DashboardScreenRenderer destination.
 * This object is presentation-only: it must not contain data, verification or business rules.
 */
internal object LOTOSIUiTheme {
    val background = Color.rgb(3, 11, 29)             // #030B1D
    val header = Color.rgb(4, 22, 52)                // #041634
    val surface = Color.rgb(5, 31, 66)               // #051F42
    val elevated = Color.rgb(7, 48, 91)               // #07305B

    val sapphire = Color.rgb(0, 105, 244)             // #0069F4
    val cyan = Color.rgb(0, 211, 255)                // #00D3FF
    val border = Color.rgb(0, 145, 216)              // #0091D8

    val textPrimary = Color.rgb(245, 249, 255)        // #F5F9FF
    val textSecondary = Color.rgb(190, 210, 234)      // #BED2EA
    val textMuted = Color.rgb(144, 169, 198)          // #90A9C6

    val success = Color.rgb(0, 222, 112)              // #00DE70
    val warning = Color.rgb(255, 194, 0)              // #FFC200
    val error = Color.rgb(255, 62, 91)                // #FF3E5B

    // The A/B/C colors are semantic and must not be repurposed for status messages.
    val groupA = Color.rgb(0, 211, 255)               // Cyan
    val groupB = Color.rgb(255, 194, 0)               // Gold
    val groupC = Color.rgb(190, 72, 255)              // Violet

    val screenGradient = intArrayOf(
        Color.rgb(3, 11, 29),
        Color.rgb(2, 18, 42)
    )
    val headerGradient = intArrayOf(
        Color.rgb(11, 34, 78),
        Color.rgb(4, 22, 52)
    )
    val cardGradient = intArrayOf(
        Color.rgb(6, 48, 91),
        Color.rgb(4, 24, 55),
        Color.rgb(7, 35, 73)
    )
    val metricGradient = intArrayOf(
        Color.rgb(0, 100, 152),
        Color.rgb(5, 37, 77)
    )
    val primaryActionGradient = intArrayOf(
        Color.rgb(0, 190, 255),
        Color.rgb(0, 91, 225)
    )
    val groupAGradient = intArrayOf(
        Color.rgb(0, 196, 255),
        Color.rgb(0, 105, 244)
    )
    val groupBGradient = intArrayOf(
        Color.rgb(255, 188, 0),
        Color.rgb(190, 105, 0)
    )
    val groupCGradient = intArrayOf(
        Color.rgb(177, 55, 255),
        Color.rgb(90, 22, 173)
    )

    const val CARD_RADIUS_DP = 20
    const val CARD_BORDER_DP = 2
    const val PRIMARY_BUTTON_RADIUS_DP = 16
}
