package com.budget.tracker_app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class IngestResponse(
    val ok: Boolean,
    val duplicate: Boolean,
    val tx: BankTxRecord
)

object BankWorkerApiClient {
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 10_000

    fun ingest(context: Context, tx: BankTxRecord): IngestResponse? {
        val baseUrl = CashewNativeStore.getWorkerUrl(context)
        val token = CashewNativeStore.getSyncToken(context)
        if (baseUrl.isEmpty() || token.isEmpty()) return null

        val body = JSONObject().apply {
            put("gateway", tx.gateway)
            put("transferType", tx.transferType)
            put("amount", tx.amount)
            put("content", tx.content)
            put("description", "Android Notification (${tx.gateway})")
            put("transactionDate", tx.transactionDate)
            if (!tx.referenceCode.isNullOrBlank()) {
                put("referenceCode", tx.referenceCode)
            }
        }

        val respStr = request("POST", "$baseUrl/api/bank-inbox/ingest", token, body.toString())
            ?: return null
        return try {
            val json = JSONObject(respStr)
            if (!json.optBoolean("ok", false)) return null
            val itemObj = json.optJSONObject("item") ?: return null
            val fallbackCats = CashewNativeStore.getCategories(context, tx.transferType)
            val txBase = BankTxRecord.fromJsonObject(itemObj, fallbackCats)

            val suggestions = mutableListOf<String>()
            val sugArr = json.optJSONArray("suggestions")
            if (sugArr != null) {
                for (i in 0 until sugArr.length()) {
                    val v = sugArr.optString(i).trim()
                    if (v.isNotEmpty() && !suggestions.contains(v)) suggestions.add(v)
                }
            }
            val categories = mutableListOf<String>()
            val catArr = json.optJSONArray("categories")
            if (catArr != null) {
                for (i in 0 until catArr.length()) {
                    val v = catArr.optString(i).trim()
                    if (v.isNotEmpty() && !categories.contains(v)) categories.add(v)
                }
            }
            val orderedCats = CashewNativeStore.normalizeCategories(
                categories.ifEmpty { fallbackCats },
                txBase.categoryName,
                suggestions.ifEmpty { txBase.suggestions }
            )
            IngestResponse(
                ok = true,
                duplicate = json.optBoolean("duplicate", false),
                tx = txBase.copy(
                    suggestions = suggestions.ifEmpty { txBase.suggestions.ifEmpty { listOf(txBase.categoryName) } },
                    categories = orderedCats
                )
            )
        } catch (_: Exception) {
            null
        }
    }

    enum class SendResult { SENT, RETRY_LATER, REJECTED }

    /** Sends what the user decided. REJECTED means the server will never accept it. */
    fun sendDecision(context: Context, decision: PendingDecision): SendResult {
        val hasEdit = decision.categoryName != null || decision.title != null
        if (hasEdit) {
            val edit = classify(context, decision.txId, "edit", decision.categoryName, decision.title)
            if (edit != SendResult.SENT || !decision.ignored) return edit
        }
        return classify(context, decision.txId, if (decision.ignored) "ignore" else "restore", null, null)
    }

    private fun classify(
        context: Context,
        txId: String,
        action: String,
        categoryName: String?,
        title: String?
    ): SendResult {
        val baseUrl = CashewNativeStore.getWorkerUrl(context)
        val token = CashewNativeStore.getSyncToken(context)
        if (baseUrl.isEmpty() || token.isEmpty()) return SendResult.RETRY_LATER

        val body = JSONObject().apply {
            put("action", action)
            if (!categoryName.isNullOrBlank()) put("categoryName", categoryName.trim())
            if (!title.isNullOrBlank()) put("title", title.trim())
        }
        val encodedId = URLEncoder.encode(txId, "UTF-8")
        val res = send("POST", "$baseUrl/api/bank-inbox/$encodedId/classify", token, body.toString())
        return when (res.code) {
            in 200..299 -> SendResult.SENT
            400, 404, 410, 422 -> SendResult.REJECTED
            else -> SendResult.RETRY_LATER
        }
    }

    fun fetchInboxSince(context: Context, since: String): List<BankTxRecord>? {
        val baseUrl = CashewNativeStore.getWorkerUrl(context)
        val token = CashewNativeStore.getSyncToken(context)
        if (baseUrl.isEmpty() || token.isEmpty()) return null

        val url = if (since.isNotBlank()) {
            "$baseUrl/api/bank-inbox?since=${URLEncoder.encode(since, "UTF-8")}"
        } else {
            "$baseUrl/api/bank-inbox"
        }
        val respStr = request("GET", url, token, null) ?: return null
        return try {
            val json = JSONObject(respStr)
            val arr = json.optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<BankTxRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = if (obj.optString("transfer_type", "out") == "in") "in" else "out"
                val cats = CashewNativeStore.getCategories(context, type)
                val record = BankTxRecord.fromJsonObject(obj, cats)
                list.add(
                    record.copy(
                        categories = CashewNativeStore.normalizeCategories(
                            record.categories,
                            record.categoryName,
                            record.suggestions
                        )
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private class HttpResult(val code: Int, val body: String?)

    private fun request(method: String, urlStr: String, token: String, jsonBody: String?): String? =
        send(method, urlStr, token, jsonBody).body

    /** Code 0 means the server could not be reached. */
    private fun send(method: String, urlStr: String, token: String, jsonBody: String?): HttpResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(jsonBody)
                        writer.flush()
                    }
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) return HttpResult(code, null)
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                reader.readText()
            }
            HttpResult(code, body)
        } catch (_: Exception) {
            HttpResult(0, null)
        } finally {
            conn?.disconnect()
        }
    }
}
