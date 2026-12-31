#!/usr/bin/env bash
# Runs "Cashew Thử" on an emulator: measures memory and checks that bank notifications are
# still read after the Cashew screen has been removed from memory ("background"), or uses the
# notification and the home screen icon and photographs them ("looks").
set -uo pipefail
P=com.budget.tracker_app.test
APK=$1
PART=$2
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
    if [ "$(adb shell dumpsys notification --noredact | grep -c "−$1₫ in ")" -gt 0 ]; then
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

if [ "$PART" = background ]; then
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
fi

if [ "$PART" = looks ]; then
# The size of a phone, with sharp photos
adb shell wm size 780x1688; adb shell wm density 320; sleep 5
# The notification, used the way a person does: expand, turn the page, correct the category
looks=$(python3 - <<'PY'
import json
c = [("Dining", "cutlery", 0xFF607D8B), ("Shopping", "shopping", 0xFFE91E63), ("Transit", "tram", 0xFFFFEB3B),
     ("Entertainment", "popcorn", 0xFF2196F3), ("Bills & Fees", "bills", 0xFF4CAF50), ("Gifts", "gift", 0xFFF44336),
     ("Beauty", "flower", 0xFF9C27B0), ("Work", "briefcase", 0xFF795548), ("Travel", "plane", 0xFFFF9800),
     ("Lend & Borrow", "coin", 0xFF009688), ("Housing", "house", 0xFFFF7043), ("Wedding", "bouquet", 0xFFF06292),
     ("Health", "healthcare-and-medical", 0xFFE53935), ("Pets", "dog", 0xFFFFB300)]
print(json.dumps({"source": "bankapps", "enabledPackages": ["com.android.shell"], "expenseCategories": [n for n, _, _ in c],
  "categoryLooks": [{"name": n, "icon": i + ".png", "color": v} for n, i, v in c]}))
PY
)
shade() { # expanded notifications, printed for the build log
  adb exec-out screencap -p > "/tmp/$1.png"; echo "PNG $1.png $(base64 -w0 "/tmp/$1.png")"
}
tap_on() { # taps what a screen reader calls "$1"
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1
  local at; at=$(adb shell cat /data/local/tmp/ui.xml | python3 -c '
import re, sys
for node in re.findall(r"<node [^>]*>", sys.stdin.read()):
    if f"content-desc=\"{sys.argv[1]}\"" in node or f" text=\"{sys.argv[1]}\"" in node:
        a, b, c, d = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node).groups())
        if d > b: print((a + c) // 2, (b + d) // 2); break
' "$1")
  [ -n "$at" ] && adb shell input tap $at && sleep 2 && echo "OK    tapped $1" || { echo "FAIL  cannot see $1"; fail=1; return 1; }
}
on_device "content call --uri content://$P.bank --method syncConfig --arg '$looks'" > /dev/null
wide_enough() { # below 68dp category names no longer fit
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1
  local dp; dp=$(adb shell cat /data/local/tmp/ui.xml | grep -oE "content-desc=\"$1\"[^>]*bounds=\"[^\"]*" | sed -E 's/.*\[([0-9]+),[0-9]+\]\[([0-9]+),.*/\1 \2/' | awk '{print int(($2-$1)/2); exit}')
  [ "${dp:-0}" -ge 68 ] && echo "OK    categories are ${dp}dp wide" || { echo "FAIL  categories are only ${dp:-?}dp wide"; fail=1; }
}
clear_notifications() { # four or more would be shown as one group
  for app in $P com.android.shell; do adb shell service call notification 1 s16 $app i32 0 > /dev/null; done; sleep 1
}
for mode in no yes; do
  adb shell cmd uimode night $mode > /dev/null; sleep 4
  clear_notifications
  amount=$([ $mode = no ] && echo 55 || echo 56)
  bank_says $amount,000 "ui$amount"
  expect_notification $amount.000 "announced (night: $mode)"
  shade "shade-night-$mode-banner"
  sleep 8 # until the banner is gone
  adb shell cmd statusbar expand-notifications; sleep 3
  shade "shade-night-$mode-1"
  tap_on "Collapse"; shade "shade-night-$mode-folded"; tap_on "Expand"
  wide_enough "Dining, selected"
  tap_on "Next page"; shade "shade-night-$mode-2"
  tap_on "Pets"; shade "shade-night-$mode-3"
  sleep 1
  adb shell dumpsys notification --noredact > /tmp/notif.txt
  grep -q "−$amount.000₫ in Pets" /tmp/notif.txt && echo "OK    category corrected in the notification" || { echo "FAIL  category was not corrected"; grep "android.title" /tmp/notif.txt | head; fail=1; }
  adb shell cmd statusbar collapse; sleep 12
