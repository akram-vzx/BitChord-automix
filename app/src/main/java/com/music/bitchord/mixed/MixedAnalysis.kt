package com.music.bitchord.mixed

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** What the playlist page shows for a song once it has been measured. */
data class SongTempo(val bpm: Double, val key: CamelotKey?, val keyName: String)

/**
 * Measures the songs of mixed playlists, one at a time, and remembers the answers.
 *
 * [EssentiaAnalyzer] does the measuring; "Use automix engine for analyzing" in Settings has it take the beats
 * from the "beat this!" model instead. What one engine measured is kept apart from what the other did, so
 * flipping the switch measures the songs again and flipping it back finds the old answers.
 *
 * A song is only asked for when it has a neighbour to be mixed with — [MixedBuilds] decides which.
 */
object MixedAnalysis {
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Keyed by engine and song id, as [gaveUp] is. */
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

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** How far the song being measured has got, 0..1, by its id. */
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        // The other engine has its own answers: everything is looked at again.
        scope.launch {
            AppSettings.mixedBeatThis.drop(1).collect { _revision.value = _revision.value + 1 }
        }
    }

    /** Which engine measures now: written into each Auto mix, so one made with the other is made again. */
    fun engine(): String = engineName(AppSettings.mixedBeatThis.value)

    private fun engineName(beatThis: Boolean) = if (beatThis) "beat_this" else "essentia"

    private fun key(videoId: String, beatThis: Boolean = AppSettings.mixedBeatThis.value) =
        engineName(beatThis) + ":" + videoId

    fun analysisOf(videoId: String): TrackAnalysis? = memory[key(videoId)]?.takeIf { it.isUsable }

    fun tempoOf(song: Song): SongTempo? {
        val analysis = analysisOf(song.videoId) ?: return null
        return SongTempo(analysis.bpm, Camelot.parse(analysis.key), analysis.key)
    }

    fun failed(videoId: String): Boolean = key(videoId) in gaveUp

    fun forget(videoId: String) {
        cancel(videoId)
        listOf(false, true).forEach {
            memory.remove(key(videoId, it))
            gaveUp.remove(key(videoId, it))
        }
        if (this::appContext.isInitialized) EssentiaStore.delete(appContext, videoId)
    }

    suspend fun warm(songs: List<Song>) = withContext(Dispatchers.IO) {
        val beatThis = AppSettings.mixedBeatThis.value
        val unknown = songs.filter { !memory.containsKey(key(it.videoId, beatThis)) }
        if (unknown.isEmpty() || !this@MixedAnalysis::appContext.isInitialized) return@withContext
        var changed = false
        unknown.forEach { song ->
            val stored = EssentiaStore.load(appContext, song.videoId, beatThis)
            if (stored != null && stored.isUsable) {
                memory[key(song.videoId, beatThis)] = stored
                changed = true
            }
        }
        if (changed) _revision.value = _revision.value + 1
    }

    fun enqueue(songs: List<Song>) {
        add(songs, atFront = false)
    }

    fun prioritise(songs: List<Song>) {
        songs.forEach { gaveUp.remove(key(it.videoId)) }
        add(songs, atFront = true)
    }

    private fun add(songs: List<Song>, atFront: Boolean) {
        if (!this::appContext.isInitialized) return
        val wanted = songs.filter {
            it.localUri != null && analysisOf(it.videoId) == null && key(it.videoId) !in gaveUp
        }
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
        val beatThis = AppSettings.mixedBeatThis.value
        val key = key(id, beatThis)
        if (key in gaveUp || memory[key]?.isUsable == true) return
        warm(listOf(song))
        if (memory[key]?.isUsable == true) return
        val uri = MixedPlaylists.currentUri(song)
        if (uri == null) {
            logMixed("no readable file for $id; left as it is")
            gaveUp.add(key)
            return
        }
        if (id in userStopped) return

        val watcher = scope.launch {
            EssentiaAnalyzer.progress.collect { map -> map[id]?.let { _progress.value = mapOf(id to it) } }
        }
        val result = try {
            EssentiaAnalyzer.analyze(appContext, song.copy(localUri = uri), durationSeconds(song), beatThis)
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
                EssentiaStore.save(appContext, result, beatThis)
                memory[key] = result
                _revision.value = _revision.value + 1
            }
            id in userStopped -> Unit
            else -> {
                gaveUp.add(key)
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
    android.util.Log.w("BitChordMixed", message)
}
