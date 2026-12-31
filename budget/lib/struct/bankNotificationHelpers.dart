// Pure Dart helpers for bank notification routing, category chip ordering,
// and Android home screen widget calculations. Kept dependency-free so unit
// tests run cleanly on any Flutter/Dart SDK version.

const List<String> kPreferredExpenseCategoryOrder = [
  "Dining",
  "Ăn uống",
  "Cafe",
  "Shopping",
  "Mua sắm",
  "Transit",
  "Di chuyển",
  "Lend & Borrow",
  "Vay mượn",
  "Gifts",
  "Quà tặng",
  "Housing",
  "Tiền nhà",
  "Entertainment",
  "Giải trí",
  "Bills & Fees",
  "Hóa đơn",
  "Health",
  "Sức khỏe",
  "Beauty",
  "Làm đẹp",
  "Work",
  "Công việc",
  "Wedding",
  "Đám cưới",
  "Pets",
  "Thú cưng",
  "Travel",
  "Du lịch",
];

class BankWalletCandidate {
  const BankWalletCandidate({
    required this.walletPk,
    required this.name,
  });

  final String walletPk;
  final String name;
}

/// The bank an account's name stands for: "VP Bank", "VPBank NEO" and "Ví VP" are
/// all "vp". Null when the name says nothing about MBBank or VPBank.
String? bankKeyOfAccountName(String name) {
  final List<String> words = name
      .toLowerCase()
      .split(RegExp(r"[^\p{L}\p{N}]+", unicode: true))
      .where((w) => w.isNotEmpty)
      .toList();
  if (words.any((w) => w == "vp" || w.startsWith("vpb"))) return "vp";
  if (words.any((w) => w == "mb" || w.startsWith("mbb"))) return "mb";
  return null;
}

/// Resolves the target Cashew walletPk for an incoming bank transaction based
/// on gateway (e.g. MBBank vs VPBank) and user preferences.
String resolveBankWalletPkForGateway({
  required String gateway,
  required List<BankWalletCandidate> wallets,
  required String preferredMbWalletPk,
  required String preferredVpWalletPk,
  required String selectedWalletPk,
}) {
  if (wallets.isEmpty) return "0";
  bool exists(String pk) => pk.isNotEmpty && wallets.any((w) => w.walletPk == pk);

  final String gwLower = gateway.trim().toLowerCase();
  if (ownBankKey(gateway) == "vp" || gwLower.contains("vpb")) {
    if (exists(preferredVpWalletPk)) return preferredVpWalletPk;
    for (final BankWalletCandidate w in wallets) {
      if (bankKeyOfAccountName(w.name) == "vp") return w.walletPk;
    }
  } else if (gwLower == "mb" ||
      gwLower.contains("mbbank") ||
      gwLower.contains("mb bank") ||
      gwLower.contains("military bank") ||
      gwLower == "com.mbmobile") {
    if (exists(preferredMbWalletPk)) return preferredMbWalletPk;
    for (final BankWalletCandidate w in wallets) {
      if (bankKeyOfAccountName(w.name) == "mb") return w.walletPk;
    }
  }

  if (exists(preferredMbWalletPk)) return preferredMbWalletPk;
  if (exists(selectedWalletPk)) return selectedWalletPk;
  return wallets.first.walletPk;
}

/// Orders category chips for Android pull-down notifications: AI suggestions
/// first, then the currently selected category, then preferred expense order.
List<String> orderNotificationCategories({
  required List<String> categories,
  String? selectedCategory,
  List<String> suggestions = const [],
}) {
  final Map<String, int> rankMap = {};
  for (int i = 0; i < kPreferredExpenseCategoryOrder.length; i++) {
    rankMap[kPreferredExpenseCategoryOrder[i].toLowerCase()] = i;
  }

  final Set<String> placed = {};
  final List<String> ordered = [];

  void pushName(String? target) {
    if (target == null || target.trim().isEmpty) return;
    final String lower = target.trim().toLowerCase();
    for (final String cat in categories) {
      final String catLower = cat.toLowerCase();
      if (!placed.contains(catLower) && catLower == lower) {
        placed.add(catLower);
        ordered.add(cat);
        return;
      }
    }
  }

  for (final String s in suggestions) {
    pushName(s);
  }
  pushName(selectedCategory);

  final List<MapEntry<int, String>> remaining = [];
  for (int i = 0; i < categories.length; i++) {
    final String cat = categories[i];
    if (!placed.contains(cat.toLowerCase())) {
      remaining.add(MapEntry(i, cat));
    }
  }
  remaining.sort((a, b) {
    final int ra = rankMap[a.value.toLowerCase()] ?? 10000;
    final int rb = rankMap[b.value.toLowerCase()] ?? 10000;
    if (ra != rb) return ra.compareTo(rb);
    return a.key.compareTo(b.key);
  });
  ordered.addAll(remaining.map((e) => e.value));
  return ordered;
}

