package com.budget.tracker_app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Resumes watching after a restart or an app update, without opening Cashew. */
class BankBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        BankInboxSyncJobService.scheduleOrCancel(context)
        SePayLiveService.startOrStop(context)
        BankNotificationListenerService.reconnectIfNeeded(context)
    }
}
