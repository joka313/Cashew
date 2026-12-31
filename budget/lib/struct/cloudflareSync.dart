import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:drift/drift.dart'
    show
        BooleanExpressionOperators,
        Constant,
        InsertMode,
        StringExpressionOperators,
        Value;
import 'package:budget/database/tables.dart';
import 'package:budget/functions.dart';
import 'package:budget/struct/bankNotificationBridge.dart';
import 'package:budget/struct/bankNotificationHelpers.dart';
import 'package:budget/struct/bankTransfers.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/struct/syncClient.dart';
import 'package:budget/struct/testBuild.dart';
import 'package:budget/widgets/globalSnackbar.dart';
import 'package:budget/widgets/navigationFramework.dart';
import 'package:budget/widgets/openPopup.dart';
import 'package:budget/widgets/openSnackbar.dart';
import 'package:budget/widgets/util/debouncer.dart';
import 'package:budget/widgets/walletEntry.dart';
import 'package:easy_localization/easy_localization.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

bool get isCloudflareSyncConfigured {
  final String url =
      (appStateSettings["cloudflareWorkerUrl"] ?? "").toString().trim();
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();
  return url.isNotEmpty && token.isNotEmpty;
}

String normalizeCloudflareWorkerUrl(String raw) {
  String cleaned = raw.trim();
  while (cleaned.endsWith("/")) {
    cleaned = cleaned.substring(0, cleaned.length - 1);
  }
  return cleaned;
}

({String url, String token}) parseCloudflarePairingCode(String raw) {
  final String trimmed = raw.trim();
  final int hashIndex = trimmed.indexOf("#");
  if (hashIndex > 0) {
    return (
      url: normalizeCloudflareWorkerUrl(trimmed.substring(0, hashIndex)),
      token: trimmed.substring(hashIndex + 1).trim(),
    );
  }
  return (url: normalizeCloudflareWorkerUrl(trimmed), token: "");
}

String buildCloudflarePairingCode() {
  final String url = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();
  if (url.isEmpty || token.isEmpty) return "";
  return "$url#$token";
}

class CloudflareHealthInfo {
  CloudflareHealthInfo({
    required this.ok,
    required this.bankTxCount,
    required this.clientCount,
    required this.snapshotCount,
    this.latestSnapshotAt,
  });

  final bool ok;
  final int bankTxCount;
  final int clientCount;
  final int snapshotCount;
  final String? latestSnapshotAt;
}

class CloudflareSnapshotInfo {
  CloudflareSnapshotInfo({
    required this.snapshotId,
    required this.clientId,
    required this.reason,
    required this.sizeBytes,
    required this.txCount,
    required this.createdAt,
  });

  final String snapshotId;
  final String clientId;
  final String reason;
  final int sizeBytes;
  final int txCount;
  final String createdAt;

  factory CloudflareSnapshotInfo.fromJson(Map<String, dynamic> json) {
    return CloudflareSnapshotInfo(
      snapshotId: (json["snapshot_id"] ?? "").toString(),
      clientId: (json["client_id"] ?? "").toString(),
      reason: (json["reason"] ?? "auto").toString(),
      sizeBytes: (json["size_bytes"] is num)
          ? (json["size_bytes"] as num).toInt()
          : int.tryParse((json["size_bytes"] ?? "0").toString()) ?? 0,
      txCount: (json["tx_count"] is num)
          ? (json["tx_count"] as num).toInt()
          : int.tryParse((json["tx_count"] ?? "0").toString()) ?? 0,
      createdAt: (json["created_at"] ?? "").toString(),
    );
  }
}

class CloudflareSyncResult {
  CloudflareSyncResult({
    required this.success,
    this.needsInitialRestore = false,
    this.pulledClients = 0,
    this.importedBankTx = 0,
    this.uploaded = false,
    this.errorMessage,
  });

  final bool success;
  final bool needsInitialRestore;
  final int pulledClients;
  final int importedBankTx;
  final bool uploaded;
  final String? errorMessage;
}

bool _cloudflareSyncRunning = false;
DateTime? lastCloudflareResumeSyncAttempt;
final Debouncer _cloudflareUploadDebounce = Debouncer(milliseconds: 5000);
final ValueNotifier<bool> cloudflareSyncingNotifier = ValueNotifier(false);

Map<String, String> _authHeaders(String token) => {
      "Authorization": "Bearer $token",
    };

Future<CloudflareHealthInfo> testCloudflareConnection(
  String rawUrl,
  String rawToken,
) async {
  final String baseUrl = normalizeCloudflareWorkerUrl(rawUrl);
  final String token = rawToken.trim();
  if (baseUrl.isEmpty || token.isEmpty) {
    throw Exception("Vui lòng nhập đủ Worker URL và Sync Token");
  }

  final http.Response res = await http
      .get(
        Uri.parse("$baseUrl/api/health"),
        headers: _authHeaders(token),
      )
      .timeout(const Duration(seconds: 15));

  if (res.statusCode == 401) {
    throw Exception("Sync Token không đúng (401)");
  }
  if (res.statusCode < 200 || res.statusCode >= 300) {
    throw Exception("Lỗi kết nối (${res.statusCode}): ${res.body}");
  }

  final Map<String, dynamic> data =
      jsonDecode(res.body) as Map<String, dynamic>;
  return CloudflareHealthInfo(
    ok: data["ok"] == true,
    bankTxCount: (data["bankTxCount"] as num?)?.toInt() ?? 0,
    clientCount: (data["clientCount"] as num?)?.toInt() ?? 0,
    snapshotCount: (data["snapshotCount"] as num?)?.toInt() ?? 0,
    latestSnapshotAt: data["latestSnapshotAt"]?.toString(),
  );
}

