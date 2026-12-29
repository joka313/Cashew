package com.budget.tracker_app

import android.app.Notification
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
        if (!CashewNativeStore.isListenerEnabled(this)) return

        val enabledPackages = CashewNativeStore.getEnabledPackages(this)
        if (!enabledPackages.contains(pkg)) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val bestText = when {
            bigText.length >= text.length && bigText.isNotEmpty() -> bigText
            text.isNotEmpty() -> text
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
        executor.execute {
            val ingestRes = if (CashewNativeStore.isCloudConfigured(appContext)) {
                BankWorkerApiClient.ingest(appContext, parsed)
            } else {
                null
            }

            val txRecord: BankTxRecord = if (ingestRes != null) {
                ingestRes.tx
            } else {
                // Offline fallback: local keyword categorization
                val availableCats = CashewNativeStore.getCategories(appContext, parsed.transferType)
                val guessedCat = BankNotificationParser.predictLocalCategory(
                    parsed.content,
                    parsed.transferType,
                    availableCats
                )
                val orderedCats = CashewNativeStore.normalizeCategories(
                    availableCats,
                    guessedCat,
                    listOf(guessedCat)
                )
                val localId = "local_${System.currentTimeMillis()}_${(parsed.amount.toLong() and 0xFFFF)}"
                BankTxRecord(
                    id = localId,
                    gateway = parsed.gateway,
                    transferType = parsed.transferType,
                    amount = parsed.amount,
                    title = parsed.title,
                    content = parsed.content,
                    referenceCode = parsed.referenceCode,
                    transactionDate = parsed.transactionDate,
                    categoryName = guessedCat,
                    status = if (parsed.autoIgnored) "ignored" else "active",
                    updatedAt = CashewNativeStore.nowIsoUtc(),
                    suggestions = listOf(guessedCat),
                    categories = orderedCats
                )
            }

            val sign = if (txRecord.transferType == "in") "+" else "-"
            val modeLabel = if (ingestRes != null) {
                if (ingestRes.duplicate) "Cloud (đã có)" else "Cloud AI"
            } else {
                "Offline"
            }
            CashewNativeStore.addRecentLog(
                appContext,
                pkg,
                title,
                bestText,
                "[$modeLabel] $sign${CashewNativeStore.formatVnd(txRecord.amount)} → ${txRecord.categoryName}"
            )

            CashewNativeStore.cacheTx(appContext, txRecord)
            CashewNativeStore.enqueuePendingUpdate(appContext, txRecord)
            BankTxNotificationActionReceiver.notifyFlutterChanged(appContext)

            if (!CashewNativeStore.hasNotified(appContext, txRecord.id)) {
                CashewNativeStore.markNotified(appContext, txRecord.id)
                if (txRecord.status == "ignored") {
                    BankTxNotificationHelper.showIgnoredNotification(appContext, txRecord, autoIgnored = true)
                } else {
                    BankTxNotificationHelper.showInteractiveNotification(appContext, txRecord, page = 0)
                }
            }
        }
    }
}
