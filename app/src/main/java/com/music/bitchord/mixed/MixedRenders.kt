package com.music.bitchord.mixed

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.AudioDecoder
import com.music.bitchord.playback.smart.LocalAudioSource
import com.music.bitchord.playback.smart.MixWaveform
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * "Change song speed" in a mixed playlist: the song is played from a file of its own, rendered faster or slower
 * from the downloaded one and kept inside the app. The downloaded file is never changed, every change of speed
 * is rendered from it, and going back to the song's own speed just plays it again.
 *
 * The speed is part of the rendered file's name, so anything holding the file knows how far to scale what was
 * measured on the original: nothing is analysed twice.
 */
object MixedRenders {
    private const val DIR = "mixed_speed_renders"
    private const val HEADER = 44

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One render at a time; also held while files nothing refers to are removed. */
    private val lock = Mutex()
    private val failed = ConcurrentHashMap.newKeySet<String>()

    /** The song being rendered and how far it has got, 0..1. */
    data class Progress(val videoId: String, val title: String, val fraction: Float)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /** Bumps when a file that was missing has been rendered. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
    }

    // ---- what a rendered file says about itself -------------------------------------------------

    /** A speed as it is kept: to a millionth, and exactly 1 when it is the song's own. */
    fun normalise(rate: Double): Double {
        val rounded = (rate.coerceIn(0.5, 2.0) * 1_000_000).roundToLong() / 1_000_000.0
        return if (abs(rounded - 1.0) < 1e-5) 1.0 else rounded
    }

    fun isRender(uri: String?): Boolean = uri != null && uri.contains("/$DIR/")

    /** The speed [uri] was rendered at; 1 for any file that is not a render. */
    fun rateOf(uri: String?): Double {
        if (uri == null || !isRender(uri)) return 1.0
        return uri.substringAfterLast("_x").removeSuffix(".wav").toDoubleOrNull()?.takeIf { it > 0.0 } ?: 1.0
    }

    private fun nameOf(videoId: String, rate: Double) =
        videoId.replace(Regex("[^A-Za-z0-9-]"), "-") + "_x" + "%.6f".format(Locale.ROOT, rate) + ".wav"

    private fun fileOf(videoId: String, rate: Double) = File(File(appContext.filesDir, DIR), nameOf(videoId, rate))

    /** The rendered file of [videoId] at [rate], or null when it has not been made. */
    fun uriFor(videoId: String, rate: Double): String? {
        if (!this::appContext.isInitialized) return null
        val file = fileOf(videoId, rate)
        return if (file.isFile && file.length() > HEADER) Uri.fromFile(file).toString() else null
    }

    /** "3:20" as it reads at [rate]. */
    fun scaledClock(text: String?, rate: Double): String? {
        val parts = text?.trim()?.split(":")?.map { it.toIntOrNull() ?: return text } ?: return text
        val seconds = (parts.fold(0) { total, part -> total * 60 + part } / rate).roundToLong()
        return if (seconds >= 3600) {
            "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
        } else {
            "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
        }
    }

    // ---- rendering --------------------------------------------------------------------------------

