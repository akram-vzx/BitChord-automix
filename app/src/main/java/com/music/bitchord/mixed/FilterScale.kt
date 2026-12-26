package com.music.bitchord.mixed

import kotlin.math.ln
import kotlin.math.pow

/**
 * What "how open a filter is" means in hertz (1 = off), on the same ends Automix's own styles sweep between, so a
 * style drawn as a curve and played back is the same sound. Equal steps of the line are equal musical steps.
 */
object FilterScale {
    private const val OPEN_LOW = 20.0
    private const val OPEN_HIGH = 20_000.0
    /** A high pass fully shut. */
    private const val HIGH_PASS_SHUT = 1_800.0
    /** A low pass fully shut. */
    private const val LOW_PASS_SHUT = 350.0

    fun highPassHz(open: Double): Double = OPEN_LOW * (HIGH_PASS_SHUT / OPEN_LOW).pow(1.0 - open)

    fun lowPassHz(open: Double): Double = OPEN_HIGH * (LOW_PASS_SHUT / OPEN_HIGH).pow(1.0 - open)

    fun highPassOpen(hz: Double): Double =
        (1.0 - ln(hz / OPEN_LOW) / ln(HIGH_PASS_SHUT / OPEN_LOW)).coerceIn(0.0, 1.0)

    fun lowPassOpen(hz: Double): Double =
        (1.0 - ln(hz / OPEN_HIGH) / ln(LOW_PASS_SHUT / OPEN_HIGH)).coerceIn(0.0, 1.0)
}
