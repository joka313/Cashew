package com.budget.tracker_app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Checks SePay every 30 seconds while the user has chosen "SePay only". Without the bank apps to
 * wake Cashew up, the 15-minute job alone would announce payments far too late.
 */
class SePayLiveService : Service() {
    companion object {
        private const val INTERVAL_MS = 30_000L
        private const val MAX_INTERVAL_MS = 5 * 60 * 1000L

        fun shouldRun(context: Context): Boolean =
            CashewNativeStore.isListenerEnabled(context) &&
                CashewNativeStore.isCloudConfigured(context) &&
                CashewNativeStore.getSource(context) == CashewNativeStore.SOURCE_SEPAY

        fun startOrStop(context: Context) {
            val intent = Intent(context, SePayLiveService::class.java)
            if (!shouldRun(context)) {
                context.stopService(intent)
                return
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: IllegalStateException) {
                // Android refused a background start; the periodic job still covers us
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var interval = INTERVAL_MS
    private var started = false
    private var destroyed = false

    private val check = Runnable {
        BankInboxSync.runAsync(applicationContext) { ok -> handler.post { scheduleNext(ok) } }
    }

    private fun scheduleNext(ok: Boolean) {
        if (destroyed) return
        interval = if (ok) INTERVAL_MS else (interval * 2).coerceAtMost(MAX_INTERVAL_MS)
        handler.postDelayed(check, interval)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(
                this,
                BankTxNotificationHelper.LIVE_NOTIFICATION_ID,
                BankTxNotificationHelper.buildLiveNotification(this),
                type
            )
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!shouldRun(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            handler.post(check)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacks(check)
        super.onDestroy()
    }
}
