package com.music.bitchord.mixed

import com.music.bitchord.playback.loopmix.LoopMixRenderer
import com.music.bitchord.playback.smart.LoopMix
import com.music.bitchord.playback.smart.MAX_ECHO_SECONDS
import com.music.bitchord.playback.smart.MixKey
import com.music.bitchord.playback.smart.MixLane
import com.music.bitchord.playback.smart.MixStyle
import com.music.bitchord.playback.smart.MixStyleId
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.TransitionPlan
import com.music.bitchord.playback.smart.TransitionStyle
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.min
import kotlin.math.roundToInt

/** A join the player has found for the song now playing and the one after it. */
class MixedJoin(val playlistId: String, val transition: MixTransition)

/**
 * The player's side of mixed playlists: which join belongs to the pair about
 * to play, and what the engine should do for it.
 *
 * Only the playlist the listener started from is consulted, and only for two
 * songs that sit next to each other in it, in that order — everything else
 * (every other playlist, Downloads, Local Music, a queue shuffled out of
 * order) plays exactly as it did before.
 */
object MixedPlayback {
    @Volatile private var active: String? = null

    private val _loopNote = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Why the last loop could not be played on this output, or null when it could (or none was asked for). */
    val loopNote: kotlinx.coroutines.flow.StateFlow<String?> = _loopNote

    fun noteLoop(why: String?) {
        _loopNote.value = why
    }

    /** Called by the mixed playlist's page when it starts playing, and with null by anything that ends that. */
    @Synchronized
    fun activate(playlistId: String?) {
        if (active == playlistId) return
        active = playlistId
        MixedSpeeds.load(playlistId?.let { MixedPlaylists.get(it) })
    }

    fun activeId(): String? = active

    @Volatile private var preview: Triple<String, String, ManualMix>? = null

    /** While the editor is auditioning a mix that is not saved yet, the player uses it for that pair instead of the stored one. */
    fun setPreview(from: String?, to: String?, mix: ManualMix?) {
        preview = if (from != null && to != null && mix != null) Triple(from, to, mix) else null
    }

    /** The join between two media ids, or null when this pair is not a neighbouring pair of the active mixed playlist. */
    fun joinFor(currentMediaId: String, nextMediaId: String): MixedJoin? {
        val id = active ?: return null
        preview?.let { if (it.first == currentMediaId && it.second == nextMediaId) return MixedJoin(id, MixTransition(MixState.MANUAL, it.third)) }
        val playlist = MixedPlaylists.get(id) ?: return null
        val songs = playlist.songs
        for (i in 0 until songs.size - 1) {
            if (songs[i].videoId == currentMediaId && songs[i + 1].videoId == nextMediaId) {
                return MixedJoin(id, playlist.transitionBetween(songs[i], songs[i + 1]))
            }
        }
        return null
    }

    /** Whether [mediaId] is a song of the playlist being played — for deciding to boost its analysis. */
    fun isActiveSong(mediaId: String): Boolean =
        active?.let { MixedPlaylists.get(it) }?.songs?.any { it.videoId == mediaId } == true

    /** A mix as the engine plays it. */
    class Blend(
        /** The lanes to ride, drawn from the mix's curves. */
        val style: MixStyle,
        /** The listener changed it: it is timed and held as drawn. */
        val byHand: Boolean,
        /** Where on the outgoing song the blend opens, how long it runs, and where the incoming one starts from. */
        val start: Double,
        val length: Double,
        val cue: Double,
        /** The incoming song's speed through the blend. */
        val rate: Double,
        /** The outgoing beat, in seconds; 0 for a blend that is not counted in beats. */
        val beatSec: Double,
        val echoSeconds: Double,
    )

    /** How deep the editor's bass line cuts when it reaches the bottom: past Automix's -12 dB, to be heard. */
    private const val HAND_BASS_DB = -18.0

