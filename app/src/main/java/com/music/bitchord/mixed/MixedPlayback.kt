package com.music.bitchord.mixed

import com.music.bitchord.playback.smart.MAX_ECHO_SECONDS
import com.music.bitchord.playback.smart.MixKey
import com.music.bitchord.playback.smart.MixLane
import com.music.bitchord.playback.smart.MixStyle
import com.music.bitchord.playback.smart.MixStyleId
import com.music.bitchord.playback.smart.MixStyles
import com.music.bitchord.playback.smart.TransitionPlan
import com.music.bitchord.playback.smart.TransitionStyle
import kotlin.math.max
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

    private var releaseBoost: (() -> Unit)? = null

    /** Called by the mixed playlist's page when it starts playing, and with null by anything that ends that. */
    @Synchronized
    fun activate(playlistId: String?) {
        if (active == playlistId) return
        active = playlistId
        MixedSpeeds.load(playlistId?.let { MixedPlaylists.get(it) })
        releaseBoost?.invoke()
        // Playing a mixed playlist runs the analyser at full effort, so the next
        // songs are measured in time; it is given back when playback moves on.
        releaseBoost = if (playlistId != null) AutomixEffort.boost() else null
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
        /** The lanes to ride: Automix's own style, or one drawn from the mix's curves. */
        val style: MixStyle,
        /** The listener changed it: it is timed and held as drawn, not as Automix would. */
        val byHand: Boolean,
        /** Automix's own style, for the engine's marker and stats: false for lanes drawn from curves. */
        val own: Boolean,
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

        // Untouched lines, on the tempo setting Automix chose: play Automix's own style, exactly.
        val own = MixStyleId.of(mix.autoStyle)?.let { MixStyles[it] }
        val ownCue = mix.inCueSec + (own?.inStartsAt ?: 0.0) * full * rate
        if (own != null && mix.composite == ManualMix.AUTO && mix.tempoMatch == own.beatMatched && ownCue > -0.01) {
            val counted = own.onGrid && mix.seconds <= 0.0
            return Blend(
                style = own,
                byHand = mix.edited,
                own = true,
                start = start,
                length = length,
                cue = max(0.0, ownCue),
                rate = rate,
                beatSec = if (counted) mix.beatSec else 0.0,
                echoSeconds = if (own.echoes && counted) echoOf(mix.beatSec) else 0.0,
            )
        }

        // The end of the outgoing song may fall inside the blend: the lines are cut to what is left of it, so
        // what plays is what was drawn rather than all of it squeezed in.
        val drawn = if (length >= full - 1e-6) mix else cut(mix, (length / full).toFloat())
        // A cue before the incoming song's start: it comes in that much after the blend has opened.
        val delay = if (drawn.inCueSec < 0.0) min(length * 0.9, -drawn.inCueSec / rate) else 0.0
        return Blend(
            style = styleOf(drawn, if (length > 0.0) delay / length else 0.0),
            byHand = mix.edited,
            own = false,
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
        val source = MixStyleId.of(mix.autoStyle)?.let { MixStyles[it] }
        fun side(volume: Curve, bass: Curve, filter: Curve, outgoing: Boolean): Map<MixLane, List<MixKey>> = buildMap {
            put(MixLane.GAIN, keys(volume) { it.toDouble() })
            put(MixLane.LOW, keys(bass) { (1.0 - it) * HAND_BASS_DB })
            // The one filter line is a high pass above the middle and a low pass below it, so both get a key
            // where it crosses.
            val line = withMiddle(filter)
            put(MixLane.HP, keys(line) { FilterScale.highPassHz(highPassOpen(it).toDouble()) })
            put(MixLane.LP, keys(line) { FilterScale.lowPassHz(lowPassOpen(it).toDouble()) })
            // The editor has no lines for these two: they stay as the style the mix came from had them.
            // A preset EQ is the whole EQ, so they go.
            val drawnEq = mix.eqId == ManualMix.AUTO || mix.eqId == PresetCatalog.CUSTOM
            val kept = if (!drawnEq) null else if (outgoing) source?.out else source?.into
            kept?.get(MixLane.MID)?.let { put(MixLane.MID, it) }
            kept?.get(MixLane.HIGH)?.let { put(MixLane.HIGH, it) }
            if (outgoing && mix.hasEcho) put(MixLane.ECHO, echoKeys(mix.echoOut))
        }
        val id = source?.id?.takeIf { it != MixStyleId.SEAM && it != MixStyleId.CROSSFADE } ?: MixStyleId.BASS_SWAP
        return MixStyle(
            id = id,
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
        val seam = blend.own && style.id == MixStyleId.SEAM
        return TransitionPlan(
            markerVisible = !seam,
            reason = "mixed playlist: ${style.name}",
            transitionStart = blend.start,
            transitionEnd = blend.start + blend.length,
            fadeSeconds = blend.length,
            transitionStyle = when {
                seam -> TransitionStyle.GAPLESS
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
}
