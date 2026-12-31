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
import android.os.Process
import android.service.notification.StatusBarNotification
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
    @Volatile private var mergesEqualAmounts = true
    @Volatile private var storesTwice = false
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
                // Like the Worker: an equal amount in the same direction counts as the same payment
                val equal = inbox.lastOrNull {
                    mergesEqualAmounts && !storesTwice && it.getDouble("amount") == b.getDouble("amount") &&
                        it.getString("transfer_type") == b.getString("transferType")
                }
                val item = equal ?: item("srv${inbox.size}", b.getDouble("amount"), b.getString("transactionDate"))
                    .put("transfer_type", b.getString("transferType")).put("gateway", b.getString("gateway"))
                    .put("description", b.optString("description")).put("sepay_id", JSONObject.NULL)
                    .also { inbox.add(it) }
                JSONObject().put("ok", true).put("duplicate", equal != null).put("item", item)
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
        style: String = CashewNativeStore.STYLE_GRID,
        recordsTransfers: Boolean = false
    ) = CashewNativeStore.syncConfig(
        context, server.url("/").toString(), "test", true,
        CashewNativeStore.DEFAULT_PACKAGES,
        listOf("Dining", "Shopping", "Transit", "Bills & Fees", "Entertainment", "Health", "Gifts", "Travel"),
        listOf("Income"), source, style, recordsTransfers,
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
        listOf("Dining")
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
    fun automaticallyIgnoredPaymentIsAnnouncedAndStays() {
        startWatching()
        inbox.add(item("a1", 10000.0).put("transfer_type", "in").put("status", "ignored"))
        BankInboxSync.run(context)
        val n = shown().single()
        assertEquals("Giao dịch mới: +10.000₫", title(n))
        assertEquals(0L, n.timeoutAfter)
        assertEquals("Vẫn tính", n.actions[0].title.toString())
        tap(BankTxNotificationActionReceiver.ACTION_RESTORE, "a1")
        assertEquals("active", CashewNativeStore.getCachedTx(context, "a1")!!.status)
    }

    private var posted = 0

    private fun bankSays(pkg: String, title: String, text: String, flags: Int = 0) {
        val notification = Notification().apply {
            this.flags = flags
            extras.putCharSequence(Notification.EXTRA_TITLE, title)
            extras.putCharSequence(Notification.EXTRA_TEXT, text)
        }
        posted++
        @Suppress("DEPRECATION")
        val sbn = StatusBarNotification(
            pkg, pkg, posted, null, 1000, 0, 0, notification,
            Process.myUserHandle(), System.currentTimeMillis()
        )
        listener.onNotificationPosted(sbn)
    }

    private val listener by lazy {
        org.robolectric.Robolectric.buildService(BankNotificationListenerService::class.java).get()
    }
    private val mb = "com.mbmobile"
    private val vp = "com.vnpay.vpbankonline"
    private fun mbText(amount: String, balance: String) = "TK 03xxx999|GD: ${amount}VND 31/12/26 15:34|SD: ${balance}VND|ND: chuyen tien"

    @Test
    fun equalPaymentsWithinFiveMinutesAreBothAnnounced() {
        configure(source = CashewNativeStore.SOURCE_BANK_APPS)
        startWatching()
        bankSays(mb, "Thông báo biến động số dư", mbText("-5,000", "100,000"))
        waitFor("first") { shown().size == 1 }
        bankSays(mb, "Thông báo biến động số dư", mbText("-5,000", "95,000"))
        waitFor("second") { shown().size == 2 }
        assertEquals(1, CashewNativeStore.getUnsentLocalTx(context).size)

        // A refresh must not fold the second payment into the first
        assertTrue(BankInboxSync.run(context))
        assertEquals(1, CashewNativeStore.getUnsentLocalTx(context).size)

        // Once the server stops merging, the second one is stored there too
        mergesEqualAmounts = false
        assertTrue(BankInboxSync.run(context))
        assertEquals(0, CashewNativeStore.getUnsentLocalTx(context).size)
        assertEquals(2, inbox.count { it.getDouble("amount") == 5000.0 })
        assertEquals(2, shown().size)
    }

    @Test
    fun transferBetweenOwnBanksAnnouncesBothSides() {
        configure(source = CashewNativeStore.SOURCE_BANK_APPS)
        startWatching()
        bankSays(vp, "- 10,000 ₫", "Tài khoản: 01****99\nSố dư: 90,000 ₫")
        bankSays(mb, "Thông báo biến động số dư", mbText("+10,000", "110,000"))
        waitFor("both sides") { shown().size == 2 }
        assertEquals(
            setOf("Giao dịch mới: -10.000₫", "Giao dịch mới: +10.000₫"),
            shown().map { title(it) }.toSet()
        )
    }

    private fun periodicJob() =
        context.getSystemService(android.app.job.JobScheduler::class.java).allPendingJobs.singleOrNull { it.id == 7313 }

    @Test
    fun bankAppsOnlyNeverPollsTheServer() {
        configure(source = CashewNativeStore.SOURCE_BOTH)
        BankInboxSyncJobService.scheduleOrCancel(context)
        assertEquals(15 * 60 * 1000L, periodicJob()!!.intervalMillis)
        configure(source = CashewNativeStore.SOURCE_BANK_APPS)
        BankInboxSyncJobService.scheduleOrCancel(context)
        assertEquals(3 * 60 * 60 * 1000L, periodicJob()!!.intervalMillis)
    }

    @Test
    fun theScreenReachesTheBankProcess() {
        val config = JSONObject().put("source", "bankapps").put("style", "reply")
            .put("enabledPackages", JSONArray(listOf(vp))).put("expenseCategories", JSONArray(listOf("Dining", "Work")))
            .put("recordsTransfers", true)
            .put("categoryLooks", JSONArray(listOf(JSONObject().put("name", "Work").put("color", 0xFF1E88E5L))))
        BankProcess.call(context, "syncConfig", config.toString())
        assertEquals("bankapps", CashewNativeStore.getSource(context))
        assertEquals(setOf(vp), CashewNativeStore.getEnabledPackages(context))
        assertEquals(listOf("Dining", "Work"), CashewNativeStore.getCategories(context, "out"))
        assertEquals(0xFF1E88E5.toInt(), CashewNativeStore.getCategoryLook(context, "Work")!!.color)

        // More than one portion, in order, and only once
        repeat(450) { CashewNativeStore.enqueuePendingUpdate(context, localTx().copy(id = "a$it")) }
        val drained = JSONArray(BankProcess.drainPendingUpdates(context))
        assertEquals((0 until 450).map { "a$it" }, (0 until drained.length()).map { drained.getJSONObject(it).getString("id") })
        assertEquals("[]", BankProcess.drainPendingUpdates(context))

        BankProcess.call(context, "sendTestNotification", "buttons")
        assertEquals("Giao dịch mới: -55.000₫", title(shown().single()))
    }

    /** The phone and SePay reached the server in the same second, so it stored two entries. */
    @Test
    fun paymentStoredTwiceByTheServerIsAnnouncedOnce() {
        startWatching()
        storesTwice = true
        bankSays(mb, "Thông báo biến động số dư", mbText("-20,000", "100,000"))
        waitFor("phone") { shown().size == 1 }
        inbox.add(item("s1", 20000.0).put("sepay_id", 7).put("description", "BankAPINotify"))
        assertTrue(BankInboxSync.run(context))
        assertEquals(1, shown().size)

        // The choice reaches both entries, whichever one Cashew keeps
        val phoneId = inbox.first { it.optString("description").startsWith("Android") }.getString("id")
        tap(BankTxNotificationActionReceiver.ACTION_SELECT_CATEGORY, phoneId, "Shopping")
        waitFor("both sent") { classified.map { it.getString("id") }.toSet() == setOf(phoneId, "s1") }
        assertTrue(classified.all { it.getString("categoryName") == "Shopping" })

        // A second real payment of the same amount is still announced
        inbox.add(item("s2", 20000.0).put("sepay_id", 8).put("description", "BankAPINotify"))
        assertTrue(BankInboxSync.run(context))
        assertEquals(2, shown().size)
    }

    @Test
    fun ownTransferBecomesOneNotificationThatStays() {
        configure(source = CashewNativeStore.SOURCE_BANK_APPS, recordsTransfers = true)
        startWatching()
        bankSays(mb, "Thông báo biến động số dư", mbText("-10,000", "90,000"))
        waitFor("first side") { shown().size == 1 }
        assertEquals("Giao dịch mới: -10.000₫", title(shown()[0]))
        bankSays(vp, "+ 10,000 ₫", "Tài khoản: 01****99\nSố dư: 110,000 ₫")
        waitFor("transfer") { shown().any { title(it).startsWith("Chuyển") } }
        val n = shown().single()
        assertEquals("Chuyển 10.000₫ từ MBBank sang VPBank", title(n))
        assertEquals(0L, n.timeoutAfter)
        assertEquals(BankTxNotificationHelper.CHANNEL_ID_HIGH, n.channelId)

        // A refresh changes nothing
        assertTrue(BankInboxSync.run(context))
        assertEquals(1, shown().size)

        val pair = CashewNativeStore.getTransferPairs(context).single()
        pending()
        tap(BankTxNotificationActionReceiver.ACTION_NOT_TRANSFER, pair.first)
        assertEquals(setOf("-10.000₫", "+10.000₫"), shown().map { title(it) }.toSet())
        assertEquals(pair.toList(), CashewNativeStore.getNotTransferIds(context))
        assertEquals(pair.toList().toSet(), pending().map { it.getString("id") }.toSet())
    }

    @Test
    fun transferWithAnAutomaticallyIgnoredSideIsRecognisedOffline() {
        configure(source = CashewNativeStore.SOURCE_BOTH, recordsTransfers = true)
        startWatching()
        inbox.add(item("a1", 10000.0).put("transfer_type", "in").put("status", "ignored"))
        BankInboxSync.run(context)
        online = false
        bankSays(vp, "- 10,000 ₫", "Tài khoản: 01****99\nSố dư: 90,000 ₫")
        waitFor("transfer") { shown().any { title(it).startsWith("Chuyển") } }
        assertEquals("Chuyển 10.000₫ từ VPBank sang MBBank", title(shown().single()))

        online = true
        assertTrue(BankInboxSync.run(context))
        val (outId, inId) = CashewNativeStore.getTransferPairs(context).single()
        assertFalse(outId.startsWith(CashewNativeStore.LOCAL_PREFIX))
        assertEquals("a1", inId)
        assertEquals(1, shown().size)
    }

    @Test
    fun differentAmountsAreNotATransfer() {
        configure(source = CashewNativeStore.SOURCE_BANK_APPS, recordsTransfers = true)
        startWatching()
        bankSays(mb, "Thông báo biến động số dư", mbText("-10,000", "90,000"))
        bankSays(vp, "+ 12,000 ₫", "Tài khoản: 01****99\nSố dư: 112,000 ₫")
        waitFor("both") { shown().size == 2 }
        assertTrue(shown().all { title(it).startsWith("Giao dịch mới") })
    }

    @Test
    fun paymentReportedByBankAndSePayIsAnnouncedOnce() {
        startWatching()
        inbox.add(item("a1", 5000.0))
        BankInboxSync.run(context)
        bankSays(mb, "Thông báo biến động số dư", mbText("-5,000", "100,000"))
        waitFor("bank notification logged") { CashewNativeStore.getRecentLogsJson(context).contains("Đã có trên máy chủ") }
        Thread.sleep(200)
        assertEquals(1, shown().size)
        assertEquals(0, CashewNativeStore.getUnsentLocalTx(context).size)
    }

    @Test
    fun logKeepsNoOtpAndNoBalance() {
        startWatching()
        bankSays(mb, "Mã OTP", "Ma OTP cua ban la 482913. Khong chia se ma nay.")
        waitFor("otp logged") { CashewNativeStore.getRecentLogsJson(context).contains(CashewNativeStore.LOG_NOT_A_PAYMENT) }
        bankSays(mb, "Thông báo biến động số dư", mbText("-5,000", "7,654,321"))
        waitFor("payment logged") { CashewNativeStore.getRecentLogsJson(context).contains("5,000") }
        val log = CashewNativeStore.getRecentLogsJson(context)
        assertTrue(log, !log.contains("482913") && !log.contains("7,654") && !log.contains("654,321"))
    }

    @Test
    fun darkIconSwapsTheHomeScreenIcon() {
        fun icons() = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0
        ).map { it.activityInfo.name.substringAfterLast('.') }
        assertEquals(listOf("MainActivity"), icons())
        LauncherIcon.setAlwaysDark(context, true)
        assertEquals(listOf("DarkIconActivity"), icons())
        assertTrue(LauncherIcon.isAlwaysDark(context))
        LauncherIcon.setAlwaysDark(context, false)
        assertEquals(listOf("MainActivity"), icons())
    }

    @Test
    fun groupSummaryIsReadButNotCountedTwice() {
        startWatching()
        val text = mbText("-5,000", "100,000")
        bankSays(mb, "MB", text, Notification.FLAG_GROUP_SUMMARY)
        waitFor("summary only") { shown().size == 1 }
        bankSays(mb, "MB", text, Notification.FLAG_GROUP_SUMMARY)
        waitFor("repeat logged") { CashewNativeStore.getRecentLogsJson(context).contains("Thông báo lặp lại") }
        assertEquals(1, shown().size)
    }

    @Test
    fun bankNotificationIsHandledOnceAcrossReconnects() {
        assertTrue(CashewNativeStore.claimBankNotification(context, "key|1"))
        assertFalse(CashewNativeStore.claimBankNotification(context, "key|1"))
        assertTrue(CashewNativeStore.claimBankNotification(context, "key|2"))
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
