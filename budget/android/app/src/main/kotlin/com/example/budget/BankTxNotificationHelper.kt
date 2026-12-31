package com.budget.tracker_app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

object BankTxNotificationHelper {
    const val CHANNEL_ID_HIGH = "cashew_bank_tx"
    const val CHANNEL_ID_SILENT = "cashew_bank_tx_silent"

    private const val CHANNEL_ID_LIVE = "cashew_sepay_live"
    const val LIVE_NOTIFICATION_ID = 39999

    private const val PAGE_SIZE = 6

    private val CHIP_IDS = intArrayOf(
        R.id.notif_chip_0, R.id.notif_chip_1, R.id.notif_chip_2,
        R.id.notif_chip_3, R.id.notif_chip_4, R.id.notif_chip_5
    )
    private val CHIP_ICON_IDS = intArrayOf(
        R.id.notif_chip_icon_0, R.id.notif_chip_icon_1, R.id.notif_chip_icon_2,
        R.id.notif_chip_icon_3, R.id.notif_chip_icon_4, R.id.notif_chip_icon_5
    )
    private val CHIP_LABEL_IDS = intArrayOf(
        R.id.notif_chip_label_0, R.id.notif_chip_label_1, R.id.notif_chip_label_2,
        R.id.notif_chip_label_3, R.id.notif_chip_label_4, R.id.notif_chip_label_5
    )

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val highChannel = NotificationChannel(
            CHANNEL_ID_HIGH,
            "Giao dịch ngân hàng",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo biến động số dư với nút chọn danh mục khi kéo xuống"
            enableVibration(true)
        }
        val silentChannel = NotificationChannel(
            CHANNEL_ID_SILENT,
            "Giao dịch nội bộ / tự bỏ qua",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Thông báo nhẹ cho các giao dịch nội bộ tự bỏ qua"
        }
        val liveChannel = NotificationChannel(
            CHANNEL_ID_LIVE,
            "Đang theo dõi SePay",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Dòng thông báo cố định khi Cashew kiểm tra SePay liên tục"
            setShowBadge(false)
        }
        manager.createNotificationChannel(liveChannel)
        manager.createNotificationChannel(highChannel)
        manager.createNotificationChannel(silentChannel)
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
            title = "Highlands Coffee (thử)",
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
        val text = "Ghi là chuyển giữa hai tài khoản, không tính vào thu chi"
        val undo = actionIntent(context, BankTxNotificationActionReceiver.ACTION_NOT_TRANSFER, from.id)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("Chuyển ${CashewNativeStore.formatVnd(from.amount)} từ ${from.gateway} sang ${to.gateway}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(Regex("""\d{2}:\d{2}""").find(from.transactionDate)?.value)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, "Không phải chuyển nội bộ", broadcast(context, "${from.id}:split", undo))
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            builder.setContentIntent(
                PendingIntent.getActivity(context, LIVE_NOTIFICATION_ID, it, PendingIntent.FLAG_IMMUTABLE)
            )
        }
        notifySafely(context, notificationIdFor(context, from.id), builder)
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
            .setContentTitle("Giao dịch mới: ${amountOf(tx)}")
            .setContentText("Chuyển nội bộ, không tính vào thu chi")
            .setSubText(bankAndTime(tx, via))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "Vẫn tính", broadcast(context, "${tx.id}:restore", restore))
            .addAction(0, "Sửa", quickEditIntent(context, tx.id))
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
        val heading = if (isNew) "Giao dịch mới: ${amountOf(tx)}" else amountOf(tx)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HIGH)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setLargeIcon(CategoryBadge.draw(context, tx.categoryName, 48))
            .setContentTitle(heading)
            .setContentText(message ?: "${tx.categoryName}, ${tx.title}")
            .setSubText(bankAndTime(tx, via))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(editIntent)
            .setAutoCancel(false)
            .setOnlyAlertOnce(!isNew)

        when (styleFor(context, tx)) {
            CashewNativeStore.STYLE_BUTTONS -> addQuickButtons(context, builder, tx, categories, message)
            CashewNativeStore.STYLE_REPLY -> addReply(context, builder, tx, categories, message)
            else -> builder
                .setCustomBigContentView(buildGrid(context, tx, categories, page, heading, message))
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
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
        builder.addAction(0, "Danh mục khác", quickEditIntent(context, tx.id))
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
            .setLabel("Tên danh mục, ví dụ: ăn uống")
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
                NotificationCompat.Action.Builder(0, "Đổi danh mục", replyIntent)
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .build()
            )
            .addAction(0, "Bỏ qua", ignoreIntent(context, tx.id))
    }

    /** Style "grid": six categories at a time inside the expanded notification. */
    private fun buildGrid(
        context: Context,
        tx: BankTxRecord,
        categories: List<String>,
        page: Int,
        heading: String,
        message: String?
    ): RemoteViews {
        val totalPages = ((categories.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val safePage = page.coerceIn(0, totalPages - 1)
        val slice = categories.drop(safePage * PAGE_SIZE).take(PAGE_SIZE)
        val views = RemoteViews(context.packageName, R.layout.notification_bank_tx_expanded)

        views.setTextViewText(R.id.notif_amount, heading)
        views.setTextColor(R.id.notif_amount, ContextCompat.getColor(context, amountColor(tx)))
        views.setTextViewText(R.id.notif_title, message ?: "${tx.categoryName}, ${tx.title}")
        views.setViewVisibility(R.id.notif_row_2, if (slice.size > 3) View.VISIBLE else View.GONE)

        for (i in 0 until PAGE_SIZE) {
            val name = slice.getOrNull(i)
            if (name == null) {
                views.setViewVisibility(CHIP_IDS[i], View.INVISIBLE)
                continue
            }
            val selected = name.equals(tx.categoryName, ignoreCase = true)
            views.setViewVisibility(CHIP_IDS[i], View.VISIBLE)
            views.setInt(
                CHIP_IDS[i],
                "setBackgroundResource",
                if (selected) R.drawable.notification_chip_selected else R.drawable.notification_chip_normal
            )
            views.setContentDescription(CHIP_IDS[i], if (selected) "$name, đang chọn" else name)
            views.setImageViewBitmap(CHIP_ICON_IDS[i], CategoryBadge.draw(context, name, 20))
            views.setTextViewText(CHIP_LABEL_IDS[i], name)
            views.setTextColor(
                CHIP_LABEL_IDS[i],
                ContextCompat.getColor(
                    context,
                    if (selected) R.color.cashew_notif_chip_selected_text else R.color.cashew_notif_chip_text
                )
            )
            views.setOnClickPendingIntent(CHIP_IDS[i], selectIntent(context, tx.id, name, "chip:$i"))
        }

        views.setOnClickPendingIntent(R.id.btn_ignore, ignoreIntent(context, tx.id))
        views.setOnClickPendingIntent(R.id.btn_edit, quickEditIntent(context, tx.id))
        if (totalPages > 1) {
            views.setViewVisibility(R.id.btn_page, View.VISIBLE)
            views.setTextViewText(R.id.btn_page, "Trang ${safePage + 1}/$totalPages, xem tiếp")
            val next = actionIntent(context, BankTxNotificationActionReceiver.ACTION_PAGE, tx.id)
                .putExtra(BankTxNotificationActionReceiver.EXTRA_PAGE, (safePage + 1) % totalPages)
            views.setOnClickPendingIntent(R.id.btn_page, broadcast(context, "${tx.id}:page", next))
        } else {
            views.setViewVisibility(R.id.btn_page, View.INVISIBLE)
        }
        return views
    }

    fun showConfirmed(context: Context, tx: BankTxRecord) {
        val reopen = actionIntent(context, BankTxNotificationActionReceiver.ACTION_REOPEN, tx.id)
        showOutcome(
            context, tx,
            title = "Đã lưu vào ${tx.categoryName}",
            text = "${amountOf(tx)}, ${tx.title}",
            actionLabel = "Chọn lại",
            actionIntent = broadcast(context, "${tx.id}:reopen", reopen)
        )
    }

    fun showIgnored(context: Context, tx: BankTxRecord) {
        val restore = actionIntent(context, BankTxNotificationActionReceiver.ACTION_RESTORE, tx.id)
        showOutcome(
            context, tx,
            title = "Đã bỏ qua ${amountOf(tx)}",
            text = "Không tính vào thu chi: ${tx.title}",
            actionLabel = "Khôi phục",
            actionIntent = broadcast(context, "${tx.id}:restore", restore)
        )
    }

    private fun showOutcome(
        context: Context,
        tx: BankTxRecord,
        title: String,
        text: String,
        actionLabel: String,
        actionIntent: PendingIntent
    ) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SILENT)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setLargeIcon(CategoryBadge.draw(context, tx.categoryName, 48))
            .setContentTitle(title)
            .setContentText(text)
            .addAction(0, actionLabel, actionIntent)
            .addAction(0, "Sửa tên", quickEditIntent(context, tx.id))
            .setContentIntent(quickEditIntent(context, tx.id))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(10_000L)
        notifySafely(context, notificationIdFor(context, tx.id), builder)
    }

    fun buildLiveNotification(context: Context): Notification {
        ensureChannels(context)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        return NotificationCompat.Builder(context, CHANNEL_ID_LIVE)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("Đang theo dõi SePay")
            .setContentText("Cashew sẽ báo khi có giao dịch mới")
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

    private fun amountOf(tx: BankTxRecord): String =
        (if (tx.transferType == "in") "+" else "-") + CashewNativeStore.formatVnd(tx.amount)

    private fun amountColor(tx: BankTxRecord): Int =
        if (tx.transferType == "in") R.color.cashew_income_green else R.color.cashew_expense_red

    private fun details(tx: BankTxRecord, message: String?): String =
        listOfNotNull(message, "Danh mục: ${tx.categoryName}", tx.title).joinToString("\n")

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
