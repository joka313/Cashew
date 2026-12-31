package com.budget.tracker_app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Safety net behind the live service and the bank app listener. */
class BankInboxSyncJobService : JobService() {
    companion object {
        private const val PERIODIC_JOB_ID = 7313
        private const val RETRY_JOB_ID = 7315
        private const val MERGE_WINDOW_JOB_ID = 7316
        private const val MERGE_WINDOW_MS = 6 * 60 * 1000L
        private const val PERIOD_MS = 15 * 60 * 1000L
        private const val LISTENER_CHECK_MS = 3 * 60 * 60 * 1000L

        fun scheduleOrCancel(context: Context) {
            val scheduler = scheduler(context) ?: return
            val job = when {
                checksServer(context) -> builder(context, PERIODIC_JOB_ID).setPeriodic(PERIOD_MS)
                // Bank apps wake Cashew by themselves. This only makes sure it is still listening.
                CashewNativeStore.readsBankApps(context) -> builder(context, PERIODIC_JOB_ID)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .setPeriodic(LISTENER_CHECK_MS)
                else -> {
                    scheduler.cancel(PERIODIC_JOB_ID)
                    return
                }
            }.setPersisted(true).build()
            // Scheduling again would restart the period and run the job at once
            val current = scheduler.allPendingJobs.firstOrNull { it.id == PERIODIC_JOB_ID }
            if (current?.intervalMillis != job.intervalMillis) scheduler.schedule(job)
        }

        private fun checksServer(context: Context): Boolean =
            CashewNativeStore.isCloudConfigured(context) && CashewNativeStore.notifiesFromSePay(context)

        private fun hasSomethingToSend(context: Context): Boolean =
            CashewNativeStore.isCloudConfigured(context) &&
                (CashewNativeStore.getUnsentLocalTx(context).isNotEmpty() ||
                    CashewNativeStore.getDecisions(context).isNotEmpty())

        /** Runs once as soon as there is a connection, retrying with increasing delays. */
        fun runWhenOnline(context: Context) {
            if (!CashewNativeStore.isCloudConfigured(context)) return
            scheduler(context)?.schedule(builder(context, RETRY_JOB_ID).setPersisted(true).build())
        }

        fun runAfterMergeWindow(context: Context) {
            scheduler(context)?.schedule(
                builder(context, MERGE_WINDOW_JOB_ID).setMinimumLatency(MERGE_WINDOW_MS).setPersisted(true).build()
            )
        }

        private fun scheduler(context: Context) =
            context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler

        private fun builder(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, BankInboxSyncJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        BankNotificationListenerService.reconnectIfNeeded(applicationContext)
        if (params?.jobId == PERIODIC_JOB_ID && !checksServer(this) && !hasSomethingToSend(this)) return false
        BankInboxSync.runAsync(applicationContext) { ok ->
            jobFinished(params, !ok && params?.jobId == RETRY_JOB_ID)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
