package com.music.bitchord.mixed

/**
 * One song being rendered at [rate] times its own tempo, pitch unchanged. Feed it interleaved stereo and take
 * what it gives back; what is heard at second t of the result is what the song has at second t * rate.
 */
internal class SpeedStretch(sampleRate: Int, rate: Double) : AutoCloseable {
    private var handle = nativeCreate(sampleRate, rate).also { check(it != 0L) { "cannot stretch at $rate" } }

    fun push(samples: ShortArray, frames: Int): ShortArray = nativePush(handle, samples, frames)

    /** What is left, which brings the result to the song's length divided by the rate. */
    fun finish(): ShortArray = nativeFinish(handle)

    override fun close() {
        if (handle != 0L) nativeDestroy(handle)
        handle = 0L
    }

    companion object {
        val available: Boolean by lazy { runCatching { System.loadLibrary("bitchord_loopmix") }.isSuccess }

        @JvmStatic private external fun nativeCreate(sampleRate: Int, rate: Double): Long
        @JvmStatic private external fun nativePush(handle: Long, samples: ShortArray, frames: Int): ShortArray
        @JvmStatic private external fun nativeFinish(handle: Long): ShortArray
        @JvmStatic private external fun nativeDestroy(handle: Long)
    }
}
