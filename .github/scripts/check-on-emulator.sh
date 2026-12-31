#!/usr/bin/env bash
# Runs "Cashew Thử" on an emulator: measures memory and checks that bank notifications are
# still read after the Cashew screen has been removed from memory.
set -uo pipefail
P=com.budget.tracker_app.test
APK=$1
fail=0

on_device() { # runs a script on the device, so quotes and Vietnamese text survive
  printf '%s\n' "$1" > /tmp/step.sh
  adb push /tmp/step.sh /data/local/tmp/step.sh > /dev/null
  adb shell sh /data/local/tmp/step.sh
}
pss() { adb shell dumpsys meminfo "$1" | awk '/TOTAL PSS:/{print int($3/1024); exit} /^ *TOTAL /{print int($2/1024); exit}'; }
# Not "ps | grep -q": with pipefail that reports a running process as missing
pid_of() { adb shell pidof "$1" | tr -d '\r'; }
running() { [ -n "$(pid_of "$1")" ]; }
bank_says() { on_device "su 2000 cmd notification post -t '- $1 ₫' '$2' 'So du: 90,000 VND'" > /dev/null; }
expect_notification() {
  for _ in $(seq 1 20); do
    if [ "$(adb shell dumpsys notification --noredact | grep -c "Giao dịch mới: -$1")" -gt 0 ]; then
      echo "OK    $2"; return
    fi
    sleep 1
  done
  echo "FAIL  $2"; fail=1
}

adb root > /dev/null; sleep 3; adb wait-for-device
adb install -r "$APK"
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell cmd notification allow_listener $P/com.budget.tracker_app.BankNotificationListenerService
on_device "content call --uri content://$P.bank --method syncConfig --arg '{\"source\":\"bankapps\",\"enabledPackages\":[\"com.android.shell\"],\"expenseCategories\":[\"Dining\",\"Shopping\"]}'"
sleep 5
adb shell dumpsys notification | grep -A3 -i "live notification listeners" | head -5

bank_says 10,000 t1
expect_notification 10.000 "reads a bank notification without the Cashew screen ever opened"
running $P && echo "NOTE  main process is running too"
echo "RSS/PSS MB, bank process only: $(pss $P:bank)"

adb shell am start -W -n $P/com.budget.tracker_app.CashewActivity | grep -E "Status|TotalTime"
sleep 25
running $P && echo "OK    Cashew screen opened" || { echo "FAIL  Cashew screen did not start"; fail=1; }
echo "PSS MB, screen open: main $(pss $P), bank $(pss $P:bank)"
# Opening Cashew applies its own settings; watch the shell again
on_device "content call --uri content://$P.bank --method syncConfig --arg '{\"source\":\"bankapps\",\"enabledPackages\":[\"com.android.shell\"],\"expenseCategories\":[\"Dining\",\"Shopping\"]}'" > /dev/null
adb shell input keyevent KEYCODE_HOME
sleep 15
echo "PSS MB, screen left: main $(pss $P), bank $(pss $P:bank)"
adb shell dumpsys activity processes | grep -E "(Proc #|PERS).*tracker_app" | head -5

# What Android itself does when it needs memory
main_before=$(pid_of $P); bank_before=$(pid_of $P:bank)
adb shell am kill $P; sleep 4
echo "Process ids: main $main_before -> $(pid_of $P), bank $bank_before -> $(pid_of $P:bank)"
running $P && { echo "FAIL  Android could not remove the Cashew screen from memory"; fail=1; } || echo "OK    Android can remove the Cashew screen from memory"
[ -n "$bank_before" ] && [ "$(pid_of $P:bank)" = "$bank_before" ] && echo "OK    bank process survived" || { echo "FAIL  bank process gone"; fail=1; }
bank_says 23,000 t2
expect_notification 23.000 "still reads bank notifications afterwards"
running $P && { echo "FAIL  that woke the whole app"; fail=1; } || echo "OK    without waking the whole app"
echo "PSS MB, afterwards: bank $(pss $P:bank)"

# The system restarts the listener if its process is killed
adb shell kill -9 "$(pid_of $P:bank)"; sleep 20
echo "Process ids: bank $bank_before -> $(pid_of $P:bank)"
bank_says 34,000 t3
expect_notification 34.000 "reads bank notifications after its own process was killed"

echo "Scheduled background work:"
adb shell dumpsys jobscheduler | grep -A25 "JOB #.*$P" | grep -E "JOB #|PERIODIC|Network type" | head -12

# The home screen icon in light mode, in dark mode, and with "always dark" chosen
read -r W H < <(adb shell wm size | tail -1 | tr -d '\r' | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')
photo() { # app drawer, printed for the build log
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell input swipe $((W/2)) $((H*85/100)) $((W/2)) $((H/5)) 250; sleep 4
  adb exec-out screencap -p > "/tmp/$1.png"
  echo "PNG $1.png $(base64 -w0 "/tmp/$1.png")"
}
icons() { adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $P | tr -d '\r' | grep "$P/" | sed 's/.*\.//' | xargs; }
expect_icon() { [ "$(icons)" = "$1" ] && echo "OK    home screen icon is $1" || { echo "FAIL  home screen icons: $(icons), expected $1"; fail=1; }; }
expect_icon MainActivity
adb shell cmd uimode night no > /dev/null; sleep 3; photo icon-light
adb shell cmd uimode night yes > /dev/null; sleep 5; photo icon-dark-mode
adb shell pm enable $P/com.budget.tracker_app.DarkIconActivity > /dev/null
adb shell pm disable $P/com.budget.tracker_app.MainActivity > /dev/null
adb shell cmd uimode night no > /dev/null; sleep 5
expect_icon DarkIconActivity
photo icon-always-dark
adb shell am start -W -n $P/com.budget.tracker_app.DarkIconActivity | grep -E "Status"
sleep 5
running $P && echo "OK    Cashew opens from the dark icon" || { echo "FAIL  Cashew does not open from the dark icon"; fail=1; }
adb logcat -d -b crash | tail -30
exit $fail
