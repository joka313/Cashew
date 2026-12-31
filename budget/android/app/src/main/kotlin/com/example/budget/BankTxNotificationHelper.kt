package com.budget.tracker_app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.text.SpannableString
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput

object BankTxNotificationHelper {
    const val CHANNEL_ID_HIGH = "cashew_bank_tx"

    private const val CHANNEL_ID_LIVE = "cashew_sepay_live"
    const val LIVE_NOTIFICATION_ID = 39999
    private const val ACCOUNTS_NOTICE_ID = 39998
    private const val HIDDEN_NOTICE_ID = 39997

    private const val OUTCOME_STAYS_MS = 10_000L
    private const val COLUMNS = 4
    private const val PAGE_SIZE = 2 * COLUMNS

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val highChannel = NotificationChannel(
            CHANNEL_ID_HIGH,
            "Bank transactions",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "New bank transactions, with icons to change the category"
            enableVibration(true)
        }
        val liveChannel = NotificationChannel(
            CHANNEL_ID_LIVE,
            "Watching SePay",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Stays visible while Cashew keeps checking SePay"
            setShowBadge(false)
        }
        manager.createNotificationChannel(liveChannel)
        manager.createNotificationChannel(highChannel)
        // Earlier versions moved a notification here once a category was chosen
        manager.deleteNotificationChannel("cashew_bank_tx_silent")
    }

    fun notificationIdFor(context: Context, txId: String): Int =
        40000 + (CashewNativeStore.notificationKey(context, txId).hashCode() and 0x0FFF)

    fun cancel(context: Context, txId: String) =
        NotificationManagerCompat.from(context).cancel(notificationIdFor(context, txId))

    /** A made-up payment, to try a notification style with. */
    fun showSample(context: Context, style: String) {
        val content = "Highlands Coffee"
        val guess = BankNotificationParser.predictLocalCategory(
            content, "out", CashewNativeStore.getCategories(context, "out")
        )
        val sample = BankTxRecord(
            id = "${CashewNativeStore.TEST_PREFIX}$style",
            gateway = "MBBank",
            transferType = "out",
            amount = 55000.0,
            title = "Highlands Coffee (test)",
            content = content,
            referenceCode = null,
            transactionDate = CashewNativeStore.nowVietnamDateTime(),
            categoryName = guess,
            status = "active",
            updatedAt = CashewNativeStore.nowIsoUtc(),
            suggestions = listOf(guess)
        )
        CashewNativeStore.cacheTx(context, sample)
        showNewTransaction(context, sample)
    }

    /** Announces a payment that was just added. */
    fun showNewTransaction(context: Context, tx: BankTxRecord, via: String? = null) {
        if (tx.status == "ignored") {
            showNewIgnored(context, tx, via)
        } else {
            showChooser(context, tx, isNew = true, via = via)
        }
    }

    /** One notification for both sides of a transfer; it takes the place of theirs. */
    fun showTransfer(context: Context, from: BankTxRecord, to: BankTxRecord) {
        ensureChannels(context)
        cancel(context, to.id)
        val text = "Recorded as a transfer between your accounts, not as spending or income"
        val undo = actionIntent(context, BankTxNotificationActionReceiver.ACTION_NOT_TRANSFER, from.id)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("${CashewNativeStore.formatVnd(from.amount)} moved from ${from.gateway} to ${to.gateway}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(Regex("""\d{2}:\d{2}""").find(from.transactionDate)?.value)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, "Not my own transfer", broadcast(context, "${from.id}:split", undo))
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            builder.setContentIntent(
                PendingIntent.getActivity(context, LIVE_NOTIFICATION_ID, it, PendingIntent.FLAG_IMMUTABLE)
            )
        }
        notifySafely(context, notificationIdFor(context, from.id), builder)
    }

    fun showAccountsNotice(context: Context) = showNotice(
        context, ACCOUNTS_NOTICE_ID, "Choose your VPBank account",
        "This looks like a transfer between MBBank and VPBank. Cashew can record it as one once each bank " +
            "has its own account in the bank notification settings.",
        context.packageManager.getLaunchIntentForPackage(context.packageName)
    )

    fun showHiddenNotice(context: Context, gateway: String) {
        val settings = Intent("android.settings.NOTIFICATION_SETTINGS")
            .takeIf { it.resolveActivity(context.packageManager) != null } ?: Intent(Settings.ACTION_SETTINGS)
        showNotice(
            context, HIDDEN_NOTICE_ID, "Couldn't read a $gateway notification",
            "Android hid its text because it looks like a code. If money moved, add it in Cashew. To let Cashew " +
                "read these, turn off Enhanced notifications in your phone's notification settings.",
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun showNotice(context: Context, id: Int, title: String, text: String, open: Intent?) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
        if (open != null) {
            builder.setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE))
        }
        notifySafely(context, id, builder)
    }

    /**
     * A payment the server left out by itself. It is announced like any other and stays until
     * dismissed; otherwise it looks as if Cashew never saw it.
     */
    private fun showNewIgnored(context: Context, tx: BankTxRecord, via: String?) {
        ensureChannels(context)
        val restore = actionIntent(context, BankTxNotificationActionReceiver.ACTION_RESTORE, tx.id)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setLargeIcon(CategoryBadge.draw(context, tx.categoryName, 48))
            .setContentTitle("${amountOf(tx)}, not counted")
            .setContentText("Looks like a transfer between your accounts")
            .setSubText(bankAndTime(tx, via))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "Count it", broadcast(context, "${tx.id}:restore", restore))
            .addAction(0, "Edit", quickEditIntent(context, tx.id))
            .setContentIntent(quickEditIntent(context, tx.id))
            .setAutoCancel(false)
        notifySafely(context, notificationIdFor(context, tx.id), builder)
    }

    /** Shows the transaction with the ways to change its category, in the style the user picked. */
    fun showChooser(
        context: Context,
        tx: BankTxRecord,
        page: Int = 0,
        message: String? = null,
        isNew: Boolean = false,
        via: String? = null
    ) {
        ensureChannels(context)
        val categories = orderedCategories(context, tx)
        val editIntent = quickEditIntent(context, tx.id)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setLargeIcon(CategoryBadge.draw(context, tx.categoryName, 48))
            .setContentTitle(headline(tx))
            .setContentText(message ?: tx.title)
            .setSubText(bankAndTime(tx, via))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(editIntent)
            .setAutoCancel(false)
            .setOnlyAlertOnce(!isNew)

        when (styleFor(context, tx)) {
            CashewNativeStore.STYLE_BUTTONS -> addQuickButtons(context, builder, tx, categories, message)
            CashewNativeStore.STYLE_REPLY -> addReply(context, builder, tx, categories, message)
            else -> useGrid(context, builder, tx, page, headline(tx), message ?: tx.title, message)
        }
        notifySafely(context, notificationIdFor(context, tx.id), builder)
    }

    /** Style "buttons": the two likeliest other categories, one tap each, and the full list. */
    private fun addQuickButtons(
        context: Context,
        builder: NotificationCompat.Builder,
        tx: BankTxRecord,
        categories: List<String>,
        message: String?
    ) {
        builder.setStyle(NotificationCompat.BigTextStyle().bigText(details(tx, message)))
        categories.filterNot { it.equals(tx.categoryName, ignoreCase = true) }.take(2)
            .forEachIndexed { i, name ->
                builder.addAction(0, name, selectIntent(context, tx.id, name, "button:$i"))
            }
        builder.addAction(0, "Other category", quickEditIntent(context, tx.id))
    }

    /** Style "reply": tap a suggested category under the notification, or type any category. */
    private fun addReply(
        context: Context,
        builder: NotificationCompat.Builder,
        tx: BankTxRecord,
        categories: List<String>,
        message: String?
    ) {
        val choices = categories.filterNot { it.equals(tx.categoryName, ignoreCase = true) }.take(3)
        val input = RemoteInput.Builder(BankTxNotificationActionReceiver.KEY_TYPED_CATEGORY)
            .setLabel("Category name, for example: dining")
            .setChoices(choices.toTypedArray())
            .build()
        // The system writes the typed text into this intent, so it has to be mutable
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val replyIntent = PendingIntent.getBroadcast(
            context,
            "${tx.id}:reply".hashCode(),
            actionIntent(context, BankTxNotificationActionReceiver.ACTION_TYPED_CATEGORY, tx.id),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable
        )
        builder
            .setStyle(NotificationCompat.BigTextStyle().bigText(details(tx, message)))
            .addAction(
                NotificationCompat.Action.Builder(0, "Change category", replyIntent)
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .build()
            )
            .addAction(0, "Don't count", ignoreIntent(context, tx.id))
    }

    private fun useGrid(
        context: Context,
        builder: NotificationCompat.Builder,
        tx: BankTxRecord,
        page: Int,
        title: String,
        text: String,
        message: String?
    ) {
        val collapsed = RemoteViews(context.packageName, R.layout.notification_bank_tx_collapsed)
        collapsed.setTextViewText(R.id.notif_headline, title)
        collapsed.setTextViewText(R.id.notif_text, text)
        collapsed.setImageViewBitmap(R.id.notif_category_icon, CategoryBadge.draw(context, tx.categoryName, 38))
        builder
            .setLargeIcon(null as Bitmap?)
            .setCustomContentView(collapsed)
            .setCustomBigContentView(buildGrid(context, tx, orderedCategories(context, tx), page, message))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
    }

    /**
     * Style "grid": two rows of round icons at a time inside the expanded notification. After the
     * categories come "Don't count" and "Edit name".
     */
    private fun buildGrid(
        context: Context,
        tx: BankTxRecord,
        categories: List<String>,
        page: Int,
        message: String?
    ): RemoteViews {
        val ignored = tx.status == "ignored"
        val cells = categories.mapIndexed { i, name ->
            val selected = !ignored && name.equals(tx.categoryName, ignoreCase = true)
            Cell(name, selected, selectIntent(context, tx.id, name, "cell:$i")) {
                CategoryBadge.draw(context, name, 44, selected)
            }
        } + Cell("Don't count", ignored, ignoreIntent(context, tx.id)) {
            CategoryBadge.drawSymbol(context, R.drawable.notification_not_counted, 44, ignored)
        } + Cell("Edit name", false, quickEditIntent(context, tx.id)) {
            CategoryBadge.drawSymbol(context, R.drawable.notification_edit, 44)
        }
        val pages = (cells.size + PAGE_SIZE - 1) / PAGE_SIZE
        val current = page.coerceIn(0, pages - 1)
        val shown = cells.drop(current * PAGE_SIZE).take(PAGE_SIZE)

        val views = RemoteViews(context.packageName, R.layout.notification_bank_tx_expanded)
        views.setTextViewText(R.id.notif_amount, amountOf(tx))
        views.setTextViewText(R.id.notif_title, message ?: tx.title)
        fillRow(context, views, R.id.notif_row_1, shown.take(COLUMNS))
        fillRow(context, views, R.id.notif_row_2, shown.drop(COLUMNS))
        // Keeps the notification the same height on a page that is not full
        views.setViewVisibility(R.id.notif_row_2, if (cells.size > COLUMNS) View.VISIBLE else View.GONE)

        views.setViewVisibility(R.id.notif_pager, if (pages > 1) View.VISIBLE else View.GONE)
        if (pages > 1) {
            views.setImageViewBitmap(R.id.notif_dots, CategoryBadge.drawPageDots(context, current, pages))
            views.setContentDescription(R.id.notif_dots, "Page ${current + 1} of $pages")
            linkPage(context, views, R.id.btn_prev, tx.id, (current - 1).takeIf { it >= 0 })
            linkPage(context, views, R.id.btn_next, tx.id, (current + 1).takeIf { it < pages })
        }
        return views
    }

    private class Cell(
        val label: String,
        val selected: Boolean,
        val onTap: PendingIntent,
        val icon: () -> Bitmap
    )

    private fun fillRow(context: Context, views: RemoteViews, row: Int, cells: List<Cell>) {
        views.removeAllViews(row)
        for (i in 0 until COLUMNS) {
            val view = RemoteViews(context.packageName, R.layout.notification_bank_tx_cell)
            val cell = cells.getOrNull(i)
            if (cell == null) {
                view.setViewVisibility(R.id.cell, View.INVISIBLE)
            } else {
                view.setImageViewBitmap(R.id.cell_icon, cell.icon())
                view.setTextViewText(R.id.cell_label, if (cell.selected) bold(cell.label) else cell.label)
                view.setContentDescription(R.id.cell, if (cell.selected) "${cell.label}, selected" else cell.label)
                view.setOnClickPendingIntent(R.id.cell, cell.onTap)
            }
            views.addView(row, view)
        }
    }

    private fun bold(text: String): CharSequence =
        SpannableString(text).apply { setSpan(StyleSpan(Typeface.BOLD), 0, length, 0) }

    /** An arrow with nowhere to go is faded, and tapping it does nothing. */
    private fun linkPage(context: Context, views: RemoteViews, button: Int, txId: String, page: Int?) {
        views.setInt(button, "setImageAlpha", if (page == null) 90 else 255)
        val target = actionIntent(context, BankTxNotificationActionReceiver.ACTION_PAGE, txId)
            .putExtra(BankTxNotificationActionReceiver.EXTRA_PAGE, page ?: if (button == R.id.btn_prev) 0 else Int.MAX_VALUE)
        views.setOnClickPendingIntent(button, broadcast(context, "$txId:page:$button", target))
    }

    fun showConfirmed(context: Context, tx: BankTxRecord, changedCategory: Boolean = true) {
        val reopen = actionIntent(context, BankTxNotificationActionReceiver.ACTION_REOPEN, tx.id)
        showOutcome(
            context, tx,
            title = headline(tx),
            message = if (changedCategory) "Category changed" else "Saved",
            actionLabel = "Choose again",
            actionIntent = broadcast(context, "${tx.id}:reopen", reopen)
        )
    }

    fun showIgnored(context: Context, tx: BankTxRecord) {
        val restore = actionIntent(context, BankTxNotificationActionReceiver.ACTION_RESTORE, tx.id)
        showOutcome(
            context, tx,
            title = "${amountOf(tx)}, not counted",
            message = "Left out of spending and income",
            actionLabel = "Count it",
            actionIntent = broadcast(context, "${tx.id}:restore", restore)
        )
    }

    /** Takes the place of the notification, without a sound, and leaves by itself. */
    private fun showOutcome(
        context: Context,
        tx: BankTxRecord,
        title: String,
        message: String,
        actionLabel: String,
        actionIntent: PendingIntent
    ) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setLargeIcon(CategoryBadge.draw(context, tx.categoryName, 48))
            .setContentTitle(title)
            .setContentText("$message, ${tx.title}")
            .setSubText(bankAndTime(tx, null))
            .setContentIntent(quickEditIntent(context, tx.id))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(OUTCOME_STAYS_MS)
        if (styleFor(context, tx) == CashewNativeStore.STYLE_GRID) {
            // The icons stay where they are, so a wrong tap is corrected with another tap
            useGrid(context, builder, tx, 0, title, "$message, ${tx.title}", message)
        } else {
            builder
                .addAction(0, actionLabel, actionIntent)
                .addAction(0, "Edit name", quickEditIntent(context, tx.id))
        }
        notifySafely(context, notificationIdFor(context, tx.id), builder)
    }

    fun buildLiveNotification(context: Context): Notification {
        ensureChannels(context)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        return NotificationCompat.Builder(context, CHANNEL_ID_LIVE)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("Watching SePay")
            .setContentText("Cashew will tell you about new transactions")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setShowWhen(false)
            .apply {
                if (open != null) {
                    setContentIntent(
                        PendingIntent.getActivity(context, LIVE_NOTIFICATION_ID, open, PendingIntent.FLAG_IMMUTABLE)
                    )
                }
            }
            .build()
    }

    private fun orderedCategories(context: Context, tx: BankTxRecord): List<String> {
        // The phone's own list is current; the one saved with the transaction may be older
        val own = CashewNativeStore.getCategories(context, tx.transferType)
        return CashewNativeStore.normalizeCategories(own, tx.categoryName, tx.suggestions)
    }

    /** Test notifications name their style in the id, so all three can be compared at once. */
    private fun styleFor(context: Context, tx: BankTxRecord): String =
        if (tx.id.startsWith(CashewNativeStore.TEST_PREFIX)) {
            tx.id.removePrefix(CashewNativeStore.TEST_PREFIX)
        } else {
            CashewNativeStore.getStyle(context)
        }

    /** The payment is already recorded under this category; nothing has to be confirmed. */
    private fun headline(tx: BankTxRecord): String = "${amountOf(tx)} in ${tx.categoryName}"

    fun amountOf(tx: BankTxRecord): String =
        (if (tx.transferType == "in") "+" else "−") + CashewNativeStore.formatVnd(tx.amount)

    private fun details(tx: BankTxRecord, message: String?): String =
        listOfNotNull(message, tx.title).joinToString("\n")

    private fun bankAndTime(tx: BankTxRecord, via: String?): String {
        val time = Regex("""\d{2}:\d{2}""").find(tx.transactionDate)?.value
        return listOfNotNull(tx.gateway, time, via).joinToString(" ")
    }

    private fun actionIntent(context: Context, action: String, txId: String): Intent =
        Intent(context, BankTxNotificationActionReceiver::class.java)
            .setAction(action)
            .putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, txId)

    private fun selectIntent(context: Context, txId: String, category: String, slot: String): PendingIntent {
        val intent = actionIntent(context, BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY, txId)
            .putExtra(BankTxNotificationActionReceiver.EXTRA_CATEGORY, category)
        return broadcast(context, "$txId:$slot", intent)
    }

    private fun ignoreIntent(context: Context, txId: String): PendingIntent =
        broadcast(
            context,
            "$txId:ignore",
            actionIntent(context, BankTxNotificationActionReceiver.ACTION_IGNORE, txId)
        )

    private fun broadcast(context: Context, key: String, intent: Intent): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun quickEditIntent(context: Context, txId: String): PendingIntent {
        val intent = Intent(context, BankTxQuickEditActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, txId)
        }
        return PendingIntent.getActivity(
            context,
            "$txId:edit".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notifySafely(context: Context, id: Int, builder: NotificationCompat.Builder) {
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet on Android 13+
        }
    }
}
