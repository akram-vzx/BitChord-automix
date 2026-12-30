package com.music.bitchord.mixed

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** What the playlist page shows for a song once it has been measured. */
data class SongTempo(val bpm: Double, val key: CamelotKey?, val keyName: String)

/**
 * Measures the songs of mixed playlists, one at a time, and remembers the answers.
 *
 * [EssentiaAnalyzer] does the measuring, with the "beat this!" model ([MixedModel]) for the beats and
 * downbeats and essentia for the rest.
 *
 * A song is only asked for when it has a neighbour to be mixed with — [MixedBuilds] decides which.
 */
object MixedAnalysis {
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** By song id, as [gaveUp] is. */
    private val memory = ConcurrentHashMap<String, TrackAnalysis>()

    /** Songs nothing could be made of. Not tried again until the listener asks. */
    private val gaveUp = ConcurrentHashMap.newKeySet<String>()

    /** The song being measured right now, if any. */
    @Volatile private var current: String? = null

    /** Songs whose measuring nobody wants any more. */
    private val userStopped = ConcurrentHashMap.newKeySet<String>()

    private val lock = Any()
    private val queue = LinkedHashMap<String, Song>()
    private var worker: Job? = null

    private val _revision = MutableStateFlow(0)

    /** Bumps whenever a song's measurements land, so pages know to look again. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val _working = MutableStateFlow<Set<String>>(emptySet())

    /** Song ids being measured or waiting to be. */
    val working: StateFlow<Set<String>> = _working.asStateFlow()