/// Masks a monetary string when privacy mode is enabled on widgets.
String maskWidgetAmount(String formatted, {required bool hideAmounts}) {
  if (!hideAmounts) return formatted;
  return "••••••";
}

class BudgetWidgetComputation {
  const BudgetWidgetComputation({
    required this.percent,
    required this.isOverspent,
    required this.primaryAmount,
    required this.dailyAllowance,
    required this.daysLeft,
  });

  final int percent;
  final bool isOverspent;
  final double primaryAmount;
  final double dailyAllowance;
  final int daysLeft;
}

/// Pure computation for Budget Tracker home screen widget metrics.
BudgetWidgetComputation computeBudgetWidgetMetrics({
  required double limit,
  required double spent,
  required bool showTotalSpent,
  required int daysLeft,
}) {
  final double safeLimit = limit < 0 ? 0 : limit;
  final double safeSpent = spent < 0 ? 0 : spent;
  final int safeDaysLeft = daysLeft < 1 ? 1 : daysLeft;
  final double diff = safeLimit - safeSpent;
  final bool isOverspent = safeLimit > 0 && safeSpent > safeLimit;
  final int percent =
      safeLimit > 0 ? ((safeSpent / safeLimit) * 100).round().clamp(0, 999) : 0;
  final double primaryAmount = showTotalSpent
      ? safeSpent
      : (isOverspent ? (safeSpent - safeLimit) : diff);
  final double dailyAllowance =
      diff > 0 ? diff / safeDaysLeft : 0;
  return BudgetWidgetComputation(
    percent: percent,
    isOverspent: isOverspent,
    primaryAmount: primaryAmount,
    dailyAllowance: dailyAllowance,
    daysLeft: safeDaysLeft,
  );
}

/// The user's own banks that transfers are recognised between, or null.
String? ownBankKey(String gateway) {
  final String g =
      gateway.toLowerCase().replaceAll(RegExp(r"[^a-z0-9]"), "");
  if (g == "mb" || g == "mbbank") return "mb";
  if (g == "vp" || g == "vpb" || g == "vpbank") return "vp";
  return null;
}

class OwnBankTransfer {
  const OwnBankTransfer({
    required this.outId,
    required this.inId,
    required this.outBank,
    required this.inBank,
    required this.amount,
    required this.date,
    required this.content,
  });

  final String outId;
  final String inId;
  final String outBank;
  final String inBank;
  final double amount;
  final DateTime date;
  final String content;
}

class _BankLeg {
  _BankLeg(this.id, this.bank, this.isIncome, this.amount, this.date,
      this.ignored, this.content);
  final String id;
  final String bank;
  final bool isIncome;
  final double amount;
  final DateTime date;
  final bool ignored;
  final String content;
}

/// Finds money that left one of the user's banks and reached the other: same
/// amount, opposite direction, at most five minutes apart. Each entry is used
/// once, closest in time first. BankTransfers.kt applies the same rule.
///
/// The incoming side may be "ignored", because the server marks it so by itself.
/// An ignored outgoing side means the user left it out, so it is not paired.
List<OwnBankTransfer> matchOwnBankTransfers(
  List<Map<String, dynamic>> items, {
  Set<String> excludedIds = const {},
}) {
  final Map<String, _BankLeg> legs = {};
  for (final Map<String, dynamic> item in items) {
    final String id = (item["id"] ?? "").toString();
    final String? bank = ownBankKey((item["gateway"] ?? "").toString());
    final double amount =
        double.tryParse((item["amount"] ?? "").toString())?.abs() ?? 0;
    final DateTime? date = DateTime.tryParse(
        (item["transaction_date"] ?? "").toString().trim().replaceFirst(" ", "T"));
    if (id.isEmpty || bank == null || amount <= 0 || date == null) continue;
    if (id.startsWith("test_") || excludedIds.contains(id)) continue;
    legs[id] = _BankLeg(id, bank, item["transfer_type"] == "in", amount, date,
        item["status"] == "ignored", (item["content"] ?? "").toString().trim());
  }

  final List<List<_BankLeg>> candidates = [];
  final Iterable<_BankLeg> incoming = legs.values.where((l) => l.isIncome);
  for (final _BankLeg o in legs.values) {
    if (o.isIncome || o.ignored) continue;
    for (final _BankLeg i in incoming) {
      if (o.bank == i.bank || (o.amount - i.amount).abs() >= 1) continue;
      if (o.date.difference(i.date).abs() > const Duration(minutes: 5)) continue;
      candidates.add([o, i]);
    }
  }
  candidates.sort((a, b) => a[0]
      .date
      .difference(a[1].date)
      .abs()
      .compareTo(b[0].date.difference(b[1].date).abs()));

  final Set<String> used = {};
  final List<OwnBankTransfer> result = [];
  for (final List<_BankLeg> c in candidates) {
    final _BankLeg o = c[0], i = c[1];
    if (used.contains(o.id) || used.contains(i.id)) continue;
    used.addAll([o.id, i.id]);
    result.add(OwnBankTransfer(
      outId: o.id,
      inId: i.id,
      outBank: o.bank,
      inBank: i.bank,
      amount: o.amount,
      date: o.date,
      content: o.content.isNotEmpty ? o.content : i.content,
    ));
  }
  return result;
}

