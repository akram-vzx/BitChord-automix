package com.music.bitchord.mixed

import android.annotation.SuppressLint
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import android.os.SystemClock
import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.smart.BeatTracker
import com.music.bitchord.playback.smart.MelSpectrogram
import com.music.bitchord.playback.smart.AudioDecoder
import com.music.bitchord.playback.smart.LocalAudioSource
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Measures a song's tempo, beat grid and key with essentia.js, which runs in a hidden WebView.
 *
 * The song is decoded here to mono PCM at 44.1 kHz and written to a temporary file; the page the WebView
 * loads (assets/essentia/analyze.js) asks for it a stretch at a time, so a three-minute song is never held
 * whole in memory on either side. Nothing is sent anywhere: the page, the WASM and the audio are all served
 * from inside the app to the WebView, under a made-up address.
 *
 * With "beat this!" switched on in Settings, the beats and downbeats come from that model instead (its small
 * version, shipped in the app) and essentia only fits the grid to them and hears the key.
 */
object EssentiaAnalyzer {
    private const val RATE = 44_100
    private const val CHUNK_SEC = 40.0
    private const val DECODE_SHARE = 0.25f
    private const val MODEL_SHARE = 0.7f
    private const val HOP_SEC = 36.0
    private const val HOST = "essentia.local"
    private const val TIMEOUT_MS = 25 * 60_000L

    /** No chunk of audio for this long: the decoder is stuck on the file, and the song is given up. */
    private const val DECODE_STALL_MS = 20_000L

    /** Nothing heard from the page for this long: it is stuck, and the song is given up. */
    private const val PAGE_STALL_MS = 90_000L

    /** One run of the model covers just under half a minute; the windows overlap and each keeps its middle. */
    private const val MODEL_WINDOW_SEC = 29.0
    private const val MODEL_HOP_SEC = 25.0
    private const val SMALL_MODEL = "beat_this_small0.onnx"

    /** Not named .onnx in the assets: the build leaves those out of the package (see app/build.gradle.kts). */
    private const val SMALL_MODEL_ASSET = "beat_this_small0.bin"
    private const val SMALL_MODEL_BYTES = 9_588_761L

    private var tracker: BeatTracker? = null

    /** Where the decoding runs. A decoder stuck inside the platform cannot be interrupted, so it is left behind, on its own scope, not waited for. */
    private val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** How far along each song being measured is, 0..1, by song id. */
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Stops measuring [videoId] as soon as the work in hand allows. */
    fun cancel(videoId: String) {
        cancelled.add(videoId)
    }

    internal fun report(id: String, fraction: Float) {
        _progress.value = _progress.value + (id to fraction.coerceIn(0f, 1f))
    }

    /** Null when the song could not be decoded, had no beats to find, or the measuring was cancelled. */
    suspend fun analyze(context: Context, song: Song, durationHintSec: Double, beatThis: Boolean): TrackAnalysis? {
        val id = song.videoId
        val localUri = song.localUri ?: return null
        cancelled.remove(id)
        report(id, 0f)
        val pcm = File(context.cacheDir, "essentia_${id.hashCode()}.f32")
        val giveUp = AtomicBoolean(false)
        val signal = AtomicLong(SystemClock.elapsedRealtime())
        try {
            logMixed("essentia: $id decoding")
            val began = SystemClock.elapsedRealtime()
            val decoding = workScope.async { decode(context, Uri.parse(localUri), id, durationHintSec, pcm, giveUp, signal) }
            var seconds: Double? = null
            var decoded = false
            while (true) {
                if (decoding.isCompleted) {
                    seconds = runCatching { decoding.await() }.getOrNull()
                    decoded = true
                    break
                }
                if (id in cancelled) break
                if (SystemClock.elapsedRealtime() - signal.get() > DECODE_STALL_MS) {
                    logMixed("essentia: $id decoder gave nothing for ${DECODE_STALL_MS / 1000} s; given up")
                    break
                }
                delay(200)
            }
            if (!decoded) giveUp.set(true)
            if (!decoded || seconds == null || seconds < 20.0 || id in cancelled) {
                logMixed("essentia: $id not decoded (${if (decoded) seconds ?: "could not open" else "stalled or stopped"})")
                return null
            }
            val decodedAt = SystemClock.elapsedRealtime()
            logMixed("essentia: $id decoded ${seconds.toInt()} s of audio in ${decodedAt - began} ms, measuring")
            var from = DECODE_SHARE
            var given: Pair<List<Double>, List<Double>>? = null
            if (beatThis) {
                given = withContext(Dispatchers.Default) { beatsFromModel(context, id, pcm, seconds, from, MODEL_SHARE) }
                    ?: return null
                logMixed(
                    "beat this: $id ${given.first.size} beats, ${given.second.size} downbeats in " +
                        "${SystemClock.elapsedRealtime() - decodedAt} ms",
                )
                from = MODEL_SHARE
            }
            val pageAt = SystemClock.elapsedRealtime()
            signal.set(pageAt)
            val json = runPage(context, id, pcm, seconds, signal, given, from)
            if (json == null || !json.optBoolean("ok")) {
                logMixed("essentia: $id gave no beats (${json?.optString("reason") ?: "no answer"})")
                return null
            }
            logMixed(
                "essentia: $id page took ${SystemClock.elapsedRealtime() - pageAt} ms; " +
                    "${if (beatThis) "beat this" else "essentia"} total ${SystemClock.elapsedRealtime() - began} ms, " +
                    "bpm ${"%.2f".format(java.util.Locale.ROOT, json.optDouble("bpm"))}, " +
                    "fit ${"%.2f".format(java.util.Locale.ROOT, json.optDouble("fit"))}",
            )
            return toAnalysis(id, seconds, json)
        } finally {
            pcm.delete()
            cancelled.remove(id)
            _progress.value = _progress.value - id
        }
    }

