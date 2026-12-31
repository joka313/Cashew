import 'dart:async';

import 'package:budget/colors.dart';
import 'package:budget/database/tables.dart';
import 'package:budget/functions.dart';
import 'package:budget/main.dart';
import 'package:budget/pages/addTransactionPage.dart';
import 'package:budget/struct/bankNotificationBridge.dart';
import 'package:budget/struct/cloudflareSync.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/struct/syncClient.dart';
import 'package:budget/widgets/accountAndBackup.dart';
import 'package:budget/widgets/animatedExpanded.dart';
import 'package:budget/widgets/bankNotificationOptions.dart';
import 'package:budget/widgets/button.dart';
import 'package:budget/widgets/dropdownSelect.dart';
import 'package:budget/widgets/extraInfoBoxes.dart';
import 'package:budget/widgets/fadeIn.dart';
import 'package:budget/widgets/framework/pageFramework.dart';
import 'package:budget/widgets/globalSnackbar.dart';
import 'package:budget/widgets/iconButtonScaled.dart';
import 'package:budget/widgets/moreIcons.dart';
import 'package:budget/widgets/navigationFramework.dart';
import 'package:budget/widgets/openBottomSheet.dart';
import 'package:budget/widgets/openPopup.dart';
import 'package:budget/widgets/openSnackbar.dart';
import 'package:budget/widgets/outlinedButtonStacked.dart';
import 'package:budget/widgets/settingsContainers.dart';
import 'package:budget/widgets/tappable.dart';
import 'package:budget/widgets/textInput.dart';
import 'package:budget/widgets/textWidgets.dart';
import 'package:easy_localization/easy_localization.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:transparent_image/transparent_image.dart';

class AccountsPage extends StatefulWidget {
  const AccountsPage({Key? key}) : super(key: key);

  @override
  State<AccountsPage> createState() => AccountsPageState();
}

class AccountsPageState extends State<AccountsPage> {
  bool currentlyExporting = false;
  bool cloudflareBusy = false;
  bool showLegacyGoogleDrive = false;
  bool loadingSnapshots = false;
  bool notifAccessGranted = false;
  bool postNotifGranted = false;
  bool bankListenerConnected = false;
  bool telegramAlertsEnabled = false;
  bool telegramSettingLoaded = false;
  bool telegramSettingBusy = false;
  bool showNotifLogs = false;
  List<Map<String, String>> notifLogs = [];
  List<CloudflareSnapshotInfo> snapshots = [];
  List<TransactionWallet> wallets = [];

  final TextEditingController _urlController = TextEditingController();
  final TextEditingController _tokenController = TextEditingController();

  void refreshState() {
    if (mounted) {
      setState(() {});
      _loadLocalAndRemoteState();
    }
  }

  @override
  void initState() {
    super.initState();
    _urlController.text =
        (appStateSettings["cloudflareWorkerUrl"] ?? "").toString();
    _tokenController.text =
        (appStateSettings["cloudflareSyncToken"] ?? "").toString();
    Future.delayed(Duration.zero, _loadLocalAndRemoteState);
  }

  @override
  void dispose() {
    _urlController.dispose();
    _tokenController.dispose();
    super.dispose();
  }

  Future<void> _refreshNativeNotificationState() async {
    if (!BankNotificationBridge.isSupported) return;
    final bool access =
        await BankNotificationBridge.instance.isNotificationAccessGranted();
    final bool connected =
        await BankNotificationBridge.instance.isBankListenerConnected();
    final bool post =
        await BankNotificationBridge.instance.isPostNotificationGranted();
    final List<Map<String, String>> logs =
        await BankNotificationBridge.instance.getRecentNotificationLogs();
    if (!mounted) return;
    setState(() {
      notifAccessGranted = access;
      postNotifGranted = post;
      bankListenerConnected = connected;
      notifLogs = logs;
    });
  }

  Future<void> _loadLocalAndRemoteState() async {
    final List<TransactionWallet> loadedWallets = await database.getAllWallets();
    if (!mounted) return;
    setState(() {
      wallets = loadedWallets;
    });
    await _refreshNativeNotificationState();
    if (isCloudflareSyncConfigured) {
      await _refreshSnapshots();
      final bool? tgEnabled = await fetchCloudflareWorkerTelegramEnabled();
      if (mounted && tgEnabled != null) {
        setState(() {
          telegramAlertsEnabled = tgEnabled;
          telegramSettingLoaded = true;
        });
      }
    }
  }

  Future<void> _refreshSnapshots() async {
    if (!isCloudflareSyncConfigured || loadingSnapshots) return;
    setState(() {
      loadingSnapshots = true;
    });
    try {
      final List<CloudflareSnapshotInfo> list = await listCloudflareSnapshots();
      if (!mounted) return;
      setState(() {
        snapshots = list;
      });
    } catch (e) {
      print("Failed to load Cloudflare snapshots: $e");
    } finally {
      if (mounted) {
        setState(() {
          loadingSnapshots = false;
        });
      }
    }
  }

  String _selectedWalletName() {
    final String targetPk =
        (appStateSettings["cloudflareBankWalletPk"] ?? "0").toString();
    for (final TransactionWallet w in wallets) {
      if (w.walletPk == targetPk) return w.name;
    }
    if (wallets.isNotEmpty) return wallets.first.name;
    return "Tài khoản mặc định";
  }

  String _selectedVpBankWalletName() {
    final String targetPk =
        (appStateSettings["cloudflareVpBankWalletPk"] ?? "").toString();
    for (final TransactionWallet w in wallets) {
      if (w.walletPk == targetPk) return w.name;
    }
    for (final TransactionWallet w in wallets) {
      if (w.name.toLowerCase().contains("vpbank") ||
          w.name.toLowerCase().contains("vpb")) {
        return "${w.name} (tự động nhận diện)";
      }
    }
    return "Dùng chung ví MBBank / mặc định";
  }

  String _formatDateLabel(String raw) {
    final DateTime? parsed = DateTime.tryParse(raw);
    if (parsed == null) return "Chưa đồng bộ";
    return "${getTimeAgo(parsed.toLocal())} (${DateFormat('dd/MM HH:mm').format(parsed.toLocal())})";
  }

