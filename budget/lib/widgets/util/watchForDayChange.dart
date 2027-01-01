import 'dart:async';

import 'package:budget/main.dart';
import 'package:budget/widgets/navigationFramework.dart';
import 'package:flutter/material.dart';

class WatchForDayChange extends StatefulWidget {
  final Widget child;
  const WatchForDayChange({required this.child, super.key});

  @override
  _WatchForDayChangeState createState() => _WatchForDayChangeState();
}

class _WatchForDayChangeState extends State<WatchForDayChange>
    with WidgetsBindingObserver {
  DateTime _currentDate = DateTime.now();
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _startTimer();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _timer?.cancel();
    super.dispose();
  }

  void _startTimer() {
    _timer?.cancel();
    _timer = Timer.periodic(const Duration(seconds: 30), (_) => _checkDay());
  }

  // Nothing to refresh while the app is not visible; the day is checked on return
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _checkDay();
      _startTimer();
    } else if (state == AppLifecycleState.paused) {
      _timer?.cancel();
    }
  }

  void _checkDay() {
    final DateTime now = DateTime.now();
    if (DateUtils.isSameDay(now, _currentDate)) return;
    _currentDate = now;
    appStateKey.currentState?.refreshAppState();
    homePageStateKey.currentState?.refreshState();
    transactionsListPageStateKey.currentState?.refreshState();
    budgetsListPageStateKey.currentState?.refreshState();
    settingsPageStateKey.currentState?.refreshState();
  }

  @override
  Widget build(BuildContext context) {
    return widget.child;
  }
}
