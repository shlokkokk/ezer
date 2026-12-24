package com.shlok.ezer.platform

import android.content.Context

/**
 * What build of Ezer is running. Library modules cannot see the app's `BuildConfig`, so the app creates this once
 * and passes it to the objects that need it. Screens read it with [of].
 */
data class AppInfo(
    val versionName: String,
    val versionCode: Int,
    val gitHash: String,
    val beta: Boolean,
    val debug: Boolean,
    /** Debug and perf builds can record detailed traces of a run. */
    val detailedTraces: Boolean,
    /** The `logs` build writes extra logs. Like the debug build it records detailed traces by default where it can. */
    val adbLogs: Boolean,
) {
    interface Owner {
        val appInfo: AppInfo
    }

    companion object {
        fun of(context: Context): AppInfo = (context.applicationContext as? Owner)?.appInfo
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement AppInfo.Owner")
    }
}
