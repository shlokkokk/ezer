package com.shlok.ezer.about

import android.app.DownloadManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.shlok.ezer.diag.EzerLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Auto-update while Ezer is closed: now and then, on free Wi-Fi, it looks for a new version, and it checks a download that is done. */
class UpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val updates = UpdateChecker.of(this)
        val automatic = AutomaticUpdates.of(this)
        running[params.jobId] = scope.launch {
            try {
                if (params.jobId == LOOK) automatic.inBackground(updates) else {
                    updates.load()
                    updates.state.value.update?.let { automatic.tellReady(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EzerLog.w("EzerAutoUpdate", "The update could not be fetched in the background", e)
            }
            jobFinished(params, false)
        }
        return true
    }

    /** The phone left the Wi-Fi, or needs the time for something else. True: once more, later. */
    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val LOOK = 0x45555044
        private const val DONE = LOOK + 1
        private const val EVERY_MS = 6 * 60 * 60 * 1000L

        /** Keeps the job while auto-update is on, also over a restart of the phone. */
        fun keep(context: Context, on: Boolean) {
            runCatching {
                val jobs = context.getSystemService(JobScheduler::class.java)
                if (!on) return jobs.cancel(LOOK)
                // Scheduling it again would start the waiting time again.
                if (jobs.getPendingJob(LOOK)?.intervalMillis == EVERY_MS) return
                check(jobs.schedule(JobInfo.Builder(LOOK, ComponentName(context, UpdateJob::class.java))
                    .setPeriodic(EVERY_MS).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).build()) == JobScheduler.RESULT_SUCCESS)
            }.onFailure { EzerLog.w("EzerAutoUpdate", "Could not plan the search for updates", it) }
        }

        /** Checking the file takes longer than a receiver may. */
        internal fun checkDownload(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(DONE, ComponentName(context, UpdateJob::class.java)).setOverrideDeadline(0).build())
        }
    }
}

/** Android is done with a download. Anybody may say so, so it is only a reason to look. */
class UpdateDownloaded : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        if (!ApkUpdater.of(context).isMine(intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1))) return
        runCatching { UpdateJob.checkDownload(context) }.onFailure { EzerLog.w("EzerAutoUpdate", "Could not check the download", it) }
    }
}
