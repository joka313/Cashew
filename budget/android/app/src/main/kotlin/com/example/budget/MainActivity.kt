package com.budget.tracker_app

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterFragmentActivity() {
    companion object {
        private const val CHANNEL = "com.budget.tracker_app/bank_notifications"
        private const val REQ_POST_NOTIF = 7314
    }

    private var methodChannel: MethodChannel? = null
    private var pendingPermissionResult: MethodChannel.Result? = null
    private var receiverRegistered = false

    private val bankTxChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            runOnUiThread {
                methodChannel?.invokeMethod("onNativeBankTxChanged", null)
            }
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
        methodChannel = channel

        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "isNotificationAccessGranted" -> {
                    result.success(isNotificationAccessGranted())
                }

                "openNotificationAccessSettings" -> {
                    try {
                        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(intent)
                        result.success(true)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }

                "isPostNotificationGranted" -> {
                    result.success(isPostNotificationGranted())
                }

                "requestPostNotificationPermission" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        result.success(true)
                    } else if (isPostNotificationGranted()) {
                        result.success(true)
                    } else {
                        pendingPermissionResult = result
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            REQ_POST_NOTIF
                        )
                    }
                }

                "syncConfig" -> {
                    val workerUrl = call.argument<String>("workerUrl") ?: ""
                    val syncToken = call.argument<String>("syncToken") ?: ""
                    val listenerEnabled = call.argument<Boolean>("listenerEnabled") ?: true
                    val packagesList = call.argument<List<String>>("enabledPackages")
                        ?: CashewNativeStore.DEFAULT_PACKAGES.toList()
                    val expenseCats = call.argument<List<String>>("expenseCategories") ?: emptyList()
                    val incomeCats = call.argument<List<String>>("incomeCategories") ?: emptyList()

                    CashewNativeStore.syncConfig(
                        context = applicationContext,
                        workerUrl = workerUrl,
                        syncToken = syncToken,
                        listenerEnabled = listenerEnabled,
                        enabledPackages = packagesList.toSet(),
                        expenseCategories = expenseCats,
                        incomeCategories = incomeCats,
                        source = call.argument<String>("source") ?: CashewNativeStore.SOURCE_BOTH,
                        style = call.argument<String>("style") ?: CashewNativeStore.STYLE_GRID,
                        recordsTransfers = call.argument<Boolean>("recordsTransfers") ?: false,
                        categoryLooks = readCategoryLooks(call.argument<List<Map<String, Any?>>>("categoryLooks"))
                    )
                    BankInboxSyncJobService.scheduleOrCancel(applicationContext)
                    SePayLiveService.startOrStop(applicationContext)
                    BankNotificationListenerService.reconnectIfNeeded(applicationContext)
                    result.success(true)
                }

                "syncInboxNow" -> {
                    BankInboxSync.runAsync(applicationContext) { ok ->
                        runOnUiThread { result.success(ok) }
                    }
                }

                "isBankListenerConnected" -> {
                    BankNotificationListenerService.reconnectIfNeeded(applicationContext)
                    result.success(BankNotificationListenerService.isConnected)
                }

                "openBatterySettings" -> {
                    result.success(openBatterySettings())
                }

                "drainPendingBankUpdates" -> {
                    result.success(CashewNativeStore.drainPendingUpdates(applicationContext))
                }

                "getTransferState" -> {
                    result.success(CashewNativeStore.getTransferStateJson(applicationContext))
                }

                "getRecentNotificationLogs" -> {
                    result.success(CashewNativeStore.getRecentLogsJson(applicationContext))
                }

                "sendTestNotification" -> {
                    sendTestNotification(call.argument<String>("style") ?: CashewNativeStore.getStyle(this))
                    result.success(true)
                }

                "refreshAllWidgets" -> {
                    refreshAllAppWidgets()
                    result.success(true)
                }

                else -> result.notImplemented()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            val filter = IntentFilter(CashewNativeStore.ACTION_BANK_TX_CHANGED)
            ContextCompat.registerReceiver(
                this,
                bankTxChangedReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    override fun onStop() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(bankTxChangedReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_POST_NOTIF) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            pendingPermissionResult?.success(granted)
            pendingPermissionResult = null
        }
    }

    private fun isNotificationAccessGranted(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)

    private fun readCategoryLooks(raw: List<Map<String, Any?>>?): Map<String, CategoryLook> =
        raw.orEmpty().mapNotNull { item ->
            val name = item["name"] as? String ?: return@mapNotNull null
            name to CategoryLook(
                color = (item["color"] as? Number)?.toInt(),
                iconName = item["icon"] as? String,
                emoji = item["emoji"] as? String
            )
        }.toMap()

    /** The app's own page first: that is where ColorOS keeps "allow background activity". */
    private fun openBatterySettings(): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
        return intents.any { intent ->
            try {
                startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }

    private fun sendTestNotification(style: String) {
        val categories = CashewNativeStore.getCategories(applicationContext, "out")
        val content = "Highlands Coffee"
        val guess = BankNotificationParser.predictLocalCategory(content, "out", categories)
        val sample = BankTxRecord(
            id = "${CashewNativeStore.TEST_PREFIX}$style",
            gateway = "MBBank",
            transferType = "out",
            amount = 55000.0,
            title = "Highlands Coffee (thử)",
            content = content,
            referenceCode = null,
            transactionDate = CashewNativeStore.nowVietnamDateTime(),
            categoryName = guess,
            status = "active",
            updatedAt = CashewNativeStore.nowIsoUtc(),
            suggestions = listOf(guess),
            categories = categories
        )
        CashewNativeStore.cacheTx(applicationContext, sample)
        BankTxNotificationHelper.showNewTransaction(applicationContext, sample)
    }

    private fun isPostNotificationGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun refreshAllAppWidgets() {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val providers = listOf(
            NetWorthWidgetProvider::class.java,
            NetWorthPlusWidgetProvider::class.java,
            PlusWidgetProvider::class.java,
            TransferWidgetProvider::class.java,
            BudgetWidgetProvider::class.java,
            AccountsListWidgetProvider::class.java,
            SpendingSummaryWidgetProvider::class.java,
            RecentTransactionsWidgetProvider::class.java,
            VietQrWidgetProvider::class.java
        )
        providers.forEach { cls ->
            val component = ComponentName(applicationContext, cls)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                val intent = Intent(applicationContext, cls).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                sendBroadcast(intent)
            }
        }
    }
}
