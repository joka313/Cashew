package com.budget.tracker_app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Keeps this phone and the SePay inbox on the server in step: sends the user's choices, reads new
 * transactions and announces them. Every entry point (live service, periodic job, app resume)
 * goes through [run], one at a time.
 */
object BankInboxSync {
    private const val PAGE_LIMIT = 500
    private const val MATCH_WINDOW_MS = 5 * 60 * 1000L
    private const val ANNOUNCE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    fun runAsync(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val appContext = context.applicationContext
        executor.execute {
            val ok = try {
                run(appContext)
            } catch (_: Exception) {
                false
            }
            onDone?.invoke(ok)
        }
    }

    /** Returns false when the server could not be reached and it is worth trying again. */
    fun run(context: Context): Boolean = synchronized(lock) {
        if (!CashewNativeStore.isCloudConfigured(context)) return true
        sendDecisions(context)
        if (!readInbox(context)) return false
        sendLocalTransactions(context)
        // Choices made on offline payments can only be sent once those have a server id
        return sendDecisions(context)
    }

    private fun sendDecisions(context: Context): Boolean {
        for (decision in CashewNativeStore.getDecisions(context)) {
            if (decision.txId.startsWith(CashewNativeStore.LOCAL_PREFIX)) continue
            when (BankWorkerApiClient.sendDecision(context, decision)) {
                BankWorkerApiClient.SendResult.RETRY_LATER -> return false
                else -> CashewNativeStore.clearDecision(context, decision)
            }
        }
        return true
    }

    private fun readInbox(context: Context): Boolean {
        val firstRun = CashewNativeStore.getLastInboxCursor(context).isEmpty()
        var changed = false
        while (true) {
            val cursor = CashewNativeStore.getLastInboxCursor(context)
            val items = BankWorkerApiClient.fetchInboxSince(context, cursor) ?: return false
            for (item in items) {
                changed = receive(context, item, announce = !firstRun) || changed
            }
            val newest = items.maxOfOrNull { it.updatedAt }.orEmpty()
            if (newest > cursor) CashewNativeStore.setLastInboxCursor(context, newest)
            if (items.size < PAGE_LIMIT || newest <= cursor) break
        }
        if (changed) BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        return true
    }

    private fun receive(context: Context, item: BankTxRecord, announce: Boolean): Boolean {
        val local = CashewNativeStore.getUnsentLocalTx(context).firstOrNull { isSamePayment(it, item) }
        if (local != null) {
            // Already announced under its local id
            CashewNativeStore.claimNotification(context, item.id)
            CashewNativeStore.replaceLocalTx(context, local, item)
            return true
        }
        val tx = CashewNativeStore.withDecision(context, item)
        CashewNativeStore.cacheTx(context, tx)
        // On the first run Cashew itself imports the history; nothing is announced
        if (!announce) return false
        CashewNativeStore.enqueuePendingUpdate(context, tx)
        if (CashewNativeStore.notifiesFromSePay(context) && isRecent(item) &&
            CashewNativeStore.claimNotification(context, tx.id)
        ) {
            BankTxNotificationHelper.showNewTransaction(context, tx)
        }
        return true
    }

    private fun sendLocalTransactions(context: Context) {
        for (local in CashewNativeStore.getUnsentLocalTx(context)) {
            val res = BankWorkerApiClient.ingest(context, local) ?: return
            CashewNativeStore.claimNotification(context, res.tx.id)
            CashewNativeStore.replaceLocalTx(context, local, res.tx)
            BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        }
    }

    fun isSamePayment(a: BankTxRecord, b: BankTxRecord): Boolean {
        if (a.transferType != b.transferType || kotlin.math.abs(a.amount - b.amount) >= 1.0) return false
        if (a.referenceCode != null && b.referenceCode != null) {
            return a.referenceCode.equals(b.referenceCode, ignoreCase = true)
        }
        val timeA = parseTime(a.transactionDate) ?: return false
        val timeB = parseTime(b.transactionDate) ?: return false
        return kotlin.math.abs(timeA - timeB) <= MATCH_WINDOW_MS
    }

    private fun isRecent(tx: BankTxRecord): Boolean {
        val created = parseTime(tx.createdAt) ?: return true
        return System.currentTimeMillis() - created <= ANNOUNCE_MAX_AGE_MS
    }

    /** Bank times are Vietnam local time; server times end in Z. */
    fun parseTime(raw: String): Long? {
        val text = raw.trim().replace('T', ' ')
        if (text.length < 19) return null
        val zone = if (text.endsWith("Z")) "UTC" else "Asia/Ho_Chi_Minh"
        return try {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone(zone) }
                .parse(text.take(19))?.time
        } catch (_: Exception) {
            null
        }
    }
}
