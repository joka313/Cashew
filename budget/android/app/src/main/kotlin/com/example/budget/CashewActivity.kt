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
import org.json.JSONObject
import java.util.concurrent.Executors

class CashewActivity : FlutterFragmentActivity() {
    companion object {
        private const val CHANNEL = "com.budget.tracker_app/bank_notifications"
        private const val REQ_POST_NOTIF = 7314
    }

    private var methodChannel: MethodChannel? = null
    private var pendingPermissionResult: MethodChannel.Result? = null
    private var receiverRegistered = false
    private val background = Executors.newCachedThreadPool()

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

                "syncConfig" -> inBankProcess(result) {
                    BankProcess.call(applicationContext, "syncConfig", JSONObject(call.arguments as Map<*, *>).toString())
                    true
                }

                "syncInboxNow", "isBankListenerConnected" -> inBankProcess(result) {
                    BankProcess.call(applicationContext, call.method)?.getBoolean(BankProcess.RESULT) ?: false
                }

                "openBatterySettings" -> {
                    result.success(openBatterySettings())
                }

                "drainPendingBankUpdates" -> inBankProcess(result) {
                    BankProcess.drainPendingUpdates(applicationContext)
                }

                "getTransferState", "getRecentNotificationLogs" -> inBankProcess(result) {
                    BankProcess.call(applicationContext, call.method)?.getString(BankProcess.RESULT)
                }

                "sendTestNotification" -> inBankProcess(result) {
                    BankProcess.call(applicationContext, "sendTestNotification", call.argument<String>("style"))
                    true
                }

                "isIconAlwaysDark" -> result.success(LauncherIcon.isAlwaysDark(this))

                "setIconAlwaysDark" -> {
                    LauncherIcon.setAlwaysDark(this, call.arguments == true)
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

    private fun inBankProcess(result: MethodChannel.Result, work: () -> Any?) {
        background.execute {
            val value = work()
            runOnUiThread { result.success(value) }
        }
    }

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
