package com.budget.tracker_app

import android.content.Context
import java.util.Locale
import kotlin.math.abs

/**
 * Recognises money moved between the user's own MBBank and VPBank and announces it as one
 * transfer. bankNotificationHelpers.dart applies the same rule when Cashew records it.
 *
 * Android 15 hides notifications that look like one-time codes, and the message MBBank adds to a
 * transfer does. VPBank's side then arrives without its text. If the other bank reported a payment
 * at that moment, the hidden notification is taken to be its other side.
 */
object BankTransfers {
    private const val SHOWN = "shown:"
    private const val WINDOW_MS = 5 * 60 * 1000L
    // SePay leaves out the seconds, so its times can be a minute early
    private const val HIDDEN_WINDOW_MS = 90 * 1000L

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
        if (mate == null && !otherSideIsHidden(context, tx)) {
            BankTxNotificationHelper.showNewTransaction(context, tx, via)
            return
        }
        if (!CashewNativeStore.recordsTransfers(context)) {
            BankTxNotificationHelper.showNewTransaction(context, tx, via)
            askForAccounts(context)
            return
        }
        pair(context, tx, mate ?: assumeOtherSide(context, tx))
    }

    /** One of the user's banks posted a notification that Android did not let Cashew read. */
    @Synchronized
    fun onHiddenNotification(context: Context, gateway: String, postedAt: Long) {
        val bank = ownBank(gateway) ?: return
        if (!CashewNativeStore.addHiddenNotification(context, bank, postedAt)) return
        val tx = unpaired(context)
            .filter { ownBank(it.gateway) != bank && CashewNativeStore.isClaimed(context, SHOWN + it.id) }
            .mapNotNull { tx -> BankInboxSync.parseTime(tx.transactionDate)?.let { tx to abs(it - postedAt) } }
            .filter { it.second <= HIDDEN_WINDOW_MS }
            .minByOrNull { it.second }?.first ?: return
        CashewNativeStore.takeHiddenNotification(context, bank, postedAt, 0)
        if (CashewNativeStore.recordsTransfers(context)) {
            pair(context, tx, assumeOtherSide(context, tx))
        } else {
            askForAccounts(context)
        }
    }

    /** Called when no payment turned up that a hidden notification could belong to. */
    fun reportIfUnexplained(context: Context, gateway: String, postedAt: Long) {
        val bank = ownBank(gateway)
        if (bank != null && !CashewNativeStore.takeHiddenNotification(context, bank, postedAt, 0)) return
        if (CashewNativeStore.claimNotice(context, "hidden")) BankTxNotificationHelper.showHiddenNotice(context, gateway)
    }

    /** The user says this payment went to, or came from, their own other bank. */
    @Synchronized
    fun recordByHand(context: Context, txId: String): Boolean {
        val tx = CashewNativeStore.getCachedTx(context, txId) ?: return false
        if (!canRecordByHand(context, tx)) return false
        CashewNativeStore.forgetNotTransfer(context, withTwins(context, listOf(tx.id)))
        val counted = if (tx.status == "ignored") BankTxDecisions.apply(context, tx.id, ignored = false) ?: tx else tx
        pair(context, counted, findMate(context, counted) ?: assumeOtherSide(context, counted))
        return true
    }

    fun canRecordByHand(context: Context, tx: BankTxRecord): Boolean =
        CashewNativeStore.recordsTransfers(context) && ownBank(tx.gateway) != null &&
            !tx.id.startsWith(CashewNativeStore.TEST_PREFIX) &&
            CashewNativeStore.getTransferPairs(context).none { tx.id in it.toList() }

    fun otherOwnBank(gateway: String): String = if (ownBank(gateway) == "mb") "VPBank" else "MBBank"

    /** True when this notification belongs to a transfer that was already recorded without it. */
    @Synchronized
    fun isAlreadyAssumed(context: Context, local: BankTxRecord): Boolean {
        val side = CashewNativeStore.getAssumedIds(context).mapNotNull { CashewNativeStore.getCachedTx(context, it) }
            .firstOrNull { BankInboxSync.isSamePayment(it, local) } ?: return false
        CashewNativeStore.setAssumed(context, side.id, false)
        return true
    }

    private fun askForAccounts(context: Context) {
        if (CashewNativeStore.claimNotice(context, "accounts")) BankTxNotificationHelper.showAccountsNotice(context)
    }

    private fun otherSideIsHidden(context: Context, tx: BankTxRecord): Boolean {
        val bank = ownBank(tx.gateway) ?: return false
        val time = BankInboxSync.parseTime(tx.transactionDate) ?: return false
        if (unpaired(context).none { it.id == tx.id }) return false
        return CashewNativeStore.takeHiddenNotification(context, if (bank == "mb") "vp" else "mb", time, HIDDEN_WINDOW_MS)
    }

    /** Adds the side nobody reported; from here on it is a payment like any other. */
    private fun assumeOtherSide(context: Context, tx: BankTxRecord): BankTxRecord {
        val type = if (tx.transferType == "out") "in" else "out"
        val category = CashewNativeStore.getCategories(context, type).first()
        val side = tx.copy(
            id = "${CashewNativeStore.LOCAL_PREFIX}${System.currentTimeMillis()}_other",
            gateway = otherOwnBank(tx.gateway),
            transferType = type,
            referenceCode = null,
            categoryName = category,
            suggestions = listOf(category),
            status = "active",
            updatedAt = CashewNativeStore.nowIsoUtc(),
            origin = "phone"
        )
        CashewNativeStore.cacheTx(context, side)
        CashewNativeStore.setAssumed(context, side.id, true)
        CashewNativeStore.claimNotification(context, side.id)
        CashewNativeStore.enqueuePendingUpdate(context, tx)
        CashewNativeStore.enqueuePendingUpdate(context, side)
        BankTxNotificationActionReceiver.notifyFlutterChanged(context)
        BankInboxSync.runAsync(context) { ok -> if (!ok) BankInboxSyncJobService.runWhenOnline(context) }
        return side
    }

    private fun pair(context: Context, tx: BankTxRecord, mate: BankTxRecord) {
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
            if (sideId in CashewNativeStore.getAssumedIds(context)) {
                // Nobody reported this side, so without the transfer it does not exist
                CashewNativeStore.setAssumed(context, sideId, false)
                BankTxDecisions.apply(context, sideId, ignored = true)
                BankTxNotificationHelper.cancel(context, sideId)
                continue
            }
            // Also counts the side that was left out automatically
            BankTxDecisions.apply(context, sideId, ignored = false)?.let {
                BankTxNotificationHelper.showChooser(context, it)
            }
        }
    }

    private fun findMate(context: Context, tx: BankTxRecord): BankTxRecord? {
        val bank = ownBank(tx.gateway) ?: return null
        val time = BankInboxSync.parseTime(tx.transactionDate) ?: return null
        val open = unpaired(context)
        if (open.none { it.id == tx.id }) return null
        return open
            .filter {
                it.transferType != tx.transferType && abs(it.amount - tx.amount) < 1.0 && ownBank(it.gateway) != bank
            }
            .mapNotNull { other -> BankInboxSync.parseTime(other.transactionDate)?.let { other to abs(it - time) } }
            .filter { it.second <= WINDOW_MS }
            .minByOrNull { it.second }?.first
    }

    /** Payments of the user's own banks that could still be one side of a transfer. */
    private fun unpaired(context: Context): List<BankTxRecord> {
        val taken = withTwins(context, CashewNativeStore.getTransferPairs(context).flatMap { it.toList() }) +
            CashewNativeStore.getNotTransferIds(context)
        return CashewNativeStore.getAllCachedTx(context).filter {
            it.id !in taken && !it.id.startsWith(CashewNativeStore.TEST_PREFIX) && !isLeftOut(it) &&
                ownBank(it.gateway) != null
        }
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
