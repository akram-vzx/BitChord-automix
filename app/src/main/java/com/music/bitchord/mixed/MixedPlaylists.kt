package com.music.bitchord.mixed

import android.content.Context
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A playlist whose songs are all on the device and whose joins are mixed.
 *
 * A song with no [Song.localUri] has been added but not downloaded yet; it is
 * kept in its place so the playlist reads as the listener built it, and it
 * becomes playable the moment its file lands.
 *
 * [transitions] is keyed by [MixedPlaylists.pairKey] — "this song, then that
 * one" — so a measured or hand-made join belongs to the pair and not to a slot:
 * measuring happens once per song, and a song dragged somewhere else keeps no
 * join with its old neighbours (see [MixedPlaylists.pruned]).
 */
data class MixedPlaylist(
    val id: String,
    val title: String,
    val songs: List<Song> = emptyList(),
    val transitions: Map<String, MixTransition> = emptyMap(),
    val createdAt: Long = System.currentTimeMillis(),
    /** Songs whose speed was changed in this playlist: 1.1 plays it 10% faster. Absent means its own speed. */
    val speeds: Map<String, Double> = emptyMap(),
) {
    fun rateOf(song: Song): Double = if (MixedSpeeds.ENABLED) speeds[song.videoId] ?: 1.0 else 1.0

    val browseId: String get() = MixedPlaylists.PREFIX + id
    val ready: List<Song> get() = songs.filter { it.localUri != null }
    val coverUrl: String? get() = songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl

    fun transitionBetween(a: Song, b: Song): MixTransition =
        transitions[MixedPlaylists.pairKey(a, b)] ?: MixTransition.NONE
}

object MixedPlaylists {
    const val PREFIX = "local:mixed:"
    private const val FILE = "bitchord_mixed_playlists"
    private const val KEY = "json"

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val _playlists = MutableStateFlow<List<MixedPlaylist>>(emptyList())
    val playlists: StateFlow<List<MixedPlaylist>> = _playlists.asStateFlow()

    fun isMixed(browseId: String?): Boolean = browseId?.startsWith(PREFIX) == true
    fun idOf(browseId: String): String = browseId.removePrefix(PREFIX)
    fun pairKey(a: Song, b: Song): String = "${a.videoId}>${b.videoId}"