    // ---- beat this! -----------------------------------------------------------------------------

    /** The model is an asset, and ONNX Runtime wants a file. */
    private fun smallModel(context: Context): File {
        val file = File(context.filesDir, SMALL_MODEL)
        if (file.length() != SMALL_MODEL_BYTES) {
            val part = File(context.filesDir, "$SMALL_MODEL.part")
            context.assets.open(SMALL_MODEL_ASSET).use { input -> FileOutputStream(part).use { input.copyTo(it) } }
            part.renameTo(file)
        }
        return file
    }

    @Synchronized
    private fun tracker(context: Context): BeatTracker {
        val app = context.applicationContext
        return tracker ?: BeatTracker(
            modelPath = { smallModel(app).absolutePath },
            inferenceThreads = { AppSettings.automixPerformanceMode.value.inferenceThreads },
        ).also { tracker = it }
    }

    /** Lets the model's memory go once there is nothing left to measure. */
    @Synchronized
    fun releaseModel() {
        tracker?.release()
        tracker = null
    }

    /** Beats and downbeats over the whole song. Null when stopped, or when the model could not run. */
    private fun beatsFromModel(
        context: Context,
        id: String,
        pcm: File,
        seconds: Double,
        from: Float,
        to: Float,
    ): Pair<List<Double>, List<Double>>? = runCatching {
        val beats = ArrayList<Double>()
        val downbeats = ArrayList<Double>()
        val windows = max(1, ceil((seconds - (MODEL_WINDOW_SEC - MODEL_HOP_SEC)) / MODEL_HOP_SEC).toInt())
        val edge = (MODEL_WINDOW_SEC - MODEL_HOP_SEC) / 2
        for (index in 0 until windows) {
            if (id in cancelled) return null
            val start = index * MODEL_HOP_SEC
            val samples = readSamples(pcm, start, MODEL_WINDOW_SEC)
            if (samples.size >= RATE * 5) {
                val input = MelSpectrogram.resample(samples, RATE.toDouble(), MelSpectrogram.sampleRate) ?: return null
                val grid = tracker(context).track(input, start)
                val low = if (index == 0) 0.0 else start + edge
                val high = if (index == windows - 1) seconds else start + MODEL_WINDOW_SEC - edge
                grid?.beats?.filterTo(beats) { it >= low && it < high }
                grid?.downbeats?.filterTo(downbeats) { it >= low && it < high }
            }
            report(id, from + (to - from) * (index + 1) / windows)
        }
        beats to downbeats
    }.onFailure { logMixed("beat this failed for $id: ${it.message}") }.getOrNull()

