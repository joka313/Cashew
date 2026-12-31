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

class AccountsListWidgetProvider : HomeWidgetProvider() {
    companion object {
        private val ROW_IDS = intArrayOf(
            R.id.acc_row_0, R.id.acc_row_1, R.id.acc_row_2, R.id.acc_row_3, R.id.acc_row_4
        )
        private val DOT_IDS = intArrayOf(
            R.id.acc_dot_0, R.id.acc_dot_1, R.id.acc_dot_2, R.id.acc_dot_3, R.id.acc_dot_4
        )
        private val NAME_IDS = intArrayOf(
            R.id.acc_name_0, R.id.acc_name_1, R.id.acc_name_2, R.id.acc_name_3, R.id.acc_name_4
        )
        private val BAL_IDS = intArrayOf(
            R.id.acc_bal_0, R.id.acc_bal_1, R.id.acc_bal_2, R.id.acc_bal_3, R.id.acc_bal_4
        )
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray, widgetData: SharedPreferences) {
        val hideAmounts = widgetData.getString("widgetHideAmounts", "false") == "true"
        val rawJson = widgetData.getString("accountsWidgetJson", "[]") ?: "[]"
        val title = widgetData.getString("accountsWidgetTitle", null) ?: "Tài khoản"

        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.accounts_list_widget_layout)
            views.setTextViewText(R.id.accounts_title, title)

            var textColor = Color.parseColor("#1A222E")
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
                views.setInt(R.id.accounts_title, "setTextColor", textColor)
                views.setInt(R.id.plus_button, "setColorFilter", textColor)
            } catch (_: Exception) {
            }

            val items = try {
                JSONArray(rawJson)
            } catch (_: Exception) {
                JSONArray()
            }

            if (items.length() == 0) {
                views.setViewVisibility(R.id.accounts_empty, View.VISIBLE)
                ROW_IDS.forEach { views.setViewVisibility(it, View.GONE) }
            } else {
                views.setViewVisibility(R.id.accounts_empty, View.GONE)
                for (i in ROW_IDS.indices) {
                    if (i < items.length()) {
                        val obj = items.optJSONObject(i)
                        if (obj == null) {
                            views.setViewVisibility(ROW_IDS[i], View.GONE)
                            continue
                        }
                        val walletPk = obj.optString("walletPk", "")
                        val name = obj.optString("name", "")
                        val balance = obj.optString("balance", "0₫")
                        val colorHex = obj.optString("colorHex", "#1B447A")
                        views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
                        views.setTextViewText(NAME_IDS[i], name)
                        views.setTextViewText(BAL_IDS[i], if (hideAmounts) "••••••" else balance)
                        views.setInt(NAME_IDS[i], "setTextColor", textColor)
                        views.setInt(BAL_IDS[i], "setTextColor", textColor)
                        try {
                            views.setInt(DOT_IDS[i], "setColorFilter", Color.parseColor(colorHex))
                        } catch (_: Exception) {
                        }
                        try {
                            val uri = Uri.parse("walletWidget?walletPk=${Uri.encode(walletPk)}")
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
                    R.id.accounts_header,
                    HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("netWorthLaunchWidget")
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
