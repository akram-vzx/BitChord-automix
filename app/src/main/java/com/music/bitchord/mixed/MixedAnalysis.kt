package com.music.bitchord.mixed

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.playback.smart.AnalysisStore
import com.music.bitchord.playback.smart.AutomixModels
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * How hard the analyser is allowed to work right now.
 *
 * Songs added to a mixed playlist are measured one at a time at the lowest
 * effort, so adding a hundred does not make the phone hot or the app stutter.
 * Opening the mix editor or playing a mixed playlist takes a boost, which lifts
 * it to full effort until the boost is given back. With neither, the listener's
 * own Automix performance setting applies as it always did.
 */
object AutomixEffort {
    @Volatile private var background = false
    private val boosts = AtomicInteger(0)

    fun effective(): AutomixPerformanceMode = when {
        boosts.get() > 0 -> AutomixPerformanceMode.PERFORMANCE
        background -> AutomixPerformanceMode.BALANCED
        else -> AppSettings.automixPerformanceMode.value
    }

    internal fun setBackground(on: Boolean) {
        background = on
    }

    /** Raises the effort until the returned function is called. Safe to call it twice. */
    fun boost(): () -> Unit {
        boosts.incrementAndGet()
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        return { if (released.compareAndSet(false, true)) boosts.decrementAndGet() }
    }
}

/** What the playlist page shows for a song once it has been measured. */
data class SongTempo(val bpm: Double, val key: CamelotKey?, val keyName: String)

/**
 * Measures the songs of mixed playlists, patiently, and remembers the answers.
 *
 * The measuring is Automix's own [com.music.bitchord.playback.smart.TrackAnalyzer]:
 * the same beat and vocal models, the same analysis the player plans with, stored
 * on disk by song id. A song is only asked for when it has a neighbour to be
 * mixed with — [MixedBuilds] decides which — so this object only sees to the
 * *order*, the *effort* and how far along the current one is, and keeps a memory
 * copy so a row can be drawn without touching the disk.
 */
object MixedAnalysis {
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val memory = ConcurrentHashMap<String, TrackAnalysis>()

