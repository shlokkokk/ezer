package com.shlok.ezer.diag

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Bundle
import android.os.Debug

/** Writes into the log which pages open and close and when the phone runs low on memory. */
class AppHistory : Application.ActivityLifecycleCallbacks, ComponentCallbacks2 {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
        page(activity, if (savedInstanceState == null) "opened" else "opened again with its saved state").also { SlowFrames.watch(activity) }

    override fun onActivityDestroyed(activity: Activity) = page(activity, if (activity.isFinishing) "closed" else "ended by the system")

    private fun page(activity: Activity, what: String) = EzerLog.i(TAG, "${activity.javaClass.simpleName} $what")

    private fun step(activity: Activity, what: String) = EzerLog.d(TAG) { "${activity.javaClass.simpleName} $what" }

    override fun onTrimMemory(level: Int) {
        // Being out of sight is a level too, and says nothing about memory.
        if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) EzerLog.i(TAG, "asked to free memory, level $level, ${memory()}")
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = EzerLog.i(TAG, "the phone is out of memory, ${memory()}")

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
    override fun onActivityStarted(activity: Activity) = step(activity, "is visible")
    override fun onActivityResumed(activity: Activity) = step(activity, "is in front")
    override fun onActivityPaused(activity: Activity) = step(activity, "is no longer in front")
    override fun onActivityStopped(activity: Activity) = step(activity, "is out of sight")
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    companion object {
        const val TAG = "EzerApp"
        private const val MB = 1024 * 1024

        /** A leak shows as numbers that only go up over the hours. */
        fun memory(): String = Runtime.getRuntime().let { r ->
            "memory ${(r.totalMemory() - r.freeMemory()) / MB} of ${r.maxMemory() / MB} MB, native ${Debug.getNativeHeapAllocatedSize() / MB} MB"
        }
    }
}
