import 'package:budget/colors.dart';
import 'package:budget/widgets/tappable.dart';
import 'package:budget/widgets/textWidgets.dart';
import 'package:flutter/material.dart';

class BankNotificationOption {
  const BankNotificationOption({
    required this.value,
    required this.title,
    required this.description,
  });

  final String value;
  final String title;
  final String description;
}

const List<BankNotificationOption> kBankTxSourceOptions = [
  BankNotificationOption(
    value: "both",
    title: "App ngân hàng và SePay",
    description:
        "Báo ngay khi app ngân hàng báo. SePay được kiểm tra khoảng 15 phút một lần để không sót.",
  ),
  BankNotificationOption(
    value: "bankapps",
    title: "Chỉ app ngân hàng",
    description:
        "Đọc thông báo của MBBank, VPBank trên máy này. Ít tốn pin nhất, không cần SePay.",
  ),
  BankNotificationOption(
    value: "sepay",
    title: "Chỉ SePay",
    description:
        "Kiểm tra SePay 30 giây một lần. Luôn có một dòng thông báo nhỏ và tốn pin hơn.",
  ),
];

const List<BankNotificationOption> kBankNotificationStyleOptions = [
  BankNotificationOption(
    value: "grid",
    title: "Biểu tượng danh mục",
    description: "Nếu sai danh mục, kéo thông báo xuống và chạm biểu tượng khác.",
  ),
  BankNotificationOption(
    value: "buttons",
    title: "Nút nhanh",
    description: "Hai danh mục gợi ý và nút mở danh sách đầy đủ.",
  ),
  BankNotificationOption(
    value: "reply",
    title: "Gõ tên danh mục",
    description: "Trả lời thông báo, ví dụ \"ăn uống\", hoặc chạm một gợi ý.",
  ),
];

/// A single-choice list. [onTry] adds a button that shows the option in action.
class BankNotificationChoiceList extends StatelessWidget {
  const BankNotificationChoiceList({
    required this.title,
    required this.options,
    required this.selected,
    required this.onSelected,
    this.onTry,
    Key? key,
  }) : super(key: key);

  final String title;
  final List<BankNotificationOption> options;
  final String selected;
  final ValueChanged<String> onSelected;
  final ValueChanged<String>? onTry;

  @override
  Widget build(BuildContext context) {
    final ColorScheme colors = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TextFont(text: title, fontSize: 14, fontWeight: FontWeight.bold),
        const SizedBox(height: 4),
        for (final BankNotificationOption option in options)
          Row(
            children: [
              Expanded(
                child: Semantics(
                  inMutuallyExclusiveGroup: true,
                  checked: option.value == selected,
                  child: Tappable(
                    color: Colors.transparent,
                    borderRadius: 12,
                    onTap: () => onSelected(option.value),
                    child: Padding(
                      padding:
                          const EdgeInsetsDirectional.symmetric(vertical: 9),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(
                            option.value == selected
                                ? Icons.radio_button_checked_rounded
                                : Icons.radio_button_off_rounded,
                            size: 22,
                            color: option.value == selected
                                ? colors.primary
                                : getColor(context, "textLight"),
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                TextFont(
                                  text: option.title,
                                  fontSize: 15,
                                  maxLines: 2,
                                ),
                                TextFont(
                                  text: option.description,
                                  fontSize: 12.5,
                                  maxLines: 4,
                                  textColor: getColor(context, "textLight"),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
              if (onTry != null)
                TextButton(
                  onPressed: () => onTry!(option.value),
                  child: const Text("Gửi thử"),
                ),
            ],
          ),
      ],
    );
  }
}
