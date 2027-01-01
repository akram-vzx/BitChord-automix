package com.music.bitchord.mixed

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.MixWaveform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * A stretch of a song's three-band waveform. Values are the analyser's own, 0..1
 * per band, so they are drawn as they come — the same as the Now Playing overview.
 */
class WaveSlice(val from: Double, val to: Double, val bands: MixWaveform.Bands) {
    val binSeconds: Double get() = (to - from) / bands.low.size.coerceAtLeast(1)

    /** The loudest of band [array] over [t0, t1): what one column of the screen should show of the bins under it. */
    private fun peak(array: FloatArray, t0: Double, t1: Double): Float {
        if (array.isEmpty() || t1 <= from || t0 >= to) return 0f
        val bin0 = ((max(t0, from) - from) / binSeconds).toInt().coerceIn(0, array.size - 1)
        val bin1 = ((min(t1, to) - from) / binSeconds).toInt().coerceIn(bin0, array.size - 1)
        var best = 0f
        for (i in bin0..bin1) if (array[i] > best) best = array[i]
        return best.coerceIn(0f, 1f)
    }

    fun low(t0: Double, t1: Double) = peak(bands.low, t0, t1)
    fun mid(t0: Double, t1: Double) = peak(bands.mid, t0, t1)
    fun high(t0: Double, t1: Double) = peak(bands.high, t0, t1)
}

/**
 * Waveforms the editor has already decoded, kept for as long as the app is.
 * Opening a mix, leaving it and coming back — or dragging the blend a little
 * way along its song — should not decode the same minute of audio twice.
 */
object MixWaveCache {
    private const val BINS_PER_SECOND = 40
    private const val MAX_ENTRIES = 24

    private val overviews = ConcurrentHashMap<String, MixWaveform.Bands>()

    private const val SLICE_TIMEOUT_MS = 45_000L
    private const val OVERVIEW_TIMEOUT_MS = 90_000L

    /** Where decoding for a waveform runs, so a file that hangs the decoder costs the wait and no more: the stuck work is left behind. */
    private val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun <T : Any> guarded(timeoutMs: Long, block: () -> T?): T? {
        val work = decodeScope.async { runCatching { block() }.getOrNull() }
        return withTimeoutOrNull(timeoutMs) { work.await() }
    }

    /** The whole song at a few bins a second: enough to see where the blend sits in it, cheap to keep. */
    suspend fun overview(context: Context, song: Song, durationSec: Double): MixWaveform.Bands? {
        overviews[idOf(song)]?.let { return it }
        val uri = MixedPlaylists.currentUri(song) ?: return null
        if (durationSec <= 1.0) return null
        val bins = durationSec.toInt().coerceIn(48, 400)
        val bands = guarded(OVERVIEW_TIMEOUT_MS) {
            MixedAnalyzer.get(context).mixWaveform(song.videoId, Uri.parse(uri), durationSec, 0.0, durationSec, bins)
        } ?: return null
        overviews[idOf(song)] = bands
        return bands
    }

    private val slices = ConcurrentHashMap<String, WaveSlice>()
    private val order = ArrayDeque<String>()

    /**
     * The slice of [song] that covers [needFrom]..[needTo] — widened to a stretch
     * whose edges only move in steps, so a drag does not change the key on every
     * frame. Decodes it on a background thread if it is not here already.
     */
    suspend fun load(context: Context, song: Song, durationSec: Double, needFrom: Double, needTo: Double): WaveSlice? {
        val uri = MixedPlaylists.currentUri(song) ?: return null
        if (durationSec <= 0.0) return null
        val from = fromFor(needFrom)
        val to = min(durationSec, toFor(needTo))
        if (to - from < 1.0) return null
        // Keyed on the unclipped edges: the song's length is known two ways, a little apart, and the
        // key must not depend on which of them the editor happened to have this time.
        val key = keyFor(song, needFrom, needTo)
        slices[key]?.let { touch(key); return it }
        val bins = ((to - from) * BINS_PER_SECOND).toInt().coerceAtLeast(64)
        val slice: WaveSlice? = guarded(SLICE_TIMEOUT_MS) {
            MixedAnalyzer.get(context).mixWaveform(song.videoId, Uri.parse(uri), durationSec, from, to, bins)
        }?.let { WaveSlice(from, to, it) }
        if (slice == null) {
            logMixed("no waveform for ${song.videoId}: file $uri, ${"%.1f".format(java.util.Locale.ROOT, from)}-${"%.1f".format(java.util.Locale.ROOT, to)}s of $durationSec",
            )
            return null
        }
        synchronized(order) {
            slices[key] = slice
            order.remove(key)
            order.addLast(key)
            while (order.size > MAX_ENTRIES) slices.remove(order.removeFirst())
        }
        return slice
    }

    /** Decodes, ahead of the editor opening, the stretches of both songs that it will want to show for [mix]. */
    suspend fun warm(context: Context, from: Song, to: Song, mix: ManualMix) {
        val durationA = MixedAnalysis.analysisOf(from)?.duration?.takeIf { it > 1.0 } ?: MixedAnalysis.listedSeconds(from)
        val durationB = MixedAnalysis.analysisOf(to)?.duration?.takeIf { it > 1.0 } ?: MixedAnalysis.listedSeconds(to)
        val lead = mix.lengthSec * VIEW_LEAD_FRACTION
        load(context, from, durationA, mix.outStartSec - lead - 4.0, mix.outStartSec + mix.lengthSec + lead + 4.0)
        val leadIn = lead * mix.incomingRate
        load(context, to, durationB, mix.inCueSec - leadIn - 4.0, mix.inCueSec + mix.lengthSec * mix.incomingRate + leadIn + 4.0)
    }

    private fun fromFor(needFrom: Double) = (kotlin.math.floor(max(0.0, needFrom - MARGIN) / STEP) * STEP).coerceAtLeast(0.0)
    private fun toFor(needTo: Double) = kotlin.math.ceil((needTo + MARGIN) / STEP) * STEP
    private fun keyFor(song: Song, needFrom: Double, needTo: Double) = "${idOf(song)}|${fromFor(needFrom).toInt()}|${toFor(needTo).toInt()}"

    /** A song with another sound is another waveform. */
    private fun idOf(song: Song) = "${song.videoId}@${MixedRenders.soundOf(song.localUri)}"

    /** What is already decoded for that stretch, if anything — without decoding it. */
    fun peek(song: Song, needFrom: Double, needTo: Double): WaveSlice? {
        val key = keyFor(song, needFrom, needTo)
        return slices[key]?.also { touch(key) }
    }

    /** Whether [slice] already holds everything from [needFrom] to [needTo]. */
    fun covers(slice: WaveSlice?, needFrom: Double, needTo: Double, durationSec: Double): Boolean {
        if (slice == null) return false
        return slice.from <= max(0.0, needFrom) + 0.01 && slice.to >= min(durationSec, needTo) - 0.01
    }

    private fun touch(key: String) = synchronized(order) {
        order.remove(key)
        order.addLast(key)
    }

    // Narrow slices decode quickly; the margin is still enough for dragging the blend a good way along its song.
    private const val STEP = 10.0
    private const val MARGIN = 15.0
}
