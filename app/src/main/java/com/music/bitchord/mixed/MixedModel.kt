package com.music.bitchord.mixed

import android.content.Context
import com.music.bitchord.data.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The small "beat this!" model mixed playlists take their beats from. It is not in the package: it is
 * fetched the first time there is a mixed playlist to measure for, and kept after that. Like Automix's own
 * models it comes from a release on GitHub, and a copy is only kept if its size and SHA-256 are these.
 */
internal object MixedModel {
    private const val FILE = "beat_this_small0.onnx"
    private const val BYTES = 9_588_761L
    private const val SHA256 = "2df2402e923bde37302273ff85ab280236653dc135f115f66f7b97704e5d9642"
    private const val URL =
        "https://github.com/akram-vzx/BitChord-automix/releases/download/mixed-models/beat_this_small0.onnx"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var fetching: Deferred<Boolean>? = null

    fun file(context: Context): File = File(context.filesDir, FILE)

    fun isReady(context: Context): Boolean = file(context).length() == BYTES

    /** Starts fetching in the background if the model is not here yet; safe to call again and again. */
    fun prefetch(context: Context) {
        if (!isReady(context)) start(context.applicationContext)
    }

    /** True once the model is on the device, fetching it first if need be. */
    suspend fun ensure(context: Context): Boolean =
        isReady(context) || start(context.applicationContext).await()

    /** One download at a time: whoever asks while one runs waits for that one. */
    @Synchronized
    private fun start(context: Context): Deferred<Boolean> {
        fetching?.takeIf { it.isActive }?.let { return it }
        return scope.async {
            runCatching { fetch(context) }
                .onFailure { logMixed("beat model download failed: $it") }
                .isSuccess
        }.also { fetching = it }
    }

    private fun fetch(context: Context) {
        val target = file(context)
        if (isReady(context)) return
        val part = File(context.filesDir, "$FILE.part")
        logMixed("fetching the beat model")
        Http.client.newCall(Request.Builder().url(URL).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("empty answer")
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        read += n
                        if (read > BYTES) throw IOException("larger than expected")
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (read != BYTES || hash != SHA256) {
                part.delete()
                throw IOException("failed verification ($read bytes)")
            }
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("could not move the model into place")
        logMixed("beat model ready")
    }
}
