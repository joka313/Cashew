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
    this.iconColor,
    this.iconInBadge = false,
    this.periodLabel,
    this.isHorizontal = false,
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
  final Color? iconColor;
  final bool iconInBadge;
  final String? periodLabel;
  final bool isHorizontal;

  Widget _buildIcon(BuildContext context) {
    if (icon == null) return const SizedBox.shrink();
    final Color resolvedIconColor = iconColor ?? textColor;
    if (iconInBadge) {
      return Container(
        width: 20,
        height: 20,
        decoration: BoxDecoration(
          color: resolvedIconColor.withOpacity(0.18),
          borderRadius: BorderRadiusDirectional.circular(6),
        ),
        child: Icon(
          icon,
          size: 13,
          color: resolvedIconColor,
        ),
      );
    }
    return Icon(
      icon,
      size: 15,
      color: resolvedIconColor,
    );
  }

  @override
  Widget build(BuildContext context) {
    final bool isDark = Theme.of(context).brightness == Brightness.dark;
    final Color cardBorder = isDark
        ? Colors.white.withOpacity(0.06)
        : Colors.black.withOpacity(0.05);
    final bool useModernLayout =
        icon != null || periodLabel != null || isHorizontal;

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
                  horizontal: useModernLayout ? 14 : 15,
                  vertical: useModernLayout ? 13 : 17,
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
                                    finalNumber: finalAmount),
                                textColor: resolvedAmountColor,
                                fontWeight: FontWeight.bold,
                                textAlign: TextAlign.end,
                                autoSizeText: true,
                                fontSize: 20,
                                maxFontSize: 20,
                                minFontSize: 11,
                                maxLines: 1,
                              );
                            },
                          );

                          if (isHorizontal) {
                            return Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Row(
                                  children: [
                                    if (icon != null) ...[
                                      _buildIcon(context),
                                      const SizedBox(width: 6),
                                    ],
                                    TextFont(
                                      text: label,
                                      fontSize: 15,
                                      fontWeight: FontWeight.bold,
                                      maxLines: 1,
                                    ),
                                    const SizedBox(width: 10),
                                    Expanded(
                                      child: Align(
                                        alignment:
                                            AlignmentDirectional.centerEnd,
                                        child: amountWidget,
                                      ),
                                    ),
                                  ],
                                ),
                                const SizedBox(height: 8),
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
                                      fontSize: 12,
                                      textColor: getColor(context, "textLight"),
                                    ),
                                    if (periodLabel != null &&
                                        periodLabel!.isNotEmpty)
                                      Flexible(
                                        child: TextFont(
                                          maxLines: 1,
                                          text: periodLabel!,
                                          fontSize: 12,
                                          textAlign: TextAlign.end,
                                          textColor:
                                              getColor(context, "textLight"),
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
                                  if (icon != null) ...[
                                    _buildIcon(context),
                                    const SizedBox(width: 6),
                                  ],
                                  Expanded(
                                    child: TextFont(
                                      text: label,
                                      fontSize: 14,
                                      fontWeight: FontWeight.bold,
                                      maxLines: 1,
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 8),
                              Align(
                                alignment: AlignmentDirectional.centerEnd,
                                child: amountWidget,
                              ),
                              const SizedBox(height: 8),
                              Row(
                                mainAxisAlignment:
                                    MainAxisAlignment.spaceBetween,
                                children: [
                                  TextFont(
                                    maxLines: 1,
                                    text: "×$totalCount",
                                    fontSize: 12,
                                    textColor: getColor(context, "textLight"),
                                  ),
                                  if (periodLabel != null &&
                                      periodLabel!.isNotEmpty)
                                    Flexible(
                                      child: TextFont(
                                        maxLines: 1,
                                        text: periodLabel!,
                                        fontSize: 12,
                                        textAlign: TextAlign.end,
                                        textColor:
                                            getColor(context, "textLight"),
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