/// Where to start reading the inbox so that the first side of a transfer is
/// still there when the second one arrives.
String inboxCursorWithOverlap(String cursor) {
  final DateTime? parsed = DateTime.tryParse(cursor);
  if (parsed == null) return cursor;
  return parsed.toUtc().subtract(const Duration(minutes: 30)).toIso8601String();
}

/// Who reported an inbox entry: "phone", "sepay", or "both" once the server has
/// merged the two. Empty when unknown.
String bankItemOrigin(Map<String, dynamic> item) {
  final String known = (item["origin"] ?? "").toString();
  if (known.isNotEmpty) return known;
  final bool phone = (item["description"] ?? "")
      .toString()
      .startsWith("Android Notification");
  if (item["sepay_id"] == null) return phone ? "phone" : "";
  return phone ? "both" : "sepay";
}

bool _couldBeSamePayment(Map<String, dynamic> a, Map<String, dynamic> b) {
  final String? bank = ownBankKey((a["gateway"] ?? "").toString());
  if (bank == null || bank != ownBankKey((b["gateway"] ?? "").toString())) {
    return false;
  }
  if (a["transfer_type"] != b["transfer_type"]) return false;
  final double? x = double.tryParse((a["amount"] ?? "").toString());
  final double? y = double.tryParse((b["amount"] ?? "").toString());
  if (x == null || y == null || (x.abs() - y.abs()).abs() >= 1) return false;
  return _timeApart(a, b) <= const Duration(minutes: 5);
}

Duration _timeApart(Map<String, dynamic> a, Map<String, dynamic> b) {
  DateTime? time(Map<String, dynamic> m) => DateTime.tryParse(
      (m["transaction_date"] ?? "").toString().trim().replaceFirst(" ", "T"));
  final DateTime? x = time(a), y = time(b);
  if (x == null || y == null) return const Duration(days: 1);
  return x.difference(y).abs();
}

bool _wasEdited(Map<String, dynamic> m) =>
    (m["updated_at"] ?? "").toString() != (m["created_at"] ?? "").toString();

/// Ids of entries that repeat another one. When the bank app and SePay report a
/// payment in the same second, the server stores it twice. One "phone" entry and
/// one "sepay" entry are the same payment; two from the same source never are.
///
/// Keeps the entry the user edited, otherwise the first one.
Set<String> duplicateBankItemIds(Iterable<Map<String, dynamic>> items) {
  final List<Map<String, dynamic>> phone =
      items.where((i) => bankItemOrigin(i) == "phone").toList();
  final List<Map<String, dynamic>> sepay =
      items.where((i) => bankItemOrigin(i) == "sepay").toList();
  final List<List<Map<String, dynamic>>> candidates = [
    for (final p in phone)
      for (final s in sepay)
        if (_couldBeSamePayment(p, s)) [p, s],
  ];
  candidates.sort(
      (a, b) => _timeApart(a[0], a[1]).compareTo(_timeApart(b[0], b[1])));

  final Set<String> used = {};
  final Set<String> hidden = {};
  for (final List<Map<String, dynamic>> c in candidates) {
    final String p = c[0]["id"].toString(), s = c[1]["id"].toString();
    if (used.contains(p) || used.contains(s)) continue;
    used.addAll([p, s]);
    final bool keepPhone = _wasEdited(c[0]) != _wasEdited(c[1])
        ? _wasEdited(c[0])
        : c[0]["created_at"]
                .toString()
                .compareTo(c[1]["created_at"].toString()) <=
            0;
    hidden.add(keepPhone ? s : p);
  }
  return hidden;
}

/// The entries of [pool] whose own import may change because [changed] did.
Iterable<Map<String, dynamic>> bankItemsNear(
  Iterable<Map<String, dynamic>> changed,
  Iterable<Map<String, dynamic>> pool,
) =>
    pool.where((p) =>
        changed.every((c) => c["id"] != p["id"]) &&
        changed.any((c) => _couldBeSamePayment(c, p)));