    fun blendFor(mix: ManualMix, outgoingDurationSec: Double): Blend {
        val start = mix.outStartSec.coerceIn(0.0, max(0.0, outgoingDurationSec - 1.0))
        val full = mix.lengthSec
        val length = min(full, max(0.5, outgoingDurationSec - start))
        val rate = if (mix.tempoMatch) mix.incomingRate.coerceIn(0.5, 2.0) else 1.0

        // The end of the outgoing song may fall inside the blend: the lines are cut to what is left of it, so
        // what plays is what was drawn rather than all of it squeezed in.
        val drawn = if (length >= full - 1e-6) mix else cut(mix, (length / full).toFloat())
        // A cue before the incoming song's start: it comes in that much after the blend has opened.
        val delay = if (drawn.inCueSec < 0.0) min(length * 0.9, -drawn.inCueSec / rate) else 0.0
        return Blend(
            style = styleOf(drawn, if (length > 0.0) delay / length else 0.0),
            byHand = mix.edited,
            start = start,
            length = length,
            cue = max(0.0, drawn.inCueSec),
            rate = rate,
            beatSec = mix.beatSec,
            echoSeconds = if (drawn.hasEcho) echoOf(mix.echoBeats * mix.beatSec) else 0.0,
        )
    }

    /** An echo of [seconds], halved until it is short enough for the echo to hold. */
    private fun echoOf(seconds: Double): Double {
        var delay = seconds
        while (delay > MAX_ECHO_SECONDS) delay /= 2
        return delay
    }

    /** The first [share] of every line, stretched back over the whole of it. */
    private fun cut(mix: ManualMix, share: Float): ManualMix {
        fun part(curve: Curve): Curve {
            val kept = curve.points.filter { it.x < share - Curve.MIN_GAP * share }.map { CurvePoint(it.x / share, it.y) }
            return Curve(kept + CurvePoint(1f, curve.at(share)))
        }
        return mix.copy(
            volumeOut = part(mix.volumeOut), volumeIn = part(mix.volumeIn),
            bassOut = part(mix.bassOut), bassIn = part(mix.bassIn),
            filterOut = part(mix.filterOut), filterIn = part(mix.filterIn),
            echoOut = part(mix.echoOut),
        )
    }

    /** The mix's curves as a style the engine can ride, point for point. */
    private fun styleOf(mix: ManualMix, inStartsAt: Double): MixStyle {
        fun side(volume: Curve, bass: Curve, filter: Curve, outgoing: Boolean): Map<MixLane, List<MixKey>> = buildMap {
            put(MixLane.GAIN, keys(volume) { it.toDouble() })
            put(MixLane.LOW, keys(bass) { (1.0 - it) * HAND_BASS_DB })
            // The one filter line is a high pass above the middle and a low pass below it, so both get a key
            // where it crosses.
            val line = withMiddle(filter)
            put(MixLane.HP, keys(line) { FilterScale.highPassHz(highPassOpen(it).toDouble()) })
            put(MixLane.LP, keys(line) { FilterScale.lowPassHz(lowPassOpen(it).toDouble()) })
            if (outgoing && mix.hasEcho) put(MixLane.ECHO, echoKeys(mix.echoOut))
        }
        return MixStyle(
            id = MixStyleId.BASS_SWAP,
            name = "mixed playlist",
            beatMatched = mix.tempoMatch,
            onGrid = true,
            bars = mix.bars,
            minBars = 1,
            seconds = null,
            inStartsAt = inStartsAt,
            bassSwapAt = bassSwapOf(mix),
            out = side(mix.volumeOut, mix.bassOut, mix.filterOut, outgoing = true),
            into = side(mix.volumeIn, mix.bassIn, mix.filterIn, outgoing = false),
        )
    }

    private fun keys(curve: Curve, value: (Float) -> Double): List<MixKey> =
        curve.points.map { MixKey(it.x.toDouble(), value(it.y)) }

    /** [curve] with a point wherever it crosses the middle. */
    private fun withMiddle(curve: Curve): Curve {
        val points = ArrayList<CurvePoint>()
        curve.points.forEachIndexed { i, b ->
            val a = curve.points.getOrNull(i - 1)
            if (a != null && (a.y - 0.5f) * (b.y - 0.5f) < 0f) {
                points += CurvePoint(a.x + (b.x - a.x) * ((0.5f - a.y) / (b.y - a.y)), 0.5f)
            }
            points += b
        }
        return Curve(points)
    }

