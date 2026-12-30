package com.music.bitchord.mixed

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Has every pair of neighbouring songs analysed, and makes the Auto transition for the pairs the listener asks
 * for. An analysed pair reads "No mix" until then.
 *
 * A song is only analysed when it has a neighbour to be mixed with, since a mix is about the join of two songs;
 * one that is alone in its playlist waits for a second. A pair the listener cancelled, or whose mix they removed,
 * is left alone until they ask for it.
 */
object MixedBuilds {
    /** Pairs tapped for a mix and still waiting for their songs to be analysed. */
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _problems = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** A line for the listener when a join could not be built. */
    val problems: SharedFlow<String> = _problems.asSharedFlow()

    fun report(message: String) {
        _problems.tryEmit(message)
    }

    /** Runs for as long as the app does: looks again whenever a playlist changes or a song's analysis lands. */
    internal suspend fun watch() {
        combine(MixedPlaylists.playlists, MixedAnalysis.revision, MixedRenders.revision) { playlists, _, _ -> playlists }
            .conflate()
            .collect { sync(it) }
    }

    private fun askedKey(playlistId: String, a: Song, b: Song) = "$playlistId|${MixedPlaylists.pairKey(a, b)}"

    private suspend fun sync(playlists: List<MixedPlaylist>) {
        MixedRenders.maintain()
        val wanted = LinkedHashMap<String, Song>()
        playlists.forEach { playlist ->
            MixedAnalysis.warm(playlist.songs)
            playlist.songs.zipWithNext().forEach pair@{ (a, b) ->
                if (a.localUri == null || b.localUri == null) return@pair
                val join = playlist.transitionBetween(a, b)
                if (join.state == MixState.NONE && MixedPlaylists.pairKey(a, b) in playlist.declined) return@pair
                val first = MixedAnalysis.analysisOf(a.videoId)
                val second = MixedAnalysis.analysisOf(b.videoId)
                if (first == null) wanted[a.videoId] = a
                if (second == null) wanted[b.videoId] = b
                if (first == null || second == null) return@pair
                // Asked for, or an "Auto" made from the other engine's measurements.
                val key = askedKey(playlist.id, a, b)
                val stale = join.state == MixState.AUTO && join.mix?.autoStyle != MixedAnalysis.engine()
                val tapped = join.state == MixState.NONE && key in asked
                if (tapped || stale) make(playlist, a, b)
            }
        }
        MixedAnalysis.retain(wanted.keys)
        MixedAnalysis.enqueue(wanted.values.toList())
    }

    private suspend fun make(playlist: MixedPlaylist, a: Song, b: Song) {
        // A changed speed whose file is still being made is waited for.
        if (!playlist.isRendered(a) || !playlist.isRendered(b)) return
        val mix = MixedBuilder.build(playlist.played(a), playlist.played(b)) ?: return
        MixedPlaylists.setBuilt(playlist.id, a, b, mix)
        asked.remove(askedKey(playlist.id, a, b))
    }

    /** The listener asked for this pair: made now if both songs are analysed, else they go to the front of the line. */
    fun request(playlistId: String, a: Song, b: Song) {
        MixedPlaylists.undecline(playlistId, a, b)
        asked.add(askedKey(playlistId, a, b))
        val playlist = MixedPlaylists.get(playlistId) ?: return
        if (MixedAnalysis.analysisOf(a.videoId) != null && MixedAnalysis.analysisOf(b.videoId) != null) {
            scope.launch { make(playlist, a, b) }
        } else {
            MixedAnalysis.prioritise(listOf(a, b))
        }
    }

    /** Stops the analysing for this pair. Songs another pair still needs carry on for that one. */
    fun cancel(playlistId: String, a: Song, b: Song) {
        asked.remove(askedKey(playlistId, a, b))
        MixedPlaylists.setTransition(playlistId, a, b, MixTransition.NONE)
    }
}
