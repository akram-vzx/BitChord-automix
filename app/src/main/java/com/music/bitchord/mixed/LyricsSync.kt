package com.music.bitchord.mixed

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricSyllable
import com.music.bitchord.data.lyrics.LyricWord
import com.music.bitchord.data.model.Song
import kotlin.math.roundToLong

/*
 * Lyrics for a song whose speed was changed in a mixed playlist. They are timed against the song as it was
 * recorded, so they are looked up for that — its own file and its own length — and then read at the speed the
 * copy plays. Every other song is left exactly as it was.
 */

/** These lines as they fall on a copy played at [rate] times its speed. */
fun List<LyricLine>.atRate(rate: Double): List<LyricLine> =
    if (rate == 1.0 || rate <= 0.0) this else map { it.atRate(rate) }

private fun LyricLine.atRate(rate: Double): LyricLine {
    fun t(ms: Long) = (ms / rate).roundToLong()
    fun word(word: LyricWord) = word.copy(
        startMs = t(word.startMs),
        endMs = t(word.endMs),
        syllables = word.syllables.map { LyricSyllable(t(it.startMs), t(it.endMs), it.startChar, it.endChar) },
    )
    return copy(
        timeMs = t(timeMs),
        words = words.map(::word),
        sungUntilMs = sungUntilMs?.let(::t),
        background = background?.atRate(rate),
        timingSource = timingSource?.atRate(rate),
    )
}

/** The file whose own lyrics are [song]'s: the downloaded one, where what is playing is a copy made from it. */
fun lyricsUri(song: Song): String? =
    if (MixedRenders.isRender(song.localUri)) MixedPlaylists.originalUri(song) else song.localUri

/** [playedMs] of [song] as the recording's own length. */
fun recordedDurationMs(song: Song, playedMs: Long): Long {
    val rate = MixedRenders.rateOf(song.localUri)
    return if (rate == 1.0) playedMs else (playedMs * rate).roundToLong()
}
