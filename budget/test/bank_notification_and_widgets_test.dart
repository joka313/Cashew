import 'package:budget/struct/bankNotificationHelpers.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('resolveBankWalletPkForGateway', () {
    const wallets = [
      BankWalletCandidate(walletPk: '0', name: 'Cash'),
      BankWalletCandidate(walletPk: 'mb_1', name: 'MBBank'),
      BankWalletCandidate(walletPk: 'vp_2', name: 'VPBank NEO'),
    ];

    test('uses explicit preferred MBBank wallet', () {
      expect(
        resolveBankWalletPkForGateway(
          gateway: 'MBBank',
          wallets: wallets,
          preferredMbWalletPk: 'mb_1',
          preferredVpWalletPk: '',
          selectedWalletPk: '0',
        ),
        'mb_1',
      );
    });

    test('uses explicit preferred VPBank wallet when configured', () {
      expect(
        resolveBankWalletPkForGateway(
          gateway: 'VPBank',
          wallets: wallets,
          preferredMbWalletPk: 'mb_1',
          preferredVpWalletPk: 'vp_2',
          selectedWalletPk: '0',
        ),
        'vp_2',
      );
    });

    test('auto-matches VPBank wallet by name when not explicitly configured', () {
      expect(
        resolveBankWalletPkForGateway(
          gateway: 'VPBank',
          wallets: wallets,
          preferredMbWalletPk: 'mb_1',
          preferredVpWalletPk: '',
          selectedWalletPk: '0',
        ),
        'vp_2',
      );
    });

    test('recognises a bank however the account name is written', () {
      for (final name in ['VP Bank', 'VPBank', 'vpb savings', 'Ví VP']) {
        expect(bankKeyOfAccountName(name), 'vp', reason: name);
      }
      for (final name in ['MB Bank', 'MBBank', 'MB']) {
        expect(bankKeyOfAccountName(name), 'mb', reason: name);
      }
      for (final name in ['Daily Account', 'Cash', 'Savings', 'TPBank']) {
        expect(bankKeyOfAccountName(name), null, reason: name);
      }
    });

    test('falls back to preferred MBBank or selected wallet for other banks', () {
      expect(
        resolveBankWalletPkForGateway(
          gateway: 'Vietcombank',
          wallets: wallets,
          preferredMbWalletPk: 'mb_1',
          preferredVpWalletPk: 'vp_2',
          selectedWalletPk: '0',
        ),
        'mb_1',
      );
      expect(
        resolveBankWalletPkForGateway(
          gateway: 'Vietcombank',
          wallets: wallets,
          preferredMbWalletPk: 'missing',
          preferredVpWalletPk: '',
          selectedWalletPk: '0',
        ),
        '0',
      );
    });
  });

  group('orderNotificationCategories', () {
    test('puts AI suggestions and selected category first, deduplicating case-insensitively', () {
      final result = orderNotificationCategories(
        categories: [
          'Travel',
          'Health',
          'Dining',
          'Shopping',
          'Transit',
          'Cafe',
        ],
        selectedCategory: 'health',
        suggestions: ['Cafe', 'dining', 'CAFE'],
      );
      expect(result, [
        'Cafe',
        'Dining',
        'Health',
        'Shopping',
        'Transit',
        'Travel',
      ]);
    });
  });

  group('maskWidgetAmount', () {
    test('returns masked placeholder when hideAmounts is true', () {
      expect(maskWidgetAmount('1.250.000₫', hideAmounts: true), '••••••');
      expect(maskWidgetAmount('1.250.000₫', hideAmounts: false), '1.250.000₫');
    });
  });

  group('computeBudgetWidgetMetrics', () {
    test('computes remaining amount and daily allowance under budget', () {
      final m = computeBudgetWidgetMetrics(
        limit: 3000000,
        spent: 1000000,
        showTotalSpent: false,
        daysLeft: 10,
      );
      expect(m.percent, 33);
      expect(m.isOverspent, isFalse);
      expect(m.primaryAmount, 2000000);
      expect(m.dailyAllowance, 200000);
      expect(m.daysLeft, 10);
    });

    test('flags overspent budget and zeroes daily allowance', () {
      final m = computeBudgetWidgetMetrics(
        limit: 1000000,
        spent: 1250000,
        showTotalSpent: false,
        daysLeft: 5,
      );
      expect(m.percent, 125);
      expect(m.isOverspent, isTrue);
      expect(m.primaryAmount, 250000);
      expect(m.dailyAllowance, 0);
    });

    test('returns spent amount when showTotalSpent is true', () {
      final m = computeBudgetWidgetMetrics(
        limit: 1000000,
        spent: 400000,
        showTotalSpent: true,
        daysLeft: 0,
      );
      expect(m.primaryAmount, 400000);
      expect(m.daysLeft, 1);
      expect(m.dailyAllowance, 600000);
    });

    test('handles zero limit safely', () {
      final m = computeBudgetWidgetMetrics(
        limit: 0,
        spent: 100000,
        showTotalSpent: false,
        daysLeft: 3,
      );
      expect(m.percent, 0);
      expect(m.isOverspent, isFalse);
      expect(m.dailyAllowance, 0);
    });
  });
}
