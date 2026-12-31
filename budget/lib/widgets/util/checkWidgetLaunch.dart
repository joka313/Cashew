import 'dart:async';
import 'dart:convert';
import 'package:budget/colors.dart';
import 'package:budget/database/tables.dart';
import 'package:budget/functions.dart';
import 'package:budget/main.dart';
import 'package:budget/pages/addTransactionPage.dart';
import 'package:budget/pages/addWalletPage.dart';
import 'package:budget/pages/budgetPage.dart';
import 'package:budget/pages/budgetsListPage.dart';
import 'package:budget/pages/transactionFilters.dart';
import 'package:budget/pages/transactionsSearchPage.dart';
import 'package:budget/pages/walletDetailsPage.dart';
import 'package:budget/struct/bankNotificationHelpers.dart';
import 'package:budget/struct/currencyFunctions.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/struct/throttler.dart';
import 'package:budget/vietqr/vietqr_scan_page.dart';
import 'package:budget/widgets/openBottomSheet.dart';
import 'package:budget/widgets/openPopup.dart';
import 'package:budget/widgets/periodCyclePicker.dart';
import 'package:budget/widgets/util/debouncer.dart';
import 'package:easy_localization/easy_localization.dart';
import 'package:flutter/material.dart';
import 'package:home_widget/home_widget.dart';
import 'package:provider/provider.dart';

const List<String> kAllAndroidWidgetProviders = [
  'NetWorthWidgetProvider',
  'NetWorthPlusWidgetProvider',
  'PlusWidgetProvider',
  'TransferWidgetProvider',
  'BudgetWidgetProvider',
  'AccountsListWidgetProvider',
  'SpendingSummaryWidgetProvider',
  'RecentTransactionsWidgetProvider',
  'VietQrWidgetProvider',
];

class AndroidOnly extends StatelessWidget {
  const AndroidOnly({required this.child, super.key});
  final Widget child;
  @override
  Widget build(BuildContext context) {
    if (getPlatform(ignoreEmulation: true) != PlatformOS.isAndroid) {
      return const SizedBox.shrink();
    }
    return child;
  }
}

class CheckWidgetLaunch extends StatefulWidget {
  const CheckWidgetLaunch({super.key});

  @override
  State<CheckWidgetLaunch> createState() => _CheckWidgetLaunchState();
}

Throttler widgetActionThrottler =
    Throttler(duration: const Duration(milliseconds: 350));

class _CheckWidgetLaunchState extends State<CheckWidgetLaunch> {
  @override
  void initState() {
    super.initState();
    HomeWidget.setAppGroupId('WIDGET_GROUP_ID');
    Future.delayed(const Duration(milliseconds: 50), () {
      _checkForWidgetLaunch();
    });
    HomeWidget.widgetClicked.listen(_launchedFromWidget);
  }

  void _checkForWidgetLaunch() {
    HomeWidget.initiallyLaunchedFromHomeWidget().then(_launchedFromWidget);
  }