DateTime _parseBankDate(String raw) {
  final String trimmed = raw.trim();
  if (trimmed.isEmpty) return DateTime.now();
  // SePay format is typically "YYYY-MM-DD HH:MM:SS" in VN time (UTC+7)
  final DateTime? parsed = DateTime.tryParse(trimmed.replaceFirst(" ", "T"));
  if (parsed != null) return parsed;
  return DateTime.now();
}

String _resolveCategoryFk({
  required String categoryName,
  required bool isIncome,
  required List<TransactionCategory> allCategories,
}) {
  final String target = categoryName.trim().toLowerCase();
  for (final TransactionCategory cat in allCategories) {
    if (cat.categoryPk == "0") continue;
    if (cat.name.trim().toLowerCase() == target && cat.income == isIncome) {
      return cat.categoryPk;
    }
  }
  for (final TransactionCategory cat in allCategories) {
    if (cat.categoryPk == "0") continue;
    if (cat.name.trim().toLowerCase() == target) {
      return cat.categoryPk;
    }
  }
  for (final TransactionCategory cat in allCategories) {
    if (cat.categoryPk == "0") continue;
    if (cat.income == isIncome && cat.mainCategoryPk == null) {
      return cat.categoryPk;
    }
  }
  for (final TransactionCategory cat in allCategories) {
    if (cat.categoryPk != "0") return cat.categoryPk;
  }
  return "1";
}

String resolveBankWalletFk({
  required List<TransactionWallet> wallets,
  String gateway = "MBBank",
}) {
  final List<BankWalletCandidate> candidates = wallets
      .map((w) => BankWalletCandidate(walletPk: w.walletPk, name: w.name))
      .toList();
  return resolveBankWalletPkForGateway(
    gateway: gateway,
    wallets: candidates,
    preferredMbWalletPk:
        (appStateSettings["cloudflareBankWalletPk"] ?? "0").toString(),
    preferredVpWalletPk:
        (appStateSettings["cloudflareVpBankWalletPk"] ?? "").toString(),
    selectedWalletPk: (appStateSettings["selectedWalletPk"] ?? "0").toString(),
  );
}

/// Remembers when an entry was last written by the import, so that a change made
/// by hand in Cashew since then can be told apart from one the import made.
const String _bankImportTimesKey = "bankImportTimes";

Map<String, int> _bankImportTimes() {
  try {
    return Map<String, int>.from(
        jsonDecode(sharedPreferences.getString(_bankImportTimesKey) ?? "{}"));
  } catch (_) {
    return {};
  }
}

int _inSeconds(DateTime time) => time.millisecondsSinceEpoch ~/ 1000;

Future<void> _rememberBankImport(String pk, DateTime time) async {
  final Map<String, int> times = _bankImportTimes()..remove(pk);
  times[pk] = _inSeconds(time);
  while (times.length > 300) {
    times.remove(times.keys.first);
  }
  await sharedPreferences.setString(_bankImportTimesKey, jsonEncode(times));
}

/// True if [existing] was changed after the server last changed [item], by the
/// user or on another device. The server's older version must not replace it.
bool _changedSince(Transaction existing, Map<String, dynamic> item) {
  final DateTime? serverTime =
      DateTime.tryParse((item["updated_at"] ?? "").toString());
  final DateTime? localTime = existing.dateTimeModified;
  if (serverTime == null || localTime == null) return false;
  if (_bankImportTimes()[existing.transactionPk] == _inSeconds(localTime)) {
    return false;
  }
  return _inSeconds(localTime) >= _inSeconds(serverTime);
}

/// Marks what the import deleted itself; anything else was deleted by the user.
const String _bankImportDeletePrefix = "bankimport_";

Future<void> _deleteByBankImport(String pk) async {
  await database.deleteTransaction(pk, updateSharedEntry: false);
  await (database.update(database.deleteLogs)
        ..where((l) =>
            l.entryPk.equals(pk) &
            l.deleteLogPk.like("$_bankImportDeletePrefix%").not()))
      .write(DeleteLogsCompanion.custom(
    deleteLogPk: const Constant(_bankImportDeletePrefix) +
        database.deleteLogs.deleteLogPk,
  ));
}

Future<void> rememberBankDeletions(List<DeleteLog> deletions) =>
    database.batch((batch) => batch.insertAll(database.deleteLogs, deletions,
        mode: InsertMode.insertOrIgnore));

