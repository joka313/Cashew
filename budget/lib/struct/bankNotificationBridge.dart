import 'dart:convert';

import 'package:budget/colors.dart';
import 'package:budget/database/tables.dart';
import 'package:budget/struct/cloudflareSync.dart';
import 'package:budget/struct/bankTransfers.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/widgets/navigationFramework.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

class SupportedBankApp {
  const SupportedBankApp({
    required this.packageName,
    required this.label,
  });

  final String packageName;
  final String label;
}

const List<SupportedBankApp> kSupportedBankApps = [
  SupportedBankApp(packageName: "com.mbmobile", label: "MBBank"),
  SupportedBankApp(packageName: "com.vnpay.vpbankonline", label: "VPBank NEO"),
  SupportedBankApp(packageName: "com.VCB", label: "Vietcombank"),
  SupportedBankApp(packageName: "vn.com.techcombank.bb.app", label: "Techcombank"),
  SupportedBankApp(packageName: "com.vnpay.bidv", label: "BIDV"),
  SupportedBankApp(packageName: "mobile.acb.com.vn", label: "ACB"),
  SupportedBankApp(packageName: "com.tpb.mb.gprsandroid", label: "TPBank"),
  SupportedBankApp(packageName: "com.vietinbank.ipay", label: "VietinBank"),
  SupportedBankApp(packageName: "com.vib.myvib2", label: "VIB"),
  SupportedBankApp(packageName: "com.sacombank.ewallet", label: "Sacombank"),
  SupportedBankApp(packageName: "io.lifestyle.plus", label: "Timo"),
  SupportedBankApp(packageName: "com.mservice.momotransfer", label: "MoMo"),
  SupportedBankApp(packageName: "vn.com.vng.zalopay", label: "ZaloPay"),
];

class BankTransferState {
  const BankTransferState({
    this.recentItems = const [],
    this.notTransferIds = const {},
  });

  final List<Map<String, dynamic>> recentItems;

  /// Payments the user said were not transfers between their own accounts.
  final Set<String> notTransferIds;
}

class BankNotificationBridge {
  BankNotificationBridge._();

  static final BankNotificationBridge instance = BankNotificationBridge._();

  static const MethodChannel _channel =
      MethodChannel("com.budget.tracker_app/bank_notifications");

  bool _initialized = false;
  bool _draining = false;

  static bool get isSupported =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  Future<void> initialize() async {
    if (!isSupported || _initialized) return;
    _initialized = true;
    _channel.setMethodCallHandler((MethodCall call) async {
      if (call.method == "onNativeBankTxChanged") {
        await drainAndImportPendingTransactions();
      }
    });
    await syncNativeConfig();
    await drainAndImportPendingTransactions();
  }

  Future<bool> isNotificationAccessGranted() async {
    if (!isSupported) return false;
    try {
      final bool? granted =
          await _channel.invokeMethod<bool>("isNotificationAccessGranted");
      return granted == true;
    } catch (_) {
      return false;
    }
  }

  /// Permission alone is not enough: Android must also have connected Cashew.
  Future<bool> isBankListenerConnected() async {
    if (!isSupported) return false;
    try {
      return await _channel.invokeMethod<bool>("isBankListenerConnected") ==
          true;
    } catch (_) {
      return false;
    }
  }

