package com.budget.tracker_app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.Executors

class BankTxNotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SELECT_CATEGORY = "com.budget.tracker_app.NOTIF_SELECT_CATEGORY"
        const val ACTION_PAGE = "com.budget.tracker_app.NOTIF_PAGE"
        const val ACTION_IGNORE = "com.budget.tracker_app.NOTIF_IGNORE"
        const val ACTION_RESTORE = "com.budget.tracker_app.NOTIF_RESTORE"
        const val ACTION_REOPEN = "com.budget.tracker_app.NOTIF_REOPEN"

        const val EXTRA_TX_ID = "tx_id"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_PAGE = "page"

        private val executor = Executors.newSingleThreadExecutor()

        fun notifyFlutterChanged(context: Context) {
            val intent = Intent(CashewNativeStore.ACTION_BANK_TX_CHANGED).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val txId = intent.getStringExtra(EXTRA_TX_ID) ?: return
        val cached = CashewNativeStore.getCachedTx(context, txId) ?: return

        when (intent.action) {
            ACTION_PAGE -> {
                val page = intent.getIntExtra(EXTRA_PAGE, 0)
                BankTxNotificationHelper.showInteractiveNotification(context, cached, page = page)
            }

            ACTION_REOPEN -> {
                BankTxNotificationHelper.showInteractiveNotification(context, cached, page = 0)
            }

            ACTION_SELECT_CATEGORY -> {
                val category = intent.getStringExtra(EXTRA_CATEGORY)?.trim().orEmpty()
                if (category.isEmpty()) return
                val updated = cached.copy(
                    categoryName = category,
                    status = "active",
                    updatedAt = CashewNativeStore.nowIsoUtc()
                )
                CashewNativeStore.cacheTx(context, updated)
                CashewNativeStore.enqueuePendingUpdate(context, updated)
                BankTxNotificationHelper.showConfirmedNotification(
                    context,
                    updated,
                    "Đã lưu & đồng bộ quy tắc học tự động"
                )
                notifyFlutterChanged(context)

                val pendingResult = goAsync()
                val appContext = context.applicationContext
                executor.execute {
                    try {
                        val serverUpdated = BankWorkerApiClient.classify(
                            appContext,
                            txId = txId,
                            action = "category",
                            categoryName = category
                        )
                        if (serverUpdated != null) {
                            val merged = updated.copy(
                                updatedAt = serverUpdated.updatedAt.ifBlank { updated.updatedAt },
                                title = serverUpdated.title.ifBlank { updated.title }
                            )
                            CashewNativeStore.cacheTx(appContext, merged)
                            CashewNativeStore.enqueuePendingUpdate(appContext, merged)
                            notifyFlutterChanged(appContext)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_IGNORE -> {
                val updated = cached.copy(
                    status = "ignored",
                    updatedAt = CashewNativeStore.nowIsoUtc()
                )
                CashewNativeStore.cacheTx(context, updated)
                CashewNativeStore.enqueuePendingUpdate(context, updated)
                BankTxNotificationHelper.showIgnoredNotification(context, updated, autoIgnored = false)
                notifyFlutterChanged(context)

                val pendingResult = goAsync()
                val appContext = context.applicationContext
                executor.execute {
                    try {
                        val serverUpdated = BankWorkerApiClient.classify(
                            appContext,
                            txId = txId,
                            action = "ignore"
                        )
                        if (serverUpdated != null) {
                            CashewNativeStore.enqueuePendingUpdate(
                                appContext,
                                updated.copy(updatedAt = serverUpdated.updatedAt.ifBlank { updated.updatedAt })
                            )
                            notifyFlutterChanged(appContext)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_RESTORE -> {
                val updated = cached.copy(
                    status = "active",
                    updatedAt = CashewNativeStore.nowIsoUtc()
                )
                CashewNativeStore.cacheTx(context, updated)
                CashewNativeStore.enqueuePendingUpdate(context, updated)
                BankTxNotificationHelper.showInteractiveNotification(
                    context,
                    updated,
                    page = 0,
                    statusBanner = "Đã khôi phục · chọn loại giao dịch:"
                )
                notifyFlutterChanged(context)

                val pendingResult = goAsync()
                val appContext = context.applicationContext
                executor.execute {
                    try {
                        val serverUpdated = BankWorkerApiClient.classify(
                            appContext,
                            txId = txId,
                            action = "restore"
                        )
                        if (serverUpdated != null) {
                            CashewNativeStore.enqueuePendingUpdate(
                                appContext,
                                updated.copy(updatedAt = serverUpdated.updatedAt.ifBlank { updated.updatedAt })
                            )
                            notifyFlutterChanged(appContext)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