    private fun readSamples(pcm: File, fromSec: Double, lengthSec: Double): FloatArray {
        val first = (fromSec * RATE).toLong() * 4
        val length = min((lengthSec * RATE).toLong() * 4, pcm.length() - first)
        if (first < 0 || length <= 0) return FloatArray(0)
        val bytes = ByteArray(length.toInt())
        RandomAccessFile(pcm, "r").use { file ->
            file.seek(first)
            file.readFully(bytes)
        }
        val samples = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples)
        return samples
    }

    // ---- decoding -------------------------------------------------------------------------------

    /** Writes the song as float32 mono at 44.1 kHz and returns its length in seconds; null when it cannot be read. */
    private fun decode(context: Context, uri: Uri, id: String, durationHintSec: Double, into: File, giveUp: AtomicBoolean, signal: AtomicLong): Double? {
        val source = LocalAudioSource.open(context.contentResolver, uri) ?: return null
        var written = 0L
        try {
            BufferedOutputStream(FileOutputStream(into), 1 shl 16).use { out ->
                var inRate = 0
                var position = 0.0
                var base = 0L
                var carry = 0f
                val step: () -> Double = { if (inRate > 0) inRate.toDouble() / RATE else 1.0 }
                val end = if (durationHintSec > 1.0) durationHintSec + 2.0 else 3 * 3600.0
                val result = AudioDecoder.streamRegion(
                    source, 0.0, end, { id in cancelled || giveUp.get() },
                ) { samples, atSeconds, sampleRate ->
                    if (inRate == 0) inRate = sampleRate
                    val ratio = step()
                    val converted = if (sampleRate == RATE) samples else {
                        // Linear resampling, carried across chunks so there is no seam between them.
                        val outList = ArrayList<Float>((samples.size / ratio).toInt() + 2)
                        while (position < base + samples.size - 1) {
                            val index = floor(position).toLong()
                            val fraction = (position - index).toFloat()
                            val first = if (index >= base) samples[(index - base).toInt()] else carry
                            val second = samples[(index + 1 - base).toInt()]
                            outList.add(first + (second - first) * fraction)
                            position += ratio
                        }
                        carry = samples[samples.size - 1]
                        base += samples.size
                        outList.toFloatArray()
                    }
                    val bytes = ByteBuffer.allocate(converted.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                    bytes.asFloatBuffer().put(converted)
                    out.write(bytes.array())
                    written += converted.size
                    signal.set(SystemClock.elapsedRealtime())
                    if (durationHintSec > 1.0) report(id, (atSeconds / durationHintSec).toFloat() * DECODE_SHARE)
                }
                if (result == null) return null
            }
        } finally {
            runCatching { source.close() }
        }
        return written.toDouble() / RATE
    }

    // ---- the page -------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runPage(
        context: Context,
        id: String,
        pcm: File,
        seconds: Double,
        signal: AtomicLong,
        given: Pair<List<Double>, List<Double>>?,
        from: Float,
    ): JSONObject? {
        val result = CompletableDeferred<String?>()
        val chunks = max(1, ceil((seconds - (CHUNK_SEC - HOP_SEC)) / HOP_SEC).toInt())
        val job = JSONObject()
            .put("chunks", chunks).put("chunkSec", CHUNK_SEC).put("hopSec", HOP_SEC).put("duration", seconds)
        if (given != null) {
            job.put("ticks", JSONArray(given.first)).put("downbeats", JSONArray(given.second))
        }
        var view: WebView? = null
        withContext(Dispatchers.Main) {
            val web = WebView(context.applicationContext)
            view = web
            web.settings.javaScriptEnabled = true
            web.settings.allowFileAccess = false
            web.settings.allowContentAccess = false
            web.addJavascriptInterface(Bridge(id, result, signal, from), "AndroidEssentia")
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                    serve(context, request.url, pcm)

                override fun onPageFinished(v: WebView, url: String) {
                    v.evaluateJavascript("startJob($job)", null)
                }
            }
            web.loadUrl("https://$HOST/index.html")
        }
        try {
            var raw: String? = null
            var waited = 0L
            while (waited < TIMEOUT_MS) {
                if (result.isCompleted) { raw = result.await(); break }
                if (id in cancelled) break
                if (SystemClock.elapsedRealtime() - signal.get() > PAGE_STALL_MS) {
                    logMixed("essentia: $id page silent for ${PAGE_STALL_MS / 1000} s; given up")
                    break
                }
                delay(250)
                waited += 250
            }
            return raw?.let { runCatching { JSONObject(it) }.getOrNull() }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { view?.destroy() }
        }
    }

    /** What the page calls. Public on the JVM side, which the WebView's reflection needs. */
    internal class Bridge(
        private val id: String,
        private val result: CompletableDeferred<String?>,
        private val signal: AtomicLong,
        private val from: Float,
    ) {
        @JavascriptInterface
        fun progress(fraction: Double) {
            signal.set(SystemClock.elapsedRealtime())
            EssentiaAnalyzer.report(id, from + fraction.toFloat() * (1f - from))
        }

        @JavascriptInterface
        fun done(json: String) {
            result.complete(json)
        }

        @JavascriptInterface
        fun fail(message: String) {
            logMixed("essentia failed for $id: $message")
            result.complete(null)
        }
    }

    private const val PAGE = """<!doctype html><html><head><meta charset="utf-8"></head><body>
<script src="/a/essentia-wasm.web.js"></script>
<script src="/a/essentia.js-core.js"></script>
<script src="/a/analyze.js"></script>
<script>
async function startJob(job) {
  try {
    const ess = await EssentiaJob.boot(function (name) { return 'https://essentia.local/a/' + name; });
    const res = await EssentiaJob.run(
      ess, job,
      function (i) { return fetch('https://essentia.local/pcm/' + i).then(function (r) { return r.arrayBuffer(); }); },
      function (p) { AndroidEssentia.progress(p); }
    );
    AndroidEssentia.done(JSON.stringify(res));
  } catch (e) {
    AndroidEssentia.fail(String(e && e.message ? e.message : e));
  }
}
</script></body></html>"""

    private val ASSETS = setOf("essentia-wasm.web.js", "essentia-wasm.web.wasm", "essentia.js-core.js", "analyze.js")

    private fun serve(context: Context, uri: Uri, pcm: File): WebResourceResponse? {
        if (uri.host != HOST) return null
        val path = uri.path.orEmpty()
        val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
        return when {
            path == "/index.html" ->
                WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(PAGE.toByteArray()))

            path.startsWith("/a/") -> {
                val name = path.removePrefix("/a/")
                if (name !in ASSETS) return notFound()
                val mime = when {
                    name.endsWith(".wasm") -> "application/wasm"
                    else -> "application/javascript"
                }
                runCatching { WebResourceResponse(mime, null, 200, "OK", headers, context.assets.open("essentia/$name")) }
                    .getOrElse { notFound() }
            }

            path.startsWith("/pcm/") -> {
                val index = path.removePrefix("/pcm/").toIntOrNull() ?: return notFound()
                val first = (index * HOP_SEC * RATE).toLong() * 4
                val length = min(CHUNK_SEC * RATE * 4, (pcm.length() - first).toDouble()).toLong()
                if (first < 0 || length <= 0) return notFound()
                val bytes = ByteArray(length.toInt())
                RandomAccessFile(pcm, "r").use { file ->
                    file.seek(first)
                    file.readFully(bytes)
                }
                WebResourceResponse("application/octet-stream", null, 200, "OK", headers, ByteArrayInputStream(bytes))
            }

            else -> notFound()
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    // ---- the answer -----------------------------------------------------------------------------

    private fun toAnalysis(id: String, seconds: Double, json: JSONObject): TrackAnalysis? {
        val period = json.optDouble("period", 0.0)
        val first = json.optDouble("firstBeat", 0.0)
        if (!(period > 0.2 && period < 2.0) || !first.isFinite()) return null
        val barOffset = json.optInt("barOffset", 0).coerceIn(0, 3)
        val downbeats = ArrayList<Double>()
        var k = barOffset
        while (first + k * period < seconds) {
            downbeats += first + k * period
            k += 4
        }
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = id,
            duration = seconds,
            bpm = 60.0 / period,
            beatInterval = period,
            beatConfidence = json.optDouble("fit", 0.0).coerceIn(0.0, 1.0),
            downbeats = downbeats,
            firstBeat = first,
            key = json.optString("key", ""),
            keyConfidence = json.optDouble("keyConfidence", 0.0).coerceIn(0.0, 1.0),
            contentEndTime = seconds,
        )
    }
}

