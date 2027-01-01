package com.music.bitchord.mixed

import android.content.Context
import com.music.bitchord.playback.smart.AutomixModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * The "beat this!" model mixed playlists take their beats from: Automix's own, fetched and checked by
 * [AutomixModels]. A mixed playlist only needs that one of Automix's models.
 */
internal object MixedModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun file(context: Context): File = File(context.filesDir, AutomixModels.BEAT.fileName)

    /** Starts fetching in the background if the model is not here yet; safe to call again and again. */
    fun prefetch(context: Context) {
        val app = context.applicationContext
        scope.launch { ensure(app) }
    }

    /** True once the model is on the device, fetching it first if need be. */
    suspend fun ensure(context: Context): Boolean {
        AutomixModels.install(context)
        return AutomixModels.ensureBeat().also { if (!it) logMixed("beat model download failed") }
    }
}