  String _formatSize(int bytes) {
    if (bytes < 1024) return "$bytes B";
    if (bytes < 1024 * 1024) return "${(bytes / 1024).toStringAsFixed(1)} KB";
    return "${(bytes / (1024 * 1024)).toStringAsFixed(2)} MB";
  }

  String _reasonLabel(String reason) {
    switch (reason) {
      case "manual":
        return "Thủ công";
      case "pre_restore":
        return "Trước khôi phục";
      default:
        return "Tự động";
    }
  }

  Future<void> _connectCloudflare() async {
    final parsed = parseCloudflarePairingCode(_urlController.text);
    final String url = parsed.url;
    final String token = parsed.token.isNotEmpty
        ? parsed.token
        : _tokenController.text.trim();

    if (url.isEmpty || token.isEmpty) {
      openSnackbar(
        SnackbarMessage(
          title: "Thiếu thông tin kết nối",
          description: "Vui lòng nhập Worker URL và Sync Token",
          icon: Icons.warning_rounded,
        ),
      );
      return;
    }

    setState(() {
      cloudflareBusy = true;
    });
    try {
      await testCloudflareConnection(url, token);
      await updateSettings("cloudflareWorkerUrl", url,
          updateGlobalState: false);
      await updateSettings("cloudflareSyncToken", token,
          updateGlobalState: false);
      _urlController.text = url;
      _tokenController.text = token;
      settingsGoogleAccountLoginButtonKey.currentState?.refreshState();

      if (!mounted) return;
      await syncWithCloudflare(context: context, showSnackbar: true);
      await _refreshSnapshots();
    } catch (e) {
      openSnackbar(
        SnackbarMessage(
          title: "Không kết nối được Cloudflare",
          description: e.toString(),
          icon: Icons.error_rounded,
        ),
      );
    } finally {
      if (mounted) {
        setState(() {
          cloudflareBusy = false;
        });
      }
    }
  }

