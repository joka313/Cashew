import 'dart:convert';

import 'package:budget/functions.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/struct/testBuild.dart';
import 'package:budget/widgets/openSnackbar.dart';
import 'package:budget/widgets/globalSnackbar.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;

const String _releaseUrl =
    "https://api.github.com/repos/joka313/Cashew/releases/tags/latest-apk";
const String _apkUrl =
    "https://github.com/joka313/Cashew/releases/download/latest-apk/Cashew-arm64.apk";

/// "Cashew Thử" and the web version are not updated from the published APK.
bool get canCheckForAppUpdate =>
    !kIsWeb &&
    defaultTargetPlatform == TargetPlatform.android &&
    !isCashewTestBuild;

/// The workflow writes "Version 5.5.5+430" in the release notes. Null for older releases.
int? buildNumberFromReleaseNotes(String notes) {
  final RegExpMatch? match =
      RegExp(r"Version \d+\.\d+\.\d+\+(\d+)").firstMatch(notes);
  return match == null ? null : int.parse(match.group(1)!);
}

/// Flutter adds 1000 per chip type to the build number of an APK made for one chip:
/// 430 becomes 2430 on arm64.
int plainBuildNumber(int installed) => installed % 1000;

Future<void> checkForAppUpdate() async {
  try {
    final http.Response response = await http
        .get(Uri.parse(_releaseUrl))
        .timeout(const Duration(seconds: 15));
    if (response.statusCode != 200) throw "HTTP ${response.statusCode}";
    final int? latest = buildNumberFromReleaseNotes(
        (jsonDecode(response.body)["body"] ?? "").toString());
    final int? installed = int.tryParse(packageInfoGlobal?.buildNumber ?? "");
    if (latest != null &&
        installed != null &&
        latest <= plainBuildNumber(installed)) {
      openSnackbar(SnackbarMessage(
        title: "Bạn đang dùng bản mới nhất",
        icon: Icons.check_circle_rounded,
      ));
      return;
    }
    await openUrl(_apkUrl);
  } catch (e) {
    openSnackbar(SnackbarMessage(
      title: "Không kiểm tra được bản cập nhật",
      description: e.toString(),
      icon: Icons.error_rounded,
    ));
  }
}
