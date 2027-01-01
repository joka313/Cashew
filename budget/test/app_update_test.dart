import 'package:budget/struct/appUpdate.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('reads the build number the release workflow writes', () {
    expect(buildNumberFromReleaseNotes('Version 5.5.5+430\nBuilt from abc'), 430);
    expect(buildNumberFromReleaseNotes('Built from commit abc'), null);
  });

  test('ignores the chip type in the installed build number', () {
    expect(plainBuildNumber(2430), 430);
    expect(plainBuildNumber(430), 430);
  });
}
