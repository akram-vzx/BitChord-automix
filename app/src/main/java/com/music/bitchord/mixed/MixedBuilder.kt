package com.music.bitchord.mixed

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.smart.MixKey
import com.music.bitchord.playback.smart.MixEase
import com.music.bitchord.playback.smart.MixLane
import com.music.bitchord.playback.smart.MixPlan
import com.music.bitchord.playback.smart.MixPlanInput
import com.music.bitchord.playback.smart.MixPlanner
import com.music.bitchord.playback.smart.MixStyle
import com.music.bitchord.playback.smart.MixStyles
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Turns what Automix would do for a pair of songs into a [ManualMix] the editor can open. */
object MixedBuilder {

    /** The longest blend, in bars, as normal playback plans it. */
    private const val MAX_BARS = 16

    /**
     * Automix's own transition for the pair, planned the way normal playback plans it: the same planner, on the
     * same two analyses. Null when either song has not been analysed yet.
     */
    suspend fun build(a: Song, b: Song): ManualMix? = withContext(Dispatchers.Default) {
        val first = MixedAnalysis.analysisOf(a.videoId) ?: return@withContext null
        val second = MixedAnalysis.analysisOf(b.videoId) ?: return@withContext null
        val durationA = first.duration.takeIf { it > 1.0 } ?: MixedAnalysis.durationSeconds(a)
        val durationB = second.duration.takeIf { it > 1.0 } ?: MixedAnalysis.durationSeconds(b)
        if (durationA <= 1.0) return@withContext null
        runCatching {
            val input = MixPlanInput(
                out = first,
                into = second,
                outId = a.videoId,
                inId = b.videoId,
                outDurationSec = durationA,
                inDurationSec = durationB,
                earliestOutSec = 0.0,
                maxBars = MAX_BARS,
            )
            // Automix joins two songs of one album gaplessly unless the listener asked for those to be mixed too.
            val seam = if (!AppSettings.automixSameAlbum.value && sameAlbum(a, b)) {
                "same album: gapless, as the album runs"
            } else {
                null
            }
            fromPlan(MixPlanner.plan(input.copy(seamReason = seam)), first)
        }.getOrNull()
    }

    private fun sameAlbum(a: Song, b: Song): Boolean {
        val album = a.albumName?.trim().orEmpty()
        if (album.isEmpty() || !album.equals(b.albumName?.trim().orEmpty(), ignoreCase = true)) return false
        return a.artist.trim().equals(b.artist.trim(), ignoreCase = true)
    }

    /** [plan] as a mix: its timing to the second, and its style's lanes as the editor's curves. */
    private fun fromPlan(plan: MixPlan, out: TrackAnalysis): ManualMix {
        val style = plan.style
        val beat = plan.beatSec?.takeIf { it > 0 } ?: BeatGrid.of(out, outgoing = true).beatSec
        val bars = plan.bars ?: (plan.durationSec / (4 * beat)).roundToInt().coerceIn(1, 64)
        var echoBeats = 1f
        var echo = beat
        while (echo > com.music.bitchord.playback.smart.MAX_ECHO_SECONDS) {
            echo /= 2
            echoBeats /= 2
        }
        return ManualMix(
            bars = bars,
            seconds = if (plan.bars == null) plan.durationSec else 0.0,
            outStartSec = plan.mixOutSec,
            // Where the incoming song would be when the blend opens: a style that brings it in partway counts back
            // from the place it starts playing, which can be before the song's first second.
            inCueSec = plan.mixInSec - plan.inStartDelaySec * plan.rate,
            beatSec = beat,
            tempoMatch = style.beatMatched,
            incomingRate = plan.rate,
            volumeOut = volumeCurve(style, style.out),
            volumeIn = volumeCurve(style, style.into),
            bassOut = bassCurve(style.out),
            bassIn = bassCurve(style.into),
            filterOut = filterCurve(style.out),
            filterIn = filterCurve(style.into),
            echoOut = echoCurve(style.out),
            echoBeats = echoBeats,
            composite = ManualMix.AUTO,
            autoStyle = style.id.id,
            volumeId = ManualMix.AUTO,
            eqId = ManualMix.AUTO,
            filterId = ManualMix.AUTO,
            effectId = ManualMix.AUTO,
        )
    }

