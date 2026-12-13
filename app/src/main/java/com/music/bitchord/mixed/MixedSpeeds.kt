package com.music.bitchord.mixed

/**
 * What "Change song speed" asked of each song of the mixed playlist that is playing, as the engine sees it.
 * Anything else, a normal playlist or a song left at its own speed, reads as 1: the engine's own speed
 * handling is untouched.
 */
object MixedSpeeds {
    @Volatile private var rates: Map<String, Float> = emptyMap()

    /** Set by the playback engine: a song's speed changed while its playlist is the one playing. */
    @Volatile var onChanged: (() -> Unit)? = null

    fun load(playlist: MixedPlaylist?) {
        rates = playlist?.speeds?.mapValues { it.value.toFloat() } ?: emptyMap()
    }

    fun rateOf(mediaId: String?): Float = if (mediaId == null) 1f else rates[mediaId] ?: 1f
}