    /**
     * The echo's send. It ends where the line last returns to nothing, and the repeats ring on from there. The
     * echo is engaged from the start, so the volume line is what is heard of the song from the first moment.
     */
    private fun echoKeys(curve: Curve): List<MixKey> {
        val keys = keys(curve) { it.toDouble() }
        val last = keys.indexOfLast { it.value > 0.0 }
        val used = keys.take((last + 2).coerceAtMost(keys.size))
        return used.mapIndexed { i, key -> if (i == 0) key.copy(value = max(key.value, 1e-4)) else key }
    }

    /** Where the bass changes hands: the first point the incoming song has more of it than the outgoing one. */
    private fun bassSwapOf(mix: ManualMix): Double? {
        if (mix.bassOut.points.all { it.y >= 0.99f }) return null
        for (i in 1 until 100) {
            val x = i / 100f
            if (mix.bassIn.at(x) > mix.bassOut.at(x)) return x.toDouble()
        }
        return null
    }

    /** The engine's plan for [blend]. */
    fun planFor(blend: Blend): TransitionPlan {
        val style = blend.style
        return TransitionPlan(
            markerVisible = true,
            reason = "mixed playlist: ${style.name}",
            transitionStart = blend.start,
            transitionEnd = blend.start + blend.length,
            fadeSeconds = blend.length,
            transitionStyle = when {
                style.beatMatched -> TransitionStyle.DJ_BLEND
                style.onGrid -> TransitionStyle.DJ_FILTER
                else -> TransitionStyle.EQUAL_POWER
            },
            incomingCueTime = blend.cue,
            incomingPlaybackRate = blend.rate,
            outgoingPlaybackRate = 1.0,
            transitionBeats = if (blend.beatSec > 0.0) (blend.length / blend.beatSec).roundToInt() else 0,
            bassSwap = style.bassSwapAt != null,
            beatSeconds = blend.beatSec,
            echoSeconds = blend.echoSeconds,
            mixStyle = style.id.id,
            mixStyleName = style.name,
            inStartFraction = style.inStartsAt,
        )
    }

    /**
     * The loop engine's plan for a mix with a loop: the outgoing song's
     * [ManualMix.loopBeats] beats from the start of the blend repeat all the way
     * through it, while the incoming song plays straight on from its cue.
     *
     * The engine's clock counts in beats, so a loop of 1, 2, 4 or 8 of them is
     * just a [LoopMix.Pick] of that many beats; and the blend becomes one
     * continuous tempo ramp from the outgoing song's tempo to the incoming one's
     * (no loop of its own to enter, no exit to settle in). That ramp is also why a
     * loop always lines the two songs up, whatever the Beatmatching switch says:
     * both decks run on a single grid.
     */
    fun loopPlanFor(
        mix: ManualMix,
        outgoing: TrackAnalysis,
        incoming: TrackAnalysis,
        outgoingDurationSec: Double,
        incomingDurationSec: Double,
    ): LoopMix.Plan? {
        if (!mix.usesLoops) return null
        val outBeat = mix.beatSec
        // Counted on the grid the playlist measured, when it has one, not on the player's own analysis.
        val inBeat = BeatGrid.of(MixedAnalysis.analysisOf(incoming.trackId) ?: incoming, outgoing = false).beatSec
        if (outBeat <= 0.0 || inBeat <= 0.0) return null

        val bars = mix.bars.coerceAtLeast(1)
        val totalBeats = bars * 4
        val outStart = mix.outStartSec.coerceAtLeast(0.0)
        val outEnd = outStart + mix.loopBeats * outBeat
        val inStart = mix.inCueSec.coerceAtLeast(0.0)

        val outBpm = 60.0 / outBeat
        val inBpm = 60.0 / inBeat
        val fold = doubleArrayOf(1.0, 2.0, 0.5).minByOrNull { abs(ln(inBpm / it / outBpm)) } ?: 1.0
        val inBeats = (totalBeats * fold).roundToInt().coerceAtLeast(1)
        val inEnd = inStart + inBeats * inBeat
        // A loop or a blend that would run off the end of its song is not played. The incoming song's length may
        // not be known yet — its player is not prepared — and that is not a reason to refuse: unknown is not short.
        val outTooShort = outEnd > outgoingDurationSec - 0.25
        val inTooShort = incomingDurationSec > 0.0 && inEnd + LOOP_TAIL_SECONDS > incomingDurationSec
        if (outTooShort || inTooShort) {
            com.music.bitchord.data.TrackLog.d("BitChordMixed", "loop plan refused: ${if (outTooShort) "the loop would run off the outgoing song" else "the blend would run off the incoming song"}")
            return null
        }

        return LoopMix.Plan(
            out = LoopMix.Pick(outStart, outEnd, (mix.loopBeats / 4).coerceAtLeast(1), outBeat, outBpm, 0.0, LoopMix.Check.MASK, mix.loopBeats),
            inn = LoopMix.Pick(inStart, inEnd, (inBeats / 4).coerceAtLeast(1), inBeat, inBpm, 0.0, LoopMix.Check.MASK, inBeats),
            fold = fold,
            enterBars = 0,
            rampBars = bars,
            exitBars = 0,
            totalBars = bars,
        )
    }