  Future<void> openNotificationAccessSettings() async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod("openNotificationAccessSettings");
    } catch (_) {}
  }

  Future<bool> isPostNotificationGranted() async {
    if (!isSupported) return false;
    try {
      final bool? granted =
          await _channel.invokeMethod<bool>("isPostNotificationGranted");
      return granted == true;
    } catch (_) {
      return false;
    }
  }

  Future<bool> requestPostNotificationPermission() async {
    if (!isSupported) return false;
    try {
      final bool? granted = await _channel
          .invokeMethod<bool>("requestPostNotificationPermission");
      return granted == true;
    } catch (_) {
      return false;
    }
  }

  Future<void> syncNativeConfig() async {
    if (!isSupported) return;
    try {
      final String workerUrl =
          (appStateSettings["cloudflareWorkerUrl"] ?? "").toString().trim();
      final String syncToken =
          (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();
      final bool listenerEnabled =
          appStateSettings["bankNotificationListenerEnabled"] != false;

      final dynamic rawPackages = appStateSettings["bankNotificationPackages"];
      final List<String> enabledPackages = rawPackages is List
          ? rawPackages.map((e) => e.toString()).where((e) => e.isNotEmpty).toList()
          : <String>["com.mbmobile", "com.vnpay.vpbankonline"];

      final List<TransactionWallet> wallets = await database.getAllWallets();

      final List<TransactionCategory> cats =
          await database.getAllCategories(includeSubCategories: false);
      final List<String> expenseCats = cats
          .where((c) => c.categoryPk != "0" && !c.income && c.name.trim().isNotEmpty)
          .map((c) => c.name.trim())
          .toList();
      final List<String> incomeCats = cats
          .where((c) => c.categoryPk != "0" && c.income && c.name.trim().isNotEmpty)
          .map((c) => c.name.trim())
          .toList();

      await _channel.invokeMethod("syncConfig", {
        "workerUrl": workerUrl,
        "syncToken": syncToken,
        "listenerEnabled": listenerEnabled,
        "enabledPackages": enabledPackages,
        "expenseCategories": expenseCats,
        "incomeCategories": incomeCats,
        "source": (appStateSettings["bankTxSource"] ?? "both").toString(),
        "style": (appStateSettings["bankNotificationStyle"] ?? "grid").toString(),
        // Without two separate accounts there is nothing to transfer between
        "recordsTransfers":
            resolveBankWalletFk(wallets: wallets, gateway: "MBBank") !=
                resolveBankWalletFk(wallets: wallets, gateway: "VPBank"),
        "categoryLooks": [
          for (final TransactionCategory c in cats)
            {
              "name": c.name.trim(),
              if (c.colour != null) "color": HexColor(c.colour).value,
              if (c.iconName != null) "icon": c.iconName,
              if (c.emojiIconName != null) "emoji": c.emojiIconName,
            },
        ],
      });
    } catch (e) {
      print("BankNotificationBridge.syncNativeConfig failed: $e");
    }
  }

  /// Sends category changes made in notifications and announces anything new.
  /// Call before reading the inbox, otherwise the server's older category would
  /// replace the one just chosen.
  Future<void> syncInboxNow() async {
    if (!isSupported) return;
    try {
      await _channel
          .invokeMethod("syncInboxNow")
          .timeout(const Duration(seconds: 20));
    } catch (e) {
      print("BankNotificationBridge.syncInboxNow failed: $e");
    }
  }

  Future<void> openBatterySettings() async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod("openBatterySettings");
    } catch (_) {}
  }

  /// What the phone knows about recent payments, to recognise transfers with.
  Future<BankTransferState> getTransferState() async {
    if (!isSupported) return const BankTransferState();
    try {
      final String? raw =
          await _channel.invokeMethod<String>("getTransferState");
      final dynamic decoded = jsonDecode(raw ?? "{}");
      if (decoded is! Map) return const BankTransferState();
      return BankTransferState(
        recentItems: ((decoded["items"] as List?) ?? [])
            .whereType<Map>()
            .map((m) => Map<String, dynamic>.from(m))
            .toList(),
        notTransferIds: ((decoded["notTransfers"] as List?) ?? [])
            .map((e) => e.toString())
            .toSet(),
      );
    } catch (e) {
      print("BankNotificationBridge.getTransferState failed: $e");
      return const BankTransferState();
    }
  }

  Future<int> drainAndImportPendingTransactions() async {
    if (!isSupported || _draining) return 0;
    _draining = true;
    int applied = 0;
    try {
      final String? raw =
          await _channel.invokeMethod<String>("drainPendingBankUpdates");
      if (raw == null || raw.trim().isEmpty || raw.trim() == "[]") return 0;
      final dynamic decoded = jsonDecode(raw);
      if (decoded is! List) return 0;

      final List<TransactionCategory> allCategories =
          await database.getAllCategories(includeSubCategories: true);
      final List<TransactionWallet> allWallets = await database.getAllWallets();
      final List<Transaction> allTransactions =
          await database.getAllNewTransactions(DateTime(0));

      final BankTransferState transferState = await getTransferState();
      final Set<String> touchedIds = {};

      for (final dynamic item in decoded) {
        if (item is! Map) continue;
        final Map<String, dynamic> map = Map<String, dynamic>.from(item);
        final String id = (map["id"] ?? "").toString();
        if (id.isEmpty || id.startsWith("test_")) continue;
        final bool changed = await applyBankInboxItem(
          rawItem: map,
          allCategories: allCategories,
          allWallets: allWallets,
          allTransactions: allTransactions,
          notTransferIds: transferState.notTransferIds,
        );
        touchedIds.add(id);
        if (changed) applied++;
      }

      applied += await recordOwnBankTransfers(
        pool: transferState.recentItems,
        touchedIds: touchedIds,
        notTransferIds: transferState.notTransferIds,
        allWallets: allWallets,
        allTransactions: allTransactions,
        walletFor: (String gateway) =>
            resolveBankWalletFk(wallets: allWallets, gateway: gateway),
      );

      if (applied > 0) {
        renderHomePageWidgetsKey.currentState?.refreshState();
        if (isCloudflareSyncConfigured) {
          scheduleCloudflareUpload();
        }
      }
    } catch (e) {
      print("BankNotificationBridge.drainAndImportPendingTransactions failed: $e");
    } finally {
      _draining = false;
    }
    return applied;
  }

  Future<void> sendTestNotification(String style) async {
    if (!isSupported) return;
    try {
      await syncNativeConfig();
      await _channel.invokeMethod("sendTestNotification", {"style": style});
    } catch (e) {
      print("BankNotificationBridge.sendTestNotification failed: $e");
    }
  }

  Future<List<Map<String, String>>> getRecentNotificationLogs() async {
    if (!isSupported) return [];
    try {
      final String? raw =
          await _channel.invokeMethod<String>("getRecentNotificationLogs");
      if (raw == null || raw.trim().isEmpty) return [];
      final dynamic decoded = jsonDecode(raw);
      if (decoded is! List) return [];
      return decoded
          .whereType<Map>()
          .map((m) => m.map((k, v) => MapEntry(k.toString(), v.toString())))
          .toList();
    } catch (_) {
      return [];
    }
  }

  Future<void> refreshAllNativeWidgets() async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod("refreshAllWidgets");
    } catch (_) {}
  }
}