/** What was measured for mixed playlists, kept apart from Automix's own store and apart for each engine. */
internal object EssentiaStore {
    private fun fileFor(context: Context, id: String, beatThis: Boolean): File {
        val directory = File(context.filesDir, if (beatThis) "beat_this_analyses" else "essentia_analyses").also { it.mkdirs() }
        return File(directory, id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")
    }

    fun load(context: Context, id: String, beatThis: Boolean): TrackAnalysis? = runCatching {
        val file = fileFor(context, id, beatThis)
        if (!file.exists()) return null
        val obj = JSONObject(file.readText())
        if (obj.optInt("v") != 1) return null
        val downbeats = obj.optJSONArray("down")?.let { array -> (0 until array.length()).map { array.getDouble(it) } }.orEmpty()
        TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = id,
            duration = obj.getDouble("duration"),
            bpm = obj.getDouble("bpm"),
            beatInterval = obj.getDouble("period"),
            beatConfidence = obj.optDouble("conf", 0.0),
            downbeats = downbeats,
            firstBeat = obj.optDouble("first", 0.0),
            key = obj.optString("key", ""),
            keyConfidence = obj.optDouble("kconf", 0.0),
            contentEndTime = obj.getDouble("duration"),
        )
    }.getOrNull()

    fun delete(context: Context, id: String) {
        runCatching { fileFor(context, id, false).delete() }
        runCatching { fileFor(context, id, true).delete() }
    }

    fun save(context: Context, analysis: TrackAnalysis, beatThis: Boolean) {
        runCatching {
            val obj = JSONObject()
                .put("v", 1)
                .put("duration", analysis.duration)
                .put("bpm", analysis.bpm)
                .put("period", analysis.beatInterval)
                .put("conf", analysis.beatConfidence)
                .put("first", analysis.firstBeat)
                .put("key", analysis.key)
                .put("kconf", analysis.keyConfidence)
                .put("down", JSONArray().also { array -> analysis.downbeats.forEach { array.put(it) } })
            fileFor(context, analysis.trackId, beatThis).writeText(obj.toString())
        }
    }
}
