package com.budget.tracker_app

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.RemoteInput
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Runs the real notification code against a small stand-in for the Cloudflare Worker. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w384dp-h800dp-xhdpi")
class BankTxFlowTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val inbox = CopyOnWriteArrayList<JSONObject>()
    private val classified = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var online = true
    @Volatile private var clock = 1

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS")
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        server.start()
        configure()
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        val path = url.encodedPath
        val body = request.body.readUtf8()
        val reply: JSONObject? = when {
            !online -> null
            path.endsWith("/classify") -> {
                val id = path.split("/")[3]
                val sent = JSONObject(body).put("id", id)
                classified.add(sent)
                inbox.first { it.getString("id") == id }.apply {
                    if (sent.has("categoryName")) put("category_name", sent.getString("categoryName"))
                    if (sent.getString("action") == "ignore") put("status", "ignored")
                    put("updated_at", stamp())
                }
                JSONObject().put("ok", true)
            }
            path.endsWith("/ingest") -> {
                val b = JSONObject(body)
                val item = item("srv${inbox.size}", b.getDouble("amount"), b.getString("transactionDate"))
                inbox.add(item)
                JSONObject().put("ok", true).put("duplicate", false).put("item", item)
            }
            else -> {
                val since = url.queryParameter("since").orEmpty()
                val items = inbox.filter { it.getString("updated_at") > since }
                JSONObject().put("items", JSONArray(items))
            }
        }
        return if (reply == null) MockResponse().setResponseCode(503) else MockResponse().setBody(reply.toString())
    }

    @After
    fun tearDown() = server.shutdown()

    private fun stamp() = CashewNativeStore.nowIsoUtc().dropLast(1) + "%04dZ".format(clock++)

    private fun configure(
        source: String = CashewNativeStore.SOURCE_BOTH,
        style: String = CashewNativeStore.STYLE_GRID
    ) = CashewNativeStore.syncConfig(
        context, server.url("/").toString(), "test", true,
        CashewNativeStore.DEFAULT_PACKAGES,
        listOf("Dining", "Shopping", "Transit", "Bills & Fees", "Entertainment", "Health", "Gifts", "Travel"),
        listOf("Income"), source, style,
        mapOf(
            "Dining" to CategoryLook(0xFFEF6C00.toInt(), null, "🍜"),
            "Shopping" to CategoryLook(0xFFD81B60.toInt(), null, "🛍"),
            "Transit" to CategoryLook(0xFF1E88E5.toInt(), null, "🚕"),
            "Bills & Fees" to CategoryLook(0xFF43A047.toInt(), null, null)
        )
    )

    private fun item(id: String, amount: Double, date: String = CashewNativeStore.nowVietnamDateTime()) =
        JSONObject().put("id", id).put("gateway", "MBBank").put("transfer_type", "out")
            .put("amount", amount).put("title", "Highlands Coffee").put("content", "HIGHLANDS")
            .put("reference_code", JSONObject.NULL).put("transaction_date", date)
            .put("category_name", "Dining").put("status", "active")
            .put("suggestions_json", "[\"Dining\",\"Shopping\"]")
            .put("created_at", CashewNativeStore.nowIsoUtc()).put("updated_at", stamp())

    private fun shown(): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private fun title(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    private fun pending(): List<JSONObject> = JSONArray(CashewNativeStore.drainPendingUpdates(context))
        .let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    /** Starts from an empty, already synchronised inbox. */
    private fun startWatching() {
        inbox.add(item("old", 1000.0))
        assertTrue(BankInboxSync.run(context))
        pending()
    }

    private fun localTx() = BankTxRecord(
        "local_1", "MBBank", "out", 55000.0, "Highlands", "HIGHLANDS", null,
        CashewNativeStore.nowVietnamDateTime(), "Dining", "active", CashewNativeStore.nowIsoUtc(),
        listOf("Dining"), listOf("Dining")
    )

    private fun tap(action: String, txId: String, category: String? = null) {
        BankTxNotificationActionReceiver().onReceive(
            context,
            Intent(action).putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, txId)
                .putExtra(BankTxNotificationActionReceiver.EXTRA_CATEGORY, category)
        )
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            Thread.sleep(20)
        }
    }

    @Test
    fun historyIsSilentAndNewSePayTransactionIsAnnouncedOnce() {
        startWatching()
        assertEquals(0, shown().size)
        inbox.add(item("a1", 55000.0))
        BankInboxSync.run(context)
        BankInboxSync.run(context)
        assertEquals(1, shown().size)
        assertEquals("Giao dịch mới: -55.000₫", title(shown()[0]))
        assertTrue(shown()[0].extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("Dining"))
    }

    @Test
    fun bankAppsOnlyDoesNotAnnounceSePay() {
        configure(source = CashewNativeStore.SOURCE_BANK_APPS)
        startWatching()
        inbox.add(item("a1", 55000.0))
        BankInboxSync.run(context)
        assertEquals(0, shown().size)
    }

    @Test
    fun categoryTapReachesServerAndCashew() {
        startWatching()
        inbox.add(item("a1", 55000.0))
        BankInboxSync.run(context)
        tap(BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY, "a1", "Transit")
        assertEquals("Đã lưu vào Transit", title(shown().single()))
        waitFor("classify") { classified.any { it.optString("categoryName") == "Transit" } }
        waitFor("queue emptied") { CashewNativeStore.getDecisions(context).isEmpty() }
        assertEquals("Transit", pending().last { it.getString("id") == "a1" }.getString("category_name"))
    }

    @Test
    fun offlineCategoryChangeSurvivesAndIsSentLater() {
        startWatching()
        inbox.add(item("a1", 55000.0))
        BankInboxSync.run(context)
        online = false
        tap(BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY, "a1", "Transit")
        assertFalse(BankInboxSync.run(context))
        assertEquals(1, CashewNativeStore.getDecisions(context).size)
        assertEquals("Transit", CashewNativeStore.getCachedTx(context, "a1")!!.categoryName)
        online = true
        assertTrue(BankInboxSync.run(context))
        assertEquals("Transit", inbox.last().getString("category_name"))
        assertEquals("Transit", CashewNativeStore.getCachedTx(context, "a1")!!.categoryName)
    }

    @Test
    fun offlineBankPaymentIsReplacedByItsSePayEntry() {
        startWatching()
        CashewNativeStore.cacheTx(context, localTx())
        CashewNativeStore.claimNotification(context, "local_1")
        BankTxNotificationHelper.showNewTransaction(context, localTx())
        CashewNativeStore.saveDecision(context, "local_1", false, "Transit", null)
        inbox.add(item("a1", 55000.0))
        assertTrue(BankInboxSync.run(context))

        assertEquals("no second notification", 1, shown().size)
        val updates = pending()
        assertEquals("ignored", updates.first { it.getString("id") == "local_1" }.getString("status"))
        assertEquals("Transit", updates.last { it.getString("id") == "a1" }.getString("category_name"))
        assertEquals("Transit", inbox.last().getString("category_name"))

        // The notification still carries the old id and must keep working in place
        tap(BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY, "local_1", "Shopping")
        assertEquals("Đã lưu vào Shopping", title(shown().single()))
        waitFor("sent under server id") { inbox.last().getString("category_name") == "Shopping" }
    }

    @Test
    fun offlineBankPaymentWithoutSePayIsUploaded() {
        startWatching()
        CashewNativeStore.cacheTx(context, localTx())
        CashewNativeStore.claimNotification(context, "local_1")
        assertTrue(BankInboxSync.run(context))
        assertTrue(BankInboxSync.run(context))
        assertEquals(2, inbox.size)
        assertEquals(0, CashewNativeStore.getUnsentLocalTx(context).size)
        assertEquals(0, shown().size)
    }

    @Test
    fun typedCategoryIsMatchedOrExplained() {
        configure(style = CashewNativeStore.STYLE_REPLY)
        startWatching()
        inbox.add(item("a1", 55000.0))
        BankInboxSync.run(context)
        val key = BankTxNotificationActionReceiver.KEY_TYPED_CATEGORY
        fun type(text: String) {
            val intent = Intent(BankTxNotificationActionReceiver.ACTION_TYPED_CATEGORY)
                .putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, "a1")
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder(key).build()), intent,
                Bundle().apply { putCharSequence(key, text) }
            )
            BankTxNotificationActionReceiver().onReceive(context, intent)
        }
        type("zzz")
        assertTrue(
            shown().single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                .startsWith("Không có danh mục")
        )
        type("mua sam")
        assertEquals("Đã lưu vào Shopping", title(shown().single()))
    }

    @Test
    fun eachStyleOffersItsControls() {
        for (style in listOf("buttons", "reply", "grid")) {
            val tx = localTx().copy(id = "test_$style")
            CashewNativeStore.cacheTx(context, tx)
            BankTxNotificationHelper.showNewTransaction(context, tx)
        }
        val all = shown()
        assertEquals(3, all.size)
        val buttons = all.first { (it.actions?.size ?: 0) == 3 }
        assertEquals("Danh mục khác", buttons.actions[2].title.toString())
        val reply = all.first { it.actions?.any { a -> a.remoteInputs != null } == true }
        assertEquals(3, reply.actions[0].remoteInputs[0].choices.size)
        assertTrue(all.any { it.bigContentView != null })
    }

    private fun screenshotGrid(name: String) {
        val tx = localTx().copy(id = "test_grid")
        CashewNativeStore.cacheTx(context, tx)
        BankTxNotificationHelper.showNewTransaction(context, tx)
        val density = context.resources.displayMetrics.density
        val width = (340 * density).toInt()
        val night = name.contains("dark")
        val root = FrameLayout(context).apply { setBackgroundColor(Color.parseColor(if (night) "#1F2328" else "#FFFFFF")) }
        val pad = (12 * density).toInt()
        root.setPadding(pad, pad, pad, pad)
        root.addView(shown().first { it.bigContentView != null }.bigContentView.apply(context, root))
        capture(root, width, name)
        val chip = root.findViewById<View>(R.id.notif_chip_0)
        assertTrue(chip.height >= 42 * density - 1)
        for (id in listOf(R.id.btn_ignore, R.id.btn_page, R.id.btn_edit)) {
            val button = root.findViewById<TextView>(id)
            assertEquals(View.VISIBLE, button.visibility)
            // Text laid out wider than its button is drawn outside of it
            assertTrue("${button.text} is cut off", button.layout.width <= button.width)
            assertEquals("${button.text} is shortened", 0, button.layout.getEllipsisCount(0))
        }
    }

    private fun capture(view: View, width: Int, name: String) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bmp = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val dir = File(System.getProperty("user.dir"), "build/notification-screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun gridLight() = screenshotGrid("grid-light")

    @Test
    @Config(qualifiers = "w384dp-h800dp-night-xhdpi")
    fun gridDark() = screenshotGrid("grid-dark")

    @Test
    fun quickEditWindow() {
        CashewNativeStore.cacheTx(context, localTx())
        val activity = org.robolectric.Robolectric.buildActivity(
            BankTxQuickEditActivity::class.java,
            Intent().putExtra(BankTxNotificationActionReceiver.EXTRA_TX_ID, "local_1")
        ).setup().get()
        val content = activity.findViewById<View>(R.id.quick_edit_amount).parent as View
        capture(content, (340 * context.resources.displayMetrics.density).toInt(), "quick-edit")
    }
}
