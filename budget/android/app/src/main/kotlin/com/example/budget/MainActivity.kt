package com.budget.tracker_app

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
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
                        incomeCategories = incomeCats
                    )
                    BankInboxSyncJobService.scheduleOrCancel(applicationContext)
                    result.success(true)
                }

                "drainPendingBankUpdates" -> {
                    result.success(CashewNativeStore.drainPendingUpdates(applicationContext))
                }

                "getRecentNotificationLogs" -> {
                    result.success(CashewNativeStore.getRecentLogsJson(applicationContext))
                }

                "sendTestNotification" -> {
                    val cats = CashewNativeStore.getCategories(applicationContext, "out")
                    val primary = cats.firstOrNull() ?: "Dining"
                    val ordered = CashewNativeStore.normalizeCategories(cats, primary, listOf(primary))
                    val sample = BankTxRecord(
                        id = "test_sample_mb",
                        gateway = "MBBank",
                        transferType = "out",
                        amount = 55000.0,
                        title = "Highlands Coffee (Thử nghiệm)",
                        content = "GD: -55,000VND | ND: Highlands Coffee (Mau thu nghiem)",
                        referenceCode = null,
                        transactionDate = CashewNativeStore.nowVietnamDateTime(),
                        categoryName = primary,
                        status = "active",
                        updatedAt = CashewNativeStore.nowIsoUtc(),
                        suggestions = listOf(primary),
                        categories = ordered
                    )
                    CashewNativeStore.cacheTx(applicationContext, sample)
                    BankTxNotificationHelper.showInteractiveNotification(
                        applicationContext,
                        sample,
                        page = 0,
                        statusBanner = "Mẫu thử nghiệm · Kéo xuống chọn danh mục:"
                    )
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

    private fun isNotificationAccessGranted(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        return enabled.contains(packageName)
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
