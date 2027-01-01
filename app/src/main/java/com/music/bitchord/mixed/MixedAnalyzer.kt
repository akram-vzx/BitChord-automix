package com.music.bitchord.mixed

import android.content.Context
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.smart.TrackAnalyzer

/**
 * A [TrackAnalyzer] of mixed playlists' own, not the playback service's, used only to draw the editor's
 * waveforms: tempo, beats and key of their songs come from [EssentiaAnalyzer].
 */
object MixedAnalyzer {
    private var instance: TrackAnalyzer? = null

    @Synchronized
    fun get(context: Context): TrackAnalyzer =
        instance ?: TrackAnalyzer(context.applicationContext, AudioCache)
            .also { instance = it }
}
