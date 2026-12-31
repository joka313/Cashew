package com.budget.tracker_app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Executors

class BankNotificationListenerService : NotificationListenerService() {
    companion object {
        private val executor = Executors.newSingleThreadExecutor()
        private const val CATCH_UP_MS = 24 * 60 * 60 * 1000L

        @Volatile
        var isConnected = false
            private set

        /** Asks Android to connect again if it, or ColorOS, dropped this service. */
        fun reconnectIfNeeded(context: Context) {
            if (isConnected || !CashewNativeStore.readsBankApps(context)) return
            if (!NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)) return
            requestRebind(ComponentName(context, BankNotificationListenerService::class.java))
        }
    }

    /** Also reads bank notifications that arrived while Cashew was not connected. */
    override fun onListenerConnected() {
        isConnected = true
        val waiting = try {
            activeNotifications.orEmpty()
        } catch (_: SecurityException) {
            return
        }
        val oldest = System.currentTimeMillis() - CATCH_UP_MS
        waiting.filter { it.postTime >= oldest }.sortedBy { it.postTime }.forEach { onNotificationPosted(it) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (!CashewNativeStore.readsBankApps(this)) return

        val enabledPackages = CashewNativeStore.getEnabledPackages(this)
        if (!enabledPackages.contains(pkg)) return

        val notification = sbn.notification ?: return
        val isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)

        val bestText = when {
            bigText.length >= text.length && bigText.isNotEmpty() -> bigText
            text.isNotEmpty() -> text
            !lines.isNullOrEmpty() -> lines.last().toString().trim()
            else -> subText
        }
        if (!CashewNativeStore.claimBankNotification(this, "${sbn.key}|${sbn.postTime}")) return
        if (title.isEmpty() && bestText.isEmpty()) {
            if (isGroupSummary) return
            CashewNativeStore.addRecentLog(this, pkg, "", "", "Thông báo không có nội dung để đọc")
            return
        }

        val parsed = BankNotificationParser.parse(pkg, title, bestText, sbn.postTime)
        if (parsed == null) {
            CashewNativeStore.addRecentLog(this, pkg, title, bestText, "Bỏ qua (không khớp biến động)")
            return
        }

        // The full text includes the balance, so two equal payments in a row still differ. Some
        // apps flag every notification as a group summary, so summaries are read too, but one that
        // only repeats an earlier notification is dropped for much longer.
        val window = if (isGroupSummary) CATCH_UP_MS else 30_000L
        if (CashewNativeStore.isDuplicateNotificationHash(this, "$pkg|$title|$bestText", window)) {
            CashewNativeStore.addRecentLog(this, pkg, title, bestText, "Thông báo lặp lại")
            return
        }

        val appContext = applicationContext
        executor.execute { record(appContext, parsed, title, bestText) }
    }

    /** ColorOS sometimes drops the connection to save power; ask for it back. */
    override fun onListenerDisconnected() {
        isConnected = false
        requestRebind(ComponentName(this, BankNotificationListenerService::class.java))
    }

    private fun record(context: Context, parsed: ParsedBankNotification, title: String, text: String) {
        val local = toLocalRecord(context, parsed)
        val answer = BankWorkerApiClient.ingest(context, local)
        val response = answer?.takeIf { BankInboxSync.belongsTo(context, it, local) }
        // Offline, or the server was too slow: SePay may have reported this payment already
        val known = if (answer == null) {
            CashewNativeStore.getAllCachedTx(context).firstOrNull {
                !it.id.startsWith(CashewNativeStore.LOCAL_PREFIX) &&
                    BankInboxSync.isSamePayment(it, local) &&
                    CashewNativeStore.linkBankNotification(context, it.id, local.id)
            }
        } else {
            null
        }
        val tx = CashewNativeStore.withDecision(context, response?.tx ?: known ?: local)

        val outcome = when {
            response != null && response.duplicate -> "Đã có trên máy chủ"
            response != null -> "Đã gửi máy chủ"
            known != null -> "Trùng với SePay"
            answer != null -> "Giao dịch riêng, cùng số tiền"
            else -> "Lưu trên máy"
        }
        CashewNativeStore.addRecentLog(
            context,
            parsed.packageName,
            title,
            text,
            "$outcome: ${if (tx.transferType == "in") "+" else "-"}" +
                "${CashewNativeStore.formatVnd(tx.amount)}, ${tx.categoryName}"
        )

        CashewNativeStore.cacheTx(context, tx)
        CashewNativeStore.enqueuePendingUpdate(context, tx)
        BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        if (CashewNativeStore.claimNotification(context, tx.id)) {
            BankTransfers.announce(context, tx, via = "từ app")
        }
        if (answer == null) {
            BankInboxSyncJobService.runWhenOnline(context)
        } else if (response == null) {
            BankInboxSyncJobService.runAfterMergeWindow(context)
        }
    }

    private fun toLocalRecord(context: Context, parsed: ParsedBankNotification): BankTxRecord {
        val categories = CashewNativeStore.getCategories(context, parsed.transferType)
        val guess = BankNotificationParser.predictLocalCategory(parsed.content, parsed.transferType, categories)
        return BankTxRecord(
            id = "${CashewNativeStore.LOCAL_PREFIX}${System.currentTimeMillis()}_${parsed.amount.toLong() and 0xFFFF}",
            gateway = parsed.gateway,
            transferType = parsed.transferType,
            amount = parsed.amount,
            title = parsed.title,
            content = parsed.content,
            referenceCode = parsed.referenceCode,
            transactionDate = parsed.transactionDate,
            categoryName = guess,
            status = if (parsed.autoIgnored) "ignored" else "active",
            updatedAt = CashewNativeStore.nowIsoUtc(),
            suggestions = listOf(guess),
            categories = categories,
            origin = "phone"
        )
    }
}
