package com.budget.tracker_app

import android.content.Context

/** The one place where a choice made in a notification or in the quick edit window is recorded. */
object BankTxDecisions {
    /**
     * Saves on the phone first and sends to the server afterwards. If sending fails the choice
     * stays queued and is retried when the phone is back online.
     */
    fun apply(
        context: Context,
        txId: String,
        ignored: Boolean,
        category: String? = null,
        title: String? = null,
        onSent: (() -> Unit)? = null
    ): BankTxRecord? {
        val current = CashewNativeStore.getCachedTx(context, txId)
        if (current == null) {
            onSent?.invoke()
            return null
        }
        val updated = current.copy(
            status = if (ignored) "ignored" else "active",
            categoryName = category ?: current.categoryName,
            title = title ?: current.title,
            updatedAt = CashewNativeStore.nowIsoUtc()
        )
        CashewNativeStore.cacheTx(context, updated)
        if (updated.id.startsWith(CashewNativeStore.TEST_PREFIX)) {
            onSent?.invoke()
            return updated
        }
        CashewNativeStore.saveDecision(context, updated.id, ignored, category, title)
        CashewNativeStore.enqueuePendingUpdate(context, updated)
        // If the server holds this payment twice, both entries get the same choice
        BankInboxSync.twinOf(context, current)?.let { twin ->
            val same = twin.copy(status = updated.status, categoryName = updated.categoryName, title = updated.title)
            CashewNativeStore.cacheTx(context, same.copy(updatedAt = updated.updatedAt))
            CashewNativeStore.saveDecision(context, twin.id, ignored, category, title)
            CashewNativeStore.enqueuePendingUpdate(context, same.copy(updatedAt = updated.updatedAt))
        }
        BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        BankInboxSync.runAsync(context) { ok ->
            if (!ok) BankInboxSyncJobService.runWhenOnline(context)
            onSent?.invoke()
        }
        return updated
    }
}
