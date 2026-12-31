package com.budget.tracker_app

import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class BankTxQuickEditActivity : AppCompatActivity() {
    private companion object {
        const val COLUMNS = 4
        const val STATE_CATEGORY = "category"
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
        selectedCategory = savedInstanceState?.getString(STATE_CATEGORY) ?: record.categoryName

        setContentView(R.layout.activity_bank_tx_quick_edit)
        window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt().coerceAtMost(dp(460)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        // A stray tap next to the window must not throw away a choice that is not saved yet
        setFinishOnTouchOutside(false)

        val amountTv = findViewById<TextView>(R.id.quick_edit_amount)
        val metaTv = findViewById<TextView>(R.id.quick_edit_meta)
        val contentTv = findViewById<TextView>(R.id.quick_edit_content)
        val titleInput = findViewById<EditText>(R.id.quick_edit_title_input)
        val categoriesContainer = findViewById<LinearLayout>(R.id.quick_edit_categories_container)

        amountTv.text = BankTxNotificationHelper.amountOf(record)
        metaTv.text = "${record.gateway}, ${record.transactionDate}"
        contentTv.text = record.content
        titleInput.setText(record.title)
        titleInput.setSelection(record.title.length)

        val orderedCats = CashewNativeStore.normalizeCategories(
            CashewNativeStore.getCategories(this, record.transferType),
            record.categoryName,
            record.suggestions
        )
        renderCategoryGrid(categoriesContainer, orderedCats)

        findViewById<TextView>(R.id.quick_edit_transfer_btn).apply {
            visibility = if (BankTransfers.canRecordByHand(context, record)) View.VISIBLE else View.GONE
            val direction = if (record.transferType == "out") "to" else "from"
            text = "Moved $direction my ${BankTransfers.otherOwnBank(record.gateway)}"
            setOnClickListener {
                BankTransfers.recordByHand(context, record.id)
                finish()
            }
        }
        findViewById<TextView>(R.id.quick_edit_ignore_btn).setOnClickListener {
            ignoreAndFinish()
        }
        findViewById<View>(R.id.quick_edit_cancel_btn).setOnClickListener {
            finish()
        }
        findViewById<TextView>(R.id.quick_edit_save_btn).setOnClickListener {
            saveAndFinish(
                categoryName = selectedCategory,
                newTitle = titleInput.text.toString().trim().ifEmpty { record.title }
            )
        }
    }

    /** Keeps the choice when the phone is folded, unfolded or turned. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, selectedCategory)
    }

    /** A tap only selects; "Save" is what changes the transaction and closes the window. */
    private fun renderCategoryGrid(container: LinearLayout, categories: List<String>) {
        val cells = mutableMapOf<String, View>()
        categories.chunked(COLUMNS).forEach { names ->
            val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(12)) }
            for (i in 0 until COLUMNS) {
                val cell = layoutInflater.inflate(R.layout.notification_bank_tx_cell, row, false)
                row.addView(cell)
                val name = names.getOrNull(i)
                if (name == null) {
                    cell.visibility = View.INVISIBLE
                    continue
                }
                cells[name] = cell
                cell.findViewById<TextView>(R.id.cell_label).text = name
                showSelection(cell, name)
                cell.setOnClickListener {
                    selectedCategory = name
                    cells.forEach { (other, view) -> showSelection(view, other) }
                }
            }
            container.addView(row)
        }
    }

    private fun showSelection(cell: View, name: String) {
        val selected = name.equals(selectedCategory, ignoreCase = true)
        cell.contentDescription = if (selected) "$name, selected" else name
        cell.findViewById<ImageView>(R.id.cell_icon)
            .setImageBitmap(CategoryBadge.draw(this, name, 44, selected))
        cell.findViewById<TextView>(R.id.cell_label).typeface =
            if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun saveAndFinish(categoryName: String, newTitle: String) {
        val current = tx ?: return
        BankTxDecisions.apply(
            this,
            current.id,
            ignored = false,
            category = categoryName,
            title = newTitle.takeIf { it != current.title }
        )?.let { BankTxNotificationHelper.showConfirmed(this, it, changedCategory = it.categoryName != current.categoryName) }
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