    /** The places a lane bends: its keys, and two more inside every eased stretch so the drawn line keeps its shape. */
    private fun bends(keys: List<MixKey>?): List<Double> {
        if (keys.isNullOrEmpty()) return emptyList()
        val result = ArrayList<Double>()
        keys.forEachIndexed { i, key ->
            val before = keys.getOrNull(i - 1)
            if (before != null && key.ease != MixEase.LINEAR && abs(key.value - before.value) > 1e-9) {
                result += before.at + (key.at - before.at) / 3
                result += before.at + (key.at - before.at) * 2 / 3
            }
            result += key.at
        }
        return result
    }

    private fun curveAt(places: List<Double>, value: (Double) -> Float): Curve {
        val xs = ArrayList<Float>()
        xs += 0f
        for (x in places.map { it.toFloat() }.sorted()) {
            if (x - xs.last() >= Curve.MIN_GAP && 1f - x >= Curve.MIN_GAP) xs += x
        }
        xs += 1f
        return Curve(xs.map { CurvePoint(it, value(it.toDouble()).coerceIn(0f, 1f)) })
    }

    private fun volumeCurve(style: MixStyle, side: Map<MixLane, List<MixKey>>): Curve {
        val keys = side[MixLane.GAIN]
        return curveAt(bends(keys)) { MixStyles.laneValue(MixLane.GAIN, keys, it).toFloat() }
    }

    /** How much low end is left: 0 where the style has killed it. */
    private fun bassCurve(side: Map<MixLane, List<MixKey>>): Curve {
        val keys = side[MixLane.LOW]
        return curveAt(bends(keys)) { (1.0 - MixStyles.laneValue(MixLane.LOW, keys, it) / MixStyles.KILL).toFloat() }
    }

    /** The style's two cutoffs as the editor's one line: above the middle a high pass, below it a low pass. */
    private fun filterCurve(side: Map<MixLane, List<MixKey>>): Curve {
        val high = side[MixLane.HP]
        val low = side[MixLane.LP]
        return curveAt(bends(high) + bends(low)) { x ->
            val highOpen = FilterScale.highPassOpen(MixStyles.laneValue(MixLane.HP, high, x))
            val lowOpen = FilterScale.lowPassOpen(MixStyles.laneValue(MixLane.LP, low, x))
            when {
                highOpen < 0.999 -> (1.0 - highOpen / 2).toFloat()
                lowOpen < 0.999 -> (lowOpen / 2).toFloat()
                else -> 0.5f
            }
        }
    }

    private fun echoCurve(side: Map<MixLane, List<MixKey>>): Curve {
        val keys = side[MixLane.ECHO]
        return curveAt(bends(keys)) { MixStyles.laneValue(MixLane.ECHO, keys, it).toFloat() }
    }

    /** Re-derives the tempo rate once the beatmatching switch or the songs' tempi change. */
    fun withTempo(mix: ManualMix, outBpm: Double, inBpm: Double): ManualMix =
        mix.copy(incomingRate = MixTempo.match(outBpm, inBpm, enabled = mix.tempoMatch).rate)

    /** Keeps a blend inside the outgoing song: it cannot start before 0 or run past the end. */
    fun clamp(mix: ManualMix, durationA: Double): ManualMix {
        // The window may run past the end of the song going out; at least a second of the song stays inside it.
        val start = min(max(0.0, mix.outStartSec), max(0.0, durationA - 1.0))
        return if (start == mix.outStartSec) mix else mix.copy(outStartSec = start)
    }
}
