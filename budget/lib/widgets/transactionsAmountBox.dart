import 'package:budget/colors.dart';
import 'package:budget/database/tables.dart';
import 'package:budget/functions.dart';
import 'package:budget/pages/upcomingOverdueTransactionsPage.dart';
import 'package:budget/widgets/openContainerNavigation.dart';
import 'package:budget/widgets/tappable.dart';
import 'package:budget/widgets/textWidgets.dart';
import 'package:easy_localization/easy_localization.dart';
import 'package:flutter/material.dart';
import 'package:budget/widgets/countNumber.dart';
import 'package:provider/provider.dart';

// If you just added an upcoming transaction and mark it as paid, it will not show up here
// This is because the query transactionsAmountStream needs to be updated to have the new DateTime.now(),
// as it won't catch the new transaction amount!

class TransactionsAmountBox extends StatelessWidget {
  const TransactionsAmountBox({
    this.openPage,
    this.onLongPress,
    required this.label,
    required this.totalWithCountStream,
    this.totalWithCountStream2,
    required this.textColor,
    this.absolute = true,
    this.invertSign = false,
    this.getTextColor,
    this.currencyKey,
    this.icon,
    this.customIcon,
    this.iconColor,
    this.iconInBadge = false,
    this.periodLabel,
    this.largeAmount = false,
    this.amountDecimals,
    super.key,
  });
  final Widget? openPage;
  final Function? onLongPress;
  final String label;
  final Stream<TotalWithCount?> totalWithCountStream;
  final Stream<TotalWithCount?>? totalWithCountStream2;
  final Color textColor;
  final bool absolute;
  final bool invertSign;
  final String? currencyKey;
  final Function(double)? getTextColor;
  final IconData? icon;
  final Widget? customIcon;
  final Color? iconColor;
  final bool iconInBadge;
  final String? periodLabel;
  /// Gives the amount a line of its own, in large type.
  final bool largeAmount;
  /// Decimals to show; by default those of the selected account.
  final int? amountDecimals;

  Widget _buildIcon(BuildContext context) {
    if (customIcon != null) return customIcon!;
    if (icon == null) return const SizedBox.shrink();
    final Color resolvedIconColor = iconColor ?? textColor;
    if (iconInBadge) {
      return Container(
        width: 22,
        height: 22,
        decoration: BoxDecoration(
          color: resolvedIconColor.withOpacity(0.18),
          borderRadius: BorderRadiusDirectional.circular(6),
        ),
        child: Icon(
          icon,
          size: 15,
          color: resolvedIconColor,
        ),
      );
    }
    return Icon(
      icon,
      size: 20,
      color: resolvedIconColor,
    );
  }