/// The entries of [items] that the user deleted in Cashew, on any device, after
/// the server last changed them.
Future<Set<String>> _deletedByUser(Iterable<Map<String, dynamic>> items) async {
  final Map<String, DateTime> deletedAt = {};
  for (final DeleteLog log in await database.getAllDeleteLogs()) {
    if (log.type != DeleteLogType.Transaction) continue;
    if (log.deleteLogPk.startsWith(_bankImportDeletePrefix)) continue;
    final DateTime? known = deletedAt[log.entryPk];
    if (known == null || log.dateTimeModified.isAfter(known)) {
      deletedAt[log.entryPk] = log.dateTimeModified;
    }
  }
  final Set<String> deleted = {};
  for (final Map<String, dynamic> item in items) {
    final String id = (item["id"] ?? "").toString();
    final DateTime? at = deletedAt[bankTransactionPk(id)];
    final DateTime? serverTime =
        DateTime.tryParse((item["updated_at"] ?? "").toString());
    if (at == null || serverTime == null) continue;
    if (_inSeconds(at) < _inSeconds(serverTime)) continue;
    if (await database.tryGetTransactionFromPk(bankTransactionPk(id)) == null) {
      deleted.add(id);
    }
  }
  return deleted;
}

Future<bool> applyBankInboxItem({
  required Map<String, dynamic> rawItem,
  required List<TransactionCategory> allCategories,
  required List<TransactionWallet> allWallets,
  required List<Transaction> allTransactions,
  Set<String> notTransferIds = const {},
}) async {
  final String id = (rawItem["id"] ?? "").toString();
  if (id.isEmpty) return false;

  final String txPk = "sepay_$id";
  final String status = (rawItem["status"] ?? "active").toString();
  final String gateway = (rawItem["gateway"] ?? "MBBank").toString().trim();
  final String walletFk = resolveBankWalletFk(
    wallets: allWallets,
    gateway: gateway.isEmpty ? "MBBank" : gateway,
  );

  Transaction? existing = await database.tryGetTransactionFromPk(txPk);
  bool keepsLocalChanges = existing != null && _changedSince(existing, rawItem);

  if (existing != null && isRecordedBankTransfer(existing)) {
    if (notTransferIds.contains(id)) {
      // The user said this was not a transfer: import it as usual again
      existing = withoutTransferLink(existing);
      keepsLocalChanges = false;
    } else if (!id.startsWith("local_")) {
      // The server still lists both sides as separate transactions
      return false;
    }
  }

  if (status == "ignored") {
    if (existing != null) {
      await _deleteByBankImport(txPk);
      return true;
    }
    return false;
  }
  if (keepsLocalChanges) return false;

  final bool isIncome = (rawItem["transfer_type"] ?? "out").toString() == "in";
  final double rawAmount = (rawItem["amount"] is num)
      ? (rawItem["amount"] as num).toDouble().abs()
      : double.tryParse((rawItem["amount"] ?? "0").toString())?.abs() ?? 0;
  if (rawAmount <= 0) return false;

  final double signedAmount = isIncome ? rawAmount : -rawAmount;
  final DateTime txDate =
      _parseBankDate((rawItem["transaction_date"] ?? "").toString());

  // Deduplicate against manual/VietQR entries already logged within ±3 minutes
  if (existing == null) {
    final bool duplicateManual = allTransactions.any((t) {
      if (t.transactionPk.startsWith("sepay_")) return false;
      if (t.walletFk != walletFk) return false;
      if ((t.amount - signedAmount).abs() > 0.01) return false;
      return t.dateCreated.difference(txDate).abs() <=
          const Duration(minutes: 3);
    });
    if (duplicateManual) {
      return false;
    }
  }

  final String categoryName = (rawItem["category_name"] ?? "Khác").toString();
  final String categoryFk = _resolveCategoryFk(
    categoryName: categoryName,
    isIncome: isIncome,
    allCategories: allCategories,
  );

  final String title =
      (rawItem["title"] ?? "Chuyển khoản $gateway").toString().trim();
  final String content = (rawItem["content"] ?? "").toString().trim();
  final String refCode = (rawItem["reference_code"] ?? "").toString().trim();
  final String noteText = [
    if (content.isNotEmpty) content,
    if (refCode.isNotEmpty) "Ref: $refCode",
  ].join(" | ");
  final String trimmedNote =
      noteText.length > 480 ? noteText.substring(0, 480) : noteText;

  final String name =
      title.isEmpty ? (gateway.isEmpty ? "MBBank" : gateway) : title;
  final DateTime now = DateTime.now();
  // The server only ever changes the name and category of a payment. Its amount
  // and everything else may have been changed by hand in Cashew.
  final Transaction txToSave = existing != null
      ? existing.copyWith(
          name: name,
          note: existing.note.isNotEmpty ? existing.note : trimmedNote,
          categoryFk: categoryFk,
          subCategoryFk: existing.categoryFk == categoryFk
              ? const Value.absent()
              : const Value(null),
          dateTimeModified: Value(now),
        )
      : Transaction(
          transactionPk: txPk,
          name: name,
          amount: signedAmount,
          note: trimmedNote,
          categoryFk: categoryFk,
          walletFk: walletFk,
          dateCreated: txDate,
          dateTimeModified: now,
          originalDateDue: txDate,
          income: isIncome,
          paid: true,
          skipPaid: false,
          methodAdded: MethodAdded.appLink,
        );

  // insert: false preserves deterministic transactionPk ("sepay_<id>") and
  // triggers InsertMode.insertOrReplace inside createOrUpdateTransaction.
  await database.createOrUpdateTransaction(
    txToSave,
    insert: false,
    updateSharedEntry: false,
  );
  final Transaction? saved = await database.tryGetTransactionFromPk(txPk);
  if (saved?.dateTimeModified != null) {
    await _rememberBankImport(txPk, saved!.dateTimeModified!);
  }
  return true;
}

