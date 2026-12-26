package com.music.bitchord.mixed

import com.music.bitchord.playback.smart.BeatSide
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * One song's beat as a single repeating pattern: a tempo and a bar line to count from. The analyser measures the
 * beats at a song's opening and at its ending; one steady grid is fitted through the side the blend happens on
 * and carried over the whole song, past both of its ends, so a dragged transition always lands on the same pulse.
 */
class BeatGrid private constructor(
    val beatSec: Double,
    /** Where one bar line falls. Every other beat and bar is counted from it. */
    private val origin: Double,
) {
    val bpm: Double get() = 60.0 / beatSec
    val barSec: Double get() = beatSec * BEATS_PER_BAR

    /** The nearest beat. */
    fun snap(seconds: Double): Double = origin + ((seconds - origin) / beatSec).roundToLong() * beatSec

    /** The nearest bar line. */
    fun snapToBar(seconds: Double): Double = origin + ((seconds - origin) / barSec).roundToLong() * barSec

    /** Seconds since the last beat. */
    fun sinceBeat(seconds: Double): Double = ((seconds - origin) % beatSec + beatSec) % beatSec

    /** Every beat from [from] to [to], as (time, isBarLine). */
    fun lines(from: Double, to: Double): List<Pair<Double, Boolean>> {
        val result = ArrayList<Pair<Double, Boolean>>()
        var n = ceil((from - origin) / beatSec - 1e-9).toLong()
        while (true) {
            val t = origin + n * beatSec
            if (t > to) break
            result += t to (n.mod(BEATS_PER_BAR.toLong()) == 0L)
            n++
        }
        return result
    }

    /** Within [thresholdSec] of a beat: pull onto it. Further than that: leave it be. */
    fun magnet(seconds: Double, thresholdSec: Double): Double {
        val snapped = snap(seconds)
        return if (abs(snapped - seconds) <= thresholdSec) snapped else seconds
    }

    companion object {
        private const val BEATS_PER_BAR = 4

        /** Fewer measured beats than two bars are not enough to tell a pattern from. */
        private const val MIN_BEATS = 8

        /** A beat further than this share of a beat off the fitted line is a misdetection. */
        private const val OUTLIER_BEATS = 0.25

        /** A fitted beat this far from the analyser's own tempo means the beats were miscounted. */
        private const val MAX_DRIFT = 0.08

        /** [outgoing] picks the side the song is mixed on: its ending on the way out, its opening on the way in. */
        fun of(analysis: TrackAnalysis, outgoing: Boolean): BeatGrid {
            val own = if (outgoing) analysis.tailBeats else analysis.headBeats
            val other = if (outgoing) analysis.headBeats else analysis.tailBeats
            val side = own?.takeIf(::enough) ?: other?.takeIf(::enough)
            if (side != null) return fit(side)
            val beat = when {
                analysis.beatInterval in 0.2..2.0 -> analysis.beatInterval
                analysis.bpm > 0 -> 60.0 / analysis.bpm
                else -> 0.5
            }
            val anchor = analysis.downbeats.firstOrNull()
                ?: analysis.firstBeat.takeIf { it.isFinite() && it >= 0.0 }
                ?: 0.0
            return BeatGrid(beat, anchor)
        }

        private fun enough(side: BeatSide): Boolean = side.bpm > 0 && side.beats.size >= MIN_BEATS

        private fun fit(side: BeatSide): BeatGrid {
            val nominal = 60.0 / side.bpm
            val beats = side.beats.sorted()
            // Each detection's number in the count, stepping over any the analyser missed.
            val numbers = IntArray(beats.size)
            for (i in 1 until beats.size) {
                numbers[i] = numbers[i - 1] + ((beats[i] - beats[i - 1]) / nominal).roundToInt()
            }
            val all = beats.indices.toList()
            var line = leastSquares(all, numbers, beats)
            if (line != null) {
                val (start, period) = line
                val kept = all.filter { abs(beats[it] - (start + numbers[it] * period)) <= period * OUTLIER_BEATS }
                if (kept.size >= MIN_BEATS / 2) line = leastSquares(kept, numbers, beats) ?: line
            }
            var period = line?.second ?: nominal
            var start = line?.first ?: beats.first()
            if (abs(period / nominal - 1.0) > MAX_DRIFT) {
                period = nominal
                start = beats.indices.map { beats[it] - numbers[it] * nominal }.sorted()[beats.size / 2]
            }
            // Which of every four beats starts the bar: the one most of the detected downbeats fall on.
            val votes = IntArray(BEATS_PER_BAR)
            for (downbeat in side.downbeats) {
                votes[((downbeat - start) / period).roundToInt().mod(BEATS_PER_BAR)]++
            }
            val phase = votes.indices.maxByOrNull { votes[it] } ?: 0
            return BeatGrid(period, start + phase * period)
        }

        /** (time of beat number 0, seconds per beat), or null when the beats do not spread over two numbers. */
        private fun leastSquares(use: List<Int>, numbers: IntArray, beats: List<Double>): Pair<Double, Double>? {
            val meanNumber = use.sumOf { numbers[it].toDouble() } / use.size
            val meanTime = use.sumOf { beats[it] } / use.size
            var spread = 0.0
            var product = 0.0
            for (i in use) {
                val d = numbers[i] - meanNumber
                spread += d * d
                product += d * (beats[i] - meanTime)
            }
            if (spread <= 0.0 || product <= 0.0) return null
            val period = product / spread
            return meanTime - period * meanNumber to period
        }
    }
}
