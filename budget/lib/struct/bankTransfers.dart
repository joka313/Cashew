import 'package:budget/database/tables.dart';
import 'package:budget/pages/addWalletPage.dart';
import 'package:budget/struct/bankNotificationHelpers.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:drift/drift.dart' show Value;
import 'package:easy_localization/easy_localization.dart';

String bankTransactionPk(String inboxId) => "sepay_$inboxId";

/// Records both sides of a transfer between the user's own MBBank and VPBank as
/// one Cashew account transfer: two linked transactions in the balance
/// correction category, which income and spending totals leave out.
///
/// Only pairs with a side in [touchedIds] are written, so a sync never rewrites
/// older history. [walletFor] gives the account of a bank.
/// Returns the number of transfers recorded.
Future<int> recordOwnBankTransfers({
  required List<Map<String, dynamic>> pool,
  required Set<String> touchedIds,
  required Set<String> notTransferIds,
  required List<TransactionWallet> allWallets,
  required List<Transaction> allTransactions,
  required String Function(String gateway) walletFor,
}) async {
  int recorded = 0;
  for (final OwnBankTransfer pair
      in matchOwnBankTransfers(pool, excludedIds: notTransferIds)) {
    if (!touchedIds.contains(pair.outId) && !touchedIds.contains(pair.inId)) {
      continue;
    }
    final TransactionWallet? from = _wallet(allWallets, walletFor("MBBank"),
        walletFor("VPBank"), pair.outBank);
    final TransactionWallet? to = _wallet(allWallets, walletFor("MBBank"),
        walletFor("VPBank"), pair.inBank);
    if (from == null || to == null) continue;
    if (from.walletPk == to.walletPk || from.currency != to.currency) continue;

    final String outPk = bankTransactionPk(pair.outId);
    final String inPk = bankTransactionPk(pair.inId);
    final Transaction? existingOut =
        await database.tryGetTransactionFromPk(outPk);
    final Transaction? existingIn = await database.tryGetTransactionFromPk(inPk);

    if (existingOut?.pairedTransactionFk == inPk && existingIn != null) {
      // Already recorded, or changed by hand in Cashew since then
      continue;
    }
    // The user already entered this transfer by hand
    final bool enteredByHand = allTransactions.any((t) =>
        !t.transactionPk.startsWith("sepay_") &&
        ((t.walletFk == from.walletPk &&
                (t.amount + pair.amount).abs() < 0.01) ||
            (t.walletFk == to.walletPk &&
                (t.amount - pair.amount).abs() < 0.01)) &&
        t.dateCreated.difference(pair.date).abs() <=
            const Duration(minutes: 3));
    if (enteredByHand) continue;

    await initializeBalanceCorrectionCategory();
    final String note = [
      "transferred-balance".tr(),
      "${from.name} → ${to.name}",
      if (pair.content.isNotEmpty) pair.content,
    ].join("\n");

    Future<void> save(bool income) async {
      final TransactionWallet wallet = income ? to : from;
      await database.createOrUpdateTransaction(
        Transaction(
          transactionPk: income ? inPk : outPk,
          pairedTransactionFk: income ? null : inPk,
          name:
              "${wallet.name} ${(income ? "transfer-in" : "transfer-out").tr()}",
          amount: income ? pair.amount : -pair.amount,
          note: note.length > 480 ? note.substring(0, 480) : note,
          categoryFk: "0",
          walletFk: wallet.walletPk,
          dateCreated: pair.date,
          dateTimeModified: DateTime.now(),
          originalDateDue: pair.date,
          income: income,
          paid: true,
          skipPaid: false,
          methodAdded: MethodAdded.appLink,
        ),
        insert: false,
        updateSharedEntry: false,
      );
    }

    await save(true);
    await save(false);
    recorded++;
  }
  return recorded;
}

TransactionWallet? _wallet(List<TransactionWallet> wallets, String mbWalletPk,
    String vpWalletPk, String bank) {
  final String pk = bank == "vp" ? vpWalletPk : mbWalletPk;
  for (final TransactionWallet w in wallets) {
    if (w.walletPk == pk) return w;
  }
  return null;
}

/// True for a bank entry that is one side of a recorded transfer.
bool isRecordedBankTransfer(Transaction? transaction) =>
    transaction != null &&
    transaction.categoryFk == "0" &&
    transaction.transactionPk.startsWith("sepay_");

/// Turns the given side back into an ordinary transaction before it is updated.
Transaction withoutTransferLink(Transaction transaction) =>
    transaction.copyWith(pairedTransactionFk: const Value(null), note: "");
