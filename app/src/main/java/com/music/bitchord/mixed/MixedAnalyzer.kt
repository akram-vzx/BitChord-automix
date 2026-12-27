package com.music.bitchord.mixed

import android.content.Context
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.smart.TrackAnalyzer

/**
 * The analyzer of mixed playlists — its own, not the playback service's.
 *
 * A [TrackAnalyzer] does its measuring on one thread, in one line. Measuring a
 * whole playlist takes minutes, and while that line was shared the playing song
 * waited at the back of it: Automix had nothing to plan with, and its
 * transitions did not happen. So the two no longer share one. Results still
 * meet in the analysis store on disk, which both read, so a song measured by
 * either is measured for both.
 */
object MixedAnalyzer {
    private var instance: TrackAnalyzer? = null

    @Synchronized
    fun get(context: Context): TrackAnalyzer =
        instance ?: TrackAnalyzer(context.applicationContext, AudioCache, effort = { AutomixEffort.effective() }, timing = ::logMixed)
            .also { instance = it }
}
