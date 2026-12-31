#!/usr/bin/env bash
# Installs the main app people use now, gives it data, installs the new build over it and
# checks that nothing is lost: check-update.sh <current apk> <new apk>
set -uo pipefail
P=com.budget.tracker_app
DB=/data/data/$P/app_flutter/db.sqlite
fail=0
check() { if [ "$2" = "$3" ]; then echo "OK    $1: $2"; else echo "FAIL  $1: '$2', expected '$3'"; fail=1; fi; }
on_device() {
  printf '%s\n' "$1" > /tmp/step.sh
  adb push /tmp/step.sh /data/local/tmp/step.sh > /dev/null
  adb shell sh /data/local/tmp/step.sh
}
version() { adb shell dumpsys package $P | tr -d '\r' | sed -n 's/^ *versionName=//p' | head -1; }
running() { [ -n "$(adb shell pidof $P | tr -d '\r')" ]; }
open_app() { adb shell am start -W -n $P/$P.MainActivity | grep Status; sleep 25; }
database() { # runs SQL on a copy of the app's database, and puts it back when asked to
  adb shell am force-stop $P; rm -f /tmp/db.sqlite*
  for end in "" -wal -shm; do adb shell "[ -f $DB$end ]" && adb pull "$DB$end" "/tmp/db.sqlite$end" > /dev/null; done
  python3 - "$1" <<'PY'
import sqlite3, sys
db = sqlite3.connect("/tmp/db.sqlite")
rows = [db.execute(s).fetchall() for s in sys.argv[1].split(";")]
db.commit(); db.execute("PRAGMA wal_checkpoint(TRUNCATE)"); db.close()
print("|".join(str(r[0][0]) for r in rows if r))
PY
  if [ "${2:-}" = save ]; then
    adb push /tmp/db.sqlite /data/local/tmp/db.sqlite > /dev/null
    adb shell "cat /data/local/tmp/db.sqlite > $DB; rm -f $DB-wal $DB-shm"
  fi
}

adb root > /dev/null; sleep 3; adb wait-for-device
adb install "$1" | tail -1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell cmd notification allow_listener $P/$P.BankNotificationListenerService
old=$(version); echo "Current app: $old"
open_app
running && echo "OK    current app opens" || { echo "FAIL  current app does not open"; fail=1; }
database "UPDATE wallets SET name = 'My old account'" save
count="SELECT count(*) FROM wallets WHERE name = 'My old account';SELECT count(*) FROM categories;PRAGMA user_version"
before=$(database "$count"); echo "Accounts, categories, database version: $before"
case "$before" in 0*|"") echo "FAIL  no data to test with"; fail=1;; esac

result=$(adb install -r "$2" 2>&1 | tail -1 | tr -d '\r')
check "installs over the current app" "$result" Success
[ "$(version)" != "$old" ] && echo "OK    updated from $old to $(version)" || { echo "FAIL  still $old"; fail=1; }
adb logcat -c
open_app
running && echo "OK    new app opens" || { echo "FAIL  new app does not open"; fail=1; }
adb exec-out screencap -p > /tmp/updated.png; echo "PNG updated.png $(base64 -w0 /tmp/updated.png)"
check "data kept" "$(database "$count")" "$before"

case "$(adb shell settings get secure enabled_notification_listeners)" in *$P/*) true;; *) false;; esac && echo "OK    may still read notifications" || { echo "FAIL  notification access lost"; fail=1; }
on_device "content call --uri content://$P.bank --method syncConfig --arg '{\"source\":\"bankapps\",\"enabledPackages\":[\"com.android.shell\"],\"expenseCategories\":[\"Dining\",\"Shopping\"]}'" > /dev/null
sleep 3
on_device "su 2000 cmd notification post -t '- 12,000 ₫' t1 'So du: 90,000 VND'" > /dev/null; sleep 8
adb shell dumpsys notification --noredact | grep -q "−12.000₫ in " && echo "OK    announces a payment" || { echo "FAIL  payment not announced"; fail=1; }

if adb logcat -d -b crash | grep -A12 "$P"; then echo "FAIL  something crashed"; fail=1; else echo "OK    no crashes"; fi
exit $fail
