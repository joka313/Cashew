package com.budget.tracker_app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.Executors

class BankInboxSyncJobService : JobService() {
    companion object {
        const val JOB_ID = 7313
        private const val PERIOD_MS = 15 * 60 * 1000L
        private val executor = Executors.newSingleThreadExecutor()

        fun scheduleOrCancel(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val shouldRun = CashewNativeStore.isCloudConfigured(context) &&
                CashewNativeStore.isListenerEnabled(context)
            if (!shouldRun) {
                scheduler.cancel(JOB_ID)
                return
            }
            val component = ComponentName(context, BankInboxSyncJobService::class.java)
            val job = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        executor.execute {
            try {
                if (!CashewNativeStore.isCloudConfigured(appContext) ||
                    !CashewNativeStore.isListenerEnabled(appContext)
                ) {
                    return@execute
                }
                val cursor = CashewNativeStore.getLastInboxCursor(appContext)
                val items = BankWorkerApiClient.fetchInboxSince(appContext, cursor) ?: return@execute
                if (items.isEmpty()) return@execute

                val isFirstBootstrap = cursor.isEmpty()
                var maxUpdatedAt = cursor
                var hasNew = false
                for (tx in items) {
                    if (tx.updatedAt.compareTo(maxUpdatedAt) > 0) {
                        maxUpdatedAt = tx.updatedAt
                    }
                    CashewNativeStore.cacheTx(appContext, tx)
                    CashewNativeStore.enqueuePendingUpdate(appContext, tx)
                    hasNew = true

                    if (isFirstBootstrap) {
                        // On very first run, mark historical items as already notified to prevent notification flood
                        CashewNativeStore.markNotified(appContext, tx.id)
                    } else if (!CashewNativeStore.hasNotified(appContext, tx.id)) {
                        CashewNativeStore.markNotified(appContext, tx.id)
                        if (tx.status == "ignored") {
                            BankTxNotificationHelper.showIgnoredNotification(
                                appContext,
                                tx,
                                autoIgnored = true
                            )
                        } else {
                            BankTxNotificationHelper.showInteractiveNotification(
                                appContext,
                                tx,
                                page = 0
                            )
                        }
                    }
                }
                if (maxUpdatedAt.isNotEmpty() && maxUpdatedAt != cursor) {
                    CashewNativeStore.setLastInboxCursor(appContext, maxUpdatedAt)
                }
                if (hasNew) {
                    BankTxNotificationActionReceiver.notifyFlutterChanged(appContext)
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