    /**
     * The renderer's gain, bass and high-pass envelopes drawn from the mix's own
     * lanes, so a loop mix follows the same Volume, EQ and Filter the editor
     * shows. Each lane is read at sixteen points across the blend, placed on the
     * clock's beats so they stay right through the tempo ramp.
     *
     * The renderer has no low-pass or echo, so those two lanes are silent in a
     * loop mix.
     */
    fun shapeFor(mix: ManualMix): (LoopMixRenderer, LoopMix.Clock) -> Unit = { renderer, clock ->
        val steps = 16
        val beats = clock.beats
        fun timeAt(fraction: Float): Double {
            val beat = (fraction * beats).toDouble()
            val index = beat.toInt().coerceIn(0, beats - 1)
            val into = beat - index
            return clock.beatTimes[index] + (clock.beatTimes[index + 1] - clock.beatTimes[index]) * into
        }
        val times = DoubleArray(steps + 1) { timeAt(it / steps.toFloat()) }
        fun sampled(curve: Curve, f: (Float) -> Float) = FloatArray(steps + 1) { f(curve.at(it / steps.toFloat())) }
        val handover = LoopMix.HANDOVER_SEC
        val cut = LoopMix.BASS_CUT_DB.toFloat()
        val highPassSpan = (LoopMix.HIGH_PASS_TO_HZ / LoopMix.HIGH_PASS_FROM_HZ)
        fun highPass(open: Float): Float = (LoopMix.HIGH_PASS_FROM_HZ * highPassSpan.pow((1f - open).toDouble())).toFloat()

        // Outgoing: rises out of the song's own sound over the handover, follows the lane, and is silent at the release.
        val outGain = sampled(mix.volumeOut) { it }
        renderer.setEnvelope(
            LoopMixRenderer.OUT, LoopMixRenderer.KIND_GAIN,
            doubleArrayOf(-handover) + times + doubleArrayOf(clock.releaseAt + 0.04),
            floatArrayOf(0f) + outGain + floatArrayOf(0f),
        )
        renderer.setEnvelope(LoopMixRenderer.IN, LoopMixRenderer.KIND_GAIN, times, sampled(mix.volumeIn) { it })
        renderer.setEnvelope(LoopMixRenderer.OUT, LoopMixRenderer.KIND_LOW_DB, times, sampled(mix.bassOut) { (1f - it) * cut })
        renderer.setEnvelope(LoopMixRenderer.IN, LoopMixRenderer.KIND_LOW_DB, times, sampled(mix.bassIn) { (1f - it) * cut })
        renderer.setEnvelope(LoopMixRenderer.OUT, LoopMixRenderer.KIND_HIGH_PASS_HZ, times, sampled(mix.hpOut) { highPass(it) }, exponential = true)
        renderer.setEnvelope(LoopMixRenderer.IN, LoopMixRenderer.KIND_HIGH_PASS_HZ, times, sampled(mix.hpIn) { highPass(it) }, exponential = true)
    }

    private const val LOOP_TAIL_SECONDS = 3.0
}
