package com.budget.tracker_app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import es.antonborri.home_widget.HomeWidgetLaunchIntent
import es.antonborri.home_widget.HomeWidgetProvider
import org.json.JSONObject

class SpendingSummaryWidgetProvider : HomeWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray, widgetData: SharedPreferences) {
        val hideAmounts = widgetData.getString("widgetHideAmounts", "false") == "true"
        val showTxCount = widgetData.getString("widgetShowTxCount", "true") != "false"
        val rawJson = widgetData.getString("spendingSummaryJson", "{}") ?: "{}"
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            JSONObject()
        }

        val periodLabel = obj.optString("periodLabel", "Tháng này").ifBlank { "Tháng này" }
        val expenseFormatted = obj.optString("expenseFormatted", "0₫")
        val expenseCount = obj.optString("expenseCount", "0 giao dịch")
        val incomeFormatted = obj.optString("incomeFormatted", "0₫")
        val incomeCount = obj.optString("incomeCount", "0 giao dịch")
        val netFormatted = obj.optString("netFormatted", "")
        val expenseLabel = widgetData.getString("spendingExpenseLabel", null) ?: "Chi tiêu"
        val incomeLabel = widgetData.getString("spendingIncomeLabel", null) ?: "Thu nhập"

        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.spending_summary_widget_layout)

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
                val textColor = Color.parseColor(widgetData.getString("widgetColorText", null) ?: "#1A222E")
                views.setInt(R.id.summary_period_title, "setTextColor", textColor)
                views.setInt(R.id.plus_button, "setColorFilter", textColor)
                val muted = Color.argb(190, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                views.setInt(R.id.summary_net_label, "setTextColor", muted)
                views.setInt(R.id.expense_count, "setTextColor", muted)
                views.setInt(R.id.income_count, "setTextColor", muted)
            } catch (_: Exception) {
            }

            views.setTextViewText(R.id.summary_period_title, periodLabel)
            views.setTextViewText(R.id.summary_net_label, if (hideAmounts || netFormatted.isBlank()) "" else "Net: $netFormatted")
            views.setTextViewText(R.id.expense_label, expenseLabel)
            views.setTextViewText(R.id.expense_amount, if (hideAmounts) "••••••" else expenseFormatted)
            views.setTextViewText(R.id.expense_count, expenseCount)
            views.setViewVisibility(R.id.expense_count, if (showTxCount) View.VISIBLE else View.GONE)

            views.setTextViewText(R.id.income_label, incomeLabel)
            views.setTextViewText(R.id.income_amount, if (hideAmounts) "••••••" else incomeFormatted)
            views.setTextViewText(R.id.income_count, incomeCount)
            views.setViewVisibility(R.id.income_count, if (showTxCount) View.VISIBLE else View.GONE)

            try {
                views.setOnClickPendingIntent(
                    R.id.tile_expense,
                    HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("spendingSummaryWidget?type=expense")
                    )
                )
                views.setOnClickPendingIntent(
                    R.id.tile_income,
                    HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("spendingSummaryWidget?type=income")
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
