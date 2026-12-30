package com.budget.tracker_app

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class BankTxQuickEditActivity : AppCompatActivity() {
    private companion object {
        const val COLUMNS = 2
    }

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
        metaTv.text = "${record.gateway}, ${record.transactionDate}"
        contentTv.text = record.content
        titleInput.setText(record.title)
        titleInput.setSelection(record.title.length)

        val orderedCats = CashewNativeStore.normalizeCategories(
            CashewNativeStore.getCategories(this, record.transferType),
            record.categoryName,
            record.suggestions
        )
        renderCategoryGrid(categoriesContainer, orderedCats) { chosen ->
            selectedCategory = chosen
            saveAndFinish(
                categoryName = chosen,
                newTitle = titleInput.text.toString().trim().ifEmpty { record.title }
            )
        }

        findViewById<TextView>(R.id.quick_edit_ignore_btn).setOnClickListener {
            ignoreAndFinish()
        }
        findViewById<TextView>(R.id.quick_edit_cancel_btn).setOnClickListener {
            finish()
        }
        findViewById<TextView>(R.id.quick_edit_save_btn).setOnClickListener {
            saveAndFinish(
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

        categories.chunked(COLUMNS).forEach { rowItems ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
                    .apply { bottomMargin = dp(8) }
            }
            for (i in 0 until COLUMNS) {
                val cell = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                        .apply { if (i < COLUMNS - 1) marginEnd = dp(8) }
                }
                rowItems.getOrNull(i)?.let { name ->
                    val selected = name.equals(selectedCategory, ignoreCase = true)
                    cell.setPadding(dp(10), 0, dp(10), 0)
                    cell.setBackgroundResource(
                        if (selected) R.drawable.notification_chip_selected
                        else R.drawable.notification_chip_normal
                    )
                    cell.contentDescription = if (selected) "$name, đang chọn" else name
                    cell.setOnClickListener { onPick(name) }
                    cell.addView(ImageView(this).apply {
                        setImageBitmap(CategoryBadge.draw(context, name, 28))
                    }, dp(28), dp(28))
                    cell.addView(TextView(this).apply {
                        text = name
                        textSize = 14f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(8), 0, 0, 0)
                        setTextColor(if (selected) selectedText else normalText)
                    })
                }
                row.addView(cell)
            }
            container.addView(row)
        }
    }

    private fun saveAndFinish(categoryName: String, newTitle: String) {
        val current = tx ?: return
        BankTxDecisions.apply(
            this,
            current.id,
            ignored = false,
            category = categoryName,
            title = newTitle.takeIf { it != current.title }
        )?.let { BankTxNotificationHelper.showConfirmed(this, it) }
        finish()
    }

    private fun ignoreAndFinish() {
        val current = tx ?: return
        BankTxDecisions.apply(this, current.id, ignored = true)
            ?.let { BankTxNotificationHelper.showIgnored(this, it) }
        finish()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
