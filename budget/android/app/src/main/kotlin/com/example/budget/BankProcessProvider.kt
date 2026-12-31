package com.budget.tracker_app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reading bank notifications runs in its own small process (":bank"), because Android keeps that
 * process alive all day. The rest of Cashew can then be frozen or removed from memory as soon as
 * the user leaves it.
 *
 * [CashewNativeStore] belongs to that process alone: shared preferences are not safe to use from
 * two processes. The Cashew screen reaches it only through [BankProcess].
 */
class BankProcessProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context).applicationContext
        val out = Bundle()
        when (method) {
            "syncConfig" -> syncConfig(app, JSONObject(arg ?: "{}"))
            "syncInboxNow" -> out.putBoolean(BankProcess.RESULT, BankInboxSync.run(app))
            "isBankListenerConnected" -> {
                BankNotificationListenerService.reconnectIfNeeded(app)
                out.putBoolean(BankProcess.RESULT, BankNotificationListenerService.isConnected)
            }
            "drainPendingBankUpdates" ->
                out.putString(BankProcess.RESULT, CashewNativeStore.drainPendingUpdates(app))
            "getTransferState" ->
                out.putString(BankProcess.RESULT, CashewNativeStore.getTransferStateJson(app))
            "getRecentNotificationLogs" ->
                out.putString(BankProcess.RESULT, CashewNativeStore.getRecentLogsJson(app))
            "sendTestNotification" ->
                BankTxNotificationHelper.showSample(app, arg ?: CashewNativeStore.getStyle(app))
        }
        return out
    }

    private fun syncConfig(app: Context, config: JSONObject) {
        fun strings(key: String): List<String>? = config.optJSONArray(key)?.let { a ->
            (0 until a.length()).map { a.optString(it) }
        }
        CashewNativeStore.syncConfig(
            context = app,
            workerUrl = config.optString("workerUrl"),
            syncToken = config.optString("syncToken"),
            listenerEnabled = config.optBoolean("listenerEnabled", true),
            enabledPackages = strings("enabledPackages")?.toSet() ?: CashewNativeStore.DEFAULT_PACKAGES,
            expenseCategories = strings("expenseCategories").orEmpty(),
            incomeCategories = strings("incomeCategories").orEmpty(),
            source = config.optString("source", CashewNativeStore.SOURCE_BOTH),
            style = config.optString("style", CashewNativeStore.STYLE_GRID),
            recordsTransfers = config.optBoolean("recordsTransfers"),
            categoryLooks = readLooks(config.optJSONArray("categoryLooks") ?: JSONArray())
        )
        BankInboxSyncJobService.scheduleOrCancel(app)
        SePayLiveService.startOrStop(app)
        BankNotificationListenerService.reconnectIfNeeded(app)
    }

    private fun readLooks(raw: JSONArray): Map<String, CategoryLook> =
        (0 until raw.length()).mapNotNull { raw.optJSONObject(it) }.associate {
            it.optString("name") to CategoryLook(
                color = if (it.has("color")) it.optLong("color").toInt() else null,
                iconName = it.optString("icon").ifBlank { null },
                emoji = it.optString("emoji").ifBlank { null }
            )
        }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

/** How the Cashew screen talks to the ":bank" process. Blocks, so never call it on the main thread. */
object BankProcess {
    const val RESULT = "result"

    /** Null when that process could not be reached. */
    fun call(context: Context, method: String, arg: String? = null): Bundle? {
        // An "unstable" client: if the other process dies, this one must not be taken down with it
        val client = context.contentResolver
            .acquireUnstableContentProviderClient("${context.packageName}.bank") ?: return null
        return try {
            client.call(method, arg, null)
        } catch (_: Exception) {
            null
        } finally {
            @Suppress("DEPRECATION")
            client.release()
        }
    }

    /** The provider hands over a limited number at a time to stay within Android's message size. */
    fun drainPendingUpdates(context: Context): String {
        val all = JSONArray()
        while (true) {
            val part = JSONArray(call(context, "drainPendingBankUpdates")?.getString(RESULT) ?: "[]")
            if (part.length() == 0) return all.toString()
            for (i in 0 until part.length()) all.put(part.get(i))
        }
    }
}
