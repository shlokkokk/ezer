package com.shlok.ezer

import android.os.Debug
import com.shlok.ezer.diag.EzerLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import leakcanary.ActivityWatcher
import leakcanary.AppWatcher
import leakcanary.FragmentAndViewModelWatcher
import leakcanary.KeyedWeakReference
import leakcanary.ObjectWatcher
import shark.AndroidObjectInspectors
import shark.AndroidReferenceMatchers
import shark.HeapAnalysisFailure
import shark.HeapAnalysisSuccess
import shark.HeapAnalyzer
import shark.KeyedWeakReferenceFinder
import shark.ObjectInspector
import shark.OnAnalysisProgressListener
import shark.ReferenceMatcher

private const val TAG = "EzerLeak"
private const val OUT_OF_SIGHT_MS = 5_000L

/**
 * Looks for closed pages that stay in memory. LeakCanary's own app is left out: it stores memory images in Downloads and adds
 * pages, permissions and notifications. Reading memory stops the app for a moment, so it waits until nobody is looking and no task runs.
 */
internal fun EzerApp.watchLeaks() {
    if (android.app.Application.getProcessName() != packageName) return
    val objects = AppWatcher.objectWatcher
    AppWatcher.manualInstall(this, watchersToInstall = listOf(ActivityWatcher(this, objects), FragmentAndViewModelWatcher(this, objects)))
    val finder = LeakFinder(
        File(cacheDir, "leaks"), objects, AndroidObjectInspectors.appDefaults, AndroidReferenceMatchers.appDefaults,
        android.os.SystemClock::uptimeMillis, Debug::dumpHprofData,
    )
    appScope.launch {
        combine(foreground.visible, taskState.busy) { visible, busy -> !visible && !busy }.collectLatest { quiet ->
            if (!quiet) return@collectLatest
            delay(OUT_OF_SIGHT_MS)
            withContext(Dispatchers.IO) { finder.look() }
        }
    }
}

internal class LeakFinder(
    private val folder: File,
    private val objects: ObjectWatcher,
    private val inspectors: List<ObjectInspector>,
    private val known: List<ReferenceMatcher>,
    private val now: () -> Long,
    private val saveMemory: (path: String) -> Unit,
) {
    /** Writes each leak found since the last look into the log. */
    @Synchronized fun look() {
        if (!objects.hasRetainedObjects) return
        Runtime.getRuntime().gc()
        Thread.sleep(100)
        System.runFinalization()
        if (!objects.hasRetainedObjects) return
        try {
            folder.deleteRecursively()
            folder.mkdirs()
            val image = File(folder, "memory.hprof")
            val taken = now()
            KeyedWeakReference.heapDumpUptimeMillis = taken
            saveMemory(image.path)
            report(image)
            objects.clearObjectsWatchedBefore(taken)
        } catch (e: Exception) {
            EzerLog.w(TAG, "could not look for leaks", e)
        } catch (e: OutOfMemoryError) {
            EzerLog.w(TAG, "too little memory to look for leaks", e)
        } finally {
            // The image holds everything in memory, keys included.
            folder.deleteRecursively()
        }
    }

    private fun report(image: File) {
        val result = HeapAnalyzer(OnAnalysisProgressListener.NO_OP).analyze(
            image, KeyedWeakReferenceFinder, known, objectInspectors = inspectors,
        )
        when (result) {
            is HeapAnalysisFailure -> EzerLog.w(TAG, "could not look for leaks", result.exception)
            is HeapAnalysisSuccess -> {
                result.applicationLeaks.forEach { EzerLog.w(TAG, "leak, ${it.leakTraces.size} times: ${it.shortDescription}\n${it.leakTraces.first()}") }
                result.libraryLeaks.forEach { EzerLog.i(TAG, "leak of Android or a library, ${it.leakTraces.size} times: ${it.shortDescription}") }
            }
        }
    }
}
