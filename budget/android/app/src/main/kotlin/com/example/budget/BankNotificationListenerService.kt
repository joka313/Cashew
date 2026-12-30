package com.budget.tracker_app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

class BankNotificationListenerService : NotificationListenerService() {
    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (!CashewNativeStore.readsBankApps(this)) return

        val enabledPackages = CashewNativeStore.getEnabledPackages(this)
        if (!enabledPackages.contains(pkg)) return

        val notification = sbn.notification ?: return
        // The summary of a group repeats what its children already said
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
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
        if (title.isEmpty() && bestText.isEmpty()) return

        val parsed = BankNotificationParser.parse(pkg, title, bestText)
        if (parsed == null) {
            CashewNativeStore.addRecentLog(this, pkg, title, bestText, "Bỏ qua (không khớp biến động)")
            return
        }

        val dedupHash = "${parsed.packageName}|${parsed.transferType}|${parsed.amount.toLong()}|${parsed.referenceCode ?: parsed.content.take(40)}"
        if (CashewNativeStore.isDuplicateNotificationHash(this, dedupHash)) {
            CashewNativeStore.addRecentLog(this, pkg, title, bestText, "Trùng lặp (30s)")
            return
        }

        val appContext = applicationContext
        executor.execute { record(appContext, parsed, title, bestText) }
    }

    /** ColorOS sometimes drops the connection to save power; ask for it back. */
    override fun onListenerDisconnected() {
        requestRebind(ComponentName(this, BankNotificationListenerService::class.java))
    }

    private fun record(context: Context, parsed: ParsedBankNotification, title: String, text: String) {
        val local = toLocalRecord(context, parsed)
        val response = BankWorkerApiClient.ingest(context, local)
        // Offline, or the server was too slow: SePay may have reported this payment already
        val known = if (response == null) {
            CashewNativeStore.getAllCachedTx(context).firstOrNull { BankInboxSync.isSamePayment(it, local) }
        } else {
            null
        }
        val tx = CashewNativeStore.withDecision(context, response?.tx ?: known ?: local)

        val outcome = when {
            response != null && response.duplicate -> "Đã có trên máy chủ"
            response != null -> "Đã gửi máy chủ"
            known != null -> "Trùng với SePay"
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
            BankTxNotificationHelper.showNewTransaction(context, tx)
        }
        if (response == null) BankInboxSyncJobService.runWhenOnline(context)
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
            categories = categories
        )
    }
}
