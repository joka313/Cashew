package com.budget.tracker_app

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
import androidx.core.content.ContextCompat

object BankTxNotificationHelper {
    const val CHANNEL_ID_HIGH = "cashew_bank_tx"
    const val CHANNEL_ID_SILENT = "cashew_bank_tx_silent"

    private const val PAGE_SIZE = 6

    private val CHIP_IDS = intArrayOf(
        R.id.btn_cat_0,
        R.id.btn_cat_1,
        R.id.btn_cat_2,
        R.id.btn_cat_3,
        R.id.btn_cat_4,
        R.id.btn_cat_5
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
        manager.createNotificationChannel(highChannel)
        manager.createNotificationChannel(silentChannel)
    }

    fun notificationIdFor(txId: String): Int = 40000 + (txId.hashCode() and 0x0FFF)

    fun showInteractiveNotification(
        context: Context,
        tx: BankTxRecord,
        page: Int = 0,
        statusBanner: String? = null,
        silent: Boolean = false
    ) {
        ensureChannels(context)
        if (tx.status == "ignored") {
            showIgnoredNotification(context, tx, autoIgnored = silent)
            return
        }

        val isIncome = tx.transferType == "in"
        val sign = if (isIncome) "+" else "-"
        val amountFormatted = "$sign${CashewNativeStore.formatVnd(tx.amount)}"
        val iconPrefix = if (isIncome) "💚" else "💸"

        val orderedCategories = CashewNativeStore.normalizeCategories(
            tx.categories.ifEmpty { CashewNativeStore.getCategories(context, tx.transferType) },
            tx.categoryName,
            tx.suggestions
        )
        val totalPages = ((orderedCategories.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val safePage = page.coerceIn(0, totalPages - 1)
        val startIdx = safePage * PAGE_SIZE
        val slice = orderedCategories.drop(startIdx).take(PAGE_SIZE)

        val expanded = RemoteViews(context.packageName, R.layout.notification_bank_tx_expanded)
        val amountColor = ContextCompat.getColor(
            context,
            if (isIncome) R.color.cashew_income_green else R.color.cashew_expense_red
        )
        val chipTextNormal = ContextCompat.getColor(context, R.color.cashew_notif_chip_text)
        val chipTextSelected = ContextCompat.getColor(context, R.color.cashew_notif_chip_selected_text)

        expanded.setTextViewText(R.id.notif_amount, amountFormatted)
        expanded.setTextColor(R.id.notif_amount, amountColor)
        expanded.setTextViewText(R.id.notif_category_badge, tx.categoryName)
        expanded.setTextViewText(R.id.notif_meta, formatMeta(tx))
        expanded.setTextViewText(R.id.notif_title, tx.title)
        expanded.setTextViewText(
            R.id.notif_status,
            statusBanner ?: "Kéo xuống chọn loại · nhấn để sửa nhanh"
        )

        expanded.setViewVisibility(R.id.notif_row_1, View.VISIBLE)
        expanded.setViewVisibility(R.id.notif_row_2, if (slice.size > 3) View.VISIBLE else View.GONE)

        for (i in 0 until PAGE_SIZE) {
            val viewId = CHIP_IDS[i]
            if (i < slice.size) {
                val categoryName = slice[i]
                val isSelected = categoryName.equals(tx.categoryName, ignoreCase = true)
                expanded.setViewVisibility(viewId, View.VISIBLE)
                expanded.setTextViewText(viewId, if (isSelected) "✓ $categoryName" else categoryName)
                expanded.setInt(
                    viewId,
                    "setBackgroundResource",
                    if (isSelected) R.drawable.notification_chip_selected else R.drawable.notification_chip_normal
                )
                expanded.setTextColor(viewId, if (isSelected) chipTextSelected else chipTextNormal)
                val catIntent = Intent(context, BankTxNotificationActionReceiver::class.java).apply {
                    action = BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY
                    putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, tx.id)
                    putExtra(BankTxNotificationActionReceiver.EXTRA_CATEGORY, categoryName)
                }
                expanded.setOnClickPendingIntent(
                    viewId,
                    buildBroadcastPi(context, "${tx.id}:cat:$safePage:$i", catIntent)
                )
            } else {
                expanded.setViewVisibility(viewId, View.INVISIBLE)
            }
        }

        // Ignore button
        val ignoreIntent = Intent(context, BankTxNotificationActionReceiver::class.java).apply {
            action = BankTxNotificationActionReceiver.ACTION_IGNORE
            putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, tx.id)
        }
        expanded.setOnClickPendingIntent(
            R.id.btn_ignore,
            buildBroadcastPi(context, "${tx.id}:ignore", ignoreIntent)
        )

        // Page toggle button (Next / Back)
        if (totalPages > 1) {
            val nextPage = (safePage + 1) % totalPages
            val pageLabel = if (safePage == totalPages - 1) "◂ Quay lại" else "Khác (${orderedCategories.size - (startIdx + slice.size)})"
            expanded.setViewVisibility(R.id.btn_page, View.VISIBLE)
            expanded.setTextViewText(R.id.btn_page, pageLabel)
            val pageIntent = Intent(context, BankTxNotificationActionReceiver::class.java).apply {
                action = BankTxNotificationActionReceiver.ACTION_PAGE
                putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, tx.id)
                putExtra(BankTxNotificationActionReceiver.EXTRA_PAGE, nextPage)
            }
            expanded.setOnClickPendingIntent(
                R.id.btn_page,
                buildBroadcastPi(context, "${tx.id}:page:$nextPage", pageIntent)
            )
        } else {
            expanded.setViewVisibility(R.id.btn_page, View.GONE)
        }

