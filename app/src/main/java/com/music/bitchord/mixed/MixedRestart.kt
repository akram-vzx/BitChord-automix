package com.music.bitchord.mixed

import android.content.Context
import android.content.Intent

/** Starts the app again from its launcher, in a fresh process: what the app held in memory about a removed song goes with the old one. */
internal fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
        ?: return
    context.startActivity(intent)
    android.os.Process.killProcess(android.os.Process.myPid())
}