    /**
     * Gives [song] the speed [rate] in playlist [playlistId], rendering its file first. The speed is only kept
     * when the file was made. Runs on even if the page that asked is left.
     */
    fun apply(playlistId: String, song: Song, rate: Double, onDone: (Boolean) -> Unit): Job = scope.launch {
        val wanted = normalise(rate)
        var ok = false
        try {
            lock.withLock {
                ok = wanted == 1.0 || render(song, wanted)
                if (ok) MixedPlaylists.setSpeed(playlistId, song.videoId, wanted)
            }
        } finally {
            _progress.value = null
        }
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            if (!ok) MixedBuilds.report("Couldn't change the speed of \u201c${song.title}\u201d.")
            onDone(ok)
        }
    }

    /** Renders what the playlists ask for and is missing (a restored backup), and drops what nothing asks for. */
    fun maintain() {
        if (!this::appContext.isInitialized) return
        scope.launch {
            lock.withLock {
                val playlists = MixedPlaylists.playlists.value
                val wanted = HashSet<String>()
                playlists.forEach { playlist ->
                    playlist.songs.forEach song@{ song ->
                        val rate = playlist.rateOf(song)
                        if (rate == 1.0) return@song
                        val name = nameOf(song.videoId, rate)
                        wanted += name
                        if (song.localUri == null || name in failed || uriFor(song.videoId, rate) != null) return@song
                        try {
                            if (render(song, rate)) _revision.value = _revision.value + 1 else failed += name
                        } finally {
                            _progress.value = null
                        }
                    }
                }
                File(appContext.filesDir, DIR).listFiles()?.forEach { if (it.name !in wanted) it.delete() }
            }
        }
    }

    private suspend fun render(song: Song, rate: Double): Boolean {
        val target = fileOf(song.videoId, rate)
        if (target.isFile && target.length() > HEADER) return true
        if (!SpeedStretch.available) return false
        // Always from the downloaded file, never from an earlier render.
        val original = MixedPlaylists.originalUri(song) ?: return false
        val seconds = MixedAnalysis.durationSeconds(song.copy(localUri = original))
        val part = File(target.path + ".part")
        val job = kotlin.coroutines.coroutineContext
        _progress.value = Progress(song.videoId, song.title, 0f)
        var stretch: SpeedStretch? = null
        var sampleRate = 0
        var written = 0L
        try {
            target.parentFile?.mkdirs()
            val source = MixWaveform.BlockBuffered(LocalAudioSource.open(appContext.contentResolver, Uri.parse(original)) ?: return false)
            try {
                BufferedOutputStream(FileOutputStream(part), 1 shl 16).use { out ->
                    out.write(ByteArray(HEADER))
                    var bytes = ByteBuffer.allocate(0)
                    fun write(samples: ShortArray) {
                        if (bytes.capacity() < samples.size * 2) bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                        bytes.clear()
                        bytes.asShortBuffer().put(samples)
                        out.write(bytes.array(), 0, samples.size * 2)
                        written += samples.size * 2
                    }
                    var interleaved = ShortArray(0)
                    val whole = AudioDecoder.streamStereo(source, { !job.isActive }) { left, right, at, decodedRate ->
                        val engine = stretch ?: SpeedStretch(decodedRate, rate).also {
                            stretch = it
                            sampleRate = decodedRate
                        }
                        if (interleaved.size < left.size * 2) interleaved = ShortArray(left.size * 2)
                        for (i in left.indices) {
                            interleaved[i * 2] = (left[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort()
                            interleaved[i * 2 + 1] = (right[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort()
                        }
                        write(engine.push(interleaved, left.size))
                        if (seconds > 1.0) {
                            _progress.value = Progress(song.videoId, song.title, (at / seconds).toFloat().coerceIn(0f, 1f))
                        }
                    }
                    job.ensureActive()
                    val engine = stretch
                    if (!whole || engine == null) return false
                    write(engine.finish())
                }
            } finally {
                runCatching { source.close() }
            }
            writeHeader(part, sampleRate, written)
            return part.renameTo(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logMixed("rendering ${song.videoId} at $rate failed: $e")
            return false
        } finally {
            stretch?.close()
            part.delete()
        }
    }

    /** A 16-bit stereo WAV header over the [dataBytes] already written after it. */
    private fun writeHeader(file: File, sampleRate: Int, dataBytes: Long) {
        val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt((dataBytes + HEADER - 8).toInt()).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(sampleRate).putInt(sampleRate * 4).putShort(4).putShort(16)
        header.put("data".toByteArray()).putInt(dataBytes.toInt())
        RandomAccessFile(file, "rw").use { it.write(header.array()) }
    }
}

/** What was measured on a song, as it reads on a copy played at [rate] times its speed. */
fun TrackAnalysis.atRate(rate: Double): TrackAnalysis {
    if (rate == 1.0 || rate <= 0.0) return this
    fun t(seconds: Double) = seconds / rate
    fun side(beats: com.music.bitchord.playback.smart.BeatSide) = beats.copy(
        beats = beats.beats.map(::t),
        downbeats = beats.downbeats.map(::t),
        bpm = beats.bpm * rate,
    )
    return copy(
        duration = t(duration),
        bpm = bpm * rate,
        beatInterval = t(beatInterval),
        downbeats = downbeats.map(::t),
        phraseBoundaries = phraseBoundaries.map(::t),
        firstBeat = t(firstBeat),
        audibleStartTime = audibleStartTime?.let(::t),
        pickupTime = pickupTime?.let(::t),
        introEndTime = t(introEndTime),
        contentEndTime = t(contentEndTime),
        outroStartTime = t(outroStartTime),
        mixInTime = t(mixInTime),
        mixOutTime = t(mixOutTime),
        mixInCandidates = mixInCandidates.map { it.copy(time = t(it.time)) },
        mixOutCandidates = mixOutCandidates.map { it.copy(time = t(it.time)) },
        energyCurve = energyCurve.map { it.copy(time = t(it.time)) },
        lowEnergyCurve = lowEnergyCurve.map { it.copy(time = t(it.time)) },
        headBeats = headBeats?.let(::side),
        tailBeats = tailBeats?.let(::side),
    )
}