        // Quick edit activity button
        val editPi = buildQuickEditPi(context, tx.id)
        expanded.setOnClickPendingIntent(R.id.btn_edit, editPi)

        val channelId = if (silent) CHANNEL_ID_SILENT else CHANNEL_ID_HIGH
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("$iconPrefix $amountFormatted · ${tx.title}")
            .setContentText("🏷 ${tx.categoryName} · ${tx.gateway} · Kéo xuống chọn loại")
            .setCustomBigContentView(expanded)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setPriority(if (silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(editPi)
            .setAutoCancel(false)
            .setOnlyAlertOnce(silent || statusBanner != null)

        notifySafely(context, notificationIdFor(tx.id), builder)
    }

    fun showConfirmedNotification(
        context: Context,
        tx: BankTxRecord,
        statusMessage: String
    ) {
        ensureChannels(context)
        val isIncome = tx.transferType == "in"
        val sign = if (isIncome) "+" else "-"
        val amountFormatted = "$sign${CashewNativeStore.formatVnd(tx.amount)}"

        val reopenIntent = Intent(context, BankTxNotificationActionReceiver::class.java).apply {
            action = BankTxNotificationActionReceiver.ACTION_REOPEN
            putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, tx.id)
        }
        val reopenPi = buildBroadcastPi(context, "${tx.id}:reopen", reopenIntent)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SILENT)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("✅ $amountFormatted · ${tx.title} → ${tx.categoryName}")
            .setContentText(statusMessage)
            .addAction(0, "↩️ Đổi lại", reopenPi)
            .addAction(0, "✏️ Sửa tên", buildQuickEditPi(context, tx.id))
            .setContentIntent(buildQuickEditPi(context, tx.id))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(8_000L)

        notifySafely(context, notificationIdFor(tx.id), builder)
    }

    fun showIgnoredNotification(
        context: Context,
        tx: BankTxRecord,
        autoIgnored: Boolean = false
    ) {
        ensureChannels(context)
        val sign = if (tx.transferType == "in") "+" else "-"
        val amountFormatted = "$sign${CashewNativeStore.formatVnd(tx.amount)}"

        val restoreIntent = Intent(context, BankTxNotificationActionReceiver::class.java).apply {
            action = BankTxNotificationActionReceiver.ACTION_RESTORE
            putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, tx.id)
        }
        val restorePi = buildBroadcastPi(context, "${tx.id}:restore", restoreIntent)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SILENT)
            .setSmallIcon(R.drawable.notification_icon_android2)
            .setContentTitle("🚫 Đã bỏ qua $amountFormatted · ${tx.title}")
            .setContentText(
                if (autoIgnored) "Tự động bỏ qua (chuyển nội bộ) · ${tx.gateway}"
                else "Không tính vào chi tiêu · ${tx.gateway}"
            )
            .addAction(0, "↩️ Khôi phục", restorePi)
            .addAction(0, "✏️ Sửa", buildQuickEditPi(context, tx.id))
            .setContentIntent(buildQuickEditPi(context, tx.id))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(10_000L)

        notifySafely(context, notificationIdFor(tx.id), builder)
    }

    private fun formatMeta(tx: BankTxRecord): String {
        val timePart = Regex("""(\d{2}:\d{2})""").find(tx.transactionDate)?.value
        return if (timePart != null) "${tx.gateway} · $timePart" else tx.gateway
    }

    private fun buildBroadcastPi(context: Context, key: String, intent: Intent): PendingIntent {
        return PendingIntent.getBroadcast(
            context,
            key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildQuickEditPi(context: Context, txId: String): PendingIntent {
        val intent = Intent(context, BankTxQuickEditActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, txId)
        }
        return PendingIntent.getActivity(
            context,
            "${txId}:edit".hashCode(),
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