  Future<void> _pickBankWallet() async {
    if (wallets.isEmpty) return;
    await openPopupCustom(
      context,
      title: "Chọn ví nhận MBBank",
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final TransactionWallet wallet in wallets)
            Padding(
              padding: const EdgeInsetsDirectional.only(bottom: 8),
              child: SettingsContainer(
                title: wallet.name,
                icon: Icons.account_balance_wallet_rounded,
                afterWidget:
                    (appStateSettings["cloudflareBankWalletPk"] ?? "0") ==
                            wallet.walletPk
                        ? Icon(
                            Icons.check_rounded,
                            color: Theme.of(context).colorScheme.primary,
                          )
                        : null,
                onTap: () async {
                  await updateSettings(
                    "cloudflareBankWalletPk",
                    wallet.walletPk,
                    updateGlobalState: false,
                  );
                  if (mounted) {
                    popRoute(context);
                    setState(() {});
                  }
                },
              ),
            ),
        ],
      ),
    );
  }

  Future<void> _pickVpBankWallet() async {
    if (wallets.isEmpty) return;
    await openPopupCustom(
      context,
      title: "Chọn ví nhận VPBank",
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Padding(
            padding: const EdgeInsetsDirectional.only(bottom: 8),
            child: SettingsContainer(
              title: "Tự động theo tên ví / MBBank",
              icon: Icons.auto_awesome_rounded,
              afterWidget:
                  (appStateSettings["cloudflareVpBankWalletPk"] ?? "")
                          .toString()
                          .isEmpty
                      ? Icon(
                          Icons.check_rounded,
                          color: Theme.of(context).colorScheme.primary,
                        )
                      : null,
              onTap: () async {
                await updateSettings(
                  "cloudflareVpBankWalletPk",
                  "",
                  updateGlobalState: false,
                );
                if (mounted) {
                  popRoute(context);
                  setState(() {});
                }
              },
            ),
          ),
          for (final TransactionWallet wallet in wallets)
            Padding(
              padding: const EdgeInsetsDirectional.only(bottom: 8),
              child: SettingsContainer(
                title: wallet.name,
                icon: Icons.account_balance_wallet_rounded,
                afterWidget:
                    (appStateSettings["cloudflareVpBankWalletPk"] ?? "") ==
                            wallet.walletPk
                        ? Icon(
                            Icons.check_rounded,
                            color: Theme.of(context).colorScheme.primary,
                          )
                        : null,
                onTap: () async {
                  await updateSettings(
                    "cloudflareVpBankWalletPk",
                    wallet.walletPk,
                    updateGlobalState: false,
                  );
                  if (mounted) {
                    popRoute(context);
                    setState(() {});
                  }
                },
              ),
            ),
        ],
      ),
    );
  }

  Future<void> _updateBankSetting(String key, String value) async {
    await updateSettings(key, value, updateGlobalState: false);
    await BankNotificationBridge.instance.syncNativeConfig();
    if (mounted) setState(() {});
  }

  Future<void> _sendTestNotification(String style) async {
    final bool allowed = await BankNotificationBridge.instance
        .requestPostNotificationPermission();
    await _refreshNativeNotificationState();
    if (!allowed) {
      openSnackbar(
        SnackbarMessage(
          title: "Cần quyền hiển thị thông báo",
          description: "Hãy cho phép Cashew gửi thông báo trong cài đặt máy.",
          icon: Icons.warning_rounded,
        ),
      );
      return;
    }
    await BankNotificationBridge.instance.sendTestNotification(style);
  }

  Widget _buildNativeBankNotificationsCard(BuildContext context) {
    final bool listenerEnabled =
        appStateSettings["bankNotificationListenerEnabled"] != false;
    final dynamic rawPackages = appStateSettings["bankNotificationPackages"];
    final Set<String> selectedPackages = rawPackages is List
        ? rawPackages.map((e) => e.toString()).toSet()
        : <String>{"com.mbmobile", "com.vnpay.vpbankonline"};

    final String source =
        (appStateSettings["bankTxSource"] ?? "both").toString();
    final bool readsBankApps = source != "sepay";

    return Container(
      margin: const EdgeInsetsDirectional.only(top: 16),
      padding: const EdgeInsetsDirectional.all(16),
      decoration: BoxDecoration(
        borderRadius: BorderRadiusDirectional.circular(18),
        color: dynamicPastel(
          context,
          Theme.of(context).colorScheme.secondaryContainer,
          amount: 0.45,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(
                Icons.notifications_active_rounded,
                size: 26,
                color: Theme.of(context).colorScheme.primary,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const TextFont(
                      text: "Thông báo giao dịch mới",
                      fontSize: 16,
                      fontWeight: FontWeight.bold,
                    ),
                    TextFont(
                      text:
                          "Cashew báo giao dịch mới kèm danh mục, và cho đổi danh mục ngay trong thông báo",
                      fontSize: 12,
                      maxLines: 3,
                      textColor: getColor(context, "textLight"),
                    ),
                  ],
                ),
              ),
              IconButtonScaled(
                iconData: Icons.refresh_rounded,
                iconSize: 20,
                scale: 1.15,
                onTap: _refreshNativeNotificationState,
              ),
            ],
          ),
          const SizedBox(height: 12),
          // Permissions row
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (readsBankApps)
                Tappable(
                  color: notifAccessGranted
                      ? Colors.green.withOpacity(0.16)
                      : Colors.orange.withOpacity(0.2),
                  borderRadius: 12,
                  onTap: () async {
                    await BankNotificationBridge.instance
                        .openNotificationAccessSettings();
                  },
                  child: Padding(
                    padding: const EdgeInsetsDirectional.symmetric(
                      horizontal: 10,
                      vertical: 7,
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          notifAccessGranted
                              ? Icons.check_circle_rounded
                              : Icons.warning_rounded,
                          size: 16,
                          color:
                              notifAccessGranted ? Colors.green : Colors.orange,
                        ),
                        const SizedBox(width: 6),
                        TextFont(
                          text: notifAccessGranted
                              ? "Đã cấp quyền đọc thông báo"
                              : "Cấp quyền đọc thông báo",
                          fontSize: 12,
                          fontWeight: FontWeight.bold,
                        ),
                      ],
                    ),
                  ),
                ),
              Tappable(
                color: postNotifGranted
                    ? Colors.green.withOpacity(0.16)
                    : Colors.orange.withOpacity(0.2),
                borderRadius: 12,
                onTap: () async {
                  await BankNotificationBridge.instance
                      .requestPostNotificationPermission();
                  await _refreshNativeNotificationState();
                },
                child: Padding(
                  padding: const EdgeInsetsDirectional.symmetric(
                    horizontal: 10,
                    vertical: 7,
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(
                        postNotifGranted
                            ? Icons.check_circle_rounded
                            : Icons.notifications_off_rounded,
                        size: 16,
                        color: postNotifGranted ? Colors.green : Colors.orange,
                      ),
                      const SizedBox(width: 6),
                      TextFont(
                        text: postNotifGranted
                            ? "Đã bật hiển thị thông báo"
                            : "Cho phép hiện thông báo",
                        fontSize: 12,
                        fontWeight: FontWeight.bold,
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          SettingsContainerSwitch(
            title: "Báo khi có giao dịch mới",
            description: "Tắt để Cashew ngừng theo dõi và ngừng báo",
            icon: Icons.bolt_rounded,
            initialValue: listenerEnabled,
            onSwitched: (value) async {
              await updateSettings(
                "bankNotificationListenerEnabled",
                value,
                updateGlobalState: false,
              );
              await BankNotificationBridge.instance.syncNativeConfig();
              if (mounted) setState(() {});
              return true;
            },
          ),
          SettingsContainer(
            title: "Cho phép chạy nền",
            description:
                "Trên Oppo: Sử dụng pin, bật cho phép hoạt động nền và tự khởi chạy",
            icon: Icons.battery_charging_full_rounded,
            onTap: BankNotificationBridge.instance.openBatterySettings,
          ),
          const SizedBox(height: 14),
          if (readsBankApps && notifAccessGranted && !bankListenerConnected)
            const Padding(
              padding: EdgeInsetsDirectional.only(bottom: 14),
              child: TextFont(
                text:
                    "Máy đang ngắt kết nối đọc thông báo. Tắt rồi bật lại quyền đọc thông báo cho Cashew, sau đó bấm làm mới.",
                fontSize: 12.5,
                maxLines: 4,
                textColor: Colors.orange,
              ),
            ),
          BankNotificationChoiceList(
            title: "Nhận giao dịch mới từ",
            options: kBankTxSourceOptions,
            selected: source,
            onSelected: (String value) =>
                _updateBankSetting("bankTxSource", value),
          ),
          Padding(
            padding: const EdgeInsetsDirectional.only(top: 4),
            child: TextFont(
              text: resolveBankWalletFk(wallets: wallets, gateway: "MBBank") !=
                      resolveBankWalletFk(wallets: wallets, gateway: "VPBank")
                  ? "Chuyển tiền giữa MBBank và VPBank được ghi là chuyển giữa hai tài khoản, không tính vào thu chi."
                  : "Để ghi chuyển tiền giữa MBBank và VPBank là chuyển giữa hai tài khoản, hãy chọn ví riêng cho VPBank ở phần phía trên.",
              fontSize: 12.5,
              maxLines: 4,
              textColor: getColor(context, "textLight"),
            ),
          ),
          if (source == "sepay" && !isCloudflareSyncConfigured)
            const Padding(
              padding: EdgeInsetsDirectional.only(top: 4),
              child: TextFont(
                text:
                    "Chưa kết nối Cloudflare Sync nên chưa đọc được SePay. Kết nối ở phần phía trên.",
                fontSize: 12.5,
                maxLines: 3,
                textColor: Colors.orange,
              ),
            ),
          const SizedBox(height: 14),
          BankNotificationChoiceList(
            title: "Đổi danh mục trong thông báo bằng",
            options: kBankNotificationStyleOptions,
            selected:
                (appStateSettings["bankNotificationStyle"] ?? "grid").toString(),
            onSelected: (String value) =>
                _updateBankSetting("bankNotificationStyle", value),
            onTry: _sendTestNotification,
          ),
          if (isCloudflareSyncConfigured) ...[
            const SizedBox(height: 8),
            SettingsContainerSwitch(
              title: "Gửi thông báo qua Telegram (Cũ)",
              description: telegramSettingLoaded
                  ? (telegramAlertsEnabled
                      ? "Đang bật trên Worker (sẽ nhận trùng với app)"
                      : "Đã tắt trên Worker — chỉ dùng thông báo Android")
                  : "Nhấn để đồng bộ trạng thái từ Cloudflare Worker",
              icon: Icons.send_rounded,
              initialValue: telegramAlertsEnabled,
              onSwitched: (value) async {
                if (telegramSettingBusy) return false;
                setState(() {
                  telegramSettingBusy = true;
                });
                final bool ok =
                    await updateCloudflareWorkerTelegramEnabled(value);
                if (mounted) {
                  setState(() {
                    if (ok) {
                      telegramAlertsEnabled = value;
                      telegramSettingLoaded = true;
                    }
                    telegramSettingBusy = false;
                  });
                }
                if (ok) {
                  openSnackbar(
                    SnackbarMessage(
                      title: value
                          ? "Đã bật thông báo Telegram"
                          : "Đã tắt thông báo Telegram",
                      description: value
                          ? "Worker sẽ gửi lại tin nhắn Telegram khi có giao dịch mới"
                          : "Giao dịch mới chỉ thông báo trực tiếp trên điện thoại",
                      icon: Icons.check_circle_rounded,
                    ),
                  );
                }
                return ok;
              },
            ),
          ],
          if (readsBankApps) ...[
            const SizedBox(height: 12),
            const TextFont(
              text: "App ngân hàng đang theo dõi:",
              fontSize: 13,
              fontWeight: FontWeight.bold,
            ),
            const SizedBox(height: 8),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final SupportedBankApp bank in kSupportedBankApps)
                  FilterChip(
                    label: Text(
                      bank.label,
                      style: const TextStyle(fontSize: 12),
                    ),
                    selected: selectedPackages.contains(bank.packageName),
                    onSelected: (bool selected) async {
                      final Set<String> updated =
                          Set<String>.from(selectedPackages);
                      if (selected) {
                        updated.add(bank.packageName);
                      } else {
                        updated.remove(bank.packageName);
                      }
                      await updateSettings(
                        "bankNotificationPackages",
                        updated.toList(),
                        updateGlobalState: false,
                      );
                      await BankNotificationBridge.instance.syncNativeConfig();
                      if (mounted) setState(() {});
                    },
                  ),
              ],
            ),
          ],
          const SizedBox(height: 8),
          SettingsContainer(
            title: "Nhật ký thông báo đã bắt (${notifLogs.length})",
            description: showNotifLogs
                ? "Nhấn để thu gọn"
                : "Xem 20 thông báo ngân hàng gần nhất để kiểm tra",
            icon: Icons.receipt_long_rounded,
            onTap: () async {
              await _refreshNativeNotificationState();
              if (mounted) {
                setState(() {
                  showNotifLogs = !showNotifLogs;
                });
              }
            },
          ),
          if (showNotifLogs) ...[
            const SizedBox(height: 8),
            if (notifLogs.isEmpty)
              Padding(
                padding: const EdgeInsetsDirectional.all(8),
                child: TextFont(
                  text: "Chưa có thông báo ngân hàng nào được ghi nhận.",
                  fontSize: 12,
                  textColor: getColor(context, "textLight"),
                  maxLines: 2,
                ),
              )
            else
              for (final Map<String, String> log in notifLogs)
                Container(
                  margin: const EdgeInsetsDirectional.only(bottom: 6),
                  padding: const EdgeInsetsDirectional.all(10),
                  decoration: BoxDecoration(
                    borderRadius: BorderRadiusDirectional.circular(10),
                    color: getColor(context, "lightDarkAccentHeavyLight"),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      TextFont(
                        text:
                            "${log['time'] ?? ''} · ${log['package'] ?? ''}",
                        fontSize: 11,
                        textColor: getColor(context, "textLight"),
                      ),
                      if ((log['title'] ?? '').isNotEmpty)
                        TextFont(
                          text: log['title'] ?? '',
                          fontSize: 12,
                          fontWeight: FontWeight.bold,
                          maxLines: 2,
                        ),
                      TextFont(
                        text: log['text'] ?? '',
                        fontSize: 12,
                        maxLines: 3,
                      ),
                      TextFont(
                        text: "→ ${log['result'] ?? ''}",
                        fontSize: 11,
                        textColor: Theme.of(context).colorScheme.primary,
                        fontWeight: FontWeight.bold,
                        maxLines: 2,
                      ),
                    ],
                  ),
                ),
          ],
        ],
      ),
    );
  }

  Widget _buildCloudflareSection(BuildContext context) {
    final bool configured = isCloudflareSyncConfigured;

    return Padding(
      padding: const EdgeInsetsDirectional.symmetric(horizontal: 18, vertical: 12),
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 520),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(
              padding: const EdgeInsetsDirectional.all(18),
              decoration: BoxDecoration(
                borderRadius: BorderRadiusDirectional.circular(18),
                color: dynamicPastel(
                  context,
                  Theme.of(context).colorScheme.secondaryContainer,
                  amount: 0.45,
                ),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(
                        configured
                            ? Icons.cloud_done_rounded
                            : Icons.cloud_sync_rounded,
                        size: 28,
                        color: Theme.of(context).colorScheme.primary,
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            TextFont(
                              text: configured
                                  ? "Cloudflare Sync đang bật"
                                  : "Kết nối Cloudflare Sync & MBBank",
                              fontSize: 18,
                              fontWeight: FontWeight.bold,
                            ),
                            TextFont(
                              text: configured
                                  ? "Tự động đồng bộ nền & nhận giao dịch MBBank qua SePay"
                                  : "Không cần đăng nhập Google Drive lại sau mỗi 1 giờ",
                              fontSize: 13,
                              maxLines: 3,
                              textColor: getColor(context, "textLight"),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 14),
                  if (!configured) ...[
                    TextInput(
                      controller: _urlController,
                      labelText: "Worker URL (hoặc dán URL#Token)",
                      icon: Icons.link_rounded,
                      textCapitalization: TextCapitalization.none,
                      autocorrect: false,
                      padding: EdgeInsetsDirectional.zero,
                      onChanged: (val) {
                        if (val.contains("#")) {
                          final parsed = parseCloudflarePairingCode(val);
                          if (parsed.token.isNotEmpty) {
                            _urlController.text = parsed.url;
                            _tokenController.text = parsed.token;
                          }
                        }
                      },
                    ),
                    const SizedBox(height: 10),
                    TextInput(
                      controller: _tokenController,
                      labelText: "Sync Token",
                      icon: Icons.key_rounded,
                      obscureText: true,
                      textCapitalization: TextCapitalization.none,
                      autocorrect: false,
                      padding: EdgeInsetsDirectional.zero,
                    ),
                    const SizedBox(height: 14),
                    Button(
                      label: cloudflareBusy
                          ? "Đang kết nối..."
                          : "Kết nối & Đồng bộ",
                      expandedLayout: true,
                      disabled: cloudflareBusy,
                      onTap: _connectCloudflare,
                    ),
                  ] else ...[
                    TextFont(
                      text:
                          "Đồng bộ dữ liệu: ${_formatDateLabel((appStateSettings['lastCloudflareSync'] ?? '').toString())}",
                      fontSize: 13,
                      maxLines: 2,
                    ),
                    const SizedBox(height: 4),
                    TextFont(
                      text:
                          "MBBank inbox: ${_formatDateLabel((appStateSettings['lastBankInboxSync'] ?? '').toString())}",
                      fontSize: 13,
                      maxLines: 2,
                    ),
                    const SizedBox(height: 14),
                    SettingsContainer(
                      title: "Ví MBBank mặc định",
                      description: _selectedWalletName(),
                      icon: Icons.account_balance_rounded,
                      onTap: _pickBankWallet,
                    ),
                    const SizedBox(height: 8),
                    SettingsContainer(
                      title: "Ví VPBank mặc định",
                      description: _selectedVpBankWalletName(),
                      icon: Icons.account_balance_wallet_rounded,
                      onTap: _pickVpBankWallet,
                    ),
                    const SizedBox(height: 12),
                    Row(
                      children: [
                        Expanded(
                          child: OutlinedButtonStacked(
                            text: cloudflareBusy ? "Đang sync..." : "Đồng bộ ngay",
                            iconData: Icons.sync_rounded,
                            onTap: () async {
                              if (cloudflareBusy) return;
                              setState(() {
                                cloudflareBusy = true;
                              });
                              await syncWithCloudflare(
                                context: context,
                                showSnackbar: true,
                              );
                              await _refreshSnapshots();
                              if (mounted) {
                                setState(() {
                                  cloudflareBusy = false;
                                });
                              }
                            },
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: OutlinedButtonStacked(
                            text: "Sao lưu ngay",
                            iconData: Icons.backup_rounded,
                            onTap: () async {
                              if (cloudflareBusy) return;
                              setState(() {
                                cloudflareBusy = true;
                              });
                              final bool ok = await createCloudflareSnapshot(
                                reason: "manual",
                              );
                              if (ok) {
                                openSnackbar(
                                  SnackbarMessage(
                                    title: "Đã tạo bản sao lưu trên Cloudflare",
                                    icon: Icons.cloud_done_rounded,
                                  ),
                                );
                                await _refreshSnapshots();
                              }
                              if (mounted) {
                                setState(() {
                                  cloudflareBusy = false;
                                });
                              }
                            },
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        Expanded(
                          child: Button(
                            label: "Sao chép mã ghép nối",
                            icon: Icons.copy_rounded,
                            expandedLayout: true,
                            color: Theme.of(context)
                                .colorScheme
                                .primaryContainer,
                            textColor: Theme.of(context)
                                .colorScheme
                                .onPrimaryContainer,
                            onTap: () {
                              final String code = buildCloudflarePairingCode();
                              if (code.isNotEmpty) {
                                copyToClipboard(code);
                              }
                            },
                          ),
                        ),
                        const SizedBox(width: 10),
                        Button(
                          label: "Ngắt kết nối",
                          color: Theme.of(context)
                              .colorScheme
                              .errorContainer,
                          textColor: Theme.of(context)
                              .colorScheme
                              .onErrorContainer,
                          onTap: () async {
                            await openPopup(
                              context,
                              title: "Ngắt kết nối Cloudflare?",
                              description:
                                  "Dữ liệu trên máy và trên Cloudflare vẫn được giữ nguyên. Bạn có thể kết nối lại bất cứ lúc nào.",
                              icon: Icons.link_off_rounded,
                              onCancelLabel: "Huỷ",
                              onCancel: () => popRoute(context),
                              onSubmitLabel: "Ngắt kết nối",
                              onSubmit: () async {
                                popRoute(context);
                                await updateSettings(
                                  "cloudflareWorkerUrl",
                                  "",
                                  updateGlobalState: false,
                                );
                                await updateSettings(
                                  "cloudflareSyncToken",
                                  "",
                                  updateGlobalState: false,
                                );
                                _urlController.clear();
                                _tokenController.clear();
                                settingsGoogleAccountLoginButtonKey
                                    .currentState
                                    ?.refreshState();
                                if (mounted) {
                                  setState(() {
                                    snapshots = [];
                                  });
                                }
                              },
                            );
                          },
                        ),
                      ],
                    ),
                  ],
                ],
              ),
            ),
            if (BankNotificationBridge.isSupported)
              _buildNativeBankNotificationsCard(context),
            if (configured) ...[
              const SizedBox(height: 18),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  const TextFont(
                    text: "Lịch sử bản sao lưu (Khôi phục)",
                    fontSize: 16,
                    fontWeight: FontWeight.bold,
                  ),
                  IconButtonScaled(
                    iconData: Icons.refresh_rounded,
                    iconSize: 20,
                    scale: 1.2,
                    onTap: _refreshSnapshots,
                  ),
                ],
              ),
              const SizedBox(height: 8),
              if (loadingSnapshots)
                const Padding(
                  padding: EdgeInsetsDirectional.symmetric(vertical: 16),
                  child: Center(child: CircularProgressIndicator()),
                )
              else if (snapshots.isEmpty)
                Padding(
                  padding: const EdgeInsetsDirectional.symmetric(vertical: 8),
                  child: TextFont(
                    text: "Chưa có bản sao lưu nào. Nhấn Đồng bộ ngay để tạo.",
                    fontSize: 13,
                    textColor: getColor(context, "textLight"),
                    maxLines: 2,
                  ),
                )
              else
                Column(
                  children: [
                    for (final CloudflareSnapshotInfo snap in snapshots.take(15))
                      Padding(
                        padding: const EdgeInsetsDirectional.only(bottom: 8),
                        child: Container(
                          padding: const EdgeInsetsDirectional.symmetric(
                            horizontal: 14,
                            vertical: 10,
                          ),
                          decoration: BoxDecoration(
                            borderRadius: BorderRadiusDirectional.circular(12),
                            color: getColor(context, "lightDarkAccentHeavyLight"),
                          ),
                          child: Row(
                            children: [
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    TextFont(
                                      text:
                                          "${_reasonLabel(snap.reason)} · ${snap.txCount} giao dịch",
                                      fontSize: 14,
                                      fontWeight: FontWeight.bold,
                                    ),
                                    TextFont(
                                      text:
                                          "${_formatDateLabel(snap.createdAt)} · ${_formatSize(snap.sizeBytes)}",
                                      fontSize: 12,
                                      textColor: getColor(context, "textLight"),
                                      maxLines: 2,
                                    ),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 8),
                              Button(
                                label: "Khôi phục",
                                fontSize: 13,
                                padding: const EdgeInsetsDirectional.symmetric(
                                  horizontal: 12,
                                  vertical: 8,
                                ),
                                onTap: () async {
                                  await openPopup(
                                    context,
                                    title: "Khôi phục bản sao lưu?",
                                    description:
                                        "Bản hiện tại trên máy sẽ được chụp lại an toàn trước khi khôi phục về mốc ${snap.txCount} giao dịch.",
                                    icon: Icons.restore_rounded,
                                    onCancelLabel: "Huỷ",
                                    onCancel: () => popRoute(context),
                                    onSubmitLabel: "Khôi phục",
                                    onSubmit: () async {
                                      popRoute(context);
                                      await restoreCloudflareSnapshot(
                                        context,
                                        snap.snapshotId,
                                      );
                                    },
                                  );
                                },
                              ),
                            ],
                          ),
                        ),
                      ),
                  ],
                ),
            ],
            const SizedBox(height: 18),
            SettingsContainer(
              title: "Sao lưu Google Drive (Cũ)",
              description: showLegacyGoogleDrive
                  ? "Nhấn để thu gọn"
                  : "Chỉ dùng khi cần lấy dữ liệu cũ từ Google Drive",
              icon: MoreIcons.google_drive,
              onTap: () {
                setState(() {
                  showLegacyGoogleDrive = !showLegacyGoogleDrive;
                });
              },
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildLegacyGoogleDriveSection(BuildContext context) {
    Widget profileWidget = Container(
      width: 100,
      height: 100,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: dynamicPastel(context, Theme.of(context).colorScheme.primary,
            amount: 0.2),
      ),
      child: Center(
        child: TextFont(
            text: (googleUser?.displayName?.isNotEmpty == true
                ? googleUser!.displayName![0]
                : ""),
            fontSize: 60,
            textAlign: TextAlign.center,
            fontWeight: FontWeight.bold,
            textColor: dynamicPastel(
                context, Theme.of(context).colorScheme.primary,
                amount: 0.85, inverse: false)),
      ),
    );

    if (googleUser == null) {
      return Padding(
        padding: const EdgeInsetsDirectional.only(bottom: 40),
        child: Center(
          child: SettingsContainerOutlined(
            title: getPlatform() == PlatformOS.isIOS
                ? "google-drive-backup".tr()
                : "sign-in-with-google".tr(),
            icon: getPlatform() == PlatformOS.isIOS
                ? MoreIcons.google_drive
                : MoreIcons.google,
            isExpanded: false,
            onTap: () async {
              await signInAndSync(context, next: () {});
            },
          ),
        ),
      );
    }

    return Column(
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        const SizedBox(height: 20),
        getPlatform() == PlatformOS.isIOS
            ? Container(
                padding: const EdgeInsetsDirectional.all(20),
                decoration: BoxDecoration(
                  color: Theme.of(context).colorScheme.primary,
                  shape: BoxShape.circle,
                ),
                child: Icon(
                  MoreIcons.google_drive,
                  size: 50,
                  color: Theme.of(context).colorScheme.onPrimary,
                ),
              )
            : ClipOval(
                child: googleUser == null || googleUser!.photoUrl == null
                    ? profileWidget
                    : FadeInImage.memoryNetwork(
                        fadeInDuration: const Duration(milliseconds: 100),
                        fadeOutDuration: const Duration(milliseconds: 100),
                        placeholder: kTransparentImage,
                        image: googleUser!.photoUrl.toString(),
                        height: 95,
                        width: 95,
                        imageErrorBuilder: (BuildContext context,
                            Object exception, StackTrace? stackTrace) {
                          return profileWidget;
                        },
                      ),
              ),
        const SizedBox(height: 10),
        TextFont(
          text: getPlatform() == PlatformOS.isIOS
              ? "google-drive-backup".tr()
              : (googleUser?.displayName ?? "").toString(),
          textAlign: TextAlign.center,
          fontSize: 25,
          fontWeight: FontWeight.bold,
        ),
        const SizedBox(height: 2),
        TextFont(
          text: (appStateSettings["currentUserEmail"] ?? "").toString(),
          textAlign: TextAlign.center,
          fontSize: 15,
        ),
        const SizedBox(height: 15),
        IntrinsicWidth(
          child: Button(
            label: "logout".tr(),
            onTap: () async {
              final result = await signOutGoogle();
              if (result == true) {
                if (getIsFullScreen(context) == false) {
                  maybePopRoute(context);
                  settingsPageStateKey.currentState?.refreshState();
                } else {
                  pageNavigationFrameworkKey.currentState!
                      .changePage(0, switchNavbar: true);
                }
              }
            },
            padding: const EdgeInsetsDirectional.symmetric(
                horizontal: 17, vertical: 12),
            fontSize: 15,
          ),
        ),
        const SizedBox(height: 25),
        Padding(
          padding: const EdgeInsetsDirectional.symmetric(horizontal: 18.0),
          child: Row(
            children: [
              Expanded(
                child: IgnorePointer(
                  ignoring: currentlyExporting,
                  child: AnimatedOpacity(
                    opacity: currentlyExporting ? 0.4 : 1,
                    duration: const Duration(milliseconds: 200),
                    child: OutlinedButtonStacked(
                      text: "backup".tr(),
                      iconData: appStateSettings["outlinedIcons"]
                          ? Icons.cloud_upload_outlined
                          : Icons.cloud_upload_rounded,
                      customIconBuilder: (icon) => BouncingWidget(
                        animate: currentlyExporting,
                        child: icon,
                      ),
                      onTap: () async {
                        setState(() {
                          currentlyExporting = true;
                        });
                        await createBackup(context, deleteOldBackups: true);
                        if (mounted)
                          setState(() {
                            currentlyExporting = false;
                          });
                      },
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 15),
              Expanded(
                child: OutlinedButtonStacked(
                  text: "restore".tr(),
                  iconData: appStateSettings["outlinedIcons"]
                      ? Icons.cloud_download_outlined
                      : Icons.cloud_download_rounded,
                  onTap: () async {
                    await chooseBackup(context);
                  },
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 15),
        Padding(
          padding: const EdgeInsetsDirectional.symmetric(horizontal: 18.0),
          child: Row(
            children: [
              Expanded(
                child: SyncCloudBackupButton(
                  onTap: () async {
                    chooseBackup(context, isManaging: true, isClientSync: true);
                  },
                ),
              ),
              const SizedBox(width: 18),
              Expanded(
                child: BackupsCloudBackupButton(
                  onTap: () async {
                    await chooseBackup(context, isManaging: true);
                  },
                ),
              ),
            ],
          ),
        ),
        if (kIsWeb)
          TipBox(
            padding: const EdgeInsetsDirectional.symmetric(
                vertical: 20, horizontal: 7),
            settingsString: "autoLoginDisabledOnWebTip",
            onTap: () {
              openUrl(
                  "https://pub.dev/packages/google_sign_in_web#differences-between-google-identity-services-sdk-and-google-sign-in-for-web-sdk");
            },
            text: "",
            richTextSpan: [
              TextSpan(
                text: "why-is-auto-login-disabled-on-web".tr() + " ",
                style: TextStyle(
                  color: getColor(context, "black"),
                  fontFamily: appStateSettings["font"],
                  fontFamilyFallback: const ['Inter'],
                ),
              ),
              TextSpan(
                text: "read-more-here".tr() + ".",
                style: TextStyle(
                  decoration: TextDecoration.underline,
                  decorationStyle: TextDecorationStyle.solid,
                  decorationColor:
                      getColor(context, "unPaidOverdue").withOpacity(0.8),
                  color: getColor(context, "unPaidOverdue").withOpacity(0.8),
                  fontFamily: appStateSettings["font"],
                  fontFamilyFallback: const ['Inter'],
                ),
              ),
            ],
          ),
        const SizedBox(height: 50),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    return PageFramework(
      horizontalPaddingConstrained: true,
      dragDownToDismiss: true,
      expandedHeight: 56,
      title: "Cloudflare Sync",
      appBarBackgroundColor: getPlatform() == PlatformOS.isIOS
          ? null
          : Theme.of(context).colorScheme.secondaryContainer,
      appBarBackgroundColorStart: getPlatform() == PlatformOS.isIOS
          ? null
          : Theme.of(context).colorScheme.secondaryContainer,
      bottomPadding: false,
      actions: [
        if (kIsWeb && appStateSettings["autoLoginDisabledOnWebTip"] == false)
          CustomPopupMenuButton(
            showButtons: true,
            keepOutFirst: true,
            items: [
              DropdownItemMenu(
                id: "auto-login-disabled-info",
                label: "info".tr(),
                icon: appStateSettings["outlinedIcons"]
                    ? Icons.info_outlined
                    : Icons.info_outline_rounded,
                action: () {
                  openPopup(
                    context,
                    icon: appStateSettings["outlinedIcons"]
                        ? Icons.lightbulb_outlined
                        : Icons.lightbulb_outline_rounded,
                    title: "auto-login-disabled-on-web".tr(),
                    description: "why-is-auto-login-disabled-on-web".tr(),
                    onExtraLabel2: "read-more-here".tr(),
                    onExtra2: () {
                      openUrl(
                          "https://pub.dev/packages/google_sign_in_web#differences-between-google-identity-services-sdk-and-google-sign-in-for-web-sdk");
                    },
                    onSubmit: () {
                      popRoute(context);
                    },
                    onSubmitLabel: "ok".tr(),
                  );
                },
              ),
            ],
          ),
      ],
      slivers: [
        SliverToBoxAdapter(
          child: Center(
            child: Column(
              children: [
                _buildCloudflareSection(context),
                if (showLegacyGoogleDrive)
                  _buildLegacyGoogleDriveSection(context),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class SyncCloudBackupButton extends StatelessWidget {
  const SyncCloudBackupButton({super.key, required this.onTap});
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return OutlinedButtonStacked(
      text: getPlatform() == PlatformOS.isIOS
          ? "devices".tr().capitalizeFirst
          : "sync".tr(),
      iconData: getPlatform() == PlatformOS.isIOS
          ? appStateSettings["outlinedIcons"]
              ? Icons.devices_outlined
              : Icons.devices_rounded
          : appStateSettings["outlinedIcons"]
              ? Icons.cloud_sync_outlined
              : Icons.cloud_sync_rounded,
      onTap: onTap,
    );
  }
}

class BackupsCloudBackupButton extends StatelessWidget {
  const BackupsCloudBackupButton({super.key, required this.onTap});

  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return OutlinedButtonStacked(
      text: "backups".tr(),
      iconData: appStateSettings["outlinedIcons"]
          ? Icons.folder_outlined
          : Icons.folder_rounded,
      onTap: onTap,
    );
  }
}

class EnableSignInWithGoogleFlyIn extends StatelessWidget {
  const EnableSignInWithGoogleFlyIn({super.key});

  @override
  Widget build(BuildContext context) {
    return const SizedBox.shrink();
  }
}

class SignInWithGoogleFlyIn extends StatefulWidget {
  const SignInWithGoogleFlyIn({super.key});

  @override
  State<SignInWithGoogleFlyIn> createState() => _SignInWithGoogleFlyInState();
}

class _SignInWithGoogleFlyInState extends State<SignInWithGoogleFlyIn> {
  bool hide = true;
  // The sign-in can be lost later (expired token), check again regularly
  Timer? recheckTimer;

  @override
  void initState() {
    checkCloudFunctionsStatus();
    recheckTimer = Timer.periodic(const Duration(seconds: 10), (_) {
      if (mounted) setState(() {});
    });
    cloudSyncPending.addListener(onCloudSyncPendingChanged);
    super.initState();
  }

  @override
  void dispose() {
    recheckTimer?.cancel();
    cloudSyncPending.removeListener(onCloudSyncPendingChanged);
    super.dispose();
  }

  // A new unsaved change shows the reminder again even if it was closed
  void onCloudSyncPendingChanged() {
    if (!mounted) return;
    setState(() {
      if (cloudSyncPending.value && entireAppLoaded) hide = false;
    });
  }

  // Last time the data reached Google Drive (sync or backup)
  DateTime? lastSavedOnline() {
    List<DateTime> dates = [
      DateTime.tryParse(appStateSettings["lastCloudSync"] ?? ""),
      // lastBackup has a placeholder default before the first sign-in
      if (appStateSettings["hasSignedIn"] == true)
        DateTime.tryParse(appStateSettings["lastBackup"] ?? ""),
    ].whereType<DateTime>().toList();
    if (dates.isEmpty) return null;
    dates.sort();
    return dates.last;
  }

  String lastSavedOnlineLabel() {
    DateTime? last = lastSavedOnline();
    if (last == null) return "Chưa từng lưu online.";
    return "Lần lưu online gần nhất: " + getTimeAgo(last) + ".";
  }

  // Web: only remind when something is not on Google Drive yet, or when
  // nothing was saved online for a few days, so opening the app just to
  // scan a QR is not interrupted
  bool get needsReminder {
    if (!kIsWeb) return true;
    if (cloudSyncPending.value) return true;
    DateTime? last = lastSavedOnline();
    return last == null ||
        DateTime.now().difference(last) > const Duration(days: 3);
  }

  void checkCloudFunctionsStatus() {
    Future.delayed(const Duration(seconds: 1), () {
      if (!runningCloudFunctions && entireAppLoaded) {
        if (mounted) {
          setState(() {
            hide = false;
          });
        }
      } else {
        checkCloudFunctionsStatus();
      }
    });
  }

  bool get shouldExpand =>
      !isCloudflareSyncConfigured &&
      !hide &&
      googleUser == null &&
      needsReminder &&
      // Never over the scanner, add transaction or a popup
      navigatorKey.currentState?.canPop() != true;

  @override
  Widget build(BuildContext context) {
    if (isCloudflareSyncConfigured) return const SizedBox.shrink();
    // Shown in the middle of the screen (taps around it still reach the app)
    return Center(
      child: Padding(
        padding: const EdgeInsetsDirectional.symmetric(horizontal: 22),
        child: SlideFadeTransition(
          animate: true,
          animationDuration: const Duration(milliseconds: 1700),
          curve: const ElasticOutCurve(0.8),
          delayStart: const Duration(milliseconds: 1900),
          offset: -0.5,
          child: AnimatedExpanded(
            expand: shouldExpand,
            child: SafeArea(
              child: Padding(
                padding: EdgeInsets.zero,
                child: Align(
                  alignment: Alignment.center,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 400),
                    child: Container(
                      decoration: BoxDecoration(
                        borderRadius:
                            const BorderRadiusDirectional.all(Radius.circular(13)),
                        color: getColor(context, "lightDarkAccentHeavyLight"),
                        boxShadow: boxShadowCheck(boxShadowSharp(context)),
                      ),
                      child: Tappable(
                        onTap: () async {
                          // Same as the button: sign in, sync and back up
                          await signInAndSync(context, next: () {});
                          // Stays visible if signing in failed
                          if (mounted) setState(() {});
                        },
                        borderRadius: 13,
                        color: dynamicPastel(
                          context,
                          Theme.of(context).colorScheme.secondaryContainer,
                          amount: 0.6,
                        ),
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Flexible(
                              child: Padding(
                                padding: const EdgeInsetsDirectional.only(
                                  start: 25,
                                  end: 15,
                                  top: 15,
                                  bottom: 15,
                                ),
                                child: Row(
                                  mainAxisAlignment:
                                      MainAxisAlignment.spaceBetween,
                                  children: [
                                    Row(
                                      children: [
                                        Icon(
                                          MoreIcons.google,
                                          size: 25,
                                        ),
                                        const SizedBox(width: 10),
                                        const TextFont(
                                          text: "Chưa đồng bộ Google Drive",
                                          fontWeight: FontWeight.bold,
                                          fontSize: 18,
                                        ),
                                      ],
                                    ),
                                    Padding(
                                      padding: const EdgeInsetsDirectional.only(
                                          start: 18.0),
                                      child: IconButtonScaled(
                                        iconData:
                                            appStateSettings["outlinedIcons"]
                                                ? Icons.close_outlined
                                                : Icons.close_rounded,
                                        iconSize: 18,
                                        scale: 1.5,
                                        onTap: () async {
                                          setState(() {
                                            hide = true;
                                          });
                                        },
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                            HorizontalBreak(
                              padding: EdgeInsetsDirectional.zero,
                              color: dynamicPastel(
                                context,
                                Theme.of(context)
                                    .colorScheme
                                    .secondaryContainer,
                                amount: 0.1,
                                inverse: true,
                              ),
                            ),
                            Padding(
                              padding: const EdgeInsetsDirectional.symmetric(
                                  horizontal: 22, vertical: 12),
                              child: Button(
                                label: "Đồng bộ ngay",
                                onTap: () async {
                                  // Signs in, syncs and backs up right away
                                  await signInAndSync(context, next: () {});
                                  if (mounted) setState(() {});
                                },
                                color: Theme.of(context).colorScheme.primary,
                                textColor:
                                    Theme.of(context).colorScheme.onPrimary,
                                borderRadius: 5,
                              ),
                            ),
                            Padding(
                              padding: const EdgeInsetsDirectional.only(
                                  start: 22, end: 22, bottom: 22),
                              child: TextFont(
                                text:
                                    (cloudSyncPending.value
                                          ? "Có thay đổi chưa được lưu lên Google Drive. Bấm để đăng nhập và lưu. "
                                          : "Đã vài ngày chưa lưu online. Bấm để đăng nhập và lưu lên Google Drive. ") +
                                        lastSavedOnlineLabel(),
                                maxLines: 10,
                                fontSize: 15,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
