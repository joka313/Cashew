package com.budget.tracker_app

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class BankTxQuickEditActivity : AppCompatActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var selectedCategory: String = ""
    private var tx: BankTxRecord? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val txId = intent.getStringExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID)
        val record = txId?.let { CashewNativeStore.getCachedTx(this, it) }
        if (record == null) {
            finish()
            return
        }
        tx = record
        selectedCategory = record.categoryName

        setContentView(R.layout.activity_bank_tx_quick_edit)
        window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt().coerceAtMost(dp(460)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val amountTv = findViewById<TextView>(R.id.quick_edit_amount)
        val metaTv = findViewById<TextView>(R.id.quick_edit_meta)
        val contentTv = findViewById<TextView>(R.id.quick_edit_content)
        val titleInput = findViewById<EditText>(R.id.quick_edit_title_input)
        val categoriesContainer = findViewById<LinearLayout>(R.id.quick_edit_categories_container)

        val isIncome = record.transferType == "in"
        val sign = if (isIncome) "+" else "-"
        amountTv.text = "$sign${CashewNativeStore.formatVnd(record.amount)}"
        amountTv.setTextColor(
            ContextCompat.getColor(
                this,
                if (isIncome) R.color.cashew_income_green else R.color.cashew_expense_red
            )
        )
        metaTv.text = "${record.gateway} · ${record.transactionDate}"
        contentTv.text = record.content
        titleInput.setText(record.title)
        titleInput.setSelection(record.title.length)

        val orderedCats = CashewNativeStore.normalizeCategories(
            record.categories.ifEmpty { CashewNativeStore.getCategories(this, record.transferType) },
            record.categoryName,
            record.suggestions
        )
        renderCategoryGrid(categoriesContainer, orderedCats) { chosen ->
            selectedCategory = chosen
            saveAndFinish(
                action = "edit",
                categoryName = chosen,
                newTitle = titleInput.text.toString().trim().ifEmpty { record.title }
            )
        }

        findViewById<TextView>(R.id.quick_edit_ignore_btn).setOnClickListener {
            saveAndFinish(action = "ignore", categoryName = null, newTitle = null)
        }
        findViewById<TextView>(R.id.quick_edit_cancel_btn).setOnClickListener {
            finish()
        }
        findViewById<TextView>(R.id.quick_edit_save_btn).setOnClickListener {
            saveAndFinish(
                action = "edit",
                categoryName = selectedCategory,
                newTitle = titleInput.text.toString().trim().ifEmpty { record.title }
            )
        }
    }

    private fun renderCategoryGrid(
        container: LinearLayout,
        categories: List<String>,
        onPick: (String) -> Unit
    ) {
        container.removeAllViews()
        val normalText = ContextCompat.getColor(this, R.color.cashew_notif_chip_text)
        val selectedText = ContextCompat.getColor(this, R.color.cashew_notif_chip_selected_text)

        categories.chunked(3).forEach { rowItems ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(38)
                ).apply {
                    bottomMargin = dp(6)
                }
            }
            for (i in 0 until 3) {
                if (i < rowItems.size) {
                    val cat = rowItems[i]
                    val isSelected = cat.equals(selectedCategory, ignoreCase = true)
                    val chip = TextView(this).apply {
                        text = if (isSelected) "✓ $cat" else cat
                        textSize = 12f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(6), 0, dp(6), 0)
                        setBackgroundResource(
                            if (isSelected) R.drawable.notification_chip_selected
                            else R.drawable.notification_chip_normal
                        )
                        setTextColor(if (isSelected) selectedText else normalText)
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            1f
                        ).apply {
                            if (i < 2) marginEnd = dp(6)
                        }
                        setOnClickListener { onPick(cat) }
                    }
                    row.addView(chip)
                } else {
                    val spacer = TextView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    }
                    row.addView(spacer)
                }
            }
            container.addView(row)
        }
    }

    private fun saveAndFinish(action: String, categoryName: String?, newTitle: String?) {
        val current = tx ?: return
        val updated = when (action) {
            "ignore" -> current.copy(
                status = "ignored",
                updatedAt = CashewNativeStore.nowIsoUtc()
            )
            else -> current.copy(
                title = newTitle ?: current.title,
                categoryName = categoryName ?: current.categoryName,
                status = "active",
                updatedAt = CashewNativeStore.nowIsoUtc()
            )
        }

        CashewNativeStore.cacheTx(this, updated)
        CashewNativeStore.enqueuePendingUpdate(this, updated)
        if (action == "ignore") {
            BankTxNotificationHelper.showIgnoredNotification(this, updated, autoIgnored = false)
        } else {
            NotificationManagerCompat.from(this).cancel(BankTxNotificationHelper.notificationIdFor(updated.id))
            BankTxNotificationHelper.showConfirmedNotification(
                this,
                updated,
                "Đã cập nhật tên & danh mục"
            )
        }
        BankTxNotificationActionReceiver.notifyFlutterChanged(this)

        val appContext = applicationContext
        executor.execute {
            val serverUpdated = BankWorkerApiClient.classify(
                appContext,
                txId = current.id,
                action = action,
                categoryName = categoryName,
                title = newTitle
            )
            if (serverUpdated != null) {
                CashewNativeStore.enqueuePendingUpdate(
                    appContext,
                    updated.copy(updatedAt = serverUpdated.updatedAt.ifBlank { updated.updatedAt })
                )
                BankTxNotificationActionReceiver.notifyFlutterChanged(appContext)
            }
        }
        finish()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
