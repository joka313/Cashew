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
import org.json.JSONArray
import org.json.JSONObject

class BudgetWidgetProvider : HomeWidgetProvider() {
    companion object {
        const val PREFS_WIDGET_CONFIG = "cashew_widget_prefs"

        fun getBudgetPkForWidget(context: Context, appWidgetId: Int): String? =
            context.getSharedPreferences(PREFS_WIDGET_CONFIG, Context.MODE_PRIVATE)
                .getString("budget_pk_$appWidgetId", null)

        fun setBudgetPkForWidget(context: Context, appWidgetId: Int, budgetPk: String) {
            context.getSharedPreferences(PREFS_WIDGET_CONFIG, Context.MODE_PRIVATE)
                .edit()
                .putString("budget_pk_$appWidgetId", budgetPk)
                .apply()
        }

        fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            widgetId: Int,
            widgetData: SharedPreferences
        ) {
            val views = RemoteViews(context.packageName, R.layout.budget_widget_layout)
            val hideAmounts = widgetData.getString("widgetHideAmounts", "false") == "true"

            applyTheme(views, widgetData)

            val rawJson = widgetData.getString("budgetsWidgetJson", "[]") ?: "[]"
            val preferredPk = getBudgetPkForWidget(context, widgetId)
                ?: widgetData.getString("defaultBudgetPk", null)
            var matched: JSONObject? = null
            try {
                val arr = JSONArray(rawJson)
                if (!preferredPk.isNullOrBlank()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        if (obj.optString("budgetPk") == preferredPk) {
                            matched = obj
                            break
                        }
                    }
                }
                if (matched == null && arr.length() > 0) {
                    matched = arr.optJSONObject(0)
                }
            } catch (_: Exception) {
            }

            if (matched == null) {
                views.setTextViewText(R.id.budget_name, widgetData.getString("budgetWidgetEmptyTitle", null) ?: "Ngân sách")
                views.setTextViewText(R.id.budget_period_pill, "—")
                views.setTextViewText(R.id.budget_primary_amount, "Chưa có dữ liệu")
                views.setTextViewText(R.id.budget_sub_amount, "Mở Cashew để đồng bộ ngân sách")
                views.setTextViewText(R.id.budget_daily_label, "")
                views.setTextViewText(R.id.budget_percent_label, "0%")
                views.setViewVisibility(R.id.budget_progress_normal, View.VISIBLE)
                views.setViewVisibility(R.id.budget_progress_overspent, View.GONE)
                views.setProgressBar(R.id.budget_progress_normal, 100, 0, false)
            } else {
                val budgetPk = matched.optString("budgetPk", "")
                val name = matched.optString("name", "Budget")
                val periodPill = matched.optString("periodLabel", "")
                val primaryText = matched.optString("primaryFormatted", "0₫")
                val subText = matched.optString("subFormatted", "")
                val dailyText = matched.optString("dailyFormatted", "")
                val percentInt = matched.optInt("percent", 0).coerceIn(0, 999)
                val progressInt = percentInt.coerceIn(0, 100)
                val isOverspent = matched.optBoolean("isOverspent", false)

                views.setTextViewText(R.id.budget_name, name)
                views.setTextViewText(R.id.budget_period_pill, periodPill)
                views.setTextViewText(R.id.budget_primary_amount, if (hideAmounts) "••••••" else primaryText)
                views.setTextViewText(R.id.budget_sub_amount, if (hideAmounts) "Đã ẩn số tiền" else subText)
                views.setTextViewText(R.id.budget_daily_label, if (hideAmounts) "" else dailyText)
                views.setTextViewText(R.id.budget_percent_label, "$percentInt%")

                if (isOverspent) {
                    views.setViewVisibility(R.id.budget_progress_normal, View.GONE)
                    views.setViewVisibility(R.id.budget_progress_overspent, View.VISIBLE)
                    views.setProgressBar(R.id.budget_progress_overspent, 100, progressInt, false)
                } else {
                    views.setViewVisibility(R.id.budget_progress_normal, View.VISIBLE)
                    views.setViewVisibility(R.id.budget_progress_overspent, View.GONE)
                    views.setProgressBar(R.id.budget_progress_normal, 100, progressInt, false)
                }

                try {
                    val launchUri = if (budgetPk.isNotBlank()) {
                        Uri.parse("budgetWidget?budgetPk=${Uri.encode(budgetPk)}")
                    } else {
                        Uri.parse("budgetWidget")
                    }
                    views.setOnClickPendingIntent(
                        R.id.widget_container,
                        HomeWidgetLaunchIntent.getActivity(context, CashewActivity::class.java, launchUri)
                    )
                } catch (_: Exception) {
                }
            }

            try {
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

        private fun applyTheme(views: RemoteViews, widgetData: SharedPreferences) {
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
                views.setInt(R.id.budget_name, "setTextColor", textColor)
                views.setInt(R.id.budget_period_pill, "setTextColor", textColor)
                views.setInt(R.id.budget_primary_amount, "setTextColor", textColor)
                views.setInt(R.id.budget_percent_label, "setTextColor", textColor)
                views.setInt(R.id.plus_button, "setColorFilter", textColor)
                val muted = Color.argb(190, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                views.setInt(R.id.budget_sub_amount, "setTextColor", muted)
                views.setInt(R.id.budget_daily_label, "setTextColor", muted)
            } catch (_: Exception) {
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray, widgetData: SharedPreferences) {
        appWidgetIds.forEach { widgetId ->
            updateSingleWidget(context, appWidgetManager, widgetId, widgetData)
        }
    }
}
