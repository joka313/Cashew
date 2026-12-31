package com.budget.tracker_app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import es.antonborri.home_widget.HomeWidgetLaunchIntent
import es.antonborri.home_widget.HomeWidgetProvider
import org.json.JSONArray

class RecentTransactionsWidgetProvider : HomeWidgetProvider() {
    companion object {
        private val ROW_IDS = intArrayOf(R.id.tx_row_0, R.id.tx_row_1, R.id.tx_row_2, R.id.tx_row_3)
        private val NAME_IDS = intArrayOf(R.id.tx_name_0, R.id.tx_name_1, R.id.tx_name_2, R.id.tx_name_3)
        private val SUB_IDS = intArrayOf(R.id.tx_sub_0, R.id.tx_sub_1, R.id.tx_sub_2, R.id.tx_sub_3)
        private val AMT_IDS = intArrayOf(R.id.tx_amt_0, R.id.tx_amt_1, R.id.tx_amt_2, R.id.tx_amt_3)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray, widgetData: SharedPreferences) {
        val hideAmounts = widgetData.getString("widgetHideAmounts", "false") == "true"
        val rawJson = widgetData.getString("recentTransactionsJson", "[]") ?: "[]"
        val title = widgetData.getString("recentTxWidgetTitle", null) ?: "Giao dịch gần đây"
        val expenseColor = ContextCompat.getColor(context, R.color.cashew_expense_red)
        val incomeColor = ContextCompat.getColor(context, R.color.cashew_income_green)

        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.recent_transactions_widget_layout)
            views.setTextViewText(R.id.recent_title, title)

            var textColor = Color.parseColor("#1A222E")
            var mutedColor = Color.parseColor("#5A6475")
            try {
                val bgHex = widgetData.getString("widgetColorBackground", null) ?: "#FFFFFF"
                views.setInt(R.id.widget_background, "setColorFilter", Color.parseColor(bgHex))
            } catch (_: Exception) {
            }
            try {
                val alpha = Integer.parseInt(widgetData.getString("widgetAlpha", null) ?: "255")
                views.setInt(R.id.widget_background, "setImageAlpha", alpha)
            } catch (_: Exception) {
            }
            try {
                textColor = Color.parseColor(widgetData.getString("widgetColorText", null) ?: "#1A222E")
                mutedColor = Color.argb(190, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                views.setInt(R.id.recent_title, "setTextColor", textColor)
                views.setInt(R.id.plus_button, "setColorFilter", textColor)
            } catch (_: Exception) {
            }

            val items = try {
                JSONArray(rawJson)
            } catch (_: Exception) {
                JSONArray()
            }

            if (items.length() == 0) {
                views.setViewVisibility(R.id.recent_empty, View.VISIBLE)
                ROW_IDS.forEach { views.setViewVisibility(it, View.GONE) }
            } else {
                views.setViewVisibility(R.id.recent_empty, View.GONE)
                for (i in ROW_IDS.indices) {
                    if (i < items.length()) {
                        val obj = items.optJSONObject(i)
                        if (obj == null) {
                            views.setViewVisibility(ROW_IDS[i], View.GONE)
                            continue
                        }
                        val txPk = obj.optString("txPk", "")
                        val name = obj.optString("name", "Giao dịch")
                        val sub = obj.optString("subtitle", "")
                        val amt = obj.optString("amountFormatted", "0₫")
                        val isIncome = obj.optBoolean("isIncome", false)

                        views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
                        views.setTextViewText(NAME_IDS[i], name)
                        views.setTextViewText(SUB_IDS[i], sub)
                        views.setTextViewText(AMT_IDS[i], if (hideAmounts) "••••" else amt)
                        views.setInt(NAME_IDS[i], "setTextColor", textColor)
                        views.setInt(SUB_IDS[i], "setTextColor", mutedColor)
                        views.setInt(AMT_IDS[i], "setTextColor", if (isIncome) incomeColor else expenseColor)

                        try {
                            val uri = Uri.parse("transactionWidget?txPk=${Uri.encode(txPk)}")
                            views.setOnClickPendingIntent(
                                ROW_IDS[i],
                                HomeWidgetLaunchIntent.getActivity(context, CashewActivity::class.java, uri)
                            )
                        } catch (_: Exception) {
                        }
                    } else {
                        views.setViewVisibility(ROW_IDS[i], View.GONE)
                    }
                }
            }

            try {
                views.setOnClickPendingIntent(
                    R.id.recent_header,
                    HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("recentTransactionsWidget")
                    )
                )
                views.setOnClickPendingIntent(
                    R.id.plus_button,
                    HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("addTransactionWidget")
                    )
                )
            } catch (_: Exception) {
            }

            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