  @override
  Widget build(BuildContext context) {
    final bool isDark = Theme.of(context).brightness == Brightness.dark;
    final Color cardBorder = isDark
        ? Colors.white.withOpacity(0.06)
        : Colors.black.withOpacity(0.05);
    final Color metaColor = getColor(context, "black").withOpacity(0.48);
    final bool useModernLayout =
        icon != null || customIcon != null || periodLabel != null || largeAmount;

    return Container(
      decoration: BoxDecoration(
        borderRadius: BorderRadiusDirectional.circular(18),
        boxShadow: boxShadowCheck(boxShadowGeneral(context)),
      ),
      child: OpenContainerNavigation(
        closedColor: getColor(context, "lightDarkAccentHeavyLight"),
        openPage: openPage ?? SizedBox.shrink(),
        borderRadius: 18,
        button: (openContainer) {
          return Tappable(
            color: getColor(context, "lightDarkAccentHeavyLight"),
            borderRadius: 18,
            onTap: () {
              if (openPage != null) openContainer();
            },
            onLongPress: () {
              if (onLongPress != null) onLongPress!();
            },
            child: Container(
              decoration: BoxDecoration(
                borderRadius: BorderRadiusDirectional.circular(18),
                border: Border.all(color: cardBorder, width: 1),
              ),
              child: Padding(
                padding: EdgeInsetsDirectional.symmetric(
                  horizontal: useModernLayout ? 16 : 15,
                  vertical: useModernLayout ? 15 : 17,
                ),
                child: useModernLayout
                    ? DoubleTotalWithCountStreamBuilder(
                        totalWithCountStream: totalWithCountStream,
                        totalWithCountStream2: totalWithCountStream2,
                        builder: (context, snapshot) {
                          double totalSpent = snapshot.data?.total ?? 0;
                          int totalCount = snapshot.data?.count ?? 0;
                          double finalAmount = snapshot.hasData == false ||
                                  snapshot.data == null
                              ? 0
                              : absolute == true
                                  ? (totalSpent).abs()
                                  : totalSpent * (invertSign == true ? -1 : 1);
                          Color resolvedAmountColor = getTextColor != null
                              ? getTextColor!(totalSpent)
                              : textColor;
                          Widget amountWidget = CountNumber(
                            count: finalAmount,
                            duration: Duration(milliseconds: 1000),
                            initialCount: (0),
                            textBuilder: (number) {
                              return TextFont(
                                text: convertToMoney(
                                    Provider.of<AllWallets>(context), number,
                                    currencyKey: currencyKey,
                                    addCurrencyName: currencyKey != null,
                                    decimals: amountDecimals,
                                    finalNumber: finalAmount),
                                textColor: resolvedAmountColor,
                                fontWeight: FontWeight.bold,
                                textAlign: TextAlign.end,
                                autoSizeText: true,
                                fontSize: largeAmount ? 36 : 22,
                                maxFontSize: largeAmount ? 36 : 22,
                                minFontSize: 12,
                                maxLines: 1,
                              );
                            },
                          );

                          if (largeAmount) {
                            return Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Row(
                                  children: [
                                    if (icon != null || customIcon != null) ...[
                                      _buildIcon(context),
                                      const SizedBox(width: 8),
                                    ],
                                    Expanded(
                                      child: TextFont(
                                        text: label,
                                        fontSize: 17.5,
                                        fontWeight: FontWeight.bold,
                                        maxLines: 1,
                                      ),
                                    ),
                                  ],
                                ),
                                const SizedBox(height: 6),
                                amountWidget,
                                const SizedBox(height: 6),
                                Row(
                                  mainAxisAlignment:
                                      MainAxisAlignment.spaceBetween,
                                  children: [
                                    TextFont(
                                      maxLines: 1,
                                      text: "×$totalCount " +
                                          (totalCount == 1
                                              ? "transaction"
                                                  .tr()
                                                  .toLowerCase()
                                              : "transactions"
                                                  .tr()
                                                  .toLowerCase()),
                                      fontSize: 13,
                                      textColor: metaColor,
                                    ),
                                    if (periodLabel != null &&
                                        periodLabel!.isNotEmpty)
                                      Flexible(
                                        child: TextFont(
                                          maxLines: 1,
                                          text: periodLabel!,
                                          fontSize: 13,
                                          textAlign: TextAlign.end,
                                          textColor: metaColor,
                                        ),
                                      ),
                                  ],
                                ),
                              ],
                            );
                          }

                          return Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Row(
                                children: [
                                  if (icon != null || customIcon != null) ...[
                                    _buildIcon(context),
                                    const SizedBox(width: 7),
                                  ],
                                  Expanded(
                                    child: TextFont(
                                      text: label,
                                      fontSize: 17.5,
                                      maxFontSize: 17.5,
                                      minFontSize: 13,
                                      autoSizeText: true,
                                      fontWeight: FontWeight.bold,
                                      maxLines: 1,
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 11),
                              Align(
                                alignment: AlignmentDirectional.centerEnd,
                                child: amountWidget,
                              ),
                              const SizedBox(height: 10),
                              Row(
                                mainAxisAlignment:
                                    MainAxisAlignment.spaceBetween,
                                children: [
                                  TextFont(
                                    maxLines: 1,
                                    text: "×$totalCount",
                                    fontSize: 13,
                                    textColor: metaColor,
                                  ),
                                  if (periodLabel != null &&
                                      periodLabel!.isNotEmpty)
                                    Flexible(
                                      child: TextFont(
                                        maxLines: 1,
                                        text: periodLabel!,
                                        fontSize: 13,
                                        textAlign: TextAlign.end,
                                        textColor: metaColor,
                                      ),
                                    ),
                                ],
                              ),
                            ],
                          );
                        },
                      )
                    : Column(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          TextFont(
                            textAlign: TextAlign.center,
                            maxLines: 3,
                            text: label,
                            fontSize: 18,
                            fontWeight: FontWeight.bold,
                          ),
                          SizedBox(height: 6),
                          DoubleTotalWithCountStreamBuilder(
                            totalWithCountStream: totalWithCountStream,
                            totalWithCountStream2: totalWithCountStream2,
                            builder: (context, snapshot) {
                              double totalSpent = snapshot.data?.total ?? 0;
                              int totalCount = snapshot.data?.count ?? 0;
                              double finalAmount = snapshot.hasData == false ||
                                      snapshot.data == null
                                  ? 0
                                  : absolute == true
                                      ? (totalSpent).abs()
                                      : totalSpent *
                                          (invertSign == true ? -1 : 1);
                              return Column(
                                children: [
                                  CountNumber(
                                    count: finalAmount,
                                    duration: Duration(milliseconds: 1000),
                                    initialCount: (0),
                                    textBuilder: (number) {
                                      return TextFont(
                                        text: convertToMoney(
                                            Provider.of<AllWallets>(context),
                                            number,
                                            currencyKey: currencyKey,
                                            addCurrencyName:
                                                currencyKey != null,
                                            decimals: amountDecimals,
                                            finalNumber: finalAmount),
                                        textColor: getTextColor != null
                                            ? getTextColor!(totalSpent)
                                            : textColor,
                                        fontWeight: FontWeight.bold,
                                        textAlign: TextAlign.center,
                                        autoSizeText: true,
                                        fontSize: 21,
                                        maxFontSize: 21,
                                        minFontSize: 10,
                                        maxLines: 1,
                                      );
                                    },
                                  ),
                                  SizedBox(height: 6),
                                  TextFont(
                                    maxLines: 2,
                                    text: totalCount.toString() +
                                        " " +
                                        (totalCount == 1
                                            ? "transaction".tr().toLowerCase()
                                            : "transactions"
                                                .tr()
                                                .toLowerCase()),
                                    fontSize: 13,
                                    textAlign: TextAlign.center,
                                    textColor: getColor(context, "textLight"),
                                  ),
                                ],
                              );
                            },
                          ),
                        ],
                      ),
              ),
            ),
          );
        },
      ),
    );
  }
}
