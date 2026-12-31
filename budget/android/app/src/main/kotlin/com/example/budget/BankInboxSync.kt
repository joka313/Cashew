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
        val local = CashewNativeStore.getUnsentLocalTx(context)
            .firstOrNull { isSamePayment(it, item) && !CashewNativeStore.isLinkedToBankNotification(context, item.id) }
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
            BankTransfers.announce(context, tx, via = "via SePay")
        }
        return true
    }

    private fun sendLocalTransactions(context: Context) {
        for (local in CashewNativeStore.getUnsentLocalTx(context)) {
            val res = BankWorkerApiClient.ingest(context, local) ?: return
            if (!belongsTo(context, res, local)) {
                // The server still merges it with an equal payment; it stops doing so after 5 minutes
                BankInboxSyncJobService.runAfterMergeWindow(context)
                continue
            }
            CashewNativeStore.claimNotification(context, res.tx.id)
            CashewNativeStore.replaceLocalTx(context, local, res.tx)
            BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        }
    }

    /** False when the server answered with a different payment that has the same amount. */
    fun belongsTo(context: Context, response: IngestResponse, local: BankTxRecord): Boolean {
        if (response.duplicate && !isSameBank(response.tx.gateway, local.gateway)) return false
        // The server may hold this payment twice; the other entry can belong to an earlier notification
        val twin = twinOf(context, response.tx)
        if (twin != null && CashewNativeStore.isLinkedToBankNotification(context, twin.id) &&
            !CashewNativeStore.linkBankNotification(context, twin.id, local.id)
        ) {
            return false
        }
        return CashewNativeStore.linkBankNotification(context, response.tx.id, local.id)
    }

    /**
     * The other server entry for the same payment. When the bank app and SePay report a payment in
     * the same second, the server stores both. duplicateBankItemIds in Dart uses the same rule.
     */
    fun twinOf(context: Context, tx: BankTxRecord): BankTxRecord? {
        val other = when (tx.origin) {
            "phone" -> "sepay"
            "sepay" -> "phone"
            else -> return null
        }
        val time = parseTime(tx.transactionDate) ?: return null
        fun gap(a: BankTxRecord, at: Long) = parseTime(a.transactionDate)?.let { kotlin.math.abs(it - at) } ?: Long.MAX_VALUE
        val cached = CashewNativeStore.getAllCachedTx(context).filter { it.id != tx.id }
        val twin = cached.filter { it.origin == other && isSamePayment(it, tx) }.minByOrNull { gap(it, time) }
            ?: return null
        // With repeated equal payments, each entry goes with the closest one
        val twinTime = parseTime(twin.transactionDate) ?: return null
        val ownGap = kotlin.math.abs(time - twinTime)
        val closer = cached.any {
            it.origin == tx.origin && isSamePayment(it, twin) &&
                (gap(it, twinTime) < ownGap || gap(it, twinTime) == ownGap && it.createdAt < tx.createdAt)
        }
        return if (closer) null else twin
    }

    /** SePay and the bank apps spell names differently: "VPBank", "VP Bank", "MBBank", "MB". */
    private fun isSameBank(a: String, b: String): Boolean {
        fun norm(v: String) = v.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.removeSuffix("bank")
        return norm(a) == norm(b)
    }

    fun isSamePayment(a: BankTxRecord, b: BankTxRecord): Boolean {
        if (!isSameBank(a.gateway, b.gateway)) return false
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
