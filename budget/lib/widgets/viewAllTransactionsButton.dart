import 'package:budget/functions.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/widgets/navigationFramework.dart';
import 'package:budget/widgets/tappable.dart';
import 'package:budget/widgets/textWidgets.dart';
import 'package:easy_localization/easy_localization.dart';
import 'package:flutter/material.dart';
import 'package:budget/colors.dart';

class ViewAllTransactionsButton extends StatelessWidget {
  const ViewAllTransactionsButton({this.onPress, super.key});
  final Function? onPress;

  @override
  Widget build(BuildContext context) {
    return LowKeyButton(
      onTap: () {
        if (onPress != null)
          onPress!();
        else
          PageNavigationFramework.changePage(
            context,
            1,
            switchNavbar:
                appStateSettings["customNavBarShortcut1"] == "transactions",
          );
      },
      text: "view-all-transactions".tr(),
    );
  }
}

class LowKeyButton extends StatelessWidget {
  const LowKeyButton({
    super.key,
    required this.onTap,
    required this.text,
    this.extraWidget,
    this.extraWidgetAtBeginning = false,
    this.color,
    this.textColor,
  });
  final VoidCallback onTap;
  final String text;
  final Widget? extraWidget;
  final bool extraWidgetAtBeginning;
  final Color? color;
  final Color? textColor;

  @override
  Widget build(BuildContext context) {
    final bool isDark = Theme.of(context).brightness == Brightness.dark;
    return Padding(
      padding: const EdgeInsetsDirectional.symmetric(horizontal: 10),
      child: Tappable(
        color: color ??
            (appStateSettings["materialYou"]
                ? Theme.of(context).colorScheme.primary.withOpacity(0.1)
                : getColor(context, "lightDarkAccent")),
        child: DecoratedBox(
          decoration: BoxDecoration(
            borderRadius: BorderRadiusDirectional.circular(14),
            border: Border.all(
              color: isDark
                  ? Colors.white.withOpacity(0.07)
                  : Colors.black.withOpacity(0.05),
              width: 1,
            ),
          ),
          child: Padding(
            padding: const EdgeInsetsDirectional.symmetric(
                horizontal: 18, vertical: 10),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                if (extraWidgetAtBeginning) extraWidget ?? SizedBox.shrink(),
                Flexible(
                  child: TextFont(
                    text: text,
                    textAlign: TextAlign.center,
                    fontSize: 14,
                    fontWeight: FontWeight.w500,
                    textColor:
                        textColor ?? getColor(context, "black").withOpacity(0.7),
                    maxLines: 5,
                  ),
                ),
                if (extraWidgetAtBeginning == false)
                  extraWidget ?? SizedBox.shrink(),
              ],
            ),
          ),
        ),
        onTap: onTap,
        borderRadius: 14,
      ),
    );
  }
}
