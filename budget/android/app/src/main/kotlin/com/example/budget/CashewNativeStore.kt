package com.budget.tracker_app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class BankTxRecord(
    val id: String,
    val gateway: String,
    val transferType: String,
    val amount: Double,
    val title: String,
    val content: String,
    val referenceCode: String?,
    val transactionDate: String,
    val categoryName: String,
    val status: String,
    val updatedAt: String,
    val suggestions: List<String>,
    /** When the server first saw this transaction (ISO UTC). Empty for local records. */
    val createdAt: String = "",
    /** Who reported it: "phone", "sepay", or "both" once the server has merged the two. */
    val origin: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("gateway", gateway)
        put("transfer_type", transferType)
        put("amount", amount)
        put("title", title)
        put("content", content)
        put("reference_code", referenceCode ?: "")
        put("transaction_date", transactionDate)
        put("category_name", categoryName)
        put("status", status)
        put("updated_at", updatedAt)
        put("created_at", createdAt)
        put("origin", origin)
        put("suggestions", JSONArray(suggestions))
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): BankTxRecord {
            val sugArr = obj.optJSONArray("suggestions")
            val suggestions = mutableListOf<String>()
            if (sugArr != null) {
                for (i in 0 until sugArr.length()) {
                    val v = sugArr.optString(i).trim()
                    if (v.isNotEmpty() && !suggestions.contains(v)) suggestions.add(v)
                }
            }
            if (suggestions.isEmpty()) {
                val rawSugJson = obj.optString("suggestions_json", "")
                if (rawSugJson.isNotEmpty()) {
                    try {
                        val parsed = JSONArray(rawSugJson)
                        for (i in 0 until parsed.length()) {
                            val v = parsed.optString(i).trim()
                            if (v.isNotEmpty() && !suggestions.contains(v)) suggestions.add(v)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            // JSONObject.optString turns an explicit JSON null into the text "null"
            val refRaw = if (obj.isNull("reference_code")) "" else obj.optString("reference_code", "").trim()
            return BankTxRecord(
                id = obj.optString("id", ""),
                gateway = obj.optString("gateway", "MBBank").ifBlank { "MBBank" },
                transferType = if (obj.optString("transfer_type", "out") == "in") "in" else "out",
                amount = kotlin.math.abs(obj.optDouble("amount", 0.0)),
                title = obj.optString("title", "Chuyển khoản").ifBlank { "Chuyển khoản" },
                content = obj.optString("content", ""),
                referenceCode = refRaw.ifEmpty { null },
                transactionDate = obj.optString("transaction_date", ""),
                categoryName = obj.optString("category_name", "Khác").ifBlank { "Khác" },
                status = obj.optString("status", "active").ifBlank { "active" },
                updatedAt = obj.optString("updated_at", ""),
                suggestions = suggestions,
                createdAt = obj.optString("created_at", ""),
                origin = obj.optString("origin", "").ifBlank { originOf(obj) }
            )
        }

        private fun originOf(obj: JSONObject): String {
            val phone = obj.optString("description", "").startsWith("Android Notification")
            val sepay = obj.has("sepay_id") && !obj.isNull("sepay_id")
            return if (phone && sepay) "both" else if (phone) "phone" else if (sepay) "sepay" else ""
        }
    }
}

/** How a category looks inside Cashew, so notifications can show the same badge. */
data class CategoryLook(val color: Int?, val iconName: String?, val emoji: String?)

/** What the user decided about a transaction, waiting to reach the server. */
data class PendingDecision(
    val txId: String,
    val ignored: Boolean,
    val categoryName: String?,
    val title: String?,
    val revision: Long
)

object CashewNativeStore {
    const val PREFS_NAME = "cashew_bank_native_prefs"
    const val ACTION_BANK_TX_CHANGED = "com.budget.tracker_app.ACTION_BANK_TX_CHANGED"

    private const val KEY_WORKER_URL = "worker_url"
    private const val KEY_SYNC_TOKEN = "sync_token"
    private const val KEY_LISTENER_ENABLED = "listener_enabled"
    private const val KEY_ENABLED_PACKAGES = "enabled_packages"
    private const val KEY_EXPENSE_CATEGORIES = "expense_categories"
    private const val KEY_INCOME_CATEGORIES = "income_categories"
    private const val KEY_LAST_INBOX_CURSOR = "last_inbox_cursor"
    private const val KEY_NOTIFIED_TX_IDS = "notified_tx_ids"
    private const val KEY_RECENT_HASHES = "recent_notif_hashes"
    private const val KEY_PENDING_UPDATES = "pending_updates"
    private const val KEY_TX_CACHE = "tx_cache"
    private const val KEY_RECENT_LOGS = "recent_logs"
    private const val KEY_SOURCE = "tx_source"
    private const val KEY_STYLE = "notification_style"
    private const val KEY_CATEGORY_LOOKS = "category_looks"
    private const val KEY_DECISIONS = "pending_decisions"
    private const val KEY_SEEN_BANK_NOTIFICATIONS = "seen_bank_notifications"
    private const val KEY_BANK_LINKS = "bank_links"
    private const val HASH_KEEP_MS = 24 * 60 * 60 * 1000L
    private const val KEY_RECORDS_TRANSFERS = "records_transfers"
    private const val KEY_TRANSFER_PAIRS = "transfer_pairs"
    private const val KEY_NOT_TRANSFERS = "not_transfers"
    private const val KEY_LOCAL_ALIASES = "local_aliases"
    private const val KEY_HIDDEN = "hidden_bank_notifications"
    private const val KEY_ASSUMED = "assumed_sides"
    private const val KEY_NOTICES = "notices"
    private const val HIDDEN_REPEAT_MS = 10_000L

    const val LOCAL_PREFIX = "local_"
    const val TEST_PREFIX = "test_"

    // Where new transactions are detected
    const val SOURCE_SEPAY = "sepay"
    const val SOURCE_BANK_APPS = "bankapps"
    const val SOURCE_BOTH = "both"

    // How the category is changed from the notification
    const val STYLE_GRID = "grid"
    const val STYLE_BUTTONS = "buttons"
    const val STYLE_REPLY = "reply"

    private const val MAX_CACHED_TX = 100
    private const val MAX_NOTIFIED_IDS = 1000

    val DEFAULT_PACKAGES: Set<String> = setOf("com.mbmobile", "com.vnpay.vpbankonline")

    val PREFERRED_EXPENSE_ORDER: List<String> = listOf(
        "Dining", "Ăn uống", "Cafe",
        "Shopping", "Mua sắm",
        "Transit", "Di chuyển",
        "Lend & Borrow", "Vay mượn",
        "Gifts", "Quà tặng",
        "Housing", "Tiền nhà",
        "Entertainment", "Giải trí",
        "Bills & Fees", "Hóa đơn",
        "Health", "Sức khỏe",
        "Beauty", "Làm đẹp",
        "Work", "Công việc",
        "Wedding", "Đám cưới",
        "Pets", "Thú cưng",
        "Travel", "Du lịch"
    )

    private val DEFAULT_EXPENSE_CATEGORIES = listOf(
        "Dining", "Shopping", "Transit", "Bills & Fees",
        "Housing", "Entertainment", "Gifts", "Health",
        "Beauty", "Lend & Borrow", "Work", "Travel", "Pets", "Wedding"
    )

    private val DEFAULT_INCOME_CATEGORIES = listOf(
        "Income", "Thu nhập", "Lương", "Thưởng", "Khác"
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun syncConfig(
        context: Context,
        workerUrl: String,
        syncToken: String,
        listenerEnabled: Boolean,
        enabledPackages: Set<String>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        source: String = SOURCE_BOTH,
        style: String = STYLE_GRID,
        recordsTransfers: Boolean = false,
        categoryLooks: Map<String, CategoryLook> = emptyMap()
    ) {
        val cleanedUrl = workerUrl.trim().trimEnd('/')
        val previousUrl = getWorkerUrl(context)
        prefs(context).edit().apply {
            // A different server has its own timeline: start again from its history
            if (previousUrl.isNotEmpty() && previousUrl != cleanedUrl) remove(KEY_LAST_INBOX_CURSOR)
            putString(KEY_SOURCE, source)
            putString(KEY_STYLE, style)
            putBoolean(KEY_RECORDS_TRANSFERS, recordsTransfers)
            if (categoryLooks.isNotEmpty()) {
                val looks = JSONObject()
                categoryLooks.forEach { (name, look) ->
                    looks.put(name.lowercase(Locale.ROOT), JSONObject().apply {
                        look.color?.let { put("color", it) }
                        look.iconName?.let { put("icon", it) }
                        look.emoji?.let { put("emoji", it) }
                    })
                }
                putString(KEY_CATEGORY_LOOKS, looks.toString())
            }
            putString(KEY_WORKER_URL, cleanedUrl)
            putString(KEY_SYNC_TOKEN, syncToken.trim())
            putBoolean(KEY_LISTENER_ENABLED, listenerEnabled)
            putStringSet(KEY_ENABLED_PACKAGES, enabledPackages)
            if (expenseCategories.isNotEmpty()) {
                putString(KEY_EXPENSE_CATEGORIES, JSONArray(expenseCategories).toString())
            }
            if (incomeCategories.isNotEmpty()) {
                putString(KEY_INCOME_CATEGORIES, JSONArray(incomeCategories).toString())
            }
            apply()
        }
    }

    fun getWorkerUrl(context: Context): String =
        prefs(context).getString(KEY_WORKER_URL, "")?.trim()?.trimEnd('/') ?: ""

    fun getSyncToken(context: Context): String =
        prefs(context).getString(KEY_SYNC_TOKEN, "")?.trim() ?: ""

    fun isCloudConfigured(context: Context): Boolean =
        getWorkerUrl(context).isNotEmpty() && getSyncToken(context).isNotEmpty()

    fun isListenerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LISTENER_ENABLED, true)

    fun getEnabledPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ENABLED_PACKAGES, DEFAULT_PACKAGES) ?: DEFAULT_PACKAGES

    fun getSource(context: Context): String =
        prefs(context).getString(KEY_SOURCE, SOURCE_BOTH) ?: SOURCE_BOTH

    fun getStyle(context: Context): String =
        prefs(context).getString(KEY_STYLE, STYLE_GRID) ?: STYLE_GRID

    fun readsBankApps(context: Context): Boolean =
        isListenerEnabled(context) && getSource(context) != SOURCE_SEPAY

    fun notifiesFromSePay(context: Context): Boolean =
        isListenerEnabled(context) && getSource(context) != SOURCE_BANK_APPS

    fun getCategoryLook(context: Context, categoryName: String): CategoryLook? {
        val obj = readJsonObject(context, KEY_CATEGORY_LOOKS)
            .optJSONObject(categoryName.trim().lowercase(Locale.ROOT)) ?: return null
        return CategoryLook(
            color = if (obj.has("color")) obj.optInt("color") else null,
            iconName = obj.optString("icon", "").ifBlank { null },
            emoji = obj.optString("emoji", "").ifBlank { null }
        )
    }

    fun getLastInboxCursor(context: Context): String =
        prefs(context).getString(KEY_LAST_INBOX_CURSOR, "") ?: ""

    fun setLastInboxCursor(context: Context, cursor: String) {
        if (cursor.isNotBlank()) {
            prefs(context).edit().putString(KEY_LAST_INBOX_CURSOR, cursor).apply()
        }
    }

    fun getCategories(context: Context, transferType: String): List<String> {
        val key = if (transferType == "in") KEY_INCOME_CATEGORIES else KEY_EXPENSE_CATEGORIES
        val raw = prefs(context).getString(key, null)
        val parsed = mutableListOf<String>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty() && parsed.none { it.equals(item, ignoreCase = true) }) {
                        parsed.add(item)
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (parsed.isEmpty()) {
            parsed.addAll(if (transferType == "in") DEFAULT_INCOME_CATEGORIES else DEFAULT_EXPENSE_CATEGORIES)
        }
        return parsed
    }

    fun normalizeCategories(
        categories: List<String>,
        selectedCategory: String?,
        suggestions: List<String>
    ): List<String> {
        val rankMap = HashMap<String, Int>()
        PREFERRED_EXPENSE_ORDER.forEachIndexed { idx, name ->
            rankMap[name.lowercase(Locale.ROOT)] = idx
        }
        val placed = HashSet<String>()
        val ordered = mutableListOf<String>()

        fun pushName(target: String?) {
            if (target.isNullOrBlank()) return
            val lower = target.trim().lowercase(Locale.ROOT)
            val match = categories.firstOrNull {
                !placed.contains(it.lowercase(Locale.ROOT)) && it.lowercase(Locale.ROOT) == lower
            }
            if (match != null) {
                placed.add(match.lowercase(Locale.ROOT))
                ordered.add(match)
            }
        }

        suggestions.forEach { pushName(it) }
        pushName(selectedCategory)

        val remaining = categories
            .filter { !placed.contains(it.lowercase(Locale.ROOT)) }
            .withIndex()
            .sortedWith(compareBy<IndexedValue<String>> {
                rankMap[it.value.lowercase(Locale.ROOT)] ?: Int.MAX_VALUE
            }.thenBy { it.index })
            .map { it.value }

        ordered.addAll(remaining)
        return ordered
    }

    /**
     * Marks a transaction as announced. Returns true only for the first caller, so SePay and the
     * bank app reporting the same payment at the same moment still produce one notification.
     */
    @Synchronized
    fun claimNotification(context: Context, txId: String): Boolean {
        if (txId.isBlank()) return false
        val ids = mutableListOf<String>()
        val arr = readJsonArray(context, KEY_NOTIFIED_TX_IDS)
        for (i in 0 until arr.length()) {
            val v = arr.optString(i)
            if (v == txId) return false
            if (v.isNotBlank()) ids.add(v)
        }
        ids.add(txId)
        prefs(context).edit()
            .putString(KEY_NOTIFIED_TX_IDS, JSONArray(ids.takeLast(MAX_NOTIFIED_IDS)).toString())
            .apply()
        return true
    }

    fun isClaimed(context: Context, key: String): Boolean {
        val arr = readJsonArray(context, KEY_NOTIFIED_TX_IDS)
        return (0 until arr.length()).any { arr.optString(it) == key }
    }

    /**
     * Ties a server entry to the bank notification it came from. Returns false when the entry
     * already belongs to another notification: the server merges equal amounts within five
     * minutes, but two notifications are two payments.
     */
    @Synchronized
    fun linkBankNotification(context: Context, serverId: String, localId: String): Boolean {
        val links = readJsonObject(context, KEY_BANK_LINKS)
        val owner = links.optString(serverId, "")
        if (owner.isNotEmpty()) return owner == localId
        links.put(serverId, localId)
        val oldest = links.keys().asSequence().toList().sortedBy { links.optString(it) }.dropLast(200)
        oldest.forEach { links.remove(it) }
        prefs(context).edit().putString(KEY_BANK_LINKS, links.toString()).apply()
        return true
    }

    fun isLinkedToBankNotification(context: Context, serverId: String): Boolean =
        readJsonObject(context, KEY_BANK_LINKS).has(serverId)

    /** Whether MBBank and VPBank have an account each in Cashew. */
    fun recordsTransfers(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RECORDS_TRANSFERS, false)

    /** Recognised transfers as (outgoing id, incoming id). */
    fun getTransferPairs(context: Context): List<Pair<String, String>> {
        val arr = readJsonArray(context, KEY_TRANSFER_PAIRS)
        return (0 until arr.length()).mapNotNull { arr.optJSONArray(it) }
            .map { resolveId(context, it.optString(0)) to resolveId(context, it.optString(1)) }
    }

    @Synchronized
    fun addTransferPair(context: Context, outId: String, inId: String) =
        saveTransferPairs(context, getTransferPairs(context) + (outId to inId))

    @Synchronized
    fun splitTransferPair(context: Context, pair: Pair<String, String>) {
        saveTransferPairs(context, getTransferPairs(context) - pair)
        val ids = (getNotTransferIds(context) + BankTransfers.withTwins(context, pair.toList())).distinct()
        prefs(context).edit().putString(KEY_NOT_TRANSFERS, JSONArray(ids.takeLast(200)).toString()).apply()
    }

    private fun saveTransferPairs(context: Context, pairs: List<Pair<String, String>>) {
        val arr = JSONArray(pairs.takeLast(100).map { JSONArray(it.toList()) })
        prefs(context).edit().putString(KEY_TRANSFER_PAIRS, arr.toString()).apply()
    }

    fun getNotTransferIds(context: Context): List<String> {
        val arr = readJsonArray(context, KEY_NOT_TRANSFERS)
        return (0 until arr.length()).map { resolveId(context, arr.optString(it)) }
    }

    /** The user says this payment is a transfer after all. */
    @Synchronized
    fun forgetNotTransfer(context: Context, ids: List<String>) {
        val kept = getNotTransferIds(context) - ids.toSet()
        prefs(context).edit().putString(KEY_NOT_TRANSFERS, JSONArray(kept).toString()).apply()
    }

    /**
     * A notification of one of the user's banks whose text Android did not show to Cashew.
     * Returns false for one that only repeats the last, such as a group summary.
     */
    @Synchronized
    fun addHiddenNotification(context: Context, bank: String, time: Long): Boolean {
        val all = hiddenNotifications(context)
        if (all.any { it.optString("bank") == bank && abs(it.optLong("time") - time) < HIDDEN_REPEAT_MS }) return false
        saveHidden(context, all + JSONObject().put("bank", bank).put("time", time))
        return true
    }

    /** Uses up a hidden notification of this bank posted around [time], each of them once. */
    @Synchronized
    fun takeHiddenNotification(context: Context, bank: String, time: Long, windowMs: Long): Boolean {
        val all = hiddenNotifications(context)
        val hit = all.filter { it.optString("bank") == bank && !it.optBoolean("used") }
            .minByOrNull { abs(it.optLong("time") - time) }
            ?.takeIf { abs(it.optLong("time") - time) <= windowMs } ?: return false
        hit.put("used", true)
        saveHidden(context, all)
        return true
    }

    private fun hiddenNotifications(context: Context): List<JSONObject> {
        val arr = readJsonArray(context, KEY_HIDDEN)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun saveHidden(context: Context, all: List<JSONObject>) =
        prefs(context).edit().putString(KEY_HIDDEN, JSONArray(all.takeLast(20)).toString()).apply()

    /** Sides of a transfer that no notification told us about, only the other side did. */
    fun getAssumedIds(context: Context): List<String> {
        val arr = readJsonArray(context, KEY_ASSUMED)
        return (0 until arr.length()).map { resolveId(context, arr.optString(it)) }
    }

    @Synchronized
    fun setAssumed(context: Context, id: String, assumed: Boolean) {
        val ids = getAssumedIds(context) - id + (if (assumed) listOf(id) else emptyList())
        prefs(context).edit().putString(KEY_ASSUMED, JSONArray(ids.takeLast(50)).toString()).apply()
    }

    /** True once per day for each kind of notice. */
    @Synchronized
    fun claimNotice(context: Context, kind: String): Boolean {
        val sent = readJsonObject(context, KEY_NOTICES)
        val now = System.currentTimeMillis()
        if (now - sent.optLong(kind, 0L) < HASH_KEEP_MS) return false
        prefs(context).edit().putString(KEY_NOTICES, sent.put(kind, now).toString()).apply()
        return true
    }

    fun getTransferStateJson(context: Context): String = JSONObject()
        .put("items", JSONArray(getAllCachedTx(context).map { it.toJsonObject() }))
        .put("notTransfers", JSONArray(getNotTransferIds(context)))
        .toString()

    /** True the first time this exact bank notification is seen, also across restarts. */
    @Synchronized
    fun claimBankNotification(context: Context, key: String): Boolean {
        val seen = readJsonArray(context, KEY_SEEN_BANK_NOTIFICATIONS)
        val keys = (0 until seen.length()).map { seen.optString(it) }
        if (key in keys) return false
        prefs(context).edit()
            .putString(KEY_SEEN_BANK_NOTIFICATIONS, JSONArray((keys + key).takeLast(200)).toString())
            .apply()
        return true
    }

    @Synchronized
    fun isDuplicateNotificationHash(context: Context, hash: String, windowMs: Long = 30_000L): Boolean {
        val now = System.currentTimeMillis()
        val arr = readJsonArray(context, KEY_RECENT_HASHES)
        val kept = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val ts = obj.optLong("ts", 0L)
            val h = obj.optString("h", "")
            if (now - ts <= HASH_KEEP_MS) {
                kept.put(obj)
                if (h == hash && now - ts <= windowMs) found = true
            }
        }
        if (!found) {
            kept.put(JSONObject().apply {
                put("h", hash)
                put("ts", now)
            })
        }
        prefs(context).edit().putString(KEY_RECENT_HASHES, kept.toString()).apply()
        return found
    }

    @Synchronized
    fun cacheTx(context: Context, tx: BankTxRecord) {
        val map = readJsonObject(context, KEY_TX_CACHE)
        map.put(tx.id, tx.toJsonObject().apply { put("_cachedAt", System.currentTimeMillis()) })
        // Keep only the most recent entries
        val keys = mutableListOf<Pair<String, Long>>()
        val it = map.keys()
        while (it.hasNext()) {
            val k = it.next()
            val ts = map.optJSONObject(k)?.optLong("_cachedAt", 0L) ?: 0L
            keys.add(k to ts)
        }
        if (keys.size > MAX_CACHED_TX) {
            keys.sortBy { it.second }
            for (i in 0 until keys.size - MAX_CACHED_TX) {
                map.remove(keys[i].first)
            }
        }
        prefs(context).edit().putString(KEY_TX_CACHE, map.toString()).apply()
    }

    @Synchronized
    fun getCachedTx(context: Context, txId: String): BankTxRecord? {
        val obj = readJsonObject(context, KEY_TX_CACHE).optJSONObject(resolveId(context, txId)) ?: return null
        return BankTxRecord.fromJsonObject(obj)
    }

    @Synchronized
    fun getAllCachedTx(context: Context): List<BankTxRecord> {
        val map = readJsonObject(context, KEY_TX_CACHE)
        return map.keys().asSequence().mapNotNull { map.optJSONObject(it) }
            .map { BankTxRecord.fromJsonObject(it) }.toList()
    }

    /** Payments recorded while the server was unreachable and not matched to a server entry yet. */
    fun getUnsentLocalTx(context: Context): List<BankTxRecord> =
        getAllCachedTx(context).filter { it.id.startsWith(LOCAL_PREFIX) }

    /** Follows a local id to the server id that replaced it. */
    fun resolveId(context: Context, txId: String): String =
        if (txId.startsWith(LOCAL_PREFIX)) {
            readJsonObject(context, KEY_LOCAL_ALIASES).optString(txId, "").ifBlank { txId }
        } else {
            txId
        }

    /** The id the visible notification was posted under, which may be an earlier local id. */
    fun notificationKey(context: Context, txId: String): String {
        val aliases = readJsonObject(context, KEY_LOCAL_ALIASES)
        return aliases.keys().asSequence().firstOrNull { aliases.optString(it) == txId } ?: txId
    }

    /**
     * Replaces an offline record with its server entry, keeping whatever the user already chose.
     * The local row is removed from Cashew so the payment is not counted twice.
     */
    @Synchronized
    fun replaceLocalTx(context: Context, local: BankTxRecord, server: BankTxRecord): BankTxRecord {
        linkBankNotification(context, server.id, local.id)
        val decisions = readJsonObject(context, KEY_DECISIONS)
        decisions.optJSONObject(local.id)?.let {
            decisions.put(server.id, it)
            decisions.remove(local.id)
        }
        val aliases = readJsonObject(context, KEY_LOCAL_ALIASES).apply { put(local.id, server.id) }
        val cache = readJsonObject(context, KEY_TX_CACHE).apply { remove(local.id) }
        prefs(context).edit()
            .putString(KEY_DECISIONS, decisions.toString())
            .putString(KEY_LOCAL_ALIASES, trimOldest(aliases, 50).toString())
            .putString(KEY_TX_CACHE, cache.toString())
            .apply()
        enqueuePendingUpdate(context, local.copy(status = "ignored"))
        val merged = withDecision(context, server)
        cacheTx(context, merged)
        enqueuePendingUpdate(context, merged)
        return merged
    }

    /** Local ids start with a timestamp, so sorting them by name is sorting them by age. */
    private fun trimOldest(obj: JSONObject, max: Int): JSONObject {
        val keys = obj.keys().asSequence().toList().sorted()
        keys.dropLast(max).forEach { obj.remove(it) }
        return obj
    }

    @Synchronized
    fun saveDecision(context: Context, txId: String, ignored: Boolean, category: String?, title: String?) {
        if (txId.startsWith(TEST_PREFIX)) return
        val all = readJsonObject(context, KEY_DECISIONS)
        val previous = all.optJSONObject(txId)
        val entry = JSONObject().apply {
            put("ignored", ignored)
            put("category", category ?: previous?.optString("category", "") ?: "")
            put("title", title ?: previous?.optString("title", "") ?: "")
            put("rev", maxOf(System.currentTimeMillis(), (previous?.optLong("rev") ?: 0L) + 1))
        }
        all.put(txId, entry)
        prefs(context).edit().putString(KEY_DECISIONS, all.toString()).apply()
    }

    @Synchronized
    fun getDecisions(context: Context): List<PendingDecision> {
        val all = readJsonObject(context, KEY_DECISIONS)
        return all.keys().asSequence().mapNotNull { id ->
            val o = all.optJSONObject(id) ?: return@mapNotNull null
            PendingDecision(
                txId = id,
                ignored = o.optBoolean("ignored"),
                categoryName = o.optString("category", "").ifBlank { null },
                title = o.optString("title", "").ifBlank { null },
                revision = o.optLong("rev")
            )
        }.toList()
    }

    /** Forgets a decision once sent, unless the user changed it again in the meantime. */
    @Synchronized
    fun clearDecision(context: Context, decision: PendingDecision) {
        val all = readJsonObject(context, KEY_DECISIONS)
        if (all.optJSONObject(decision.txId)?.optLong("rev") != decision.revision) return
        all.remove(decision.txId)
        prefs(context).edit().putString(KEY_DECISIONS, all.toString()).apply()
    }

    /** Server data with the user's unsent choice on top, so a refresh never undoes it. */
    fun withDecision(context: Context, tx: BankTxRecord): BankTxRecord {
        val d = getDecisions(context).firstOrNull { it.txId == tx.id } ?: return tx
        return tx.copy(
            status = if (d.ignored) "ignored" else "active",
            categoryName = d.categoryName ?: tx.categoryName,
            title = d.title ?: tx.title
        )
    }

    @Synchronized
    fun enqueuePendingUpdate(context: Context, tx: BankTxRecord) {
        if (tx.id.startsWith(TEST_PREFIX)) return
        val arr = readJsonArray(context, KEY_PENDING_UPDATES)
        val updated = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") != tx.id) {
                updated.put(obj)
            }
        }
        updated.put(tx.toJsonObject())
        prefs(context).edit().putString(KEY_PENDING_UPDATES, updated.toString()).apply()
    }

    /** Hands over the oldest waiting updates and forgets them. Call until it returns "[]". */
    @Synchronized
    fun drainPendingUpdates(context: Context, limit: Int = 200): String {
        val all = readJsonArray(context, KEY_PENDING_UPDATES)
        val items = (0 until all.length()).map { all.get(it) }
        prefs(context).edit()
            .putString(KEY_PENDING_UPDATES, JSONArray(items.drop(limit)).toString())
            .apply()
        return JSONArray(items.take(limit)).toString()
    }

    const val LOG_HIDDEN = "Android đã ẩn nội dung thông báo này"
    const val LOG_NOT_A_PAYMENT = "Bỏ qua (không khớp biến động)"

    /**
     * For finding out why a payment was missed. Notifications that are not payments, such as OTP
     * codes, are logged without their text, and balances are masked, also in older entries.
     */
    @Synchronized
    fun addRecentLog(context: Context, pkg: String, title: String, text: String, result: String) {
        val arr = readJsonArray(context, KEY_RECENT_LOGS)
        val list = mutableListOf<JSONObject>()
        val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
        }
        list.add(JSONObject().apply {
            put("time", fmt.format(Date()))
            put("package", pkg)
            put("title", title.take(80))
            put("text", text.take(200))
            put("result", result.take(120))
        })
        for (i in 0 until arr.length()) {
            if (list.size >= 20) break
            arr.optJSONObject(i)?.let { list.add(it) }
        }
        list.forEach { entry ->
            val keep = entry.optString("result") !in setOf(LOG_NOT_A_PAYMENT, LOG_HIDDEN)
            for (key in listOf("title", "text")) {
                entry.put(key, if (keep) BankNotificationParser.maskBalance(entry.optString(key)) else "")
            }
        }
        prefs(context).edit().putString(KEY_RECENT_LOGS, JSONArray(list).toString()).apply()
    }

    fun getRecentLogsJson(context: Context): String =
        prefs(context).getString(KEY_RECENT_LOGS, "[]") ?: "[]"

    private fun readJsonArray(context: Context, key: String): JSONArray {
        val raw = prefs(context).getString(key, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun readJsonObject(context: Context, key: String): JSONObject {
        val raw = prefs(context).getString(key, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    fun formatVnd(amount: Double): String {
        val symbols = DecimalFormatSymbols(Locale("vi", "VN")).apply {
            groupingSeparator = '.'
            decimalSeparator = ','
        }
        val formatter = DecimalFormat("#,##0", symbols)
        return "${formatter.format(kotlin.math.round(kotlin.math.abs(amount)))}₫"
    }

    fun nowIsoUtc(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())

    fun nowVietnamDateTime(): String = vietnamDateTime(System.currentTimeMillis())

    fun vietnamDateTime(millis: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
    }.format(Date(millis))
}
