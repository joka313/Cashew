import 'package:budget/struct/defaultPreferences.dart';
import 'package:budget/widgets/bankNotificationOptions.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('default source and style are options the user can pick', () async {
    final Map<String, dynamic> defaults = await getDefaultPreferences();
    expect(kBankTxSourceOptions.map((o) => o.value),
        contains(defaults["bankTxSource"]));
    expect(kBankNotificationStyleOptions.map((o) => o.value),
        contains(defaults["bankNotificationStyle"]));
  });
}
