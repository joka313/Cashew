import 'package:budget/functions.dart';
import 'package:flutter/services.dart';

/// The home screen icon on Android. Normally it follows the phone's dark mode, but some home
/// screens ignore that, so it can also be dark all the time.
class LauncherIcon {
  static const MethodChannel _channel =
      MethodChannel("com.budget.tracker_app/bank_notifications");

  static bool get isSupported => getPlatform() == PlatformOS.isAndroid;

  static Future<bool> isAlwaysDark() async {
    try {
      return await _channel.invokeMethod<bool>("isIconAlwaysDark") ?? false;
    } on PlatformException {
      return false;
    } on MissingPluginException {
      return false;
    }
  }

  static Future<void> setAlwaysDark(bool dark) =>
      _channel.invokeMethod("setIconAlwaysDark", dark);
}
