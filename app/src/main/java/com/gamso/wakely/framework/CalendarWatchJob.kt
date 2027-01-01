package com.gamso.wakely.framework

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract
import com.gamso.wakely.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Triggered when calendar content changes (Google sync, new day off...)
 * and reschedules alarms accordingly.
 */
class CalendarWatchJob : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** True once the alarms are rescheduled: nothing is left to run again when the system stops the job. */
    @Volatile
    private var done = false

    override fun onStartJob(params: JobParameters): Boolean {
        done = false
        scope.launch {
            try {
                applicationContext.appContainer.rescheduleAlarms()
            } finally {
                done = true
                // A content-trigger job must be scheduled again after each run. Doing so also ends this run, and hands
                // over the changes seen in the meantime: with jobFinished() first, they would be lost.
                if (!schedule(applicationContext, force = true)) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = !done

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4242

        /** @return whether the job is scheduled. */
        fun schedule(context: Context, force: Boolean = false): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!force && scheduler.getPendingJob(JOB_ID) != null) return true
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, CalendarWatchJob::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        CalendarContract.CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                    ),
                )
                .setTriggerContentUpdateDelay(5_000)
                .setTriggerContentMaxDelay(60_000)
                .build()
            return runCatching { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
        }
    }
}
