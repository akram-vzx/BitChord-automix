package com.music.bitchord.mixed

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate

/**
 * Keeps every pair of neighbouring songs mixed, the way normal playback keeps the next pair planned: Automix
 * analyses the two songs and makes the transition between them.
 *
 * A song is only analysed when it has a neighbour to be mixed with, since Automix is about the join of two songs;
 * one that is alone in its playlist waits for a second. A pair the listener cancelled, or whose mix they removed,
 * is left alone until they ask for it.
 */
object MixedBuilds {
    private val _problems = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** A line for the listener when a join could not be built. */
    val problems: SharedFlow<String> = _problems.asSharedFlow()

    fun report(message: String) {
        _problems.tryEmit(message)
    }

    /** Runs for as long as the app does: looks again whenever a playlist changes or a song's analysis lands. */
    internal suspend fun watch() {
        combine(MixedPlaylists.playlists, MixedAnalysis.revision) { playlists, _ -> playlists }
            .conflate()
            .collect { sync(it) }
    }

    private suspend fun sync(playlists: List<MixedPlaylist>) {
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
                // Nothing yet, or an "Auto" from before it was Automix's own.
                val stale = join.state == MixState.AUTO && join.mix?.autoStyle.isNullOrEmpty()
                if (join.state != MixState.NONE && !stale) return@pair
                val mix = MixedBuilder.build(a, b) ?: return@pair
                MixedPlaylists.setBuilt(playlist.id, a, b, mix)
            }
        }
        MixedAnalysis.retain(wanted.keys)
        MixedAnalysis.enqueue(wanted.values.toList())
    }

    /** The listener asked for this pair: it goes to the front of the line, and a failed song is tried again. */
    fun request(playlistId: String, a: Song, b: Song) {
        MixedPlaylists.undecline(playlistId, a, b)
        MixedAnalysis.prioritise(listOf(a, b))
    }

    /** Stops the analysing for this pair. Songs another pair still needs carry on for that one. */
    fun cancel(playlistId: String, a: Song, b: Song) {
        MixedPlaylists.setTransition(playlistId, a, b, MixTransition.NONE)
    }
}
