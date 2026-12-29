package com.budget.tracker_app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import es.antonborri.home_widget.HomeWidgetPlugin
import org.json.JSONArray

class BudgetWidgetConfigureActivity : AppCompatActivity() {
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContentView(R.layout.activity_budget_widget_configure)
        window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt().coerceAtMost(dp(420)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val container = findViewById<LinearLayout>(R.id.config_budgets_container)
        val widgetData = HomeWidgetPlugin.getData(this)
        val rawJson = widgetData.getString("budgetsWidgetJson", "[]") ?: "[]"
        val currentPk = BudgetWidgetProvider.getBudgetPkForWidget(this, appWidgetId)

        val textNormal = ContextCompat.getColor(this, R.color.cashew_notif_chip_text)
        val textSelected = ContextCompat.getColor(this, R.color.cashew_notif_chip_selected_text)
        val textMuted = ContextCompat.getColor(this, R.color.cashew_notif_subtitle)

        var addedCount = 0
        try {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pk = obj.optString("budgetPk", "")
                val name = obj.optString("name", "Budget")
                val sub = obj.optString("subFormatted", "")
                if (pk.isBlank()) continue
                val isSelected = pk == currentPk
                val btn = TextView(this).apply {
                    text = if (sub.isNotBlank()) "$name\n$sub" else name
                    textSize = 14f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    setBackgroundResource(
                        if (isSelected) R.drawable.notification_chip_selected
                        else R.drawable.notification_chip_normal
                    )
                    setTextColor(if (isSelected) textSelected else textNormal)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(8)
                    }
                    setOnClickListener {
                        BudgetWidgetProvider.setBudgetPkForWidget(
                            this@BudgetWidgetConfigureActivity,
                            appWidgetId,
                            pk
                        )
                        val manager = AppWidgetManager.getInstance(this@BudgetWidgetConfigureActivity)
                        BudgetWidgetProvider.updateSingleWidget(
                            this@BudgetWidgetConfigureActivity,
                            manager,
                            appWidgetId,
                            widgetData
                        )
                        val resultValue = Intent().apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        }
                        setResult(Activity.RESULT_OK, resultValue)
                        finish()
                    }
                }
                container.addView(btn)
                addedCount++
            }
        } catch (_: Exception) {
        }

        if (addedCount == 0) {
            val emptyTv = TextView(this).apply {
                text = "Chưa có ngân sách nào được đồng bộ.\nNhấn \"Dùng ngân sách mặc định\" rồi mở Cashew để cập nhật."
                textSize = 13f
                setTextColor(textMuted)
                setPadding(dp(4), dp(12), dp(4), dp(12))
            }
            container.addView(emptyTv)
            val fallbackBtn = TextView(this).apply {
                text = "Dùng ngân sách mặc định"
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundResource(R.drawable.notification_chip_selected)
                setTextColor(textSelected)
                setOnClickListener {
                    val manager = AppWidgetManager.getInstance(this@BudgetWidgetConfigureActivity)
                    BudgetWidgetProvider.updateSingleWidget(
                        this@BudgetWidgetConfigureActivity,
                        manager,
                        appWidgetId,
                        widgetData
                    )
                    val resultValue = Intent().apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                    setResult(Activity.RESULT_OK, resultValue)
                    finish()
                }
            }
            container.addView(fallbackBtn)
        }

        findViewById<TextView>(R.id.config_cancel_btn).setOnClickListener {
            finish()
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
