package com.budget.tracker_app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.widget.RemoteViews
import es.antonborri.home_widget.HomeWidgetLaunchIntent
import es.antonborri.home_widget.HomeWidgetProvider

class VietQrWidgetProvider : HomeWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray, widgetData: SharedPreferences) {
        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.vietqr_widget_layout).apply {
                try {
                    setInt(
                        R.id.widget_background,
                        "setColorFilter",
                        Color.parseColor(widgetData.getString("widgetColorBackground", null) ?: "#FFFFFF")
                    )
                } catch (_: Exception) {
                }

                try {
                    val alpha = Integer.parseInt(widgetData.getString("widgetAlpha", null) ?: "255")
                    setInt(R.id.widget_background, "setImageAlpha", alpha)
                } catch (_: Exception) {
                }

                try {
                    setInt(
                        R.id.vietqr_image,
                        "setColorFilter",
                        Color.parseColor(widgetData.getString("widgetColorText", null) ?: "#1A222E")
                    )
                } catch (_: Exception) {
                }

                try {
                    val pendingIntentWithData = HomeWidgetLaunchIntent.getActivity(
                        context,
                        CashewActivity::class.java,
                        Uri.parse("vietQrScanWidget")
                    )
                    setOnClickPendingIntent(R.id.widget_container, pendingIntentWithData)
                } catch (_: Exception) {
                }
            }

            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