  void _launchedFromWidget(Uri? uri) async {
    if (!widgetActionThrottler.canProceed()) return;
    if (uri == null || !mounted) return;

    final String rawPayload = uri.toString();
    final String route = uri.path.isNotEmpty ? uri.path : rawPayload;

    if (route == "addTransactionWidget" || rawPayload == "addTransactionWidget") {
      Future.delayed(const Duration(milliseconds: 50), () {
        if (!mounted) return;
        pushRoute(
          context,
          AddTransactionPage(
            routesToPopAfterDelete: RoutesToPopAfterDelete.None,
          ),
        );
      });
    } else if (route == "transferTransactionWidget" ||
        rawPayload == "transferTransactionWidget") {
      if (Provider.of<AllWallets>(context, listen: false)
              .indexedByPk[appStateSettings["selectedWalletPk"]] ==
          null) {
        popAllRoutes(context);
      }

      openBottomSheet(
        context,
        fullSnap: true,
        TransferBalancePopup(
          allowEditWallet: true,
          wallet: Provider.of<AllWallets>(context, listen: false)
              .indexedByPk[appStateSettings["selectedWalletPk"]],
          showAllEditDetails: true,
        ),
      );
    } else if (route == "netWorthLaunchWidget" ||
        rawPayload == "netWorthLaunchWidget") {
      pushRoute(
        context,
        WalletDetailsPage(
          wallet: null,
        ),
      );
    } else if (route == "vietQrScanWidget" ||
        rawPayload == "vietQrScanWidget") {
      Future.delayed(const Duration(milliseconds: 50), () {
        if (!mounted) return;
        openVietQrScanFlow(context);
      });
    } else if (route == "budgetWidget") {
      final String budgetPk = (uri.queryParameters["budgetPk"] ?? "").trim();
      if (budgetPk.isNotEmpty) {
        pushRoute(
          context,
          BudgetPage(budgetPk: budgetPk),
        );
      } else {
        pushRoute(
          context,
          BudgetsListPage(enableBackButton: true),
        );
      }
    } else if (route == "walletWidget") {
      final String walletPk = (uri.queryParameters["walletPk"] ?? "").trim();
      final TransactionWallet? wallet = walletPk.isNotEmpty
          ? Provider.of<AllWallets>(context, listen: false)
              .indexedByPk[walletPk]
          : null;
      pushRoute(
        context,
        WalletDetailsPage(wallet: wallet),
      );
    } else if (route == "spendingSummaryWidget") {
      final String type = (uri.queryParameters["type"] ?? "").trim();
      final List<ExpenseIncome> expenseIncome = type == "income"
          ? [ExpenseIncome.income]
          : [ExpenseIncome.expense];
      pushRoute(
        context,
        TransactionsSearchPage(
          initialFilters: SearchFilters().copyWith(
            dateTimeRange: getDateTimeRangeForPassedSearchFilters(
              cycleSettingsExtension: "AllSpendingSummary",
            ),
            expenseIncome: expenseIncome,
          ),
        ),
      );
    } else if (route == "transactionWidget") {
      final String txPk = (uri.queryParameters["txPk"] ?? "").trim();
      if (txPk.isNotEmpty) {
        final Transaction? tx = await database.tryGetTransactionFromPk(txPk);
        if (tx != null && mounted) {
          pushRoute(
            context,
            AddTransactionPage(
              transaction: tx,
              routesToPopAfterDelete: RoutesToPopAfterDelete.One,
            ),
          );
          return;
        }
      }
      pageNavigationFrameworkKey.currentState
          ?.changePage(1, switchNavbar: true);
    } else if (route == "recentTransactionsWidget") {
      pageNavigationFrameworkKey.currentState
          ?.changePage(1, switchNavbar: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    return const SizedBox.shrink();
  }
}

Future<void> _updateAllProviders() async {
  for (final String provider in kAllAndroidWidgetProviders) {
    // Spelled out because the test app's package name differs from the code's
    await HomeWidget.updateWidget(
        qualifiedAndroidName: "com.budget.tracker_app.$provider");
  }
}

Future updateWidgetColorsAndText(BuildContext context) async {
  if (getPlatform(ignoreEmulation: true) != PlatformOS.isAndroid) return;
  await Future.delayed(const Duration(milliseconds: 300), () async {
    final double widgetBackgroundOpacity =
        (double.tryParse((appStateSettings["widgetOpacity"] ?? 1).toString()) ??
                1)
            .clamp(0, 1);
    final ThemeData widgetTheme = appStateSettings["widgetTheme"] == "light"
        ? getLightTheme()
        : appStateSettings["widgetTheme"] == "dark"
            ? getDarkTheme()
            : Theme.of(context);

    await HomeWidget.saveWidgetData<String>('netWorthTitle', "net-worth".tr());
    await HomeWidget.saveWidgetData<String>(
      'accountsWidgetTitle',
      "accounts".tr(),
    );
    await HomeWidget.saveWidgetData<String>(
      'recentTxWidgetTitle',
      "transactions".tr(),
    );
    await HomeWidget.saveWidgetData<String>(
      'spendingExpenseLabel',
      "expense".tr(),
    );
    await HomeWidget.saveWidgetData<String>(
      'spendingIncomeLabel',
      "income".tr(),
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetHideAmounts',
      appStateSettings["widgetHideAmounts"] == true ? "true" : "false",
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetShowTxCount',
      appStateSettings["widgetShowTxCount"] == false ? "false" : "true",
    );
    await HomeWidget.saveWidgetData<String>(
      'defaultBudgetPk',
      (appStateSettings["widgetDefaultBudgetPk"] ?? "").toString(),
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetColorBackground',
      colorToHex(widgetTheme.colorScheme.secondaryContainer),
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetAlpha',
      widgetTheme.colorScheme.secondaryContainer
          .withOpacity(widgetBackgroundOpacity)
          .alpha
          .toString(),
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetColorPrimary',
      colorToHex(widgetTheme.colorScheme.primary),
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetColorText',
      colorToHex(widgetTheme.colorScheme.onSecondaryContainer),
    );
    await _updateAllProviders();
  });
}

Future<void> syncAllHomeWidgetsData(BuildContext context) async {
  if (getPlatform(ignoreEmulation: true) != PlatformOS.isAndroid) return;
  try {
    final AllWallets allWallets =
        Provider.of<AllWallets>(context, listen: false);
    final Color primaryFallback = Theme.of(context).colorScheme.primary;
    final bool showTotalSpent =
        appStateSettings["showTotalSpentForBudget"] == true;
    final DateTime now = DateTime.now();

    // 1. Budgets widget data (supports independent budget per widget instance)
    final List<Budget> allBudgets =
        (await database.getAllBudgets()).where((b) => !b.archived).toList();
    final List<Map<String, dynamic>> budgetsPayload = [];
    for (final Budget budget in allBudgets) {
      final double limit = budgetAmountToPrimaryCurrency(allWallets, budget);
      final DateTimeRange range = getBudgetDate(budget, now);
      final List<CategoryWithTotal> totals = await database
          .watchTotalSpentInEachCategoryInTimeRangeFromCategories(
            allWallets: allWallets,
            start: range.start,
            end: range.end,
            categoryFks: budget.categoryFks,
            categoryFksExclude: budget.categoryFksExclude,
            budgetTransactionFilters: budget.budgetTransactionFilters,
            memberTransactionFilters: budget.memberTransactionFilters,
            onlyShowTransactionsBelongingToBudgetPk:
                budget.sharedKey != null || budget.addedTransactionsOnly == true
                    ? budget.budgetPk
                    : null,
            budget: budget,
          )
          .first;
      double totalSpent = 0;
      for (final CategoryWithTotal item in totals) {
        totalSpent += item.total;
      }
      totalSpent = totalSpent * determineBudgetPolarity(budget);
      final int daysLeft = range.end.difference(now).inDays + 1;
      final BudgetWidgetComputation metrics = computeBudgetWidgetMetrics(
        limit: limit,
        spent: totalSpent,
        showTotalSpent: showTotalSpent,
        daysLeft: daysLeft,
      );
      final String primaryStr = convertToMoney(
        allWallets,
        metrics.primaryAmount,
      );
      final String spentStr = convertToMoney(allWallets, totalSpent.abs());
      final String limitStr = convertToMoney(allWallets, limit);
      final String subStr = showTotalSpent
          ? "$spentStr / $limitStr"
          : (metrics.isOverspent
              ? "Vượt $limitStr"
              : "Còn lại / $limitStr");
      final String dailyStr = metrics.isOverspent
          ? "Đã vượt ngân sách"
          : "${convertToMoney(allWallets, metrics.dailyAllowance)}/ngày · còn ${metrics.daysLeft}d";
      budgetsPayload.add({
        "budgetPk": budget.budgetPk,
        "name": budget.name,
        "periodLabel": "${metrics.daysLeft}d",
        "primaryFormatted": primaryStr,
        "subFormatted": subStr,
        "dailyFormatted": dailyStr,
        "percent": metrics.percent,
        "isOverspent": metrics.isOverspent,
        "colorHex": colorToHex(
          HexColor(budget.colour, defaultColor: primaryFallback),
        ),
      });
    }
    await HomeWidget.saveWidgetData<String>(
      'budgetsWidgetJson',
      jsonEncode(budgetsPayload),
    );
    String defaultBudgetPk =
        (appStateSettings["widgetDefaultBudgetPk"] ?? "").toString();
    if (defaultBudgetPk.isEmpty && budgetsPayload.isNotEmpty) {
      defaultBudgetPk = budgetsPayload.first["budgetPk"].toString();
    }
    await HomeWidget.saveWidgetData<String>(
      'defaultBudgetPk',
      defaultBudgetPk,
    );

    // 2. Accounts List widget data (up to 5 pinned or top wallets)
    List<WalletWithDetails> walletDetails = await database
        .watchAllWalletsWithDetails(
          homePageWidgetDisplay: HomePageWidgetDisplay.WalletList,
        )
        .first;
    if (walletDetails.isEmpty) {
      walletDetails = await database.watchAllWalletsWithDetails().first;
    }
    final List<Map<String, dynamic>> accountsPayload = walletDetails
        .take(5)
        .map((WalletWithDetails item) => {
              "walletPk": item.wallet.walletPk,
              "name": item.wallet.name,
              "balance": convertToMoney(
                allWallets,
                item.totalSpent ?? 0,
                currencyKey: item.wallet.currency,
              ),
              "colorHex": colorToHex(
                HexColor(item.wallet.colour, defaultColor: primaryFallback),
              ),
            })
        .toList();
    await HomeWidget.saveWidgetData<String>(
      'accountsWidgetJson',
      jsonEncode(accountsPayload),
    );

    // 3. Spending Summary widget data
    final List<TransactionWallet> spendingWallets = await database
        .getAllPinnedWallets(HomePageWidgetDisplay.AllSpendingSummary)
        .$1
        .first;
    List<String>? spendingWalletPks =
        spendingWallets.map((w) => w.walletPk).toList();
    if (spendingWalletPks.isEmpty ||
        appStateSettings["allSpendingSummaryAllWallets"] == true) {
      spendingWalletPks = null;
    }
    final TotalWithCount? expenseSummary = await database
        .watchTotalWithCountOfWallet(
          isIncome: false,
          allWallets: allWallets,
          followCustomPeriodCycle: true,
          cycleSettingsExtension: "AllSpendingSummary",
          onlyIncomeAndExpense: true,
          searchFilters: SearchFilters(walletPks: spendingWalletPks ?? []),
        )
        .first;
    final TotalWithCount? incomeSummary = await database
        .watchTotalWithCountOfWallet(
          isIncome: true,
          allWallets: allWallets,
          followCustomPeriodCycle: true,
          cycleSettingsExtension: "AllSpendingSummary",
          onlyIncomeAndExpense: true,
          searchFilters: SearchFilters(walletPks: spendingWalletPks ?? []),
        )
        .first;
    final double expTotal = expenseSummary?.total ?? 0;
    final int expCount = expenseSummary?.count ?? 0;
    final double incTotal = incomeSummary?.total ?? 0;
    final int incCount = incomeSummary?.count ?? 0;
    final double netTotal = incTotal + expTotal;
    String periodLabel = getLabelOfSelectedCustomPeriod("AllSpendingSummary");
    if (periodLabel.trim().isEmpty) periodLabel = "Tháng này";

    await HomeWidget.saveWidgetData<String>(
      'spendingSummaryJson',
      jsonEncode({
        "periodLabel": periodLabel,
        "expenseFormatted": convertToMoney(allWallets, expTotal.abs()),
        "expenseCount": "$expCount ${expCount == 1 ? "transaction".tr().toLowerCase() : "transactions".tr().toLowerCase()}",
        "incomeFormatted": convertToMoney(allWallets, incTotal.abs()),
        "incomeCount": "$incCount ${incCount == 1 ? "transaction".tr().toLowerCase() : "transactions".tr().toLowerCase()}",
        "netFormatted": convertToMoney(allWallets, netTotal),
      }),
    );

    // 4. Recent Transactions widget data (latest 4)
    final List<Transaction> recentTxs =
        await database.watchAllTransactions(limit: 4).first;
    final List<TransactionCategory> cats =
        await database.getAllCategories(includeSubCategories: true);
    final Map<String, String> catNameByPk = {
      for (final TransactionCategory c in cats) c.categoryPk: c.name,
    };
    final List<Map<String, dynamic>> recentPayload = recentTxs
        .map((Transaction tx) {
          final String catName = catNameByPk[tx.categoryFk] ?? "";
          final String dateStr = DateFormat("dd/MM").format(tx.dateCreated);
          final String sub = [
            if (catName.isNotEmpty) catName,
            dateStr,
          ].join(" · ");
          final String sign = tx.income ? "+" : "-";
          return {
            "txPk": tx.transactionPk,
            "name": tx.name.trim().isNotEmpty
                ? tx.name.trim()
                : (catName.isNotEmpty ? catName : "transaction".tr()),
            "subtitle": sub,
            "amountFormatted": "$sign${convertToMoney(allWallets, tx.amount.abs())}",
            "isIncome": tx.income,
          };
        })
        .toList();
    await HomeWidget.saveWidgetData<String>(
      'recentTransactionsJson',
      jsonEncode(recentPayload),
    );

    await HomeWidget.saveWidgetData<String>(
      'widgetHideAmounts',
      appStateSettings["widgetHideAmounts"] == true ? "true" : "false",
    );
    await HomeWidget.saveWidgetData<String>(
      'widgetShowTxCount',
      appStateSettings["widgetShowTxCount"] == false ? "false" : "true",
    );

    await _updateAllProviders();
  } catch (e) {
    print("syncAllHomeWidgetsData error: $e");
  }
}

class RenderHomePageWidgets extends StatefulWidget {
  const RenderHomePageWidgets({super.key});

  @override
  State<RenderHomePageWidgets> createState() => RenderHomePageWidgetsState();
}

class RenderHomePageWidgetsState extends State<RenderHomePageWidgets> {
  final Debouncer _syncDebouncer = Debouncer(milliseconds: 450);

  @override
  void initState() {
    super.initState();
    Future.delayed(Duration.zero, () async {
      if (!mounted) return;
      await updateWidgetColorsAndText(context);
      if (mounted) await syncAllHomeWidgetsData(context);
    });
  }

  void refreshState() {
    if (!mounted) return;
    setState(() {});
    _syncDebouncer.run(() async {
      if (mounted) {
        await updateWidgetColorsAndText(context);
        if (mounted) await syncAllHomeWidgetsData(context);
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    return StreamBuilder<List<TransactionWallet>>(
      stream: database.getAllPinnedWallets(HomePageWidgetDisplay.NetWorth).$1,
      builder: (context, snapshot) {
        List<String>? walletPks =
            (snapshot.data ?? []).map((item) => item.walletPk).toList();
        if (walletPks.isEmpty || appStateSettings["netWorthAllWallets"] == true) {
          walletPks = null;
        }
        return StreamBuilder<TotalWithCount?>(
          stream: database.watchTotalWithCountOfWallet(
            isIncome: null,
            allWallets: Provider.of<AllWallets>(context),
            followCustomPeriodCycle: true,
            cycleSettingsExtension: "NetWorth",
            searchFilters: SearchFilters(walletPks: walletPks ?? []),
          ),
          builder: (context, snapshot) {
            _syncDebouncer.run(() async {
              if (!mounted) return;
              final int totalCount = snapshot.data?.count ?? 0;
              final String netWorthTransactionsNumber = totalCount.toString() +
                  " " +
                  (totalCount == 1
                      ? "transaction".tr().toLowerCase()
                      : "transactions".tr().toLowerCase());
              final double totalSpent = snapshot.data?.total ?? 0;
              final String netWorthAmount = convertToMoney(
                Provider.of<AllWallets>(context, listen: false),
                totalSpent,
                decimals: 0,
              );
              await HomeWidget.saveWidgetData<String>(
                'netWorthAmount',
                netWorthAmount,
              );
              await HomeWidget.saveWidgetData<String>(
                'netWorthTransactionsNumber',
                netWorthTransactionsNumber,
              );
              await syncAllHomeWidgetsData(context);
            });
            return const SizedBox.shrink();
          },
        );
      },
    );
  }
}