    fun get(browseIdOrId: String?): MixedPlaylist? {
        val id = browseIdOrId?.removePrefix(PREFIX) ?: return null
        return _playlists.value.firstOrNull { it.id == id }
    }

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        MixedAnalysis.init(appContext)
        _playlists.value = read(appContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))
        // Everything not on the device yet — a song just added, a playlist just
        // restored from a backup — is asked for, and finished off as it lands.
        scope.launch {
            Downloads.saved.collect { resolvePending() }
        }
        scope.launch { requestMissing() }
    }

    // ---- playlists -------------------------------------------------------------

    fun create(title: String): MixedPlaylist {
        val playlist = MixedPlaylist(id = UUID.randomUUID().toString(), title = title.trim().ifEmpty { "Mixed playlist" })
        mutate { it + playlist }
        return playlist
    }

    fun rename(id: String, title: String) = update(id) { it.copy(title = title.trim().ifEmpty { it.title }) }

    fun delete(id: String) {
        synchronized(stash) { stash.remove(id) }
        mutate { list -> list.filterNot { it.id == id } }
    }

    /**
     * Adds [songs] to the end of playlist [id]. Songs already downloaded go in
     * ready; the rest are downloaded first and join the playlist's ready songs
     * when they land. A song already in the playlist is not added twice.
     */
    fun addSongs(id: String, songs: List<Song>) {
        val playlist = get(id) ?: return
        val have = playlist.songs.map { it.videoId }.toSet()
        val fresh = songs.distinctBy { it.videoId }.filter { it.videoId !in have }
        if (fresh.isEmpty()) return
        val prepared = fresh.map { song ->
            if (song.localUri != null) song
            else {
                val saved = Downloads.verifiedSavedUri(song.videoId)
                if (saved != null) song.copy(localUri = saved) else song
            }
        }
        update(id) { it.copy(songs = it.songs + prepared) }
        prepared.filter { it.localUri == null }.forEach { Downloads.enqueue(appContext, it) }
        MixedAnalysis.enqueue(prepared.filter { it.localUri != null })
    }

    fun removeSong(id: String, index: Int) {
        val removed = get(id)?.songs?.getOrNull(index)?.videoId
        update(id) { playlist ->
        if (index !in playlist.songs.indices) playlist
        else {
            val gone = playlist.songs[index].videoId
            // A song taken out of the playlist takes its joins with it, for good.
            val memory = stashOf(playlist.id)
            synchronized(memory) { memory.keys.removeAll { key -> key.split(">").any { it == gone } } }
            val trimmed = playlist.copy(
                songs = playlist.songs.filterIndexed { i, _ -> i != index },
                transitions = playlist.transitions.filterKeys { key -> key.split(">").none { it == gone } },
            )
            pruned(trimmed)
        }
        }
        // In no other mixed playlist: what is kept of the song goes with it, and it is measured afresh if it returns.
        if (removed != null && _playlists.value.none { p -> p.songs.any { it.videoId == removed } }) MixedAnalysis.forget(removed)
    }

    /** Moves one song. Any join that no longer connects two neighbours is dropped with it. */
    fun move(id: String, from: Int, to: Int) = update(id) { playlist ->
        if (from !in playlist.songs.indices || to !in playlist.songs.indices || from == to) playlist
        else {
            val list = playlist.songs.toMutableList()
            list.add(to, list.removeAt(from))
            pruned(playlist.copy(songs = list))
        }
    }

    fun setTransition(id: String, from: Song, to: Song, transition: MixTransition) = update(id) { playlist ->
        val key = pairKey(from, to)
        val next = playlist.transitions.toMutableMap()
        // MIXING is shown but never stored; "no mix" is the absence of an entry.
        if (transition.state == MixState.NONE) next.remove(key) else next[key] = transition
        forget(id, key)
        playlist.copy(transitions = next)
    }

    /**
     * Re-orders by closeness of tempo and key. Returns the new order without
     * applying it — see [applyOrder] — so the page can first say how many
     * hand-made joins that costs.
     */
    suspend fun orderByMixing(id: String): List<Song>? {
        val playlist = get(id) ?: return null
        val songs = playlist.songs
        if (songs.size < 3) return songs
        MixedAnalysis.warm(songs)
        // Songs joined by a hand-made mix stay together, in their order, and move as one.
        val groups = ArrayList<MutableList<Song>>()
        for (song in songs) {
            val previous = groups.lastOrNull()?.last()
            if (previous != null && playlist.transitionBetween(previous, song).state == MixState.MANUAL) groups.last().add(song)
            else groups.add(mutableListOf(song))
        }
        fun node(song: Song): MixOrdering.Node {
            val tempo = MixedAnalysis.tempoOf(song)
            return MixOrdering.Node((tempo?.bpm ?: 0.0) * playlist.rateOf(song), tempo?.key)
        }
        val order = MixOrdering.orderGroups(groups.map { MixOrdering.Group(node(it.first()), node(it.last())) })
        return order.flatMap { groups[it] }
    }

    /** Joins that would be lost — hand-made ones whose two songs would stop being neighbours. Sorting keeps every one of them. */
    fun manualLostBy(id: String, newOrder: List<Song>): Int {
        val playlist = get(id) ?: return 0
        val keep = adjacentKeys(newOrder)
        return playlist.transitions.count { (key, t) -> t.state == MixState.MANUAL && key !in keep }
    }

    /**
     * Hand-made joins whose songs were pulled apart, kept until the app is closed: put the songs back next to each
     * other and the join comes back with them. Never written to disk.
     */
    private val stash = HashMap<String, MutableMap<String, MixTransition>>()

    private fun stashOf(id: String): MutableMap<String, MixTransition> = synchronized(stash) { stash.getOrPut(id) { HashMap() } }

    private fun forget(id: String, key: String) {
        stashOf(id).remove(key)
    }

    fun applyOrder(id: String, newOrder: List<Song>) = update(id) { playlist ->
        pruned(playlist.copy(songs = newOrder))
    }

    private fun adjacentKeys(songs: List<Song>): Set<String> =
        songs.zipWithNext { a, b -> pairKey(a, b) }.toSet()

    /** Drops every stored join whose two songs are no longer neighbours, in that order. */
    internal fun pruned(playlist: MixedPlaylist): MixedPlaylist {
        val keep = adjacentKeys(playlist.songs)
        val memory = stashOf(playlist.id)
        val kept = LinkedHashMap<String, MixTransition>()
        synchronized(memory) {
            playlist.transitions.forEach { (key, join) ->
                if (key in keep) kept[key] = join
                else if (join.state == MixState.MANUAL) memory[key] = join
            }
            // Songs that are neighbours again get their hand-made join back, unless they have a newer one.
            keep.forEach { key -> if (key !in kept) memory[key]?.let { kept[key] = it } }
        }
        return if (kept == playlist.transitions) playlist else playlist.copy(transitions = kept)
    }

    // ---- downloads -------------------------------------------------------------

    /** Gives a downloaded file to every pending song that was waiting for it. */
    private fun resolvePending() {
        val ready = ArrayList<Song>()
        mutate(persist = true) { lists ->
            lists.map { playlist ->
                if (playlist.songs.none { it.localUri == null }) playlist
                else playlist.copy(
                    songs = playlist.songs.map { song ->
                        if (song.localUri != null) song
                        else Downloads.verifiedSavedUri(song.videoId)?.let { uri ->
                            song.copy(localUri = uri).also { ready += it }
                        } ?: song
                    },
                )
            }
        }
        if (ready.isNotEmpty()) MixedAnalysis.enqueue(ready)
    }

    /**
     * Songs whose file is gone — never downloaded here, or a backup restored on
     * a phone that does not have them — are asked for again, and what is left
     * is measured, one song at a time.
     */
    private fun requestMissing() {
        refreshUris()
        val songs = _playlists.value.flatMap { it.songs }.distinctBy { it.videoId }
        val missing = songs.filter { song -> song.localUri?.let { Downloads.isMissingLocalFile(it) } ?: true }
        if (missing.isNotEmpty()) {
            mutate { lists ->
                lists.map { playlist ->
                    playlist.copy(songs = playlist.songs.map { s -> if (missing.any { it.videoId == s.videoId }) s.copy(localUri = null) else s })
                }
            }
            missing.forEach { Downloads.enqueue(appContext, it.copy(localUri = null)) }
        }
        MixedAnalysis.enqueue(songs.filter { it.localUri != null && missing.none { m -> m.videoId == it.videoId } })
    }

    /**
     * Where a song's file is now. The playlist remembers the address it was added with, and the player asks the
     * downloads for the current one every time it plays; when the two differ, playing still works and reading the
     * file for a waveform or a measurement does not, so those ask here.
     */
    fun currentUri(song: Song): String? =
        Downloads.verifiedSavedUri(song.videoId) ?: song.localUri?.takeUnless { Downloads.isMissingLocalFile(it) }

    /** Everything the app keeps of [song]: its file, what was measured of it, and its place in every mixed playlist. */
    suspend fun purgeSong(song: Song) {
        Downloads.delete(appContext, song.videoId)
        MixedAnalysis.forget(song.videoId)
        mutate { lists ->
            lists.map { playlist ->
                playlist.copy(
                    songs = playlist.songs.filterNot { it.videoId == song.videoId },
                    transitions = playlist.transitions.filterKeys { key -> key.split(">").none { it == song.videoId } },
                    speeds = playlist.speeds - song.videoId,
                )
            }
        }
    }

    /** The file the downloads hold for [song] cannot be read: it is taken out, and the song is fetched again. */
    suspend fun redownload(song: Song) {
        Downloads.delete(appContext, song.videoId)
        mutate { lists ->
            lists.map { playlist ->
                playlist.copy(songs = playlist.songs.map { s -> if (s.videoId == song.videoId) s.copy(localUri = null) else s })
            }
        }
        Downloads.enqueue(appContext, song.copy(localUri = null))
    }

    /** Songs remembered at an address the downloads no longer give are moved to the one they do. */
    fun refreshUris() {
        val stale = _playlists.value.flatMap { it.songs }.distinctBy { it.videoId }.filter { song ->
            song.localUri != null && Downloads.verifiedSavedUri(song.videoId).let { it != null && it != song.localUri }
        }
        if (stale.isEmpty()) return
        mutate(persist = true) { lists ->
            lists.map { playlist ->
                playlist.copy(
                    songs = playlist.songs.map { song ->
                        val now = if (song.localUri != null && stale.any { it.videoId == song.videoId }) Downloads.verifiedSavedUri(song.videoId) else null
                        if (now != null && now != song.localUri) song.copy(localUri = now) else song
                    },
                )
            }
        }
    }

    /** Asks again for the songs of [id] that never arrived. */
    fun retryPending(id: String) {
        get(id)?.songs?.filter { it.localUri == null }?.forEach { Downloads.enqueue(appContext, it) }
    }

    // ---- storage ---------------------------------------------------------------

    /**
     * Plays [videoId] at [rate] times its own speed in this playlist, and re-tunes the joins on either side of it
     * so the songs next to it are matched to the tempo it now has.
     */
    fun setSpeed(id: String, videoId: String, rate: Double) {
        update(id) { playlist ->
            val speeds = HashMap(playlist.speeds)
            if (kotlin.math.abs(rate - 1.0) < 1e-4) speeds.remove(videoId) else speeds[videoId] = rate.coerceIn(0.5, 2.0)
            retuned(playlist.copy(speeds = speeds))
        }
        if (MixedPlayback.activeId() == id) {
            MixedSpeeds.load(get(id))
            MixedSpeeds.onChanged?.invoke()
        }
    }

    /** After a song was measured again: the joins around it are re-tuned, and the ones the app made are rebuilt. */
    fun afterReanalysis(videoId: String) {
        _playlists.value.filter { playlist -> playlist.songs.any { it.videoId == videoId } }.forEach { playlist ->
            update(playlist.id) { retuned(it) }
            val current = get(playlist.id) ?: return@forEach
            current.songs.zipWithNext().forEach { (a, b) ->
                if (a.videoId != videoId && b.videoId != videoId) return@forEach
                if (current.transitionBetween(a, b).state == MixState.AUTO) MixedBuilds.start(playlist.id, a, b)
            }
        }
    }

    /** Every join's tempo rate worked out again from the songs' tempi and the speeds they are given here. */
    private fun retuned(playlist: MixedPlaylist): MixedPlaylist {
        val joins = LinkedHashMap(playlist.transitions)
        playlist.songs.zipWithNext().forEach { (a, b) ->
            val key = pairKey(a, b)
            val join = joins[key] ?: return@forEach
            val mix = join.mix ?: return@forEach
            val first = MixedAnalysis.analysisOf(a.videoId) ?: return@forEach
            val second = MixedAnalysis.analysisOf(b.videoId) ?: return@forEach
            joins[key] = join.copy(mix = MixedBuilder.withTempo(mix, first.bpm, second.bpm, playlist.rateOf(a)))
        }
        return playlist.copy(transitions = joins)
    }

    private fun update(id: String, block: (MixedPlaylist) -> MixedPlaylist) =
        mutate { lists -> lists.map { if (it.id == id) block(it) else it } }

    private fun mutate(persist: Boolean = true, block: (List<MixedPlaylist>) -> List<MixedPlaylist>) {
        synchronized(lock) {
            _playlists.update(block)
            if (persist && this::appContext.isInitialized) {
                appContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, write(_playlists.value)).apply()
            }
        }
    }

    /** For the backup file: everything but the audio, which is downloaded again on the other side. */
    fun exportJson(): String? = _playlists.value.takeIf { it.isNotEmpty() }?.let { write(it) }

    /** Merges a backup's playlists in, replacing any with the same id. Their songs are fetched again. */
    fun importJson(raw: String?) {
        if (raw.isNullOrBlank()) return
        val incoming = read(raw).map { playlist ->
            playlist.copy(songs = playlist.songs.map { it.copy(localUri = null) })
        }
        if (incoming.isEmpty()) return
        mutate { current ->
            val ids = incoming.map { it.id }.toSet()
            current.filterNot { it.id in ids } + incoming
        }
        scope.launch { requestMissing() }
    }

    fun shelfItems(subtitleFor: (Int) -> String): List<ShelfItem> = _playlists.value.map { playlist ->
        ShelfItem(
            title = playlist.title,
            subtitle = subtitleFor(playlist.songs.size),
            thumbnailUrl = playlist.coverUrl,
            videoId = null,
            browseId = playlist.browseId,
        )
    }

    private fun write(lists: List<MixedPlaylist>): String = JSONObject().apply {
        put("v", 1)
        put(
            "playlists",
            JSONArray().also { array ->
                lists.forEach { playlist ->
                    array.put(
                        JSONObject().apply {
                            put("id", playlist.id)
                            put("title", playlist.title)
                            put("created", playlist.createdAt)
                            put(
                                "speeds",
                                JSONObject().also { s -> playlist.speeds.forEach { (videoId, rate) -> if (kotlin.math.abs(rate - 1.0) > 1e-4) s.put(videoId, rate) } },
                            )
                            put("songs", JSONArray().also { s -> playlist.songs.forEach { s.put(songJson(it)) } })
                            put(
                                "transitions",
                                JSONObject().also { t ->
                                    playlist.transitions.forEach { (key, value) ->
                                        if (value.state == MixState.AUTO || value.state == MixState.MANUAL) {
                                            t.put(
                                                key,
                                                JSONObject().apply {
                                                    put("state", value.state.name)
                                                    value.mix?.let { put("mix", it.toJson()) }
                                                },
                                            )
                                        }
                                    }
                                },
                            )
                        },
                    )
                }
            },
        )
    }.toString()

    private fun read(raw: String?): List<MixedPlaylist> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONObject(raw).optJSONArray("playlists") ?: return emptyList()
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val songs = obj.optJSONArray("songs")?.let { s -> (0 until s.length()).mapNotNull { songFrom(s.optJSONObject(it)) } }.orEmpty()
                val transitions = HashMap<String, MixTransition>()
                obj.optJSONObject("transitions")?.let { t ->
                    t.keys().forEach { key ->
                        val entry = t.optJSONObject(key) ?: return@forEach
                        val state = MixState.values().firstOrNull { it.name == entry.optString("state") } ?: return@forEach
                        val mix = ManualMix.fromJson(entry.optJSONObject("mix")) ?: return@forEach
                        if (state == MixState.AUTO || state == MixState.MANUAL) transitions[key] = MixTransition(state, mix)
                    }
                }
                val speeds = HashMap<String, Double>()
                obj.optJSONObject("speeds")?.let { s -> s.keys().forEach { key -> speeds[key] = s.optDouble(key, 1.0) } }
                pruned(MixedPlaylist(id, obj.optString("title", "Mixed playlist"), songs, transitions, obj.optLong("created", 0L), speeds))
            }
        }.getOrDefault(emptyList())
    }

    private fun songJson(song: Song): JSONObject = JSONObject().apply {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        putOpt("thumbnailUrl", song.thumbnailUrl)
        putOpt("durationText", song.durationText)
        putOpt("artistId", song.artistId)
        putOpt("albumId", song.albumId)
        putOpt("albumName", song.albumName)
        putOpt("localUri", song.localUri)
    }

    private fun songFrom(obj: JSONObject?): Song? {
        if (obj == null) return null
        fun text(key: String): String? = if (obj.isNull(key)) null else obj.optString(key).takeIf { it.isNotEmpty() }
        val videoId = text("videoId") ?: return null
        return Song(
            videoId = videoId,
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            thumbnailUrl = text("thumbnailUrl"),
            durationText = text("durationText"),
            artistId = text("artistId"),
            albumId = text("albumId"),
            albumName = text("albumName"),
            localUri = text("localUri"),
        )
    }
}