    /** True while there is a song being measured or waiting to be: Automix's own analysis stands aside. */
    val busy: Boolean get() = _working.value.isNotEmpty()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** How far the song being measured has got, 0..1, by its id. */
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
    }

    /** What measures the beats: written into each Auto mix, so one made from other measurements is made again. */
    fun engine(): String = "beat_this"

    fun analysisOf(videoId: String): TrackAnalysis? = memory[videoId]?.takeIf { it.isUsable }

    /** Already scaled results, by song and speed. */
    private val scaled = ConcurrentHashMap<Pair<String, Double>, Pair<TrackAnalysis, TrackAnalysis>>()

    /** What was measured, as it reads on a file played at [rate] times the song's speed. */
    fun analysisAt(videoId: String, rate: Double): TrackAnalysis? {
        val own = analysisOf(videoId) ?: return null
        if (rate == 1.0) return own
        scaled[videoId to rate]?.let { if (it.first === own) return it.second }
        return own.atRate(rate).also { scaled[videoId to rate] = own to it }
    }

    /** For [song] as the file it names plays it: a rendered file is scaled, nothing is measured again. */
    fun analysisOf(song: Song): TrackAnalysis? = analysisAt(song.videoId, MixedRenders.rateOf(song.localUri))

    fun tempoOf(song: Song): SongTempo? {
        val analysis = analysisOf(song) ?: return null
        return SongTempo(analysis.bpm, Camelot.parse(analysis.key), analysis.key)
    }

    fun failed(videoId: String): Boolean = videoId in gaveUp

    fun forget(videoId: String) {
        cancel(videoId)
        memory.remove(videoId)
        gaveUp.remove(videoId)
        if (this::appContext.isInitialized) EssentiaStore.delete(appContext, videoId)
    }

    suspend fun warm(songs: List<Song>) = withContext(Dispatchers.IO) {
        val unknown = songs.filter { !memory.containsKey(it.videoId) }
        if (unknown.isEmpty() || !this@MixedAnalysis::appContext.isInitialized) return@withContext
        var changed = false
        unknown.forEach { song ->
            val stored = EssentiaStore.load(appContext, song.videoId)
            if (stored != null && stored.isUsable) {
                memory[song.videoId] = stored
                changed = true
            }
        }
        if (changed) _revision.value = _revision.value + 1
    }

    fun enqueue(songs: List<Song>) {
        add(songs, atFront = false)
    }

    fun prioritise(songs: List<Song>) {
        songs.forEach { gaveUp.remove(it.videoId) }
        add(songs, atFront = true)
    }

    private fun add(songs: List<Song>, atFront: Boolean) {
        if (!this::appContext.isInitialized) return
        // Measured on the downloaded file only, never on a rendered one.
        val wanted = songs.filter {
            it.localUri != null && analysisOf(it.videoId) == null && it.videoId !in gaveUp
        }.map { if (MixedRenders.isRender(it.localUri)) it.copy(localUri = MixedPlaylists.originalUri(it)) else it }
        if (wanted.isEmpty()) return
        synchronized(lock) {
            val running = current
            // The song in hand is not queued again, unless it was just stopped and is wanted after all.
            val fresh = wanted.filter { it.videoId != running || it.videoId in userStopped }
            if (atFront) {
                val rest = LinkedHashMap(queue)
                queue.clear()
                fresh.forEach { queue[it.videoId] = it }
                rest.forEach { (id, song) -> if (id !in queue) queue[id] = song }
            } else {
                fresh.forEach { if (it.videoId !in queue) queue[it.videoId] = it }
            }
            _working.value = _working.value + wanted.map { it.videoId }
            if (queue.isNotEmpty() && worker?.isActive != true) worker = scope.launch { drain() }
        }
    }

    fun retain(wanted: Set<String>) {
        (_working.value - wanted).forEach(::cancel)
    }

    fun cancel(videoId: String) {
        synchronized(lock) {
            queue.remove(videoId)
            if (current == videoId) {
                userStopped.add(videoId)
                EssentiaAnalyzer.cancel(videoId)
            }
            if (videoId in _working.value) _working.value = _working.value - videoId
        }
    }

    private suspend fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val first = queue.entries.firstOrNull()
                if (first == null) {
                    // Said under the same lock that adds, so nothing queued right now is left behind.
                    worker = null
                    null
                } else {
                    queue.remove(first.key)
                    current = first.key
                    userStopped.remove(first.key)
                    first.value
                }
            } ?: break
            try {
                measure(next)
            } finally {
                synchronized(lock) {
                    current = null
                    if (next.videoId !in queue) _working.value = _working.value - next.videoId
                }
                _progress.value = emptyMap()
            }
        }
        EssentiaAnalyzer.releaseModel()
    }

    private suspend fun measure(song: Song) {
        val id = song.videoId
        if (id in gaveUp || memory[id]?.isUsable == true) return
        warm(listOf(song))
        if (memory[id]?.isUsable == true) return
        val uri = MixedPlaylists.originalUri(song)
        if (uri == null) {
            logMixed("no readable file for $id; left as it is")
            gaveUp.add(id)
            return
        }
        if (id in userStopped) return
        if (!MixedModel.ensure(appContext)) {
            gaveUp.add(id)
            MixedBuilds.report("Couldn't download the beat model. Check the connection, then tap No mix to try again.")
            _revision.value = _revision.value + 1
            return
        }
        if (id in userStopped) return

        val watcher = scope.launch {
            EssentiaAnalyzer.progress.collect { map -> map[id]?.let { _progress.value = mapOf(id to it) } }
        }
        val result = try {
            EssentiaAnalyzer.analyze(appContext, song.copy(localUri = uri), durationSeconds(song))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            logMixed("analysis of $id failed: $e")
            null
        } finally {
            watcher.cancel()
        }
        when {
            result != null && result.isUsable -> {
                EssentiaStore.save(appContext, result)
                memory[id] = result
                _revision.value = _revision.value + 1
            }
            id in userStopped -> Unit
            else -> {
                gaveUp.add(id)
                MixedBuilds.report("Couldn't analyze \u201c${song.title}\u201d.")
                _revision.value = _revision.value + 1
            }
        }
    }

    fun listedSeconds(song: Song): Double = parseClock(song.durationText) ?: 0.0

    /** Seconds, from the song's own duration text when it has one, else from the file. */
    fun durationSeconds(song: Song): Double {
        parseClock(song.durationText)?.let { return it }
        val uri = song.localUri ?: return 0.0
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(appContext, Uri.parse(uri))
                (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
            } finally {
                retriever.release()
            }
        }.getOrDefault(0.0)
    }

    private fun parseClock(text: String?): Double? {
        val parts = text?.trim()?.split(":")?.map { it.toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0) { total, part -> total * 60 + part }.toDouble().takeIf { it > 0 }
    }
}

internal fun logMixed(message: String) {
    com.music.bitchord.data.TrackLog.d("BitChordMixed", message)
    // Not android.util.Log: a release build strips that, and these lines are wanted in logcat there too.
    java.util.logging.Logger.getLogger("BitChordMixed").warning(message)
}