/// Imports the [changed] inbox entries. [pool] holds everything else known about
/// recent payments, to recognise entries stored twice and transfers with.
///
/// Only the phone that announces payments knows which ones the user said are not
/// transfers. Elsewhere [decidesTransfers] is false, and a payment that is already
/// recorded as an ordinary one stays that way.
Future<int> importBankItems({
  required List<Map<String, dynamic>> changed,
  required List<Map<String, dynamic>> pool,
  required Set<String> notTransferIds,
  required List<TransactionCategory> allCategories,
  required List<TransactionWallet> allWallets,
  required List<Transaction> allTransactions,
  bool decidesTransfers = true,
}) async {
  final Map<String, Map<String, dynamic>> known = {
    for (final Map<String, dynamic> item in [...pool, ...changed])
      (item["id"] ?? "").toString(): item,
  };
  final Set<String> duplicates = duplicateBankItemIds(known.values);
  final Set<String> deletedByUser = await _deletedByUser(known.values);
  final List<Map<String, dynamic>> toApply = [
    ...changed.where((i) => !deletedByUser.contains(i["id"].toString())),
  ];
  // An entry left out as a duplicate earlier may turn out to be its own payment
  final List<Map<String, dynamic>> near =
      bankItemsNear(changed, known.values).toList();
  for (final Map<String, dynamic> item in near) {
    if (deletedByUser.contains(item["id"].toString())) continue;
    final Transaction? existing = await database
        .tryGetTransactionFromPk(bankTransactionPk(item["id"].toString()));
    if (existing == null) toApply.add(item);
  }

  final Set<String> decidedElsewhere = {};
  if (!decidesTransfers) {
    for (final String id in known.keys) {
      final Transaction? existing =
          await database.tryGetTransactionFromPk(bankTransactionPk(id));
      if (existing != null && !isRecordedBankTransfer(existing)) {
        decidedElsewhere.add(id);
      }
    }
  }

  int applied = 0;
  for (final Map<String, dynamic> item in [...changed, ...near]) {
    final String id = item["id"].toString();
    if (!duplicates.contains(id)) continue;
    final String pk = bankTransactionPk(id);
    if (await database.tryGetTransactionFromPk(pk) == null) continue;
    await _deleteByBankImport(pk);
    applied++;
  }
  for (final Map<String, dynamic> item in toApply) {
    if (duplicates.contains(item["id"].toString())) continue;
    final bool done = await applyBankInboxItem(
      rawItem: item,
      allCategories: allCategories,
      allWallets: allWallets,
      allTransactions: allTransactions,
      notTransferIds: notTransferIds,
    );
    if (done) applied++;
  }

  return applied +
      await recordOwnBankTransfers(
        pool: known.values.where((i) => !duplicates.contains(i["id"])).toList(),
        touchedIds: {for (final item in toApply) item["id"].toString()},
        notTransferIds: {
          ...notTransferIds,
          ...decidedElsewhere,
          ...deletedByUser,
        },
        allWallets: allWallets,
        allTransactions: allTransactions,
        walletFor: (String gateway) =>
            resolveBankWalletFk(wallets: allWallets, gateway: gateway),
      );
}