    /** Songs Automix could make nothing of. Not tried again until the listener asks. */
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
    }

    /** True while Automix measures nothing at all: a listening party, or karaoke. */
    fun paused(): Boolean = AppSettings.karaokeEnabled.value || ListenTogether.state.value.inParty

    /** From memory only — never the disk — so it is safe to call while drawing. */
    fun analysisOf(videoId: String): TrackAnalysis? = memory[videoId]?.takeIf { it.isUsable }

    fun tempoOf(song: Song): SongTempo? {
        val analysis = analysisOf(song.videoId) ?: return null
        return SongTempo(analysis.bpm, Camelot.parse(analysis.key), analysis.key)
    }

    /** True when Automix looked at [videoId] and could make nothing of it. */
    fun failed(videoId: String): Boolean = videoId in gaveUp

    /** Forgets what this object holds of [videoId] and stops any measuring of it. */
    fun forget(videoId: String) {
        cancel(videoId)
        memory.remove(videoId)
        gaveUp.remove(videoId)
    }

    /** Reads whatever is already stored for [songs] into memory. Call off the main thread. */
    suspend fun warm(songs: List<Song>) = withContext(Dispatchers.IO) {
        val unknown = songs.filter { !memory.containsKey(it.videoId) }
        if (unknown.isEmpty() || !this@MixedAnalysis::appContext.isInitialized) return@withContext
        // A store of its own each time: it remembers what was missing, and the analyzer may have written it since.
        val store = AnalysisStore { appContext.filesDir }
        var changed = false
        unknown.forEach { song ->
            val stored = runCatching { store.load(song.videoId) }.getOrNull()
            if (stored != null && stored.isUsable) {
                memory[song.videoId] = stored
                changed = true
            }
        }
        if (changed) _revision.value = _revision.value + 1
    }

    /** Queues [songs] behind whatever is already waiting. Songs not on the device yet are ignored. */
    fun enqueue(songs: List<Song>) {
        add(songs, atFront = false)
    }

    /**
     * Moves [songs] to the head of the line — the editor or the listener wants
     * them now — and asks for them again if they had been given up on.
     */
    fun prioritise(songs: List<Song>) {
        songs.forEach { song ->
            if (gaveUp.remove(song.videoId)) MixedAnalyzer.get(appContext).forgetFailure(song.videoId)
        }
        add(songs, atFront = true)
    }

    private fun add(songs: List<Song>, atFront: Boolean) {
        if (!this::appContext.isInitialized) return
        val wanted = songs.filter {
            it.localUri != null && memory[it.videoId]?.isUsable != true && it.videoId !in gaveUp
        }
        if (wanted.isEmpty()) return
        synchronized(lock) {
            wanted.forEach { userStopped.remove(it.videoId) }
            val running = current
            val fresh = wanted.filter { it.videoId != running }
            if (atFront) {
                val rest = LinkedHashMap(queue)
                queue.clear()
                fresh.forEach { queue[it.videoId] = it }
                rest.forEach { (id, song) -> if (id !in queue) queue[id] = song }
            } else {
                fresh.forEach { if (it.videoId !in queue) queue[it.videoId] = it }
            }
            val before = _working.value
            _working.value = before + wanted.map { it.videoId }
            if (queue.isNotEmpty() && worker?.isActive != true) worker = scope.launch { drain() }
        }
    }

    /** Stops measuring everything that is not in [wanted]. */
    fun retain(wanted: Set<String>) {
        (_working.value - wanted).forEach(::cancel)
    }

    /** Stops the measuring of [videoId], waiting or running. */
    fun cancel(videoId: String) {
        synchronized(lock) {
            queue.remove(videoId)
            if (current == videoId) {
                userStopped.add(videoId)
                MixedAnalyzer.get(appContext).cancel(videoId)
            }
            if (videoId in _working.value) _working.value = _working.value - videoId
        }
    }

    private suspend fun drain() {
        try {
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
                val carryOn = try {
                    measure(next)
                } finally {
                    synchronized(lock) {
                        current = null
                        if (next.videoId !in queue) _working.value = _working.value - next.videoId
                    }
                    _progress.value = emptyMap()
                }
                if (!carryOn) {
                    // No model, so nothing behind this song can be measured either.
                    synchronized(lock) {
                        queue.clear()
                        _working.value = emptySet()
                        worker = null
                    }
                    break
                }
            }
        } finally {
            AutomixEffort.setBackground(false)
        }
    }

    /** Measures [song] with Automix. False only when nothing at all can be measured: the models are not there. */
    private suspend fun measure(song: Song): Boolean {
        val id = song.videoId
        if (id in gaveUp || memory[id]?.isUsable == true) return true
        warm(listOf(song))
        if (memory[id]?.isUsable == true) return true
        val uri = MixedPlaylists.currentUri(song)
        if (uri == null) {
            logMixed("no readable file for $id; left as it is")
            gaveUp.add(id)
            return true
        }
        // A party or karaoke holds all measuring: wait it out rather than call the song unmeasurable.
        while (paused()) {
            if (id in userStopped) return true
            delay(1_000)
        }
        if (!ensureModels()) {
            MixedBuilds.report("Couldn't download the Automix models. Check the connection and tap No mix.")
            return false
        }
        if (id in userStopped) return true

        AutomixEffort.setBackground(true)
        val analyzer = MixedAnalyzer.get(appContext)
        analyzer.request(id, Uri.parse(uri), durationSeconds(song))

        val began = SystemClock.elapsedRealtime()
        var seenRunning = false
        while (SystemClock.elapsedRealtime() - began < MAX_WAIT_MS) {
            delay(POLL_MS)
            if (id in userStopped) return true
            if (analyzer.isAnalysing(id)) {
                seenRunning = true
                analyzer.progressOf(id)?.let { _progress.value = mapOf(id to it) }
            } else if (analyzer.isAnalysed(id) || seenRunning || SystemClock.elapsedRealtime() - began > START_GRACE_MS) {
                break
            }
        }
        val result = analyzer.analysisFor(id)
        when {
            result.isUsable -> {
                memory[id] = result
                _revision.value = _revision.value + 1
            }
            analyzer.isAnalysed(id) -> {
                logMixed("automix could make nothing of $id")
                gaveUp.add(id)
                MixedBuilds.report("Couldn't analyze \u201c${song.title}\u201d.")
                _revision.value = _revision.value + 1
            }
            // Cut off by a party or karaoke starting: it waits its turn again.
            seenRunning && paused() -> synchronized(lock) { queue[id] = song }
            // Never started — the phone is too hot, say. Left for the next time something asks.
            else -> logMixed("analysis of $id did not start")
        }
        return true
    }

    /**
     * Automix's beat and vocal models are not shipped in the app; they are
     * downloaded (about 30 MB) the first time something needs them. Measuring
     * without them reads as "no evidence", so a mixed playlist asks for them
     * itself and waits, rather than marking every song as unmeasurable.
     */
    private suspend fun ensureModels(): Boolean {
        MixedAnalyzer.get(appContext) // creating it installs AutomixModels
        if (AutomixModels.state.value is AutomixModels.State.Ready) return true
        AutomixModels.download()
        delay(1_000)
        val began = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - began < MODEL_WAIT_MS) {
            when (AutomixModels.state.value) {
                is AutomixModels.State.Ready -> return true
                is AutomixModels.State.Failed -> return false
                else -> delay(500)
            }
        }
        return false
    }

    /** The length the song's row states, 0 when it states none. Never touches the disk, so it is safe while drawing. */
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

    private const val POLL_MS = 400L
    private const val MODEL_WAIT_MS = 20 * 60_000L
    private const val START_GRACE_MS = 8_000L
    private const val MAX_WAIT_MS = 12 * 60_000L
}

/** To the app's own log, which Settings can copy, and to logcat, where a tool like LogFox shows it too. */
internal fun logMixed(message: String) {
    com.music.bitchord.data.TrackLog.d("BitChordMixed", message)
    android.util.Log.w("BitChordMixed", message)
}
