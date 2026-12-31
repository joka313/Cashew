import 'package:budget/database/tables.dart';
import 'package:budget/struct/bankNotificationHelpers.dart';
import 'package:budget/struct/cloudflareSync.dart';
import 'package:budget/struct/databaseGlobal.dart';
import 'package:budget/struct/settings.dart';
import 'package:drift/drift.dart' hide isNull, isNotNull;
import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

Map<String, dynamic> leg(String id, String bank, String type, double amount,
        String time, {String status = "active"}) =>
    {
      "id": id,
      "gateway": bank,
      "transfer_type": type,
      "amount": amount,
      "transaction_date": "2026-12-31 $time",
      "status": status,
      "category_name": "Food",
      "title": "Chuyen tien",
      "content": "chuyen tien",
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('matchOwnBankTransfers', () {
    test('pairs opposite sides even when the server ignored the incoming one',
        () {
      final r = matchOwnBankTransfers([
        leg("i", "MBBank", "in", 10000, "15:40:10", status: "ignored"),
        leg("o", "VP Bank", "out", 10000, "15:40:00"),
      ]);
      expect([r.single.outId, r.single.inId], ["o", "i"]);
    });

    test('leaves unrelated payments alone', () {
      final o = leg("o", "MBBank", "out", 10000, "15:40:00");
      for (final other in [
        leg("i", "MBBank", "in", 10000, "15:40:00"),
        leg("i", "VPBank", "out", 10000, "15:40:00"),
        leg("i", "VPBank", "in", 12000, "15:40:00"),
        leg("i", "VPBank", "in", 10000, "15:46:00"),
        leg("i", "TPBank", "in", 10000, "15:40:00"),
      ]) {
        expect(matchOwnBankTransfers([o, other]), isEmpty);
      }
      final i = leg("i", "VPBank", "in", 10000, "15:40:00");
      expect(matchOwnBankTransfers([o, i], excludedIds: {"o"}), isEmpty);
      expect(matchOwnBankTransfers([{...o, "status": "ignored"}, i]), isEmpty);
    });

    test('repeated equal transfers pair with the closest side, once each', () {
      final r = matchOwnBankTransfers([
        leg("o1", "MBBank", "out", 5000, "15:30:00"),
        leg("o2", "MBBank", "out", 5000, "15:33:00"),
        leg("i2", "VPBank", "in", 5000, "15:33:05"),
        leg("i1", "VPBank", "in", 5000, "15:30:05"),
      ]);
      expect({for (final t in r) t.outId: t.inId}, {"o1": "i1", "o2": "i2"});
    });
  });

  test('the inbox is read again from 30 minutes earlier', () {
    expect(inboxCursorWithOverlap("2026-12-31T08:40:00.123Z"),
        "2026-12-31T08:10:00.123Z");
    expect(inboxCursorWithOverlap("odd"), "odd");
  });

  /// As stored by the server on 31/12: the phone and SePay 0.6 seconds apart.
  Map<String, dynamic> reported(String id, String by, String type, int second,
          {String bank = "MBBank", String? edited}) =>
      {
        ...leg(id, bank, type, 20000, "18:21:${by == "sepay" ? "00" : "28"}"),
        "sepay_id": by == "phone" ? null : id.hashCode,
        "description":
            by == "sepay" ? "BankAPINotify" : "Android Notification (MBBank)",
        "created_at": "2026-12-31T11:21:$second.000Z",
        "updated_at": edited ?? "2026-12-31T11:21:$second.000Z",
      };

  group('duplicateBankItemIds', () {
    final p = reported("p", "phone", "out", 29);
    final s = reported("s", "sepay", "out", 30);
    test('keeps the first report, or the one the user edited', () {
      expect(duplicateBankItemIds([p, s]), {"s"});
      expect(
          duplicateBankItemIds([
            p,
            reported("s", "sepay", "out", 30, edited: "2026-12-31T11:25:00.000Z")
          ]),
          {"p"});
    });
    test('two real payments of the same amount both stay', () {
      expect(duplicateBankItemIds([p, reported("p2", "phone", "out", 40)]),
          isEmpty);
      expect(duplicateBankItemIds([s, reported("s2", "sepay", "out", 40)]),
          isEmpty);
      expect(duplicateBankItemIds([reported("p", "both", "out", 29), s]),
          isEmpty);
      expect(
          duplicateBankItemIds([
            p, s,
            reported("p2", "phone", "out", 50),
            reported("s2", "sepay", "out", 51),
          ]).length,
          2);
      expect(duplicateBankItemIds([p, reported("i", "sepay", "in", 30)]),
          isEmpty);
    });
  });

  group('recording in Cashew', () {
    late List<TransactionWallet> wallets;
    late List<TransactionCategory> categories;
    final out = leg("o", "VPBank", "out", 10000, "15:40:00");
    final into =
        leg("i", "MBBank", "in", 10000, "15:40:10", status: "ignored");

    setUp(() async {
      SharedPreferences.setMockInitialValues({});
      sharedPreferences = await SharedPreferences.getInstance();
      appStateSettings["selectedWalletPk"] = "mb";
      appStateSettings["cloudflareBankWalletPk"] = "mb";
      appStateSettings["cloudflareVpBankWalletPk"] = "vp";
      appStateSettings["sharedBudgets"] = false;
      database = FinanceDatabase(NativeDatabase.memory());
      for (final pk in ["mb", "vp"]) {
        await database.into(database.wallets).insert(WalletsCompanion.insert(
            walletPk: Value(pk),
            name: pk == "mb" ? "MBBank" : "VPBank",
            order: 0,
            currency: Value("vnd")));
      }
      await database.into(database.categories).insert(
          CategoriesCompanion.insert(
              categoryPk: Value("food"), name: "Food", order: 0));
      await database.into(database.categories).insert(
          CategoriesCompanion.insert(
              categoryPk: Value("fun"), name: "Fun", order: 1));
      wallets = await database.getAllWallets();
      categories = await database.getAllCategories(includeSubCategories: true);
    });
    tearDown(() => database.close());

    Future<void> sync(List<Map<String, dynamic>> changed,
        {List<Map<String, dynamic>>? pool,
        Set<String> split = const {},
        bool onPhone = true,
        List<Transaction> manual = const []}) async {
      await importBankItems(
          changed: changed,
          pool: pool ?? changed,
          notTransferIds: split,
          decidesTransfers: onPhone,
          allCategories: categories,
          allWallets: wallets,
          allTransactions: manual);
    }

    Future<Transaction?> tx(String id) =>
        database.tryGetTransactionFromPk("sepay_$id");

    Future<void> expectTransfer() async {
      final o = (await tx("o"))!, i = (await tx("i"))!;
      expect([o.walletFk, o.amount, o.income, o.categoryFk],
          ["vp", -10000, false, "0"]);
      expect([i.walletFk, i.amount, i.income, i.categoryFk],
          ["mb", 10000, true, "0"]);
      expect(o.pairedTransactionFk, i.transactionPk);
      final mate = await database.getCloselyRelatedBalanceCorrectionTransaction(i);
      expect(mate?.transactionPk, o.transactionPk);
    }

    test('sides arriving in separate syncs become one Cashew transfer',
        () async {
      await sync([into]);
      expect(await tx("i"), isNull);
      await sync([out], pool: [into, out]);
      await expectTransfer();
      // A later server update must not turn it back into spending
      await sync([out, into]);
      await expectTransfer();
      expect((await database.select(database.transactions).get()).length, 2);
    });

    test('an offline side replaced by its server entry stays a transfer',
        () async {
      final local = {...out, "id": "local_1"};
      await sync([local, into]);
      expect((await tx("local_1"))!.categoryFk, "0");
      await sync([{...local, "status": "ignored"}, out], pool: [out, into]);
      expect(await tx("local_1"), isNull);
      await expectTransfer();
    });

    test('another device keeps what the phone decided', () async {
      final active = {...into, "status": "active"};
      // Split on the phone; the other device only received the result
      await sync([out, into]);
      await sync([out, active], split: {"o", "i"});
      await sync([out, active], onPhone: false);
      for (final id in ["o", "i"]) {
        final t = (await tx(id))!;
        expect([t.categoryFk, t.pairedTransactionFk], ["food", null]);
      }
    });

    test('another device keeps and recognises transfers', () async {
      await sync([out, into], onPhone: false);
      await expectTransfer();
      await sync([out, {...into, "status": "active"}], onPhone: false);
      await expectTransfer();
    });

    test('a payment recorded as spending turns into a transfer afterwards',
        () async {
      // Android hid VPBank's own message, so its side was added by the phone
      final mbOut = leg("o", "MBBank", "out", 5000, "22:04:20");
      final assumed = leg("local_9_other", "VPBank", "in", 5000, "22:04:20");
      await sync([mbOut]);
      expect((await tx("o"))!.categoryFk, "food");
      await sync([mbOut, assumed]);
      final o = (await tx("o"))!, i = (await tx("local_9_other"))!;
      expect([o.walletFk, o.amount, o.categoryFk], ["mb", -5000, "0"]);
      expect([i.walletFk, i.amount, i.categoryFk], ["vp", 5000, "0"]);
      expect(o.pairedTransactionFk, i.transactionPk);
    });

    test('"not a transfer" turns both sides back into transactions', () async {
      await sync([out, into]);
      await sync([out, {...into, "status": "active"}], split: {"o", "i"});
      for (final id in ["o", "i"]) {
        final t = (await tx(id))!;
        expect([t.categoryFk, t.pairedTransactionFk], ["food", null]);
      }
    });

    test('a shared account or a transfer entered by hand is left alone',
        () async {
      appStateSettings["cloudflareVpBankWalletPk"] = "mb";
      await sync([out, into]);
      expect((await tx("o"))!.categoryFk, "food");
      expect(await tx("i"), isNull);

      appStateSettings["cloudflareVpBankWalletPk"] = "vp";
      final byHand = (await tx("o"))!.copyWith(
          transactionPk: "manual", walletFk: "vp", categoryFk: "0");
      await database.deleteTransaction("sepay_o", updateSharedEntry: false);
      await sync([out, into], manual: [byHand]);
      expect(await tx("o"), isNull);
      expect(await tx("i"), isNull);
    });

    group('changes made by hand', () {
      final DateTime start = DateTime.now().toUtc();
      Map<String, dynamic> server(String id, int minute,
              {String type = "out", String bank = "MBBank", String? title,
              String? category}) =>
          {
            ...leg(id, bank, type, 300000, "10:53:00"),
            if (title != null) "title": title,
            if (category != null) "category_name": category,
            "created_at":
                start.add(const Duration(hours: -2)).toIso8601String(),
            "updated_at": start.add(Duration(minutes: minute)).toIso8601String(),
          };
      Future<void> editByHand(String id) async =>
          // Written directly: saving through Cashew would stamp it with the
          // very second of the import above
          database.update(database.transactions).replace((await tx(id))!
              .copyWith(
                  name: "My half",
                  amount: -150000,
                  note: "split",
                  dateTimeModified: Value(start.add(Duration(minutes: 1)))));

      // A computer that was off for days reads all old entries again
      test('stay when old entries are read again', () async {
        for (final bool onPhone in [true, false]) {
          await sync([server("a", -60)], onPhone: onPhone);
          await editByHand("a");
          await sync([server("a", -60)], onPhone: onPhone);
          final a = (await tx("a"))!;
          expect([a.name, a.amount, a.note], ["My half", -150000, "split"]);
        }
      });

      test('a later choice in a notification changes only name and category',
          () async {
        await sync([server("a", -60)]);
        await editByHand("a");
        await sync([server("a", 5, title: "Lunch", category: "Fun")]);
        final a = (await tx("a"))!;
        expect([a.name, a.categoryFk, a.amount, a.note],
            ["Lunch", "fun", -150000, "split"]);
      });

      test('a choice made before the entry was imported still counts',
          () async {
        await sync([server("a", -60)]);
        await sync([server("a", -30, category: "Fun")]);
        expect((await tx("a"))!.categoryFk, "fun");
      });

      test('entries deleted in Cashew are not added again', () async {
        final o = server("o", -60);
        final i = server("i", -60, type: "in", bank: "VPBank");
        await sync([o, i]);
        expect((await tx("o"))!.pairedTransactionFk, "sepay_i");
        await database.deleteTransactions(["sepay_o", "sepay_i"],
            updateSharedEntry: false);
        final List<DeleteLog> logs = await database.getAllDeleteLogs();
        for (final bool onPhone in [true, false]) {
          await sync([o, i], onPhone: onPhone);
          expect([await tx("o"), await tx("i")], [null, null]);
        }

        // On the computer, which only received the deletion
        await database.delete(database.deleteLogs).go();
        await rememberBankDeletions(logs);
        await rememberBankDeletions(logs);
        await sync([o, i], onPhone: false);
        expect([await tx("o"), await tx("i")], [null, null]);

        // Choosing a category for it afterwards brings it back
        await sync([server("o", 5, category: "Fun")]);
        expect((await tx("o"))!.categoryFk, "fun");
      });

      test('an entry ignored and wanted again returns', () async {
        await sync([server("a", -60)]);
        await sync([{...server("a", -50), "status": "ignored"}]);
        expect(await tx("a"), isNull);
        await sync([server("a", -40)]);
        expect(await tx("a"), isNotNull);
      });
    });

    test('a payment stored twice by the server is recorded once', () async {
      final p = reported("p", "phone", "out", 29);
      final s = reported("s", "sepay", "out", 30);
      await sync([s]);
      expect(await tx("s"), isNotNull);
      await sync([p], pool: [s]);
      expect([await tx("p") != null, await tx("s") != null], [true, false]);

      // SePay's second payment was merged into p, so s was a payment of its own
      await sync([reported("p", "both", "out", 29)], pool: [p, s]);
      expect([await tx("p") != null, await tx("s") != null], [true, true]);
    });

    test('a transfer whose side was stored twice stays one transfer', () async {
      final p = reported("p", "phone", "out", 29);
      final s = reported("s", "sepay", "out", 30);
      final i = reported("i", "phone", "in", 31, bank: "VPBank");
      await sync([s, i]);
      expect((await tx("s"))!.pairedTransactionFk, "sepay_i");
      await sync([p], pool: [s, i]);
      expect(await tx("s"), isNull);
      expect((await tx("p"))!.pairedTransactionFk, "sepay_i");
      expect((await database.select(database.transactions).get()).length, 2);
    });
  });
}
