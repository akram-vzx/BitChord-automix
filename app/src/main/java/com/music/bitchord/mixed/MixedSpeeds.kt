package com.music.bitchord.mixed

/**
 * What "Change song speed" asked of each song of the mixed playlist that is playing, as the engine sees it.
 * Anything else, a normal playlist or a song left at its own speed, reads as 1: the engine's own speed
 * handling is untouched.
 */
object MixedSpeeds {
    /**
     * THE SWITCH for "Change song speed". Off: the item is gone from the long-press card, no song is played at
     * any speed but its own, and speeds saved earlier are ignored. On: the feature is as it was built. Everything
     * that reads a speed goes through [rateOf] here or [MixedPlaylist.rateOf], which both look at this.
     */
    const val ENABLED = false

    @Volatile private var rates: Map<String, Float> = emptyMap()

    /** Set by the playback engine: a song's speed changed while its playlist is the one playing. */
    @Volatile var onChanged: (() -> Unit)? = null

    fun load(playlist: MixedPlaylist?) {
        rates = if (ENABLED) playlist?.speeds?.mapValues { it.value.toFloat() } ?: emptyMap() else emptyMap()
    }

    fun rateOf(mediaId: String?): Float = if (!ENABLED || mediaId == null) 1f else rates[mediaId] ?: 1f
}
