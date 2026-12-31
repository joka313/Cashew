package com.budget.tracker_app

import android.content.Context
import java.util.Locale
import kotlin.math.abs

/**
 * Recognises money moved between the user's own MBBank and VPBank and announces it as one
 * transfer. bankNotificationHelpers.dart applies the same rule when Cashew records it.
 */
object BankTransfers {
    private const val SHOWN = "shown:"
    private const val WINDOW_MS = 5 * 60 * 1000L

    /** Announces a new payment, together with its other side if that is already known. */
    @Synchronized
    fun announce(context: Context, tx: BankTxRecord, via: String?) {
        val paired = CashewNativeStore.getTransferPairs(context).any { tx.id in it.toList() }
        if (paired) return
        // The same payment, already announced from the other source
        val twin = BankInboxSync.twinOf(context, tx)
        if (twin != null && CashewNativeStore.isClaimed(context, SHOWN + twin.id)) return
        CashewNativeStore.claimNotification(context, SHOWN + tx.id)
        val mate = findMate(context, tx)
        if (mate == null) {
            BankTxNotificationHelper.showNewTransaction(context, tx, via)
            return
        }
        val (from, to) = if (tx.transferType == "out") tx to mate else mate to tx
        CashewNativeStore.addTransferPair(context, from.id, to.id)
        for (side in listOf(from, to)) {
            CashewNativeStore.claimNotification(context, SHOWN + side.id)
            BankInboxSync.twinOf(context, side)?.let { BankTxNotificationHelper.cancel(context, it.id) }
        }
        BankTxNotificationHelper.showTransfer(context, from, to)
    }

    /** These entries plus the other entry of each payment the server stored twice. */
    fun withTwins(context: Context, ids: List<String>): List<String> = ids.flatMap { id ->
        listOfNotNull(id, CashewNativeStore.getCachedTx(context, id)?.let { BankInboxSync.twinOf(context, it)?.id })
    }

    /** The user says these were two separate payments after all. */
    @Synchronized
    fun split(context: Context, outId: String) {
        val id = CashewNativeStore.resolveId(context, outId)
        val pair = CashewNativeStore.getTransferPairs(context).firstOrNull { it.first == id } ?: return
        CashewNativeStore.splitTransferPair(context, pair)
        for (sideId in pair.toList()) {
            // Also counts the side that was left out automatically
            BankTxDecisions.apply(context, sideId, ignored = false)?.let {
                BankTxNotificationHelper.showChooser(context, it)
            }
        }
    }

    private fun findMate(context: Context, tx: BankTxRecord): BankTxRecord? {
        if (!CashewNativeStore.recordsTransfers(context)) return null
        val bank = ownBank(tx.gateway) ?: return null
        val time = BankInboxSync.parseTime(tx.transactionDate) ?: return null
        val taken = withTwins(context, CashewNativeStore.getTransferPairs(context).flatMap { it.toList() }) +
            CashewNativeStore.getNotTransferIds(context)
        if (tx.id in taken || isLeftOut(tx)) return null
        return CashewNativeStore.getAllCachedTx(context)
            .filter {
                it.id !in taken && !it.id.startsWith(CashewNativeStore.TEST_PREFIX) && !isLeftOut(it) &&
                    it.transferType != tx.transferType && abs(it.amount - tx.amount) < 1.0 &&
                    ownBank(it.gateway).let { other -> other != null && other != bank }
            }
            .mapNotNull { other -> BankInboxSync.parseTime(other.transactionDate)?.let { other to abs(it - time) } }
            .filter { it.second <= WINDOW_MS }
            .minByOrNull { it.second }?.first
    }

    /** Only the incoming side is ever left out automatically; an outgoing one was the user's choice. */
    private fun isLeftOut(tx: BankTxRecord) = tx.transferType == "out" && tx.status == "ignored"

    private fun ownBank(gateway: String): String? =
        when (gateway.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }) {
            "mb", "mbbank" -> "mb"
            "vp", "vpb", "vpbank" -> "vp"
            else -> null
        }
}
