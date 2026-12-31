package com.budget.tracker_app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

class BankTxNotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SELECT_CATEGORY = "com.budget.tracker_app.NOTIF_SELECT_CATEGORY"
        const val ACTION_PAGE = "com.budget.tracker_app.NOTIF_PAGE"
        const val ACTION_IGNORE = "com.budget.tracker_app.NOTIF_IGNORE"
        const val ACTION_RESTORE = "com.budget.tracker_app.NOTIF_RESTORE"
        const val ACTION_REOPEN = "com.budget.tracker_app.NOTIF_REOPEN"

        const val ACTION_NOT_TRANSFER = "com.budget.tracker_app.NOTIF_NOT_TRANSFER"
        const val ACTION_TYPED_CATEGORY = "com.budget.tracker_app.NOTIF_TYPED_CATEGORY"

        const val KEY_TYPED_CATEGORY = "typed_category"
        const val EXTRA_TX_ID = "tx_id"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_PAGE = "page"

        fun notifyFlutterChanged(context: Context) {
            val intent = Intent(CashewNativeStore.ACTION_BANK_TX_CHANGED).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val txId = intent.getStringExtra(EXTRA_TX_ID) ?: return
        val tx = CashewNativeStore.getCachedTx(context, txId) ?: return

        when (intent.action) {
            ACTION_PAGE ->
                BankTxNotificationHelper.showChooser(context, tx, page = intent.getIntExtra(EXTRA_PAGE, 0))

            ACTION_NOT_TRANSFER -> BankTransfers.split(context, tx.id)

            ACTION_REOPEN -> BankTxNotificationHelper.showChooser(context, tx)

            ACTION_SELECT_CATEGORY -> {
                val category = intent.getStringExtra(EXTRA_CATEGORY)?.trim().orEmpty()
                if (category.isNotEmpty()) saveCategory(context, tx, category)
            }

            ACTION_TYPED_CATEGORY -> {
                val typed = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_TYPED_CATEGORY)?.toString().orEmpty()
                val category = BankNotificationParser.matchTypedCategory(
                    typed,
                    CashewNativeStore.getCategories(context, tx.transferType)
                )
                if (category != null) {
                    saveCategory(context, tx, category)
                } else {
                    BankTxNotificationHelper.showChooser(
                        context,
                        tx,
                        message = "No category \"${typed.trim().take(30)}\". Type again, or tap to see all."
                    )
                }
            }

            ACTION_IGNORE -> decide(context, txId, ignored = true) {
                BankTxNotificationHelper.showIgnored(context, it)
            }

            ACTION_RESTORE -> decide(context, txId, ignored = false) {
                BankTxNotificationHelper.showChooser(context, it, message = "Counted again")
            }
        }
    }

    private fun saveCategory(context: Context, tx: BankTxRecord, category: String) =
        decide(context, tx.id, ignored = false, category = category) {
            BankTxNotificationHelper.showConfirmed(context, it, changedCategory = it.categoryName != tx.categoryName)
        }

    private fun decide(
        context: Context,
        txId: String,
        ignored: Boolean,
        category: String? = null,
        show: (BankTxRecord) -> Unit
    ) {
        // Keeps the process alive while the choice is sent
        val pending: PendingResult? = goAsync()
        BankTxDecisions.apply(context, txId, ignored, category) { pending?.finish() }?.let(show)
    }
}
