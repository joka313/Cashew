import 'dart:io';
import 'dart:ui' as ui;

import 'package:budget/colors.dart';
import 'package:budget/database/tables.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/widgets/transactionsAmountBox.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:provider/provider.dart';

/// The net worth card of the home page, with an invented amount.
void main() {
  setUpAll(() async {
    appStateSettings.addAll({
      "selectedWalletPk": "0",
      "customNumberFormat": false,
      "shortNumberFormat": null,
      "batterySaver": true,
      "font": "Avenir",
      "materialYou": false,
      "increaseTextContrast": false,
    });
    for (final (family, path) in [
      ("Avenir", "assets/fonts/AvenirLTStd-Black.otf"),
      ("Inter", "assets/fonts/Inter-Bold.ttf"),
    ]) {
      if (!File(path).existsSync()) continue;
      final Uint8List bytes = File(path).readAsBytesSync();
      await (FontLoader(family)
            ..addFont(Future.value(ByteData.view(bytes.buffer))))
          .load();
    }
  });

  final TransactionWallet wallet = TransactionWallet(
    walletPk: "0",
    name: "Daily",
    dateCreated: DateTime(2026),
    order: 0,
    currency: "vnd",
    decimals: 2,
  );

  Future<TextStyle> show(WidgetTester tester, double width, bool dark) async {
    tester.view.physicalSize = Size(width * 2, 400);
    tester.view.devicePixelRatio = 2;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
      Provider<AllWallets>.value(
        value: AllWallets(list: [wallet], indexedByPk: {"0": wallet}),
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: dark ? getDarkTheme() : getLightTheme(),
          home: Scaffold(
            body: RepaintBoundary(
              key: const Key("card"),
              child: Padding(
                padding: const EdgeInsets.all(13),
                child: TransactionsAmountBox(
                  label: "Net Worth",
                  largeAmount: true,
                  amountDecimals: 0,
                  icon: Icons.trending_up_rounded,
                  iconColor: Colors.green,
                  periodLabel: "All time",
                  absolute: false,
                  currencyKey: "vnd",
                  getTextColor: (_) => Colors.green,
                  totalWithCountStream: Stream.value(
                      TotalWithCount(total: 123456789.37, count: 1234)),
                  textColor: Colors.black,
                ),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);

    final String? photos = Platform.environment["CARD_PHOTOS"];
    if (photos != null) {
      final RenderRepaintBoundary card =
          tester.renderObject(find.byKey(const Key("card")));
      await tester.runAsync(() async {
        final ui.Image image = await card.toImage(pixelRatio: 2);
        final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
        File("$photos/card-${width.toInt()}-${dark ? "dark" : "light"}.png")
            .writeAsBytesSync(bytes!.buffer.asUint8List());
      });
    }
    final Finder amount = find.textContaining("123,456,789");
    expect(amount, findsOneWidget);
    expect(find.textContaining("789."), findsNothing);
    return tester.renderObject<RenderParagraph>(amount).text.style!;
  }

  for (final double width in [390, 860]) {
    for (final bool dark in [false, true]) {
      testWidgets("net worth is large and has no decimals ($width, dark $dark)",
          (tester) async {
        final TextStyle style = await show(tester, width, dark);
        expect(style.fontSize, greaterThanOrEqualTo(30));
      });
    }
  }
}
