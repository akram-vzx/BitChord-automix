package com.music.bitchord.mixed

/**
 * One song being rendered with [sound]: at another speed, its pitch kept or moving with it, and with reverb or
 * not. Feed it interleaved stereo and take what it gives back; what is heard at second t of the result is what
 * the song has at second t * rate.
 */
internal class SpeedStretch(sampleRate: Int, sound: SongSound) : AutoCloseable {
    private var handle = nativeCreate(sampleRate, sound.rate, sound.pitchLock, sound.reverb)
        .also { check(it != 0L) { "cannot render at ${sound.rate}" } }

    fun push(samples: ShortArray, frames: Int): ShortArray = nativePush(handle, samples, frames)

    /** What is left, which brings the result to the song's length divided by the rate. */
    fun finish(): ShortArray = nativeFinish(handle)

    override fun close() {
        if (handle != 0L) nativeDestroy(handle)
        handle = 0L
    }

    companion object {
        val available: Boolean by lazy { runCatching { System.loadLibrary("bitchord_loopmix") }.isSuccess }

        @JvmStatic private external fun nativeCreate(sampleRate: Int, rate: Double, keepPitch: Boolean, reverb: Boolean): Long
        @JvmStatic private external fun nativePush(handle: Long, samples: ShortArray, frames: Int): ShortArray
        @JvmStatic private external fun nativeFinish(handle: Long): ShortArray
        @JvmStatic private external fun nativeDestroy(handle: Long)
    }
}