Future<int> pullBankInboxFromCloudflare({
  required String baseUrl,
  required String token,
}) async {
  final String cursor =
      (appStateSettings["cloudflareBankInboxCursor"] ?? "").toString().trim();
  final Uri uri = cursor.isEmpty
      ? Uri.parse("$baseUrl/api/bank-inbox")
      : Uri.parse(
          "$baseUrl/api/bank-inbox?since=${Uri.encodeQueryComponent(inboxCursorWithOverlap(cursor))}",
        );

  final http.Response res = await http
      .get(uri, headers: _authHeaders(token))
      .timeout(const Duration(seconds: 20));
  if (res.statusCode < 200 || res.statusCode >= 300) {
    throw Exception("Bank inbox fetch failed (${res.statusCode})");
  }

  final Map<String, dynamic> decoded =
      jsonDecode(res.body) as Map<String, dynamic>;
  final List<dynamic> items = (decoded["items"] as List<dynamic>?) ?? [];
  if (items.isEmpty) {
    await updateSettings("lastBankInboxSync", DateTime.now().toString(),
        updateGlobalState: false);
    return 0;
  }

  final List<TransactionCategory> allCategories =
      await database.getAllCategories(includeSubCategories: true);
  final List<TransactionWallet> allWallets = await database.getAllWallets();
  final List<Transaction> allTransactions =
      await database.getAllNewTransactions(DateTime(0));

  final BankTransferState transferState =
      await BankNotificationBridge.instance.getTransferState();
  final List<Map<String, dynamic>> changed = [];
  String maxUpdatedAt = cursor;

  for (final dynamic rawItem in items) {
    if (rawItem is! Map<String, dynamic>) continue;
    final String updatedAt = (rawItem["updated_at"] ?? "").toString();
    // Read again only to find the other side of a transfer
    if (cursor.isNotEmpty && updatedAt.compareTo(cursor) <= 0) continue;
    if (updatedAt.compareTo(maxUpdatedAt) > 0) {
      maxUpdatedAt = updatedAt;
    }
    changed.add(rawItem);
  }

  final int appliedCount = await importBankItems(
    changed: changed,
    pool: [
      ...transferState.recentItems,
      ...items.whereType<Map<String, dynamic>>(),
    ],
    notTransferIds: transferState.notTransferIds,
    allCategories: allCategories,
    allWallets: allWallets,
    allTransactions: allTransactions,
    decidesTransfers: BankNotificationBridge.isSupported,
  );

  if (maxUpdatedAt.isNotEmpty && maxUpdatedAt != cursor) {
    await updateSettings("cloudflareBankInboxCursor", maxUpdatedAt,
        updateGlobalState: false);
  }
  await updateSettings("lastBankInboxSync", DateTime.now().toString(),
      updateGlobalState: false);
  return appliedCount;
}

Future<void> _pushCategoriesToCloudflare({
  required String baseUrl,
  required String token,
}) async {
  // This replaces the server's whole category list
  if (isCashewTestBuild) return;
  try {
    final List<TransactionCategory> cats =
        await database.getAllCategories(includeSubCategories: false);
    final List<Map<String, dynamic>> payload = cats
        .where((c) => c.categoryPk != "0" && c.name.trim().isNotEmpty)
        .map((c) => {
              "name": c.name.trim(),
              "categoryPk": c.categoryPk,
              "income": c.income,
            })
        .toList();

    await http
        .put(
          Uri.parse("$baseUrl/api/categories"),
          headers: {
            ..._authHeaders(token),
            "Content-Type": "application/json",
          },
          body: jsonEncode({"categories": payload}),
        )
        .timeout(const Duration(seconds: 10));
  } catch (e) {
    print("Push categories to Cloudflare skipped: $e");
  }
}

