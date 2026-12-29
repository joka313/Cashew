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
  if (gwLower.contains("vpbank") || gwLower.contains("vpb")) {
    if (exists(preferredVpWalletPk)) return preferredVpWalletPk;
    for (final BankWalletCandidate w in wallets) {
      if (w.name.toLowerCase().contains("vpbank") ||
          w.name.toLowerCase().contains("vpb")) {
        return w.walletPk;
      }
    }
  } else if (gwLower == "mb" ||
      gwLower.contains("mbbank") ||
      gwLower.contains("mb bank") ||
      gwLower.contains("military bank") ||
      gwLower == "com.mbmobile") {
    if (exists(preferredMbWalletPk)) return preferredMbWalletPk;
    for (final BankWalletCandidate w in wallets) {
      final String nameLower = w.name.toLowerCase();
      if (nameLower.contains("mbbank") ||
          nameLower.contains("mb bank") ||
          nameLower == "mb") {
        return w.walletPk;
      }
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
