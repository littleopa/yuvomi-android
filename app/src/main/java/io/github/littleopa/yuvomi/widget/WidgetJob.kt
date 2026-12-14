package io.github.littleopa.yuvomi.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import io.github.littleopa.yuvomi.CrashLog
import io.github.littleopa.yuvomi.Prefs

/**
 * Loads widget data as a job. A broadcast receiver gets only about ten seconds,
 * which a month of events from a small server can exceed; a job may run for minutes.
 */
class WidgetJob : JobService() {

    override fun onStartJob(p: JobParameters): Boolean {
        val cls = p.extras.getString(EXTRA_PROVIDER) ?: return false
        val ids = p.extras.getIntArray(EXTRA_IDS) ?: return false
        val widget = try {
            Class.forName(cls).getDeclaredConstructor().newInstance() as YuvomiWidget
        } catch (e: Exception) {
            CrashLog.save(this, e, "widget job $cls")
            return false
        }
        val api = Api.fromCookies(Prefs(this).server) // main thread
        Thread {
            try { widget.work(applicationContext, api, ids) }
            catch (e: Throwable) { CrashLog.save(this, e, "widget job ${widget.kind.name}") }
            finally { jobFinished(p, false) }
        }.start()
        return true
    }

    /** Stopped by the system: the widget shows "Loading stopped" after a while and loads again next time. */
    override fun onStopJob(p: JobParameters) = false

    companion object {
        private const val EXTRA_PROVIDER = "provider"
        private const val EXTRA_IDS = "ids"
        private const val JOB_BASE = 0x59570000

        /** Schedules one job per widget; false when the system refuses (the caller loads itself then). */
        fun schedule(ctx: Context, provider: String, ids: IntArray): Boolean {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return false
            // offline: a job would wait for the network; load now and show "offline" instead
            val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
            if (cm?.activeNetwork == null) return false
            return ids.all { id ->
                val extras = PersistableBundle().apply {
                    putString(EXTRA_PROVIDER, provider)
                    putIntArray(EXTRA_IDS, intArrayOf(id))
                }
                fun job(expedited: Boolean) = JobInfo.Builder(JOB_BASE + id, ComponentName(ctx, WidgetJob::class.java))
                    .setExtras(extras)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .apply { if (expedited && Build.VERSION.SDK_INT >= 31) setExpedited(true) else setOverrideDeadline(0) }
                    .build()
                // expedited: runs at once even in the background (within a quota); else a plain job
                try { js.schedule(job(true)) == JobScheduler.RESULT_SUCCESS } catch (_: Exception) { false } ||
                    try { js.schedule(job(false)) == JobScheduler.RESULT_SUCCESS } catch (_: Exception) { false }
            }
        }
    }
}