Future<int> _pullRemoteClientsFromCloudflare({
  required String baseUrl,
  required String token,
  required List<dynamic> clients,
}) async {
  final List<SyncLog> syncLogs = [];
  final List<DeleteLog> bankDeletions = [];
  final List<({String clientId, DateTime modifiedAt})> syncedClients = [];

  for (final dynamic rawClient in clients) {
    if (rawClient is! Map<String, dynamic>) continue;
    final String remoteClientId = (rawClient["client_id"] ?? "").toString();
    if (remoteClientId.isEmpty || remoteClientId == clientID) continue;

    final DateTime? remoteModified =
        DateTime.tryParse((rawClient["modified_at"] ?? "").toString());
    if (remoteModified == null) continue;

    final String watermarkKey = "cf:$remoteClientId";
    final DateTime lastSynced = await getDateOfLastSyncedWithClient(watermarkKey);
    if (!remoteModified.isAfter(lastSynced)) {
      continue;
    }

    final http.Response res = await http
        .get(
          Uri.parse(
            "$baseUrl/api/sync/clients/${Uri.encodeComponent(remoteClientId)}",
          ),
          headers: _authHeaders(token),
        )
        .timeout(const Duration(seconds: 30));

    if (res.statusCode < 200 || res.statusCode >= 300) continue;
    final Uint8List dataBytes = res.bodyBytes;
    if (dataBytes.isEmpty) continue;

    late FinanceDatabase databaseSync;
    if (kIsWeb) {
      databaseSync = await constructDb('syncdb', initialDataWeb: dataBytes);
    } else {
      final dbFolder = await getApplicationDocumentsDirectory();
      final dbFile = File(p.join(dbFolder.path, 'syncdb.sqlite'));
      await dbFile.writeAsBytes(dataBytes);
      databaseSync = await constructDb('syncdb');
    }

    try {
      for (final TransactionWallet entry
          in await databaseSync.getAllNewWallets(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.TransactionWallet,
          pk: entry.walletPk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final TransactionCategory entry
          in await databaseSync.getAllNewCategories(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.TransactionCategory,
          pk: entry.categoryPk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final Budget entry
          in await databaseSync.getAllNewBudgets(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.Budget,
          pk: entry.budgetPk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final CategoryBudgetLimit entry
          in await databaseSync.getAllNewCategoryBudgetLimits(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.CategoryBudgetLimit,
          pk: entry.categoryLimitPk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final Transaction entry
          in await databaseSync.getAllNewTransactions(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.Transaction,
          pk: entry.transactionPk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final TransactionAssociatedTitle entry
          in await databaseSync.getAllNewAssociatedTitles(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.TransactionAssociatedTitle,
          pk: entry.associatedTitlePk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final ScannerTemplate entry
          in await databaseSync.getAllNewScannerTemplates(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.ScannerTemplate,
          pk: entry.scannerTemplatePk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final Objective entry
          in await databaseSync.getAllNewObjectives(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: null,
          updateLogType: UpdateLogType.Objective,
          pk: entry.objectivePk,
          itemToUpdate: entry,
          transactionDateTime: entry.dateTimeModified,
        ));
      }
      for (final DeleteLog deleteLog
          in await databaseSync.getAllNewDeleteLogs(lastSynced)) {
        syncLogs.add(SyncLog(
          deleteLogType: deleteLog.type,
          updateLogType: null,
          pk: deleteLog.entryPk,
          transactionDateTime: deleteLog.dateTimeModified,
        ));
        if (deleteLog.type == DeleteLogType.Transaction &&
            deleteLog.entryPk.startsWith("sepay_")) {
          bankDeletions.add(deleteLog);
        }
      }
      syncedClients.add((clientId: watermarkKey, modifiedAt: remoteModified));
    } finally {
      await databaseSync.close();
    }
  }

  if (syncLogs.isNotEmpty) {
    await database.processSyncLogs(syncLogs);
  }
  // Kept so that this device's own bank import doesn't add them again
  await rememberBankDeletions(bankDeletions);
  for (final item in syncedClients) {
    await setDateOfLastSyncedWithClient(item.clientId, item.modifiedAt);
  }

  try {
    await database.getWalletInstance(appStateSettings["selectedWalletPk"]);
  } catch (_) {
    final List<TransactionWallet> wallets = await database.getAllWallets();
    if (wallets.isNotEmpty) {
      await setPrimaryWallet(wallets.first.walletPk);
    }
  }

  return syncedClients.length;
}

Future<bool> _uploadCurrentClientToCloudflare({
  required String baseUrl,
  required String token,
  required int txCount,
  bool force = false,
}) async {
  // Other devices, including the real app, would merge whatever is uploaded
  if (isCashewTestBuild) return false;
  await backupSettings();
  final DBFileInfo dbInfo = await getCurrentDBFileInfo();
  final Uri uri = Uri.parse(
    "$baseUrl/api/sync/clients/${Uri.encodeComponent(clientID)}${force ? '?force=1' : ''}",
  );
  final http.Response res = await http
      .put(
        uri,
        headers: {
          ..._authHeaders(token),
          "Content-Type": "application/octet-stream",
          "X-Tx-Count": txCount.toString(),
          "X-Device-Label": getCurrentDeviceName(),
        },
        body: dbInfo.dbFileBytes,
      )
      .timeout(const Duration(seconds: 30));

  if (res.statusCode == 409) {
    print("Cloudflare empty_db_guard protected cloud data");
    return false;
  }
  if (res.statusCode < 200 || res.statusCode >= 300) {
    throw Exception("Upload failed (${res.statusCode})");
  }
  return true;
}

Future<CloudflareSyncResult> syncWithCloudflare({
  BuildContext? context,
  bool showSnackbar = false,
  bool forceUpload = false,
}) async {
  if (!isCloudflareSyncConfigured) {
    return CloudflareSyncResult(success: false, errorMessage: "Not configured");
  }
  if (_cloudflareSyncRunning) {
    return CloudflareSyncResult(success: false, errorMessage: "Already syncing");
  }

  _cloudflareSyncRunning = true;
  cloudflareSyncingNotifier.value = true;
  loadingIndeterminateKey.currentState?.setVisibility(true, opacity: 0.4);

  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();

  try {
    final int localTxCount =
        (await database.getAllNewTransactions(DateTime(0))).length;

    final http.Response clientsRes = await http
        .get(
          Uri.parse("$baseUrl/api/sync/clients"),
          headers: _authHeaders(token),
        )
        .timeout(const Duration(seconds: 20));
    if (clientsRes.statusCode < 200 || clientsRes.statusCode >= 300) {
      throw Exception("Failed to list clients (${clientsRes.statusCode})");
    }

    final Map<String, dynamic> clientsJson =
        jsonDecode(clientsRes.body) as Map<String, dynamic>;
    final List<dynamic> clients =
        (clientsJson["clients"] as List<dynamic>?) ?? [];

    final bool neverSyncedBefore =
        (appStateSettings["lastCloudflareSync"] ?? "").toString().trim().isEmpty;
    final bool hasNonEmptyRemote = clients.any((c) {
      if (c is! Map<String, dynamic>) return false;
      final int remoteCount = (c["tx_count"] as num?)?.toInt() ?? 0;
      return remoteCount > 0;
    });

    // Fresh-device guard: offer restore instead of merging onto blank local defaults
    if (localTxCount == 0 &&
        neverSyncedBefore &&
        hasNonEmptyRemote &&
        !forceUpload) {
      loadingIndeterminateKey.currentState?.setVisibility(false);
      _cloudflareSyncRunning = false;
      cloudflareSyncingNotifier.value = false;

      if (context != null && context.mounted) {
        await openPopup(
          context,
          title: "Phát hiện dữ liệu trên Cloud",
          description:
              "Thiết bị này chưa có giao dịch nào, nhưng trên Cloudflare đang có dữ liệu sao lưu. Bạn muốn khôi phục toàn bộ từ Cloud không?",
          icon: Icons.cloud_download_rounded,
          onSubmitLabel: "Khôi phục từ Cloud (Khuyên dùng)",
          onSubmit: () async {
            popRoute(context);
            await restoreLatestCloudflareSnapshot(context);
          },
          onCancelLabel: "Giữ máy này",
          onCancel: () {
            popRoute(context);
          },
        );
      }

      return CloudflareSyncResult(
        success: false,
        needsInitialRestore: true,
      );
    }

    final int pulledClients = await _pullRemoteClientsFromCloudflare(
      baseUrl: baseUrl,
      token: token,
      clients: clients,
    );

    await BankNotificationBridge.instance.syncNativeConfig();
    await BankNotificationBridge.instance.syncInboxNow();
    final int importedBankTx = await pullBankInboxFromCloudflare(
      baseUrl: baseUrl,
      token: token,
    );

    await _pushCategoriesToCloudflare(baseUrl: baseUrl, token: token);

    final int finalTxCount =
        (await database.getAllNewTransactions(DateTime(0))).length;
    final bool uploaded = await _uploadCurrentClientToCloudflare(
      baseUrl: baseUrl,
      token: token,
      txCount: finalTxCount,
      force: forceUpload,
    );

    final String nowStr = DateTime.now().toString();
    await updateSettings("lastCloudSync", nowStr, updateGlobalState: false);
    await updateSettings("lastCloudflareSync", nowStr,
        updateGlobalState: false);
    cloudSyncPending.value = false;
    await BankNotificationBridge.instance.syncNativeConfig();
    renderHomePageWidgetsKey.currentState?.refreshState();

    if (showSnackbar) {
      openSnackbar(
        SnackbarMessage(
          title: "Đã đồng bộ Cloudflare",
          description: importedBankTx > 0
              ? "Đã nhập $importedBankTx giao dịch MBBank mới"
              : "Dữ liệu đã được cập nhật",
          icon: Icons.cloud_done_rounded,
        ),
      );
    }

    return CloudflareSyncResult(
      success: true,
      pulledClients: pulledClients,
      importedBankTx: importedBankTx,
      uploaded: uploaded,
    );
  } catch (e) {
    print("Cloudflare sync error: $e");
    if (showSnackbar) {
      openSnackbar(
        SnackbarMessage(
          title: "Lỗi đồng bộ Cloudflare",
          description: e.toString(),
          icon: Icons.error_rounded,
        ),
      );
    }
    return CloudflareSyncResult(success: false, errorMessage: e.toString());
  } finally {
    loadingIndeterminateKey.currentState?.setVisibility(false);
    _cloudflareSyncRunning = false;
    cloudflareSyncingNotifier.value = false;
  }
}

void scheduleCloudflareUpload() {
  if (!isCloudflareSyncConfigured) return;
  if (_cloudflareSyncRunning) return;
  _cloudflareUploadDebounce.run(() async {
    if (!isCloudflareSyncConfigured || _cloudflareSyncRunning) return;
    final int localTxCount =
        (await database.getAllNewTransactions(DateTime(0))).length;
    final bool neverSyncedBefore =
        (appStateSettings["lastCloudflareSync"] ?? "").toString().trim().isEmpty;
    if (localTxCount == 0 && neverSyncedBefore) return;

    final String baseUrl = normalizeCloudflareWorkerUrl(
      (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
    );
    final String token =
        (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();

    try {
      await _uploadCurrentClientToCloudflare(
        baseUrl: baseUrl,
        token: token,
        txCount: localTxCount,
      );
      final String nowStr = DateTime.now().toString();
      await updateSettings("lastCloudSync", nowStr, updateGlobalState: false);
      await updateSettings("lastCloudflareSync", nowStr,
          updateGlobalState: false);
      cloudSyncPending.value = false;
    } catch (e) {
      print("Scheduled Cloudflare upload failed: $e");
    }
  });
}

Future<List<CloudflareSnapshotInfo>> listCloudflareSnapshots() async {
  if (!isCloudflareSyncConfigured) return [];
  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();

  final http.Response res = await http
      .get(
        Uri.parse("$baseUrl/api/sync/snapshots"),
        headers: _authHeaders(token),
      )
      .timeout(const Duration(seconds: 20));
  if (res.statusCode < 200 || res.statusCode >= 300) {
    throw Exception("Không tải được danh sách bản sao lưu (${res.statusCode})");
  }
  final Map<String, dynamic> data =
      jsonDecode(res.body) as Map<String, dynamic>;
  final List<dynamic> list = (data["snapshots"] as List<dynamic>?) ?? [];
  return list
      .whereType<Map<String, dynamic>>()
      .map(CloudflareSnapshotInfo.fromJson)
      .toList();
}

Future<bool> createCloudflareSnapshot({String reason = "manual"}) async {
  if (!isCloudflareSyncConfigured || isCashewTestBuild) return false;
  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();

  await backupSettings();
  final DBFileInfo dbInfo = await getCurrentDBFileInfo();
  final int txCount =
      (await database.getAllNewTransactions(DateTime(0))).length;

  final http.Response res = await http
      .post(
        Uri.parse(
          "$baseUrl/api/sync/snapshots?reason=${Uri.encodeQueryComponent(reason)}&clientId=${Uri.encodeQueryComponent(clientID)}",
        ),
        headers: {
          ..._authHeaders(token),
          "Content-Type": "application/octet-stream",
          "X-Tx-Count": txCount.toString(),
        },
        body: dbInfo.dbFileBytes,
      )
      .timeout(const Duration(seconds: 30));

  return res.statusCode >= 200 && res.statusCode < 300;
}

Future<void> restoreLatestCloudflareSnapshot(BuildContext context) async {
  final List<CloudflareSnapshotInfo> snaps = await listCloudflareSnapshots();
  if (snaps.isEmpty) {
    openSnackbar(
      SnackbarMessage(
        title: "Chưa có bản sao lưu nào trên Cloudflare",
        icon: Icons.info_outline_rounded,
      ),
    );
    return;
  }
  await restoreCloudflareSnapshot(context, snaps.first.snapshotId);
}

Future<void> restoreCloudflareSnapshot(
  BuildContext context,
  String snapshotId,
) async {
  if (!isCloudflareSyncConfigured) return;
  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();

  openLoadingPopup(context);
  try {
    final int localTxCount =
        (await database.getAllNewTransactions(DateTime(0))).length;
    if (localTxCount > 0) {
      await createCloudflareSnapshot(reason: "pre_restore");
    }

    final http.Response res = await http
        .get(
          Uri.parse(
            "$baseUrl/api/sync/snapshots/${Uri.encodeComponent(snapshotId)}",
          ),
          headers: _authHeaders(token),
        )
        .timeout(const Duration(seconds: 30));

    if (res.statusCode < 200 || res.statusCode >= 300 || res.bodyBytes.isEmpty) {
      throw Exception("Tải bản sao lưu thất bại (${res.statusCode})");
    }

    await overwriteDefaultDB(res.bodyBytes);
    await updateSettings("lastCloudflareSync", DateTime.now().toString(),
        updateGlobalState: false);
    await updateSettings("databaseJustImported", true,
        pagesNeedingRefresh: [], updateGlobalState: false);

    if (context.mounted) {
      popRoute(context);
      openSnackbar(
        SnackbarMessage(
          title: "backup-restored".tr(),
          icon: Icons.settings_backup_restore_rounded,
        ),
      );
      restartAppPopup(
        context,
        description: kIsWeb
            ? "refresh-required-to-load-backup".tr()
            : "restart-required-to-load-backup".tr(),
      );
    }
  } catch (e) {
    if (context.mounted) {
      popRoute(context);
      openSnackbar(
        SnackbarMessage(
          title: "Khôi phục thất bại",
          description: e.toString(),
          icon: Icons.error_rounded,
        ),
      );
    }
  }
}

Future<bool?> fetchCloudflareWorkerTelegramEnabled() async {
  if (!isCloudflareSyncConfigured) return null;
  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();
  try {
    final http.Response res = await http
        .get(
          Uri.parse("$baseUrl/api/settings"),
          headers: _authHeaders(token),
        )
        .timeout(const Duration(seconds: 12));
    if (res.statusCode < 200 || res.statusCode >= 300) return null;
    final Map<String, dynamic> data =
        jsonDecode(res.body) as Map<String, dynamic>;
    return data["telegramAlertsEnabled"] == true;
  } catch (e) {
    print("fetchCloudflareWorkerTelegramEnabled error: $e");
    return null;
  }
}

Future<bool> updateCloudflareWorkerTelegramEnabled(bool enabled) async {
  if (!isCloudflareSyncConfigured) return false;
  final String baseUrl = normalizeCloudflareWorkerUrl(
    (appStateSettings["cloudflareWorkerUrl"] ?? "").toString(),
  );
  final String token =
      (appStateSettings["cloudflareSyncToken"] ?? "").toString().trim();
  try {
    final http.Response res = await http
        .put(
          Uri.parse("$baseUrl/api/settings"),
          headers: {
            ..._authHeaders(token),
            "Content-Type": "application/json",
          },
          body: jsonEncode({"telegramAlertsEnabled": enabled}),
        )
        .timeout(const Duration(seconds: 12));
    return res.statusCode >= 200 && res.statusCode < 300;
  } catch (e) {
    print("updateCloudflareWorkerTelegramEnabled error: $e");
    return false;
  }
}