done
clear_notifications; bank_says 57,000 ui57; expect_notification 57.000 "announced"; sleep 8
adb shell cmd statusbar expand-notifications; sleep 3
tap_on "Next page" && tap_on "Edit name"; sleep 3; shade edit-window-dark
# A tap in the window only selects; Save closes it
tap_on "Pets"; sleep 1; shade edit-window-picked
tap_on "Save"; sleep 2
adb shell dumpsys notification --noredact > /tmp/notif.txt
grep -q "−57.000₫ in Pets" /tmp/notif.txt && echo "OK    category saved from the window" || { echo "FAIL  category was not saved from the window"; grep "android.title" /tmp/notif.txt | head; fail=1; }
adb shell input keyevent KEYCODE_BACK; adb shell input keyevent KEYCODE_HOME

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
adb install -r "$APK" > /dev/null; sleep 5; photo icon-updated-in-dark-mode
adb shell pm enable $P/com.budget.tracker_app.DarkIconActivity > /dev/null
adb shell pm disable $P/com.budget.tracker_app.MainActivity > /dev/null
adb shell cmd uimode night no > /dev/null; sleep 5
expect_icon DarkIconActivity
photo icon-always-dark
adb shell am start -W -n $P/com.budget.tracker_app.DarkIconActivity | grep -E "Status"
sleep 5
running $P && echo "OK    Cashew opens from the dark icon" || { echo "FAIL  Cashew does not open from the dark icon"; fail=1; }
fi

if [ "$PART" = android15 ]; then
# Android 15 hides notifications that look like one-time codes from apps such as Cashew.
# All names, codes and amounts are made up.
post() { on_device "su 2000 cmd notification post $4 -t '$1' '$2' \$'$3'" > /dev/null; sleep 6; }
said() { adb shell dumpsys notification --noredact | grep -q "$1₫ " && echo "READ   $2" || echo "HIDDEN $2"; }
code='MBCT NGUYEN VAN A chuyen tien ABCD1234/123456'
vp='Tài khoản: 01****99\nSố dư: 1,000,000 ₫\n'
logs() { on_device "content call --uri content://$P.bank --method getRecentNotificationLogs" | sed 's/},{/},\n{/g'; }
echo "Notification assistant: $(adb shell settings get secure enabled_notification_assistant)"
for style in "" "-S bigtext"; do
  n=$([ -z "$style" ] && echo 1 || echo 2)
  post "- ${n}0,000 ₫" "a$n" "${vp}NGUYEN VAN A chuyen tien" "$style"; said "−${n}0.000" "VPBank out, plain message ($style)"
  post "+ ${n}1,000 ₫" "b$n" "${vp}$code" "$style"; said "+${n}1.000" "VPBank in, message with a code ($style)"
  post "Thông báo biến động số dư" "c$n" "TK 01xxx999|GD: -${n}2,000VND 01/01/26 10:00 |SD: 1,000,000VND|ND: $code" "$style"
  said "−${n}2.000" "MBBank out, message with a code ($style)"
done
# Android hides only some of them, so the same message is tried several times. Whether readable
# or hidden, none may be lost without a trace.
read=0; hidden=0; lost=0
for i in 31 32 33 34 35 36 37 38 39 40; do
  before=$(logs | grep -c "Android đã ẩn")
  post "+ $i,000 ₫" "x$i" "${vp}MBCT NGUYEN VAN A chuyen tien ABCD12$i/1234$i" "-S bigtext"
  logs > /tmp/log.txt
  if grep -q "+ $i,000 ₫" /tmp/log.txt; then read=$((read + 1))
  elif [ "$(grep -c "Android đã ẩn" /tmp/log.txt)" -gt "$before" ]; then hidden=$((hidden + 1))
  else lost=$((lost + 1)); fi
done
echo "NOTE  same kind of message ten times: read $read, hidden by Android $hidden, lost $lost"
cut -c1-230 /tmp/log.txt
[ $lost = 0 ] && echo "OK    every bank notification was read or noticed as hidden" || { echo "FAIL  bank notifications were lost"; fail=1; }
adb logcat -d | grep -iE "otp|redact|sensitivecontent|ExtServices|NotificationAssistant" | tail -20 | cut -c1-200
fi

adb logcat -d -b crash | tail -30
exit $fail
